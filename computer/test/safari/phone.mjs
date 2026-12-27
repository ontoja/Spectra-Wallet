import { createCipheriv, createDecipheriv, createPrivateKey, createPublicKey, diffieHellman, generateKeyPairSync, hkdfSync, randomBytes } from 'node:crypto'

const web = (bytes) => Buffer.from(bytes).toString('base64url')
const raw = (text) => Buffer.from(text, 'base64url')
const NAME = Buffer.from('Spectra Link v1')
const HEAD = Buffer.from('302a300506032b656e032100', 'hex')

export function phone(code, relay) {
  const [, , , key, given] = code.split(':')
  const secret = raw(given)
  const channel = web(hkdfSync('sha256', secret, NAME, 'channel', 32))
  const pair = generateKeyPairSync('x25519')
  const mine = pair.publicKey.export({ type: 'spki', format: 'der' }).subarray(-32)
  const shared = diffieHellman({ privateKey: createPrivateKey(pair.privateKey.export({ type: 'pkcs8', format: 'pem' })), publicKey: createPublicKey({ key: Buffer.concat([HEAD, raw(key)]), format: 'der', type: 'spki' }) })
  const keys = Buffer.from(hkdfSync('sha256', shared, secret, Buffer.concat([NAME, raw(key), mine]), 64))
  const heard = []
  let sent = 0
  let socket
  const about = (side, n) => Buffer.from(`Spectra Link v1|${channel}|${side}|${n}`)

  const connect = () => new Promise((done) => {
    socket = new WebSocket(`${relay.replace('http', 'ws')}/v1/link/${channel}/phone`)
    socket.onopen = done
    socket.onmessage = ({ data }) => {
      const frame = JSON.parse(data)
      if (!frame.mail) return
      const { n, box } = JSON.parse(frame.body)
      const bytes = raw(box)
      const open = createDecipheriv('aes-256-gcm', keys.subarray(0, 32), bytes.subarray(0, 12))
      open.setAAD(about('desk', n))
      open.setAuthTag(bytes.subarray(-16))
      heard.push(JSON.parse(Buffer.concat([open.update(bytes.subarray(12, -16)), open.final()])))
      socket.send(JSON.stringify({ got: frame.mail }))
    }
  })

  const envelope = (body) => {
    const n = ++sent
    const nonce = randomBytes(12)
    const seal = createCipheriv('aes-256-gcm', keys.subarray(32), nonce)
    seal.setAAD(about('phone', n))
    const box = web(Buffer.concat([nonce, seal.update(JSON.stringify(body)), seal.final(), seal.getAuthTag()]))
    return JSON.stringify(n === 1 ? { n, box, key: web(mine) } : { n, box })
  }
  const post = (body, id = String(sent)) => socket.send(JSON.stringify({ put: body, id, life: 300 }))
  const say = (body) => post(envelope(body))
  const next = async (type, limit = 15_000) => {
    for (const end = Date.now() + limit; Date.now() < end; await new Promise((done) => setTimeout(done, 50))) {
      const at = heard.findIndex((one) => one.type === type)
      if (at >= 0) return heard.splice(at, 1)[0]
    }
    throw new Error(`No ${type} from the Mac, only ${JSON.stringify(heard)}`)
  }
  return { channel, connect, say, post, envelope, next, heard, close: () => socket.close() }
}
