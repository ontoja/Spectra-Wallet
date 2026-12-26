export class Refused extends Error {
  constructor(code, message) {
    super(message)
    this.code = code
  }
}

export const LETTERS58 = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
const ADDRESS = /^0x[0-9a-fA-F]{40}$/
const HEX = /^0x([0-9a-fA-F]{2})*$/

const READS = new Set([
  'eth_blockNumber', 'eth_call', 'eth_estimateGas', 'eth_feeHistory', 'eth_gasPrice', 'eth_getBalance', 'eth_getBlockByHash', 'eth_getBlockByNumber', 'eth_getBlockReceipts',
  'eth_getBlockTransactionCountByHash', 'eth_getBlockTransactionCountByNumber', 'eth_getCode', 'eth_getLogs', 'eth_getProof', 'eth_getStorageAt', 'eth_getTransactionByHash',
  'eth_getTransactionCount', 'eth_getTransactionReceipt', 'eth_maxPriorityFeePerGas', 'eth_simulateV1', 'eth_syncing', 'web3_clientVersion',
])

const unreadable = () => new Refused(-32602, 'Spectra can’t read this request.')
const locked = () => new Refused(4100, 'This site isn’t connected to Spectra.')

export function bytes58(text) {
  let value = 0n
  for (const char of text) {
    const at = LETTERS58.indexOf(char)
    if (at < 0) throw unreadable()
    value = value * 58n + BigInt(at)
  }
  const out = []
  for (; value > 0n; value >>= 8n) out.unshift(Number(value & 255n))
  for (const char of text) {
    if (char !== '1') break
    out.unshift(0)
  }
  return out
}

const hex = (given) => '0x' + [...new TextEncoder().encode(given)].map((byte) => byte.toString(16).padStart(2, '0')).join('')

function quantity(given) {
  if (given === undefined || given === null || given === '0x' || given === '') return undefined
  try {
    const value = BigInt(given)
    if (value < 0n || value >= 1n << 256n) throw unreadable()
    return '0x' + value.toString(16)
  } catch {
    throw unreadable()
  }
}

const same = (a, b) => typeof a === 'string' && typeof b === 'string' && a.toLowerCase() === b.toLowerCase()

export function ethereum(method, params, site, chainId) {
  const list = Array.isArray(params) ? params : params === undefined ? [] : [params]
  const mine = site?.accounts?.ethereum
  switch (method) {
    case 'eth_chainId': return { result: chainId }
    case 'net_version': return { result: String(Number(chainId)) }
    case 'eth_accounts': return { result: mine ? [mine] : [] }
    case 'eth_coinbase': return { result: mine ?? null }
    case 'eth_requestAccounts': return mine ? { result: [mine] } : { connect: ['ethereum'], shape: 'accounts' }
    case 'wallet_requestPermissions': return mine ? { result: permissions(mine) } : { connect: ['ethereum'], shape: 'permissions' }
    case 'wallet_getPermissions': return { result: mine ? permissions(mine) : [] }
    case 'wallet_revokePermissions': return { leave: true, result: null }
    case 'wallet_switchEthereumChain':
    case 'wallet_addEthereumChain':
      if (same(quantity(list[0]?.chainId), chainId)) return { result: null }
      throw new Refused(4902, 'Spectra works on Ethereum only.')
    case 'personal_sign': {
      if (!mine) throw locked()
      let [message, from] = list
      if (ADDRESS.test(message ?? '') && !ADDRESS.test(from ?? '')) [message, from] = [from, message]
      if (!same(from, mine)) throw locked()
      if (typeof message !== 'string') throw unreadable()
      return { ask: { kind: 'ethereum.message', from: mine, message: HEX.test(message) ? message : hex(message) } }
    }
    case 'eth_signTypedData_v4': {
      if (!mine) throw locked()
      const [from, data] = list
      if (!same(from, mine)) throw locked()
      const text = typeof data === 'string' ? data : JSON.stringify(data)
      if (typeof text !== 'string' || text.length > 131_072) throw unreadable()
      return { ask: { kind: 'ethereum.typed', from: mine, data: text } }
    }
    case 'eth_sendTransaction': {
      if (!mine) throw locked()
      const given = list[0]
      if (typeof given !== 'object' || given === null) throw unreadable()
      if (given.from !== undefined && !same(given.from, mine)) throw locked()
      if (given.chainId !== undefined && quantity(given.chainId) !== chainId) throw new Refused(4901, 'Spectra works on Ethereum only.')
      if (!ADDRESS.test(given.to ?? '')) throw new Refused(-32602, 'Spectra can’t send a transaction without an address.')
      const data = given.data ?? given.input ?? '0x'
      if (given.data && given.input && !same(given.data, given.input)) throw unreadable()
      if (typeof data !== 'string' || !HEX.test(data)) throw unreadable()
      return { ask: { kind: 'ethereum.send', from: mine, to: given.to, value: quantity(given.value) ?? '0x0', data, gas: quantity(given.gas ?? given.gasLimit) } }
    }
    default:
      if (READS.has(method)) return { read: { method, params: list } }
      throw new Refused(4200, `Spectra doesn’t support ${String(method).slice(0, 60)}.`)
  }
}

const permissions = (account) => [{ parentCapability: 'eth_accounts', caveats: [{ type: 'restrictReturnedAccounts', value: [account] }] }]

export const shape = { accounts: (given) => [given.ethereum], permissions: (given) => permissions(given.ethereum) }

export const keyed = (address) => ({ accounts: [{ address, publicKey: btoa(String.fromCharCode(...bytes58(address))) }] })

export function solana(body, site, chain) {
  const mine = site?.accounts?.solana
  const accounts = Array.isArray(body.accounts) ? body.accounts.map(String) : []
  const texts = (list) => {
    if (!Array.isArray(list) || !list.length || list.length > 10 || list.length !== accounts.length || !list.every((one) => typeof one === 'string' && one.length < 24_000)) throw unreadable()
    return list
  }
  if (body.method === 'connect') {
    if (mine) return { result: keyed(mine) }
    return body.silent ? { result: { accounts: [] } } : { connect: ['solana'], shape: 'solana' }
  }
  if (body.method === 'disconnect') return { leave: true, result: {} }
  if (!mine || accounts.some((one) => one !== mine)) throw locked()
  switch (body.method) {
    case 'signTransaction':
    case 'signAndSendTransaction': {
      if (body.chain && body.chain !== chain) throw new Refused(4901, `Spectra is on ${chain.replace('solana:', 'Solana ')}. Switch the site to it.`)
      const send = body.method === 'signAndSendTransaction'
      return { ask: { kind: send ? 'solana.send' : 'solana.sign', accounts, transactions: texts(body.transactions), options: send ? body.options ?? {} : undefined } }
    }
    case 'signMessage': return { ask: { kind: 'solana.message', accounts, messages: texts(body.messages) } }
    default: throw new Refused(-32601, 'Spectra doesn’t support this request.')
  }
}
