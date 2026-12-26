export function units(text, decimals) {
  const given = text.trim().replace(',', '.')
  if (!/^\d*\.?\d*$/.test(given) || !/\d/.test(given)) return null
  const [whole, part = ''] = given.split('.')
  if (part.length > decimals) return null
  return BigInt(whole || '0') * 10n ** BigInt(decimals) + BigInt(part.padEnd(decimals, '0') || '0')
}

export function plain(amount, decimals) {
  const text = BigInt(amount).toString().padStart(decimals + 1, '0')
  const whole = text.slice(0, text.length - decimals)
  const part = decimals ? text.slice(-decimals).replace(/0+$/, '') : ''
  return part ? `${whole}.${part}` : whole
}

export function shown(amount, decimals) {
  const [whole, part = ''] = plain(amount, decimals).split('.')
  const lead = part.match(/^0*/)[0].length
  const keep = whole === '0' ? Math.min(part.length, lead + 4) : Math.max(0, 6 - whole.length)
  const cut = part.slice(0, keep).replace(/0+$/, '')
  const grouped = whole.replace(/\B(?=(\d{3})+$)/g, ',')
  return cut ? `${grouped}.${cut}` : grouped
}

export function dollars(value, close = false) {
  if (close && Math.abs(value) > 0 && Math.abs(value) < 1) {
    const size = -Math.floor(Math.log10(Math.abs(value)))
    return `$${value.toFixed(Math.min(18, size > 2 ? size + 3 : size + 2)).replace(/(\.\d\d.*?)0+$/, '$1')}`
  }
  return value > 0 && value < 0.01 ? 'under $0.01' : new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' }).format(value)
}

export function change(wallet) {
  let before = 0
  let after = 0
  for (const { value, change } of wallet.coins) {
    if (typeof value !== 'number' || typeof change !== 'number' || change <= -100) continue
    after += value
    before += value / (1 + change / 100)
  }
  return before > 0 ? { by: after - before, percent: (after / before - 1) * 100 } : null
}

export function ago(at, now = Date.now() / 1000) {
  const past = Math.max(0, now - at)
  if (past < 90) return 'Updated just now'
  if (past < 5400) return `Updated ${Math.round(past / 60)} min ago`
  if (past < 129_600) return `Updated ${Math.round(past / 3600)} h ago`
  return `Updated ${Math.round(past / 86_400)} days ago`
}

export function spend(text, price, decimals) {
  const cents = units(text, 2)
  if (cents === null || !(price > 0)) return null
  const value = (cents * 10n ** BigInt(decimals) * 10n ** 16n) / BigInt(price.toFixed(18).replace('.', ''))
  return decimals > 12 ? value - (value % 10n ** BigInt(decimals - 9)) : value
}

export const worth = (amount, decimals, price) => (typeof price === 'number' ? Number(plain(amount, decimals)) * price : null)
export const part = (amount, share) => (BigInt(amount) * BigInt(share)) / 100n
