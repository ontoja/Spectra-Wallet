import { check, NameError, ordered } from '../../example/names.mjs'

const WALLET = 'spectra'
const CHAINS = ['bitcoin', 'ethereum', 'litecoin', 'solana']
const NICK = /^[a-z][a-z0-9_]{2,19}$/
const NETWORKS = ['mainnet', 'testnet']
const RESERVED = new Set(['admin', 'administrator', 'cash', 'help', 'helpdesk', 'info', 'moderator', 'official', 'root', 'security', 'spectra', 'spectrapay', 'staff', 'support', 'system', 'team', 'wallet'])
const LOOKS_LIKE_ADDRESS = /^(bc1|tb1|ltc1|tltc1)/
const FRESH = 10 * 60_000
const MOST_NAMES = 5
const LIMIT = 4096

class Refused extends Error {
  constructor(status, code) {
    super(code)
    this.status = status
    this.code = code
  }
}

const answer = (status, body, extra = {}) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', ...extra } })

const locked = (nick) => RESERVED.has(nick) || LOOKS_LIKE_ADDRESS.test(nick)

const where = (request) => {
  const address = request.headers.get('cf-connecting-ip') ?? 'local'
  if (!address.includes(':') || address.includes('.')) return address
  const [head, tail] = address.split('::')
  const start = head ? head.split(':') : []
  const end = tail ? tail.split(':') : []
  return [...start, ...Array(Math.max(0, tail === undefined ? 0 : 8 - start.length - end.length)).fill('0'), ...end].slice(0, 4).map((part) => part.replace(/^0+(?=.)/, '')).join(':')
}

async function limited(limiter, request) {
  if (!limiter) return
  const { success } = await limiter.limit({ key: where(request) })
  if (!success) throw new Refused(429, 'too_many_requests')
}

async function body(request) {
  let text = ''
  const decoder = new TextDecoder()
  if (Number(request.headers.get('content-length')) > LIMIT) throw new Refused(413, 'too_long')
  for await (const part of request.body ?? []) {
    text += decoder.decode(part, { stream: true })
    if (text.length > LIMIT) throw new Refused(413, 'too_long')
  }
  try {
    return JSON.parse(text)
  } catch {
    throw new Refused(400, 'bad_request')
  }
}

function fresh(updated) {
  if (!(Math.abs(Date.now() - Date.parse(updated)) <= FRESH)) throw new Refused(422, 'wrong_time')
}

async function read(env, nick, network) {
  if (!NICK.test(nick) || !NETWORKS.includes(network)) throw new Refused(400, 'bad_name')
  if (locked(nick)) throw new Refused(410, 'retired')
  const row = await env.DB.prepare('SELECT record FROM names WHERE network = ? AND nick = ?').bind(network, nick).first()
  if (!row) throw new Refused(404, 'not_found')
  if (!row.record) throw new Refused(410, 'retired')
  return answer(200, JSON.parse(row.record))
}

async function claim(env, nick, sent) {
  const network = sent?.network
  if (!NICK.test(nick) || !NETWORKS.includes(network)) throw new Refused(400, 'bad_name')
  const record = check(sent, { nick, wallet: WALLET, network })
  if (record.addresses.solana !== record.owner || !Object.keys(record.addresses).every((chain) => CHAINS.includes(chain))) throw new Refused(400, 'bad_record')
  fresh(record.updated)
  if (locked(nick)) throw new Refused(409, 'taken')
  const { version, wallet, owner, addresses, serial, updated, signature } = record
  const kept = JSON.stringify({ version, nick, wallet, network, owner, addresses, serial, updated, signature })
  const allowed = `NOT EXISTS (SELECT 1 FROM names WHERE network = ?1 AND nick = ?2 AND owner <> ?3)
    AND (SELECT COALESCE(MAX(serial), 0) FROM names WHERE network = ?1 AND owner = ?3) = ?4 - 1
    AND (SELECT COUNT(*) FROM names WHERE network = ?1 AND owner = ?3 AND nick <> ?2) < ?5`
  const [, saved] = await env.DB.batch([
    env.DB.prepare(`UPDATE names SET record = NULL WHERE network = ?1 AND owner = ?3 AND nick <> ?2 AND record IS NOT NULL AND ${allowed}`).bind(network, nick, owner, serial, MOST_NAMES),
    env.DB.prepare(`INSERT INTO names (network, nick, owner, serial, record) SELECT ?1, ?2, ?3, ?4, ?6 WHERE ${allowed}
      ON CONFLICT (network, nick) DO UPDATE SET serial = excluded.serial, record = excluded.record`).bind(network, nick, owner, serial, MOST_NAMES, kept),
  ])
  if (saved.meta.changes > 0) return answer(200, JSON.parse(kept))
  const { results } = await env.DB.prepare('SELECT nick, owner, serial FROM names WHERE network = ? AND (nick = ? OR owner = ?)').bind(network, nick, owner).all()
  if (results.some((row) => row.nick === nick && row.owner !== owner)) throw new Refused(409, 'taken')
  if (Math.max(0, ...results.filter((row) => row.owner === owner).map((row) => row.serial)) !== serial - 1) throw new Refused(412, 'old_serial')
  throw new Refused(403, 'too_many_names')
}

async function mine(env, sent) {
  const { network, owner } = ordered(sent, 'mine')
  fresh(sent.updated)
  const { results } = await env.DB.prepare('SELECT nick, serial, record FROM names WHERE network = ? AND owner = ? ORDER BY serial DESC').bind(network, owner).all()
  const record = results.find((row) => row.record)?.record
  return answer(200, { serial: results[0]?.serial ?? 0, left: Math.max(0, MOST_NAMES - results.length), names: results.map((row) => row.nick), record: record ? JSON.parse(record) : null })
}

async function remove(env, sent) {
  const { network, owner, serial } = ordered(sent, 'remove')
  fresh(sent.updated)
  const { meta } = await env.DB.prepare(`UPDATE names SET record = NULL, serial = ?3 WHERE network = ?1 AND owner = ?2 AND record IS NOT NULL
    AND (SELECT MAX(serial) FROM names WHERE network = ?1 AND owner = ?2) = ?3 - 1`).bind(network, owner, serial).run()
  if (!meta.changes) throw new Refused(412, 'old_serial')
  return answer(200, { serial })
}

async function route(request, env) {
  const url = new URL(request.url)
  const nick = url.pathname.match(/^\/v1\/names\/([^/]{1,64})$/)?.[1]
  if (request.method === 'GET' && nick) {
    await limited(env.LOOKUPS, request)
    return read(env, nick, url.searchParams.get('network'))
  }
  if (request.method !== 'POST') throw new Refused(404, 'not_found')
  await limited(env.CHANGES, request)
  if (nick) return claim(env, nick, await body(request))
  if (url.pathname === '/v1/mine') return mine(env, await body(request))
  if (url.pathname === '/v1/remove') return remove(env, await body(request))
  throw new Refused(404, 'not_found')
}

export default {
  async fetch(request, env) {
    try {
      return await route(request, env)
    } catch (failure) {
      if (failure instanceof NameError) return answer(400, { error: failure.code })
      if (failure instanceof Refused) return answer(failure.status, { error: failure.code }, failure.status === 429 ? { 'retry-after': '60' } : {})
      return answer(500, { error: 'server_error' })
    }
  },
}
