import { DurableObject } from 'cloudflare:workers'

const PATH = /^\/v1\/link\/([A-Za-z0-9_-]{43})\/(desk|phone)$/
const LONGEST = 262_144
const MOST = 32
const HEAVIEST = 1_048_576
const PACE = 240
const TOO_FAST = 4429
const SHORTEST_LIFE = 1
const LONGEST_LIFE = 86_400
const REPLACED = 4001
const BAD_FRAME = 4400
const OPEN = 1

const other = (side) => (side === 'desk' ? 'phone' : 'desk')

const where = (request) => {
  const address = request.headers.get('cf-connecting-ip') ?? 'local'
  if (!address.includes(':') || address.includes('.')) return address
  const [head, tail] = address.split('::')
  const start = head ? head.split(':') : []
  const end = tail ? tail.split(':') : []
  return [...start, ...Array(Math.max(0, tail === undefined ? 0 : 8 - start.length - end.length)).fill('0'), ...end].slice(0, 4).map((part) => part.replace(/^0+(?=.)/, '')).join(':')
}

const plain = (status, error) => Response.json({ error }, { status, headers: { 'cache-control': 'no-store' } })

export class Box extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env)
    this.sql = ctx.storage.sql
    this.pace = new Map()
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'))
  }

  prepare() {
    this.sql.exec('CREATE TABLE IF NOT EXISTS mail (id INTEGER PRIMARY KEY AUTOINCREMENT, side TEXT NOT NULL, label TEXT NOT NULL, body TEXT NOT NULL, ends INTEGER NOT NULL)')
  }

  async fetch(request) {
    const side = PATH.exec(new URL(request.url).pathname)[2]
    this.tell(side, { replaced: true })
    for (const old of this.ctx.getWebSockets(side)) old.close(REPLACED, 'replaced')
    const { 0: client, 1: server } = new WebSocketPair()
    this.ctx.acceptWebSocket(server, [side])
    server.serializeAttachment({ side })
    this.prepare()
    this.sql.exec('DELETE FROM mail WHERE ends <= ?', Date.now())
    server.send(JSON.stringify({ peer: this.present(other(side)) }))
    for (const row of this.sql.exec('SELECT id, body FROM mail WHERE side = ? ORDER BY id', side)) server.send(JSON.stringify({ mail: row.id, body: row.body }))
    this.tell(other(side), { peer: true })
    return new Response(null, { status: 101, webSocket: client })
  }

  present(side, except) {
    return this.ctx.getWebSockets(side).some((socket) => socket !== except && socket.readyState === OPEN)
  }

  tell(side, frame) {
    const text = JSON.stringify(frame)
    for (const socket of this.ctx.getWebSockets(side)) {
      try {
        socket.send(text)
      } catch {}
    }
  }

  async webSocketMessage(socket, data) {
    const { side } = socket.deserializeAttachment()
    const minute = Math.floor(Date.now() / 60_000)
    const pace = this.pace.get(side)
    const count = pace?.minute === minute ? pace.count + 1 : 1
    this.pace.set(side, { minute, count })
    if (count > PACE) return socket.close(TOO_FAST, 'too fast')
    let frame
    try {
      if (typeof data !== 'string' || data.length > LONGEST + 512) throw new Error()
      frame = JSON.parse(data)
    } catch {
      return socket.close(BAD_FRAME, 'bad frame')
    }
    this.prepare()
    if (Number.isSafeInteger(frame?.got)) {
      this.sql.exec('DELETE FROM mail WHERE id = ? AND side = ?', frame.got, side)
      return
    }
    const fine = typeof frame?.put === 'string' && frame.put.length > 0 && frame.put.length <= LONGEST && typeof frame.id === 'string' && frame.id.length <= 64
    if (!fine) return socket.close(BAD_FRAME, 'bad frame')
    const now = Date.now()
    const life = Math.min(LONGEST_LIFE, Math.max(SHORTEST_LIFE, Number.isFinite(frame.life) ? frame.life : 300)) * 1000
    const to = other(side)
    this.sql.exec('DELETE FROM mail WHERE ends <= ?', now)
    if (frame.swap === true) this.sql.exec('DELETE FROM mail WHERE side = ? AND label = ?', to, frame.id)
    const box = this.sql.exec('SELECT COUNT(*) AS count, COALESCE(SUM(LENGTH(body)), 0) AS size FROM mail WHERE side = ?', to).one()
    if (box.count >= MOST || box.size + frame.put.length > HEAVIEST) return socket.send(JSON.stringify({ full: frame.id }))
    const { id } = this.sql.exec('INSERT INTO mail (side, label, body, ends) VALUES (?, ?, ?, ?) RETURNING id', to, frame.id, frame.put, now + life).one()
    await this.wake()
    socket.send(JSON.stringify({ kept: frame.id }))
    this.tell(to, { mail: id, body: frame.put })
  }

  webSocketClose(socket, code) {
    const { side } = socket.deserializeAttachment()
    try {
      socket.close(code === 1005 || code === 1006 ? 1000 : code)
    } catch {}
    if (!this.present(side, socket)) this.tell(other(side), { peer: false })
  }

  webSocketError(socket) {
    this.webSocketClose(socket, 1011)
  }

  async wake() {
    const { last } = this.sql.exec('SELECT MAX(ends) AS last FROM mail').one()
    if (last === null || await this.ctx.storage.getAlarm() !== null) return
    await this.ctx.storage.setAlarm(last + 1000)
  }

  async alarm() {
    this.prepare()
    this.sql.exec('DELETE FROM mail WHERE ends <= ?', Date.now())
    const { count } = this.sql.exec('SELECT COUNT(*) AS count FROM mail').one()
    if (count > 0) return this.wake()
    await this.ctx.storage.deleteAll()
  }
}

export default {
  async fetch(request, env) {
    const found = PATH.exec(new URL(request.url).pathname)
    if (!found) return plain(404, 'not_found')
    if (request.method !== 'GET' || request.headers.get('upgrade')?.toLowerCase() !== 'websocket') return plain(426, 'websocket_only')
    if (env.OPENS) {
      const { success } = await env.OPENS.limit({ key: where(request) })
      if (!success) return new Response(null, { status: 429, headers: { 'retry-after': '60' } })
    }
    return env.BOX.get(env.BOX.idFromName(found[1])).fetch(request)
  },
}
