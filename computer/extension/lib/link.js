const NAME = new TextEncoder().encode('Spectra Link v1')
const text = new TextEncoder()
const reader = new TextDecoder('utf-8', { fatal: true })

export const encode64 = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')

export function decode64(given) {
  const raw = atob(given.replaceAll('-', '+').replaceAll('_', '/'))
  return Uint8Array.from(raw, (char) => char.charCodeAt(0))
}

const join = (...parts) => {
  const all = new Uint8Array(parts.reduce((size, part) => size + part.length, 0))
  let at = 0
  for (const part of parts) {
    all.set(part, at)
    at += part.length
  }
  return all
}

async function derive(secret, salt, info, size) {
  const key = await crypto.subtle.importKey('raw', secret, 'HKDF', false, ['deriveBits'])
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info }, key, size * 8))
}

const aes = (bytes, use) => crypto.subtle.importKey('raw', bytes, 'AES-GCM', false, [use])
const about = (channel, side, number) => text.encode(`Spectra Link v1|${channel}|${side}|${number}`)

function boxed(bytes) {
  let raw = ''
  for (let at = 0; at < bytes.length; at += 8192) raw += String.fromCharCode(...bytes.subarray(at, at + 8192))
  return btoa(raw).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')
}

export async function createCode(test) {
  const pair = await crypto.subtle.generateKey({ name: 'X25519' }, false, ['deriveBits'])
  const key = new Uint8Array(await crypto.subtle.exportKey('raw', pair.publicKey))
  const secret = crypto.getRandomValues(new Uint8Array(32))
  const channel = encode64(await derive(secret, NAME, text.encode('channel'), 32))
  return { privateKey: pair.privateKey, key, secret, channel, test, code: `spectra-computer:1:${test ? 'test' : 'main'}:${encode64(key)}:${encode64(secret)}` }
}

export async function finish(waiting, envelope) {
  const { n, box, key } = JSON.parse(envelope)
  if (n !== 1 || typeof key !== 'string' || typeof box !== 'string') return null
  try {
    const phone = decode64(key)
    if (phone.length !== 32) return null
    const theirs = await crypto.subtle.importKey('raw', phone, { name: 'X25519' }, false, [])
    const shared = new Uint8Array(await crypto.subtle.deriveBits({ name: 'X25519', public: theirs }, waiting.privateKey, 256))
    if (shared.every((byte) => byte === 0)) return null
    const keys = await derive(shared, waiting.secret, join(NAME, waiting.key, phone), 64)
    const link = { channel: waiting.channel, send: await aes(keys.slice(0, 32), 'encrypt'), take: await aes(keys.slice(32), 'decrypt'), sent: 0, taken: 0 }
    const body = await open(link, envelope)
    return body && { link, body }
  } catch {
    return null
  }
}

export async function seal(link, body) {
  link.sent += 1
  const number = link.sent
  const nonce = crypto.getRandomValues(new Uint8Array(12))
  const sealed = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: about(link.channel, 'desk', number) }, link.send, text.encode(JSON.stringify(body)))
  return JSON.stringify({ n: number, box: boxed(join(nonce, new Uint8Array(sealed))) })
}

export async function open(link, envelope) {
  try {
    const { n, box } = JSON.parse(envelope)
    if (!Number.isSafeInteger(n) || n <= link.taken || typeof box !== 'string') return null
    const bytes = decode64(box)
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes.slice(0, 12), additionalData: about(link.channel, 'phone', n) }, link.take, bytes.slice(12))
    const body = JSON.parse(reader.decode(plain))
    if (n <= link.taken || typeof body !== 'object' || body === null || Array.isArray(body)) return null
    link.taken = n
    return body
  } catch {
    return null
  }
}
