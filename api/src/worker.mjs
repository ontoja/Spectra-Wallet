const LIMIT = 16_384
const TIMEOUT = 20_000
const STAKE = 'Stake11111111111111111111111111111111111111'
const CONFIG = 'Config1111111111111111111111111111111111111'
const NODES = { mainnet: 'https://mainnet.helius-rpc.com/', devnet: 'https://devnet.helius-rpc.com/' }
const METHODS = new Set([
  'getAccountInfo', 'getBalance', 'getBlockHeight', 'getEpochInfo', 'getInflationRate', 'getInflationReward', 'getLatestBlockhash', 'getMinimumBalanceForRentExemption', 'getMultipleAccounts',
  'getProgramAccounts', 'getRecentPerformanceSamples', 'getRecentPrioritizationFees', 'getSignatureStatuses', 'getSignaturesForAddress', 'getStakeMinimumDelegation', 'getSupply',
  'getTokenAccountBalance', 'getTokenAccountsByOwner', 'getTransaction', 'getVoteAccounts', 'sendTransaction', 'simulateTransaction',
])
const ACTIONS = new Set(['txlist', 'txlistinternal', 'tokentx'])
const CHAINS = new Set(['1', '560048'])
const ADDRESS = /^0x[0-9a-fA-F]{40}$/

class Refused extends Error {
  constructor(status, code) {
    super(code)
    this.status = status
    this.code = code
  }
}

const HEADERS = { 'content-type': 'application/json', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' }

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

async function read(request) {
  if (Number(request.headers.get('content-length')) > LIMIT) throw new Refused(413, 'too_long')
  let text = ''
  const decoder = new TextDecoder()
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

async function pass(address, init = {}) {
  let answer
  try {
    answer = await fetch(address, { ...init, redirect: 'manual', signal: AbortSignal.timeout(TIMEOUT) })
  } catch {
    throw new Refused(502, 'no_answer')
  }
  if (answer.status === 401 || answer.status === 403 || answer.status >= 300 && answer.status < 400) throw new Refused(502, 'no_answer')
  const retry = answer.headers.get('retry-after')
  return new Response(answer.body, { status: answer.status, headers: { ...HEADERS, ...(retry ? { 'retry-after': retry } : {}) } })
}

async function solana(request, env, network) {
  await limited(env.SOLANA, request)
  const asked = await read(request)
  const { method, params = [], id = 1 } = asked ?? {}
  if (!METHODS.has(method) || !Array.isArray(params)) throw new Refused(400, 'bad_request')
  if (method === 'getProgramAccounts' && params[0] !== CONFIG && (params[0] !== STAKE || !params[1]?.filters?.length)) throw new Refused(400, 'bad_request')
  if (!env.HELIUS_KEY) throw new Refused(424, 'not_ready')
  return pass(`${NODES[network]}?api-key=${encodeURIComponent(env.HELIUS_KEY)}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ jsonrpc: '2.0', id: Number.isSafeInteger(id) ? id : 1, method, params }),
  })
}

async function etherscan(request, env, asked) {
  await limited(env.ETHEREUM, request)
  const [chain, action, address] = ['chainid', 'action', 'address'].map((name) => asked.get(name) ?? '')
  if (asked.get('module') !== 'account' || !CHAINS.has(chain) || !ACTIONS.has(action) || !ADDRESS.test(address)) throw new Refused(400, 'bad_request')
  if (!env.ETHERSCAN_KEY) throw new Refused(424, 'not_ready')
  return pass('https://api.etherscan.io/v2/api?' + new URLSearchParams({ chainid: chain, module: 'account', action, address, page: '1', offset: '60', sort: 'desc', apikey: env.ETHERSCAN_KEY }))
}

async function route(request, env) {
  const url = new URL(request.url)
  const network = url.pathname.match(/^\/solana\/(mainnet|devnet)$/)?.[1]
  if (network && request.method === 'POST') return solana(request, env, network)
  if (url.pathname === '/etherscan' && request.method === 'GET') return etherscan(request, env, url.searchParams)
  throw new Refused(404, 'not_found')
}

export default {
  async fetch(request, env) {
    try {
      return await route(request, env)
    } catch (failure) {
      const refused = failure instanceof Refused ? failure : new Refused(500, 'server_error')
      return new Response(JSON.stringify({ error: refused.code }), { status: refused.status, headers: { ...HEADERS, ...(refused.status === 429 ? { 'retry-after': '20' } : {}) } })
    }
  },
}
