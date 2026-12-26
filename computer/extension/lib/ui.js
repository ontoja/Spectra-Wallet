import { shown, dollars } from './money.js'
import { encode } from './vendor/uqr.js'

const PATHS = {
  back: 'm15 18-6-6 6-6',
  next: 'm9 18 6-6-6-6',
  open: 'm6 9 6 6 6-6',
  gear: 'M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M2 14h4M10 8h4M18 16h4',
  grow: 'M15 3h6v6M21 3l-7 7M9 21H3v-6M3 21l7-7',
  send: 'M14.536 21.686a.5.5 0 0 0 .937-.024l6.5-19a.496.496 0 0 0-.635-.635l-19 6.5a.5.5 0 0 0-.024.937l7.93 3.18a2 2 0 0 1 1.112 1.11zM21.854 2.147l-10.94 10.939',
  receive: 'M4 3h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM16 3h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM4 15h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1zM21 16h-3a2 2 0 0 0-2 2v3M21 21v.01M12 7v3a2 2 0 0 1-2 2H7M3 12h.01M12 3h.01M12 16v.01M16 12h1M21 12v.01M12 21v-1',
  swap: 'm16 3 4 4-4 4M20 7H4M8 21l-4-4 4-4M4 17h16',
  flip: 'm21 16-4 4-4-4M17 20V4M3 8l4-4 4 4M7 4v16',
  add: 'M5 12h14M12 5v14',
  grown: 'M16 7h6v6M22 7l-8.5 8.5-5-5L2 17',
  search: 'm21 21-4.34-4.34M11 3a8 8 0 1 1 0 16 8 8 0 0 1 0-16z',
  done: 'M20 6 9 17l-5-5',
  bad: 'M18 6 6 18M6 6l12 12',
  wave: 'M2 12c2-6 5-6 7 0s5 6 7 0 4-6 6-3',
  candles: 'M9 5v4M7 9h4v6H7zM9 15v2M17 3v2M15 5h4v8h-4zM17 13v3M3 3v16a2 2 0 0 0 2 2h16',
  lock: 'M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2zM7 11V7a5 5 0 0 1 10 0v4',
  drop: 'M12 22a7 7 0 0 0 7-7c0-2-1-3.9-3-5.5s-3.5-4-4-6.5c-.5 2.5-2 4.9-4 6.5C6 11.1 5 13 5 15a7 7 0 0 0 7 7z',
  out: 'M7 7h10v10M7 17 17 7',
  phone: 'M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2zM12 18h.01',
  cash: 'M12 2v20M17 5H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6',
}
const LOGOS = { SOL: 'sol', BTC: 'btc', ETH: 'eth', LTC: 'ltc' }
const DOLLARS = { USDC: 'usdc', USDT: 'usdt' }

function fill(element, given, inside) {
  for (const [key, value] of Object.entries(given)) {
    if (key.startsWith('on')) element.addEventListener(key.slice(2), value)
    else if (value !== undefined && value !== null && value !== false) element.setAttribute(key, value === true ? '' : value)
  }
  element.append(...inside.flat().filter((one) => one !== null && one !== undefined && one !== false))
  return element
}

export const make = (name, given = {}, ...inside) => fill(document.createElement(name), given, inside)
export const whole = (text) => text.replaceAll('…', '\u2060…\u2060')
export const div = (look, ...inside) => make('div', { class: look }, ...inside)
export const span = (look, ...inside) => make('span', { class: look }, ...inside)
export const drawn = (name, given = {}, ...inside) => fill(document.createElementNS('http://www.w3.org/2000/svg', name), given, inside)
export const icon = (name, size = 20, width = 2) => drawn('svg', { width: size, height: size, viewBox: '0 0 24 24', class: 'icon', 'stroke-width': width, 'aria-hidden': 'true' }, drawn('path', { d: PATHS[name] }))

export function face(coin, size = 40) {
  const frame = (...inside) => make('span', { class: 'face', style: `--size:${size}px`, 'aria-hidden': 'true' }, ...inside)
  const letter = (text) => frame([...text.replace(/^@/, '')][0]?.toUpperCase() ?? '?')
  if (coin === 'cash' || coin?.cash) {
    const mark = frame(icon('cash', Math.round(size * 0.62), 2.4))
    mark.classList.add('money')
    return mark
  }
  if (coin.nick) return letter(coin.nick)
  const logo = LOGOS[coin.id] ?? (coin.trusted && DOLLARS[coin.symbol])
  const address = logo ? `coins/${logo}.svg` : coin.trusted && coin.icon?.startsWith('https://') ? coin.icon : null
  if (!address) return letter(coin.symbol ?? '?')
  const mark = frame()
  mark.append(make('img', { src: address, alt: '', referrerpolicy: 'no-referrer', width: size, height: size, onerror: () => mark.replaceWith(letter(coin.symbol)) }))
  return mark
}

export const knob = (name, label, act, size = 40) => make('button', { class: 'knob', type: 'button', style: `--size:${size}px`, 'aria-label': label, onclick: act }, icon(name, 18))
export const button = (look, act, ...inside) => make('button', { class: look, type: 'button', onclick: act }, ...inside)
export const onward = (text = 'Continue on phone') => make('button', { class: 'main', type: 'submit' }, icon('phone', 17, 2.2), span('', text))
export const round = (name, label, act, off = false) => make('button', { class: 'round', type: 'button', onclick: act, disabled: off }, span('disc', icon(name, 21)), label)
export const note = (text, look = '') => make('p', { class: `note ${look}` }, ...[text].flat())
export const facts = (list) => make('dl', { class: 'facts' }, ...list.filter(Boolean).map(([name, value, tone = '']) => div('', make('dt', {}, name), make('dd', { class: tone }, value))))

export const tabs = (list, chosen, act) => make('nav', { class: 'tabs', 'aria-label': 'Wallet' }, ...list.map(([name, page]) => make('button', { type: 'button', 'aria-current': page === chosen ? 'page' : undefined, onclick: () => act(page) }, name)))

export function line({ mark, name, under, value, change, tone = '', picked, act, size = 40 }) {
  const inside = [
    face(mark, size),
    span('name', make('b', {}, name), under && make('small', {}, under)),
    (value || change) && span('worth', value && make('b', { class: tone }, value), change && make('small', { class: change.startsWith('−') ? 'down' : 'up' }, change)),
  ]
  return make(act ? 'button' : 'div', { class: 'line', type: act ? 'button' : undefined, 'aria-current': picked ? 'true' : undefined, onclick: act ?? (() => {}) }, ...inside)
}

export const percent = (value) => (typeof value === 'number' && Number.isFinite(value) && Math.abs(value) >= 0.01 ? `${value < 0 ? '−' : '+'}${Math.abs(value).toFixed(2)}%` : null)
export const held = (coin) => `${shown(coin.amount, coin.decimals)} ${coin.symbol}`
export const coinLine = (coin, more = {}) => line({ mark: coin, name: coin.name, under: held(coin), value: typeof coin.value === 'number' ? dollars(coin.value) : null, change: percent(coin.change), ...more })

export const pill = ({ mark, label, title, value, act }) => make(act ? 'button' : 'div', { class: 'pill', type: act ? 'button' : undefined, onclick: act ?? (() => {}) }, face(mark, 42), span('name', label && make('small', {}, label), make('b', {}, title)), value && span('value', value), act && icon('open', 18))

export const chips = (list, chosen, act, ...more) => div('chips', ...list.map(([name, value]) => make('button', { type: 'button', 'aria-pressed': String(value === chosen), onclick: () => act(value) }, name)), ...more)

export function amount({ ontype, onturn }) {
  const before = span('unit')
  const after = span('unit')
  const size = span('size')
  const input = make('input', { id: 'amount', inputmode: 'decimal', autocomplete: 'off', placeholder: '0', oninput: () => ontype(input.value) })
  const under = button('turn', onturn)
  const element = div('amount', make('label', { for: 'amount' }, before, span('typed', size, input), after), under)
  return {
    element,
    input,
    show({ text, money, symbol, other, turns, bad }) {
      before.textContent = money ? '$' : ''
      after.textContent = money ? '' : ` ${symbol}`
      if (input.value !== text) input.value = text
      size.textContent = text || '0'
      input.setAttribute('aria-label', money ? 'Amount in dollars' : `Amount in ${symbol}`)
      const long = text.length + (money ? 1 : symbol.length + 1)
      element.dataset.long = long > 14 ? 'most' : long > 8 ? 'more' : ''
      element.classList.toggle('bad', bad)
      under.replaceChildren(other, ...(turns ? [icon('swap', 14)] : []))
      under.disabled = !turns
    },
  }
}

export function field({ label, value, ontype, hint, id }) {
  const end = span('end')
  const input = make('input', { id, value, placeholder: hint, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', 'aria-label': label ? undefined : hint, oninput: () => ontype(input.value) })
  return { element: make('label', { class: 'field', for: id }, label && span('label', label), input, end), input, end }
}

export function code(text, label) {
  const { data, size } = encode(text, { border: 0, ecc: 'Q' })
  const eye = (x, y) => (x < 7 && y < 7) || (x >= size - 7 && y < 7) || (x < 7 && y >= size - 7)
  const middle = (at) => Math.abs(at - (size - 1) / 2) < 3.6
  const dots = data.flatMap((row, y) => row.map((dark, x) => (dark && !eye(x, y) && !(middle(x) && middle(y)) ? `M${x + 0.5} ${y + 0.5}h0` : ''))).join('')
  const eyes = [[0, 0], [size - 7, 0], [0, size - 7]].flatMap(([x, y]) => [
    drawn('rect', { x: x + 0.5, y: y + 0.5, width: 6, height: 6, rx: 1.9, 'stroke-width': 1 }),
    drawn('rect', { x: x + 2, y: y + 2, width: 3, height: 3, rx: 0.9, fill: '#fff', stroke: 'none' }),
  ])
  return drawn('svg', { viewBox: `0 0 ${size} ${size}`, fill: 'none', stroke: '#fff', 'stroke-linecap': 'round', role: 'img', 'aria-label': label }, drawn('path', { d: dots, 'stroke-width': 0.86 }), ...eyes)
}

export const handset = ({ mark, big, small, lines = [], action }, width) => make('div', { class: 'handset', style: `--unit:${width / 200}px`, role: 'img', 'aria-label': `Your phone shows ${big}, ${small}` },
  span('camera'),
  div('shows', face(mark, Math.round(width * 0.235)), make('strong', { class: big.length > 12 ? 'most' : big.length > 8 ? 'more' : '' }, big), span('', whole(small))),
  div('lines', ...lines.map(([name, value]) => div('', span('', name), make('b', {}, value)))),
  span('hold', action),
)

const clock = new Intl.DateTimeFormat('en-US', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
const date = new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric' })

export function plot({ height, onread = () => {} }) {
  const canvas = drawn('svg', { height, fill: 'none', role: 'img' })
  const cursor = div('cursor')
  const element = make('div', { class: 'plot', style: `height:${height}px` }, canvas, cursor)
  let shows
  let spots = []

  const paint = () => {
    const width = element.clientWidth
    if (!width || !shows) return
    const { line: all, candles, ahead, span: past } = shows
    canvas.setAttribute('viewBox', `0 0 ${width} ${height}`)
    canvas.setAttribute('width', width)
    const list = candles ?? all
    const low = Math.min(...list.map((one) => one.low ?? one.price))
    const high = Math.max(...list.map((one) => one.high ?? one.price))
    const y = (price) => 10 + (high === low ? 0.5 : 1 - (price - low) / (high - low)) * (height - 20)
    const first = list[0].open ?? list[0].price
    const last = list.at(-1).close ?? list.at(-1).price
    const color = ahead ? '#B18CFF' : last >= first ? '#4ADE80' : '#FF7A85'
    const base = drawn('path', { d: `M0 ${y(first).toFixed(1)}H${width}`, stroke: '#3B3B42', 'stroke-width': 1.5, 'stroke-dasharray': '1 7', 'stroke-linecap': 'round' })
    canvas.setAttribute('aria-label', ahead ? 'Your cash over the next year' : `Price ${past}, ${last >= first ? 'up' : 'down'}`)
    if (candles) {
      const step = width / candles.length
      spots = candles.map((one, i) => ({ x: step * (i + 0.5), y: y(one.close), price: one.close, time: one.time, color: one.close >= one.open ? '#4ADE80' : '#FF7A85' }))
      canvas.replaceChildren(base, ...candles.flatMap((one, i) => [
        drawn('path', { d: `M${spots[i].x.toFixed(1)} ${y(one.high).toFixed(1)}V${y(one.low).toFixed(1)}`, stroke: spots[i].color, 'stroke-width': 1.5 }),
        drawn('rect', { x: (spots[i].x - step * 0.3).toFixed(1), y: Math.min(y(one.open), y(one.close)).toFixed(1), width: (step * 0.6).toFixed(1), height: Math.max(3, Math.abs(y(one.open) - y(one.close))).toFixed(1), rx: Math.min(2, step * 0.2), fill: spots[i].color }),
      ]))
    } else {
      const [from, to] = [list[0].time, list.at(-1).time]
      spots = list.map((one) => ({ x: ((one.time - from) / (to - from || 1)) * width, y: y(one.price), price: one.price, time: one.time, color }))
      canvas.replaceChildren(base, drawn('path', { d: `M${spots.map((spot) => `${spot.x.toFixed(1)} ${spot.y.toFixed(1)}`).join('L')}`, stroke: color, 'stroke-width': 2.5, 'stroke-linejoin': 'round', 'stroke-linecap': 'round', ...(ahead ? { 'stroke-dasharray': '1 8' } : {}) }))
    }
  }

  const leave = () => {
    cursor.classList.remove('on')
    onread(null)
  }
  element.addEventListener('pointermove', ({ clientX }) => {
    if (!spots.length || shows.ahead) return
    const x = clientX - element.getBoundingClientRect().left
    const spot = spots.reduce((best, one) => (Math.abs(one.x - x) < Math.abs(best.x - x) ? one : best))
    cursor.classList.add('on')
    cursor.style.cssText = `--x:${spot.x}px;--y:${spot.y}px;--tone:${spot.color}`
    onread({ price: spot.price, when: (shows.short ? clock : date).format(new Date(spot.time)) })
  })
  element.addEventListener('pointerleave', leave)
  new ResizeObserver(paint).observe(element)
  queueMicrotask(paint)

  return {
    element,
    show(next) {
      shows = next
      element.classList.remove('waits')
      paint()
    },
    wait() {
      element.classList.add('waits')
    },
    fail() {
      shows = undefined
      spots = []
      element.classList.remove('waits')
      canvas.replaceChildren()
      canvas.setAttribute('aria-label', 'No chart')
    },
  }
}
