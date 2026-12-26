import { ago, change, dollars, plain, shown, units } from './lib/money.js'
import { renderSVG } from './lib/vendor/uqr.js'

const api = globalThis.browser ?? globalThis.chrome
const root = document.getElementById('screen')
const LOGOS = { SOL: 'sol', BTC: 'btc', ETH: 'eth', LTC: 'ltc', USDC: 'usdc', USDT: 'usdt' }
const ICONS = {
  back: 'm15 18-6-6 6-6',
  gear: 'M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M2 14h4M10 8h4M18 16h4',
  phone: 'M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2ZM12 18h.01',
  done: 'M20 6 9 17l-5-5',
  bad: 'M18 6 6 18M6 6l12 12',
}

const ask = async (body) => (await api.runtime.sendMessage(body)) ?? {}

let now
let page = 'home'
let chosen
let draft = { to: '', amount: '', max: false }
let sending
let outcome
let polling

function make(name, given = {}, ...inside) {
  const element = document.createElement(name)
  for (const [key, value] of Object.entries(given)) {
    if (key.startsWith('on')) element.addEventListener(key.slice(2), value)
    else if (key === 'class') element.className = value
    else if (value !== undefined && value !== false) element.setAttribute(key, value === true ? '' : value)
  }
  element.append(...inside.filter((one) => one !== null && one !== undefined && one !== false))
  return element
}

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
  svg.setAttribute('viewBox', '0 0 24 24')
  svg.setAttribute('aria-hidden', 'true')
  const path = document.createElementNS('http://www.w3.org/2000/svg', 'path')
  path.setAttribute('d', ICONS[name])
  svg.append(path)
  return svg
}

const knob = (name, label, act) => make('button', { class: 'knob', 'aria-label': label, onclick: act }, icon(name))
const top = (title, back) => make('header', {}, back && knob('back', 'Back', back), make('b', { class: 'grow' }, title))

const go = (next) => {
  page = next
  draw()
}

function face(coin) {
  const logo = coin.trusted && LOGOS[coin.symbol]
  if (logo) return make('span', { class: 'face' }, make('img', { src: `coins/${logo}.svg`, alt: '' }))
  return make('span', { class: 'face letter', 'aria-hidden': 'true' }, [...coin.symbol][0] ?? '?')
}

function row(coin, act) {
  const inside = [
    face(coin),
    make('span', { class: 'name' }, make('b', {}, coin.name), make('small', {}, `${shown(coin.amount, coin.decimals)} ${coin.symbol}`)),
    typeof coin.value === 'number' && make('span', { class: 'worth' }, make('b', {}, dollars(coin.value)), typeof coin.change === 'number' && Math.abs(coin.change) >= 0.01 && make('small', { class: coin.change < 0 ? 'down' : 'up' }, `${coin.change < 0 ? '' : '+'}${coin.change.toFixed(2)}%`)),
  ]
  return act ? make('button', { class: 'coin', onclick: act }, ...inside) : make('div', { class: 'coin' }, ...inside)
}

const KINDS = { connect: 'wants to connect', send: 'Your transfer', pay: 'Your payment' }

function pending() {
  return now.asks.filter((one) => one.id !== sending).map((one) => make('section', { class: 'ask' },
    make('div', {}, make('b', {}, 'Open Spectra on your phone'), make('small', {}, one.origin ? `${new URL(one.origin).host} ${KINDS[one.kind] ?? 'has a request'}` : KINDS[one.kind])),
    make('button', { class: 'pill', onclick: () => ask({ type: 'cancel', asks: [one.id] }).then(refresh) }, 'Cancel'),
  ))
}

function pair() {
  const code = make('div', { class: 'code', role: 'img', 'aria-label': 'Code to scan with Spectra' })
  if (now.code) {
    const drawn = new DOMParser().parseFromString(renderSVG(now.code, { border: 0, ecc: 'M' }), 'image/svg+xml').documentElement
    code.append(document.importNode(drawn, true))
  }
  return [
    make('header', { class: 'center' }),
    make('div', { class: 'pad center' }, make('h1', {}, 'Scan with your phone')),
    code,
    make('div', { class: 'pad' }, make('ol', { class: 'steps' }, make('li', {}, 'In Spectra open ', make('b', {}, 'Settings, Computers')), make('li', {}, 'Your keys stay on the phone'))),
    make('div', { class: 'end center' }, make('button', { class: 'quiet center', onclick: () => ask({ type: 'look', test: !now.test }).then(take) }, now.test ? 'Use the real network' : 'Use Spectra Test')),
  ]
}

const unset = () => [
  make('div', { class: 'state' }, icon('phone')),
  make('div', { class: 'pad center' }, make('h1', {}, 'Almost there'), make('p', { style: 'margin-top:10px' }, 'Spectra’s server isn’t running yet, so this Mac can’t reach your phone.')),
]

function home() {
  const wallet = now.wallet
  const total = typeof wallet?.total === 'number' ? dollars(wallet.total) : null
  const day = wallet && change(wallet)
  return [
    make('header', {}, make('img', { class: 'brand', src: 'icons/spectra.svg', alt: '' }), make('b', { class: 'grow' }, now.nick ? `@${now.nick}` : now.device), now.test && make('span', { class: 'quiet' }, 'Test network'), knob('gear', 'Settings', () => go('settings'))),
    make('section', { class: 'balance' },
      make('strong', { class: (total?.length ?? 0) > 11 ? 'long' : '' }, total ?? (wallet ? '–' : ' ')),
      day && Math.abs(day.by) >= 0.01 && make('span', { class: `change ${day.by < 0 ? 'down' : 'up'}` }, `${day.by < 0 ? '−' : '+'}${dollars(Math.abs(day.by))} (${Math.abs(day.percent).toFixed(2)}%)`)),
    ...pending(),
    make('div', { class: 'act' }, make('button', { class: 'main', disabled: !wallet?.coins.some((coin) => coin.amount !== '0'), onclick: () => go('pick') }, 'Send')),
    ...(wallet ? wallet.coins.map((coin) => row(coin)) : [make('p', { class: 'stamp quiet' }, 'Open Spectra on your phone to load your coins.')]),
    wallet && make('p', { class: 'stamp quiet' }, ago(wallet.at)),
  ]
}

const pick = () => [
  top('Send', () => go('home')),
  make('div', { style: 'height:12px' }),
  ...now.wallet.coins.filter((coin) => coin.amount !== '0').map((coin) => row(coin, () => {
    chosen = coin
    draft = { to: '', amount: '', max: false }
    go('send')
  })),
]

function send() {
  const problem = make('p', { class: 'problem', role: 'alert' })
  const button = make('button', { class: 'main', type: 'submit' }, 'Continue on your phone')
  const amount = make('input', { inputmode: 'decimal', placeholder: '0', value: draft.amount, 'aria-label': `Amount in ${chosen.symbol}`, autocomplete: 'off' })
  const to = make('input', { placeholder: 'Nick or address', value: draft.to, 'aria-label': 'Nick or address', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' })
  const worth = make('small', { class: 'quiet' })
  const update = () => {
    draft = { to: to.value, amount: amount.value, max: draft.max }
    const value = units(draft.amount, chosen.decimals)
    const over = value !== null && value > BigInt(chosen.amount)
    problem.textContent = draft.amount && value === null ? 'Write the amount as a number.' : over ? `You have ${shown(chosen.amount, chosen.decimals)} ${chosen.symbol}.` : ''
    worth.textContent = value && typeof chosen.price === 'number' ? dollars(Number(plain(value, chosen.decimals)) * chosen.price) : `You have ${shown(chosen.amount, chosen.decimals)} ${chosen.symbol}`
    button.disabled = !draft.to.trim() || !value || over
  }
  amount.addEventListener('input', () => {
    draft.max = false
    update()
  })
  to.addEventListener('input', update)
  const form = make('form', {
    style: 'display:contents',
    onsubmit: async (event) => {
      event.preventDefault()
      button.disabled = true
      const answer = await ask({ type: 'send', coin: chosen.id, to: draft.to, amount: draft.max ? 'max' : String(units(draft.amount, chosen.decimals)) })
      if (!answer.wait) {
        problem.textContent = answer.error?.message ?? 'Spectra couldn’t do this. Try again.'
        button.disabled = false
        return
      }
      sending = answer.wait
      go('wait')
      poll()
    },
  },
    make('div', { class: 'amount' }, amount, worth),
    make('div', { class: 'pad' }, make('div', { class: 'field' }, to), make('div', { style: 'height:12px' }), problem),
    make('div', { class: 'end' }, make('button', {
      class: 'side',
      type: 'button',
      onclick: () => {
        amount.value = plain(chosen.amount, chosen.decimals)
        draft.max = true
        update()
      },
    }, 'Send all'), button),
  )
  update()
  queueMicrotask(() => amount.focus())
  return [top(`Send ${chosen.symbol}`, () => go('pick')), form]
}

const tail = (to) => (to.trim().startsWith('@') || to.trim().length < 20 ? to.trim() : `…${to.trim().slice(-6)}`)

const wait = () => [
  make('div', { class: 'state wait' }, icon('phone')),
  make('div', { class: 'pad center' }, make('h1', {}, 'Open Spectra'), make('p', { style: 'margin-top:10px' }, draft.to ? `Hold to send on your phone. Check that it shows ${tail(draft.to)}.` : 'Hold to send on your phone.')),
  make('div', { class: 'end' }, make('button', { class: 'side', onclick: cancel }, 'Cancel')),
]

function result() {
  const good = !outcome.error
  const words = outcome.error ? outcome.error.message : outcome.sent ? 'It left your wallet.' : 'The network hasn’t confirmed it yet. Check Activity on your phone before you try again.'
  const title = outcome.error ? (outcome.error.code === 4001 ? 'Not sent' : 'Nothing was sent') : outcome.sent ? 'Sent' : 'Still sending'
  return [
    make('div', { class: `state${good ? '' : ' bad'}` }, icon(good ? 'done' : 'bad')),
    make('div', { class: 'pad center' }, make('h1', {}, title), make('p', { style: 'margin-top:10px' }, words)),
    make('div', { class: 'end' }, make('button', { class: 'main', onclick: () => go('home') }, 'Done')),
  ]
}

function settings() {
  let sure = false
  return [
    top('Settings', () => go('home')),
    make('h2', {}, 'Connected sites'),
    ...(now.sites.length ? now.sites.map((origin) => make('div', { class: 'site' }, make('span', {}, new URL(origin).host), make('button', { class: 'pill', onclick: () => ask({ type: 'leave', origin }).then(refresh) }, 'Disconnect'))) : [make('p', { class: 'about' }, 'Sites you connect to show up here.')]),
    make('h2', {}, 'This Mac'),
    make('p', { class: 'about' }, `Connected to ${now.device}. Anyone who opens this browser can see your balance, but only the phone can move it.`),
    make('div', { class: 'end' }, make('button', {
      class: 'side',
      onclick: ({ currentTarget }) => {
        if (!sure) {
          sure = true
          currentTarget.textContent = 'Tap again to disconnect'
          return
        }
        currentTarget.disabled = true
        ask({ type: 'forget' }).then(() => {
          page = 'home'
          return ask({ type: 'look' }).then(take)
        })
      },
    }, 'Disconnect this Mac')),
  ]
}

const SCREENS = { home, pick, send, wait, result, settings }

function draw() {
  if (!now) return
  if (!now.set) return root.replaceChildren(...unset())
  if (!now.device) return root.replaceChildren(...pair())
  const at = root.dataset.page === page ? root.scrollTop : 0
  root.dataset.page = page
  root.replaceChildren(...(SCREENS[page] ?? home)().filter(Boolean))
  root.scrollTop = at
}

function take(view) {
  if (!view || view.error) return
  const fresh = JSON.stringify({ ...view, online: 0 }) !== JSON.stringify({ ...now, online: 0 })
  now = view
  if (!now.device) page = 'home'
  if (now.own && !sending && page === 'home') {
    sending = now.own
    draft.to = ''
    page = 'wait'
    poll()
    return draw()
  }
  if (fresh && page !== 'send' && page !== 'result' && page !== 'wait') draw()
}

const refresh = () => ask({ type: 'view' }).then(take)

function poll() {
  clearInterval(polling)
  polling = setInterval(async () => {
    const answer = sending && (await ask({ type: 'check', asks: [sending] }))[sending]
    if (!answer) return
    clearInterval(polling)
    sending = undefined
    outcome = answer
    go('result')
  }, 800)
}

async function cancel() {
  clearInterval(polling)
  await ask({ type: 'cancel', asks: [sending] })
  sending = undefined
  await refresh()
  go('home')
}

api.runtime.connect({ name: 'home' })
api.runtime.onMessage.addListener((body) => {
  if (body?.type === 'changed') refresh()
})
ask({ type: 'look' }).then((view) => {
  take(view)
  if (view.device) ask({ type: 'fresh' })
})
