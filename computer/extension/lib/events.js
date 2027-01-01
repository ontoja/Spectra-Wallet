import { dollars, plain, shown } from './money.js'

export const short = (address) => `${address.slice(0, address.startsWith('0x') ? 6 : 4)}…${address.slice(-4)}`

const CHAINS = { solana: 'Solana', bitcoin: 'Bitcoin', ethereum: 'Ethereum', litecoin: 'Litecoin' }

export function told(entry, cash) {
  const { kind, out, into, chain } = entry
  const paid = out && isCash(out, cash)
  const got = into && isCash(into, cash)
  const who = entry.nick ?? (entry.other ? short(entry.other) : null)
  const amount = (part, sign) => `${sign}${part.dollars ? dollars(Number(plain(part.dollars, 6))) : `${shown(part.amount, part.decimals)} ${part.symbol}`}`
  const plus = into && { value: amount(into, '+'), tone: 'up' }
  const minus = out && { value: amount(out, '−') }
  const own = (coin) => coin ?? { id: { solana: 'SOL', bitcoin: 'BTC', ethereum: 'ETH', litecoin: 'LTC' }[chain], symbol: { solana: 'SOL', bitcoin: 'BTC', ethereum: 'ETH', litecoin: 'LTC' }[chain], trusted: true }
  const waits = !entry.time ? 'Confirming' : null
  if (kind === 'failed') return { title: 'Failed transaction', under: CHAINS[chain], face: own(out), failed: true }
  if (kind === 'other') return { title: 'App transaction', under: CHAINS[chain], face: own(out ?? into) }
  if (paid && got) {
    const started = into.id === cash.lent
    return { title: started ? 'Started earning' : 'Taken out of earning', under: 'Cash', face: 'cash', value: amount(started ? out : into, '') }
  }
  if (kind === 'staked') return { title: `Staked ${out?.name ?? CHAINS[chain]}`, under: into?.symbol ?? 'Native stake', face: into ?? own(out), ...(into ? { value: `+${shown(into.amount, into.decimals)}` } : minus) }
  if (kind === 'unstaked') return { title: 'Started unstaking', under: CHAINS[chain], face: own(out), ...minus }
  if (kind === 'withdrawn') return { title: `Withdrew staked ${into?.symbol ?? own().symbol}`, under: CHAINS[chain], face: own(into), ...plus }
  if (out && into) {
    if (got) return { title: `Sold ${out.name}`, under: 'To Cash', face: out, ...plus }
    if (paid) return { title: `Bought ${into.name}`, under: 'With Cash', face: into, ...minus }
    return { title: `Swapped ${out.symbol} for ${into.symbol}`, under: 'Swap', face: into, ...plus }
  }
  const face = entry.nick ? { nick: entry.nick } : got || paid ? 'cash' : own(into ?? out)
  if (kind === 'received') return { title: who ? `From ${who}` : `Received ${own(into).symbol}`, under: waits ?? 'Received', face, ...plus }
  return { title: who ? `To ${who}` : `Sent ${own(out).symbol}`, under: waits ?? 'Sent', face, ...minus }
}

export const isCash = (part, cash) => !!cash && part.chain !== 'ethereum' && (part.id === cash.dollars || part.id === cash.lent)

export function day(time, now = new Date()) {
  if (!time) return 'Just now'
  const date = new Date(time * 1000)
  const start = (one) => new Date(one.getFullYear(), one.getMonth(), one.getDate()).getTime()
  const past = Math.round((start(now) - start(date)) / 86_400_000)
  if (past <= 0) return 'Today'
  if (past === 1) return 'Yesterday'
  return new Intl.DateTimeFormat('en-US', { month: 'long', day: 'numeric', ...(date.getFullYear() === now.getFullYear() ? {} : { year: 'numeric' }) }).format(date)
}

export const moment = (time) => (time ? new Intl.DateTimeFormat('en-US', { month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(time * 1000)) : 'Just now')

const EXPLORERS = {
  solana: ['Solscan', (id, test) => `https://solscan.io/tx/${id}${test ? '?cluster=devnet' : ''}`],
  ethereum: ['Etherscan', (id, test) => `https://${test ? 'hoodi.' : ''}etherscan.io/tx/${id}`],
  bitcoin: ['Mempool', (id, test) => `https://mempool.space/${test ? 'signet/' : ''}tx/${id}`],
  litecoin: ['Blockchair', (id, test) => (test ? `https://sochain.com/tx/LTCTEST/${id}` : `https://blockchair.com/litecoin/transaction/${id}`)],
}

export function explorer(chain, id, test) {
  if (!EXPLORERS[chain] || !/^[0-9A-Za-z]{40,100}$/.test(id ?? '')) return null
  const [name, address] = EXPLORERS[chain]
  return { name, address: address(id, test) }
}
