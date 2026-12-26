import { bytes58 } from './requests.js'

const NICK = /^[a-z][a-z0-9_]{2,19}$/
const PLACE = /^[a-z][a-z0-9-]{1,19}$/
const ADDRESS = /^[A-Za-z0-9]{20,100}$/
const TIME = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/
const LIMIT = 8192
const OWN = 'spectra'

export class NameError extends Error {}

export function named(text) {
  const given = text.trim().toLowerCase()
  const [nick, wallet = OWN, ...rest] = given.replace(/^@/, '').split('@')
  return !rest.length && NICK.test(nick) && PLACE.test(wallet) ? { nick, wallet, title: wallet === OWN ? `@${nick}` : `${nick}@${wallet}` } : null
}

const signed = (record) => [
  'Wallet Names v1',
  `name: ${record.nick}@${record.wallet}`,
  `network: ${record.network}`,
  `owner: ${record.owner}`,
  ...Object.keys(record.addresses).sort().map((chain) => `address ${chain}: ${record.addresses[chain]}`),
  `serial: ${record.serial}`,
  `updated: ${record.updated}`,
].join('\n')

const key = (text, length) => {
  const bytes = bytes58(String(text).slice(0, length * 2))
  if (bytes.length !== length) throw new Error('length')
  return new Uint8Array(bytes)
}

export async function proven(record, asked) {
  try {
    const entries = Object.entries(record.addresses)
    if (record.version !== 1 || record.nick !== asked.nick || record.wallet !== asked.wallet || record.network !== asked.network) return false
    if (!Number.isSafeInteger(record.serial) || record.serial < 1 || !TIME.test(record.updated)) return false
    if (!entries.length || entries.length > 20 || !entries.every(([chain, address]) => PLACE.test(chain) && ADDRESS.test(address))) return false
    const owner = await crypto.subtle.importKey('raw', key(record.owner, 32), 'Ed25519', false, ['verify'])
    return await crypto.subtle.verify('Ed25519', owner, key(record.signature, 64), new TextEncoder().encode(signed(record)))
  } catch {
    return false
  }
}

export async function find(asked, chain, { servers, test }, signal) {
  const network = test ? 'testnet' : 'mainnet'
  const server = servers[asked.wallet]
  if (!server) throw new NameError(`Spectra doesn’t know the wallet in ${asked.title}.`)
  const answer = await fetch(`${server}/v1/names/${asked.nick}?network=${network}`, { credentials: 'omit', redirect: 'error', referrerPolicy: 'no-referrer', signal: AbortSignal.any([signal, AbortSignal.timeout(10_000)]) })
  if (answer.status === 404) throw new NameError(`Nobody has the nick ${asked.title}.`)
  if (answer.status === 410) throw new NameError(`${asked.title} isn’t in use anymore. Ask for the new nick.`)
  if (!answer.ok) throw new Error('unavailable')
  const text = await answer.text()
  const record = text.length <= LIMIT ? JSON.parse(text) : null
  if (!await proven(record, { ...asked, network })) throw new NameError(`Spectra couldn’t confirm who owns ${asked.title}, so you can’t send to it.`)
  if (!record.addresses[chain]) throw new NameError(`${asked.title} has no ${chain[0].toUpperCase()}${chain.slice(1)} address.`)
  return record.addresses[chain]
}
