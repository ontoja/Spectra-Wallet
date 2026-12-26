import { createPublicKey, sign, verify } from 'node:crypto'

const ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
const NICK = /^[a-z][a-z0-9_]{2,19}$/
const WALLET = /^[a-z][a-z0-9-]{1,19}$/
const CHAIN = /^[a-z][a-z0-9-]{1,19}$/
const ADDRESS = /^[A-Za-z0-9]{20,100}$/
const TIME = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/
const NETWORKS = ['mainnet', 'testnet']
const LIMIT = 8192

export class NameError extends Error {
  constructor(code) {
    super(code)
    this.code = code
  }
}

export function encode(bytes) {
  let value = BigInt('0x' + (Buffer.from(bytes).toString('hex') || '0'))
  let text = ''
  while (value > 0n) {
    text = ALPHABET[Number(value % 58n)] + text
    value /= 58n
  }
  for (const byte of bytes) {
    if (byte !== 0) break
    text = '1' + text
  }
  return text
}

export function decode(text, length) {
  if (typeof text !== 'string' || text.length > length * 2) return null
  let value = 0n
  for (const letter of text) {
    const digit = ALPHABET.indexOf(letter)
    if (digit < 0) return null
    value = value * 58n + BigInt(digit)
  }
  const hex = value.toString(16)
  if (hex.length > length * 2) return null
  const bytes = Buffer.from(hex.padStart(length * 2, '0'), 'hex')
  return encode(bytes) === text ? bytes : null
}

export function parse(text, own) {
  const [nick, wallet = own, ...rest] = text.trim().toLowerCase().replace(/^@/, '').split('@')
  if (rest.length || !NICK.test(nick) || !WALLET.test(wallet)) throw new NameError('bad_name')
  return { nick, wallet }
}

export function message(record) {
  return [
    'Wallet Names v1',
    `name: ${record.nick}@${record.wallet}`,
    `network: ${record.network}`,
    `owner: ${record.owner}`,
    ...Object.keys(record.addresses).sort().map((chain) => `address ${chain}: ${record.addresses[chain]}`),
    `serial: ${record.serial}`,
    `updated: ${record.updated}`,
  ].join('\n')
}

export function signed(record, privateKey) {
  return { ...record, signature: encode(sign(null, Buffer.from(message(record)), privateKey)) }
}

export function order(action, request) {
  return ['Wallet Names v1', `action: ${action}`, `network: ${request.network}`, `owner: ${request.owner}`, `serial: ${request.serial}`, `updated: ${request.updated}`].join('\n')
}

function proven(owner, signature, text) {
  const key = decode(owner, 32)
  const proof = decode(signature, 64)
  if (!key || !proof) throw new NameError('bad_record')
  const publicKey = createPublicKey({ key: { kty: 'OKP', crv: 'Ed25519', x: key.toString('base64url') }, format: 'jwk' })
  if (!verify(null, Buffer.from(text), publicKey, proof)) throw new NameError('bad_signature')
}

export function ordered(request, action) {
  if (request === null || typeof request !== 'object') throw new NameError('bad_record')
  if (!NETWORKS.includes(request.network) || !Number.isSafeInteger(request.serial) || request.serial < 0 || !TIME.test(request.updated)) throw new NameError('bad_record')
  proven(request.owner, request.signature, order(action, request))
  return request
}

export function check(record, asked, known) {
  const bad = (code) => { throw new NameError(code) }
  if (record === null || typeof record !== 'object') bad('bad_record')
  if (record.version !== 1) bad('needs_update')
  if (record.nick !== asked.nick || record.wallet !== asked.wallet || record.network !== asked.network) bad('bad_record')
  if (!Number.isSafeInteger(record.serial) || record.serial < 1 || !TIME.test(record.updated)) bad('bad_record')
  const addresses = record.addresses
  if (addresses === null || typeof addresses !== 'object' || Array.isArray(addresses)) bad('bad_record')
  const entries = Object.entries(addresses)
  if (!entries.length || entries.length > 20) bad('bad_record')
  if (!entries.every(([chain, address]) => CHAIN.test(chain) && typeof address === 'string' && ADDRESS.test(address))) bad('bad_record')
  proven(record.owner, record.signature, message(record))
  if (known && known.owner !== record.owner) bad('owner_changed')
  if (known && known.serial > record.serial) bad('old_record')
  return record
}

export async function lookup(text, { own, network, wallets, known }) {
  const asked = { ...parse(text, own), network }
  if (!NETWORKS.includes(network)) throw new NameError('bad_network')
  const base = wallets[asked.wallet]
  if (!base) throw new NameError('unknown_wallet')
  const answer = await fetch(`${base}/v1/names/${asked.nick}?network=${network}`, { redirect: 'error', signal: AbortSignal.timeout(10_000) })
  if (answer.status === 404) throw new NameError('not_found')
  if (answer.status === 410) throw new NameError('retired')
  if (!answer.ok) throw new NameError('unavailable')
  let size = 0
  const parts = []
  for await (const part of answer.body) {
    size += part.length
    if (size > LIMIT) throw new NameError('bad_record')
    parts.push(part)
  }
  let record
  try {
    record = JSON.parse(Buffer.concat(parts).toString('utf8'))
  } catch {
    throw new NameError('bad_record')
  }
  return check(record, asked, known)
}
