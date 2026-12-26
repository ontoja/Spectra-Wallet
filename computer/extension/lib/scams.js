const REAL = {
  uniswap: ['uniswap.org'],
  jupiter: ['jup.ag', 'jupiter.ag'],
  raydium: ['raydium.io'],
  opensea: ['opensea.io'],
  magiceden: ['magiceden.io', 'magiceden.us'],
  metamask: ['metamask.io'],
  phantom: ['phantom.com', 'phantom.app'],
  solflare: ['solflare.com'],
  pancakeswap: ['pancakeswap.finance'],
  aerodrome: ['aerodrome.finance'],
  etherscan: ['etherscan.io'],
  solscan: ['solscan.io'],
  coinbase: ['coinbase.com'],
  binance: ['binance.com', 'binance.us'],
  ledger: ['ledger.com'],
  trezor: ['trezor.io'],
  marinade: ['marinade.finance'],
  kamino: ['kamino.finance', 'kamino.com'],
  drift: ['drift.trade'],
  orca: ['orca.so'],
  lido: ['lido.fi'],
  aave: ['aave.com'],
  curve: ['curve.finance', 'curve.fi'],
  pumpfun: ['pump.fun'],
  dexscreener: ['dexscreener.com'],
  walletconnect: ['walletconnect.com', 'walletconnect.network'],
  eigenlayer: ['eigenlayer.xyz'],
  hyperliquid: ['hyperliquid.xyz'],
  spectra: [],
}

const SECOND = new Set(['co', 'com', 'net', 'org', 'gov', 'edu', 'ac'])
const LETTERS = { а: 'a', е: 'e', о: 'o', р: 'p', с: 'c', х: 'x', у: 'y', і: 'i', ј: 'j', ѕ: 's', һ: 'h', ԁ: 'd', ո: 'n', α: 'a', ο: 'o', ν: 'v', ρ: 'p', ı: 'i', ł: 'l', ß: 'b' }

export const bare = (host) => host.toLowerCase().replace(/\.$/, '').replace(/^www\./, '')

const parents = (host) => host.split('.').map((_, at, all) => all.slice(at).join('.')).slice(0, -1)

function decode(label) {
  if (!label.startsWith('xn--')) return label
  const input = label.slice(4)
  const cut = input.lastIndexOf('-')
  const out = cut > 0 ? [...input.slice(0, cut)] : []
  let code = 128
  let at = 0
  let bias = 72
  let place = cut > 0 ? cut + 1 : 0
  while (place < input.length) {
    const before = at
    let weight = 1
    for (let k = 36; ; k += 36) {
      const char = input.charCodeAt(place++)
      const digit = char >= 97 && char <= 122 ? char - 97 : char >= 48 && char <= 57 ? char - 22 : NaN
      if (Number.isNaN(digit)) return label
      at += digit * weight
      const edge = k <= bias ? 1 : k >= bias + 26 ? 26 : k - bias
      if (digit < edge) break
      weight *= 36 - edge
    }
    const size = out.length + 1
    let delta = before === 0 ? Math.floor(at / 700) : (at - before) >> 1
    delta += Math.floor(delta / size)
    let k = 0
    for (; delta > 455; k += 36) delta = Math.floor(delta / 35)
    bias = k + Math.floor((36 * delta) / (delta + 38))
    code += Math.floor(at / size)
    at %= size
    if (code > 0x10ffff) return label
    out.splice(at++, 0, String.fromCodePoint(code))
  }
  return out.join('')
}

const plain = (label) => [...decode(label).normalize('NFKD').replace(/\p{M}/gu, '')].map((char) => LETTERS[char] ?? char).join('')
  .replaceAll('0', 'o').replaceAll('1', 'l').replaceAll('3', 'e').replaceAll('5', 's').replaceAll('rn', 'm').replaceAll('vv', 'w')

function far(a, b) {
  if (Math.abs(a.length - b.length) > 1) return 9
  let row = [...Array(b.length + 1).keys()]
  for (let i = 1; i <= a.length; i++) {
    const next = [i]
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(next[j - 1] + 1, row[j] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1))
    row = next
  }
  return row[b.length]
}

export function lookalike(given) {
  const host = bare(given)
  const family = parents(host)
  if (Object.values(REAL).flat().some((real) => family.includes(real))) return null
  const labels = host.split('.')
  const main = labels.length > 2 && SECOND.has(labels.at(-2)) ? labels.at(-3) : labels.at(-2)
  if (!main) return null
  const shown = plain(main)
  const words = shown.split('-')
  const joined = shown.replaceAll('-', '')
  for (const [name, real] of Object.entries(REAL)) {
    if (!real.length) continue
    const brand = plain(name)
    const near = brand.length >= 6 && far(joined, brand) <= 1
    if (joined === brand || near || words.includes(brand) || brand.length >= 7 && joined.includes(brand)) return real[0]
  }
  return null
}

export function listed(given, scams, fine) {
  const family = parents(bare(given))
  return !family.some((name) => fine.has(name)) && family.some((name) => scams.has(name))
}
