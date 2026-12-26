const JUPITER = 'https://api.jup.ag'
const BINANCE = 'https://data-api.binance.vision/api/v3'
const GECKO = 'https://api.geckoterminal.com/api/v2/networks/solana'
const COINGECKO = 'https://api.coingecko.com/api/v3/coins'
const MINUTE = 60_000
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR
const WORTH_SHOWING = 10_000
const MATCHES = 12
const KEPT = 60_000

export const SOL_MINT = 'So11111111111111111111111111111111111111112'
export const POPULAR = ['EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v', 'Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB', 'J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn', 'JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN', 'DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263']
export const JITOSOL = POPULAR[2]

export const RANGES = {
  '1H': { span: HOUR, step: MINUTE, candle: MINUTE, pair: '1m', pool: 'minute?aggregate=1', now: 'past hour' },
  '1D': { span: DAY, step: 5 * MINUTE, candle: HOUR, pair: '5m', pool: 'minute?aggregate=5', now: 'today' },
  '1W': { span: 7 * DAY, step: HOUR, candle: 4 * HOUR, pair: '1h', pool: 'hour?aggregate=1', now: 'this week' },
  '1M': { span: 30 * DAY, step: 4 * HOUR, candle: 12 * HOUR, pair: '4h', pool: 'hour?aggregate=4', now: 'this month' },
  '1Y': { span: 365 * DAY, step: DAY, candle: 7 * DAY, pair: '1d', pool: 'day?aggregate=1', now: 'this year' },
}

const PAIRS = { SOL: 'SOLUSDT', BTC: 'BTCUSDT', ETH: 'ETHUSDT', LTC: 'LTCUSDT' }
const IDS = { SOL: 'solana', BTC: 'bitcoin', ETH: 'ethereum', LTC: 'litecoin', stETH: 'staked-ether', USDC: 'usd-coin', USDT: 'tether' }
const kept = new Map()
const pools = new Map()

export class Unavailable extends Error {}

async function get(address, signal) {
  const limit = AbortSignal.timeout(15_000)
  const answer = await fetch(address, { credentials: 'omit', referrerPolicy: 'no-referrer', signal: signal ? AbortSignal.any([signal, limit]) : limit })
  if (!answer.ok) {
    const failure = new Unavailable(`Status ${answer.status}`)
    failure.status = answer.status
    throw failure
  }
  return answer.json()
}

const number = (given) => {
  const value = typeof given === 'string' ? Number(given) : given
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

const clean = (given, most) => (typeof given === 'string' ? given.replace(/[\p{C}\p{Zl}\p{Zp}]/gu, '').replace(/\s+/g, ' ').trim().slice(0, most) : '')

export function listing(token) {
  if (!/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(token?.id ?? '') || !Number.isInteger(token.decimals) || token.decimals < 0 || token.decimals > 18) return null
  return {
    id: token.id,
    chain: 'solana',
    name: clean(token.name, 32) || 'Unknown token',
    symbol: clean(token.symbol, 12) || `${token.id.slice(0, 4)}…${token.id.slice(-4)}`,
    amount: '0',
    decimals: token.decimals,
    trusted: token.isVerified === true,
    price: number(token.usdPrice) ?? undefined,
    change: number(token.stats24h?.priceChange) ?? undefined,
    icon: token.isVerified === true && typeof token.icon === 'string' && token.icon.startsWith('https://') && token.icon.length <= 400 ? token.icon : undefined,
    liquidity: number(token.liquidity) ?? 0,
  }
}

const tokens = async (query, signal) => {
  const list = await get(`${JUPITER}/tokens/v2/search?query=${encodeURIComponent(query)}`, signal)
  return (Array.isArray(list) ? list : []).map(listing).filter(Boolean)
}

export async function search(query, signal) {
  const seen = new Set()
  return (await tokens(query, signal))
    .filter((coin) => coin.id !== SOL_MINT && coin.price && (coin.trusted || coin.liquidity >= WORTH_SHOWING) && !seen.has(coin.id) && seen.add(coin.id))
    .sort((a, b) => Number(b.trusted) - Number(a.trusted))
    .slice(0, MATCHES)
}

export const popular = () => remembered('popular', async () => {
  const list = await tokens(POPULAR.join(','))
  return POPULAR.map((id) => list.find((coin) => coin.id === id)).filter(Boolean)
}, 10 * KEPT)

function remembered(key, load, life = KEPT) {
  const old = kept.get(key)
  if (old && Date.now() - old.at < life) return old.value
  const value = load()
  kept.set(key, { at: Date.now(), value })
  value.catch(() => kept.get(key)?.value === value && kept.delete(key))
  if (kept.size > 60) kept.delete(kept.keys().next().value)
  return value
}

export const rows = (list, scale = 1) => (Array.isArray(list) ? list : []).flatMap((row) => {
  const [time, open, high, low, close] = (Array.isArray(row) ? row : []).slice(0, 5).map(number)
  return time !== null && [open, high, low, close].every((price) => price > 0) ? [{ time: time * scale, open, high, low, close }] : []
}).sort((a, b) => a.time - b.time)

async function pool(mint, price) {
  if (pools.has(mint)) return pools.get(mint)
  let best
  for (const { attributes, relationships } of (await get(`${GECKO}/tokens/${mint}/pools?page=1`)).data ?? []) {
    const side = relationships?.base_token?.data?.id === `solana_${mint}` ? 'base' : 'quote'
    const here = number(attributes?.[`${side}_token_price_usd`])
    if (!here || !/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(attributes.address) || price && (here / price < 0.8 || here / price > 1.25)) continue
    const volume = number(attributes.volume_usd?.h24) ?? 0
    if (!best || volume > best.volume) best = { address: attributes.address, volume }
  }
  if (best) pools.set(mint, best.address)
  return best?.address
}

async function source(coin, range) {
  const { span, step, pair, pool: size } = RANGES[range]
  const count = span / step + 1
  if (PAIRS[coin.id]) return rows(await get(`${BINANCE}/klines?symbol=${PAIRS[coin.id]}&interval=${pair}&limit=${count}`))
  if (coin.chain !== 'solana') return []
  const address = await pool(coin.id, coin.price)
  return address ? rows((await get(`${GECKO}/pools/${address}/ohlcv/${size}&limit=${count}&currency=usd&token=${coin.id}`)).data?.attributes?.ohlcv_list, 1000) : []
}

async function points(coin, range) {
  const id = PAIRS[coin.id] || coin.chain !== 'solana' ? IDS[coin.symbol] : `solana/contract/${coin.id}`
  if (!id) return []
  const { prices } = await get(`${COINGECKO}/${id}/market_chart?vs_currency=usd&days=${Math.max(1, RANGES[range].span / DAY)}`)
  const from = Date.now() - RANGES[range].span
  return (prices ?? []).flatMap(([time, price]) => (number(time) >= from && number(price) > 0 ? [{ time, price }] : []))
}

export function grouped(list, range, now = Date.now()) {
  const { span, candle } = RANGES[range]
  const slots = span / candle
  const first = Math.floor(now / candle) * candle - (slots - 1) * candle
  const out = []
  let before = list.findLast(({ time }) => time < first)?.close
  for (let slot = 0; slot < slots; slot++) {
    const time = first + slot * candle
    const part = list.filter((one) => one.time >= time && one.time < time + candle)
    if (part.length) {
      out.push({ time, open: part[0].open, high: Math.max(...part.map((one) => one.high)), low: Math.min(...part.map((one) => one.low)), close: part.at(-1).close })
      before = part.at(-1).close
    } else if (before !== undefined) out.push({ time, open: before, high: before, low: before, close: before })
  }
  return out
}

export const history = (coin, range) => remembered(`${coin.id} ${range}`, async () => {
  const list = await source(coin, range).catch(() => [])
  if (list.length > 1) return { line: [{ time: list[0].time, price: list[0].open }, ...list.map(({ time, close }) => ({ time: time + RANGES[range].step, price: close }))], candles: grouped(list, range) }
  const line = await points(coin, range)
  if (line.length < 2) throw new Unavailable('No prices')
  return { line, candles: [] }
})

export async function quote({ from, to, amount, slippage, owner }, signal) {
  const [input, output] = [from, to].map((id) => (id === 'SOL' ? SOL_MINT : id))
  let answer
  try {
    answer = await get(`${JUPITER}/swap/v2/build?inputMint=${input}&outputMint=${output}&amount=${amount}&taker=${owner}&slippageBps=${slippage ?? 'rtse'}`, signal)
  } catch (failure) {
    if (failure.status === 400) return null
    throw failure
  }
  if (answer.inputMint !== input || answer.outputMint !== output || answer.inAmount !== String(amount) || !/^\d+$/.test(answer.outAmount) || !/^\d+$/.test(answer.otherAmountThreshold)) throw new Unavailable('Unreadable answer')
  return { gets: BigInt(answer.outAmount), least: BigInt(answer.otherAmountThreshold), impact: Math.abs(number(answer.priceImpactPct) ?? 0) * 100 }
}
