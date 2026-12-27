import { forms } from './forms.js'
import { day, explorer, isCash, moment, short, told } from './lib/events.js'
import { JITOSOL, RANGES, SOL_MINT, history, popular, search } from './lib/market.js'
import { ago, change, dollars, plain, shown } from './lib/money.js'
import { button, chips, code, coinLine, div, drawn, face, facts, field, held, icon, knob, line, make, note, percent, plot, round, span, tabs } from './lib/ui.js'
import { renderSVG } from './lib/vendor/uqr.js'

const api = globalThis.browser ?? globalThis.chrome
const root = document.getElementById('screen')
const tab = document.body.classList.contains('tab')
const ask = async (body) => (await api.runtime.sendMessage(body)) ?? {}
const CENT = 10_000n
const STALE = 600
const CHAINS = [['solana', 'Solana', 'SOL'], ['bitcoin', 'Bitcoin', 'BTC'], ['ethereum', 'Ethereum', 'ETH'], ['litecoin', 'Litecoin', 'LTC']]

let stack = [{ page: 'home' }]
let view
let leaving
let polling
let panel
let frame
let changing
let trouble

const app = {
  tab,
  now: undefined,
  drafts: {},
  met: new Map(),
  picked: 'SOL',
  range: '1D',
  candles: false,
  sending: undefined,
  get route() {
    return stack.at(-1)
  },
  get cash() {
    return this.now.wallet?.cash
  },
  get staking() {
    return this.now.wallet?.staking ?? {}
  },
  coins() {
    return (this.now.wallet?.coins ?? []).filter((coin) => !isCash(coin, this.cash))
  },
  owned() {
    return this.coins().filter((coin) => coin.amount !== '0')
  },
  cashCoin() {
    const id = BigInt(this.cash?.earning ?? 0) > BigInt(this.cash?.idle ?? 0) ? this.cash.lent : this.cash?.dollars
    const coin = this.now.wallet?.coins.find((one) => one.id === id)
    return coin && { ...coin, name: 'Cash', cash: true }
  },
  idleCoin() {
    const coin = this.now.wallet?.coins.find((one) => one.id === this.cash?.dollars)
    return coin && { ...coin, name: 'Cash', cash: true }
  },
  coin(id) {
    if (id === 'cash') return this.cashCoin()
    const given = id === SOL_MINT ? 'SOL' : id
    return this.now.wallet?.coins.find((coin) => coin.id === given) ?? this.met.get(given)
  },
  go(page, more = {}) {
    if (page === 'home') stack = [{ page }]
    else if (TOPS.has(page)) stack = [{ page: 'home' }, { page, ...more }]
    else stack.push({ page, ...more })
    draw()
  },
  swap(page, more = {}) {
    stack[stack.length - 1] = { page, ...more }
    draw()
  },
  back() {
    if (stack.length > 1) stack.pop()
    draw()
  },
  async start(kind, fields, about) {
    const answer = await ask({ type: 'own', kind, ...fields, about })
    if (!answer.wait) return answer.error?.message ?? 'Spectra couldn’t do this. Try again.'
    app.sending = { id: answer.wait, about }
    app.go('wait')
    poll()
    return null
  },
  async cancel() {
    clearInterval(polling)
    const { id } = app.sending ?? {}
    app.sending = undefined
    if (id) await ask({ type: 'cancel', asks: [id] })
    await refresh()
    app.back()
  },
}

const TOPS = new Set(['swap', 'cash', 'activity', 'settings'])
const open = (url) => api.tabs.create({ url }).catch(() => {})
const grow = () => {
  const { page, ...more } = app.route
  open(api.runtime.getURL('wallet.html') + (page === 'home' ? '' : `#${new URLSearchParams({ page, ...Object.fromEntries(Object.entries(more).filter(([, value]) => typeof value === 'string')) })}`)).then(() => close())
}

const total = (wallet) => (typeof wallet?.total === 'number' ? dollars(wallet.total) : wallet ? '–' : ' ')
const rate = (yearly) => `${yearly.toFixed(1)}%`
const cents = (amount) => dollars(Number(plain(amount, 6)))

function today() {
  const { wallet } = app.now
  if (wallet && Date.now() / 1000 - wallet.at > STALE) return span('quiet', ago(wallet.at))
  const move = wallet && change(wallet)
  return move && Math.abs(move.by) >= 0.01 ? span(move.by < 0 ? 'down' : 'up', `${move.by < 0 ? '−' : '+'}${dollars(Math.abs(move.by))} today`) : null
}

const KINDS = { connect: 'wants to connect', pay: 'Your payment', guard: 'To change how you approve' }
const SENSOR = { touch: 'Use Touch ID', password: 'Enter your Mac password' }
const pending = (list = app.now.asks) => list.map((one) => div('ask',
  span('name', make('b', {}, SENSOR[one.touch] ?? 'Confirm on your phone'), make('small', {}, one.origin ? `${new URL(one.origin).host} ${KINDS[one.kind] ?? 'has a request'}` : KINDS[one.kind] ?? 'Your request')),
  button('small', () => {
    if (app.sending?.id === one.id) app.sending = undefined
    ask({ type: 'cancel', asks: [one.id] }).then(refresh)
  }, 'Cancel'),
))

export function earnings(cash) {
  if (!cash) return null
  if (BigInt(cash.earning) >= CENT) return typeof cash.yearly === 'number' ? `Earning ${rate(cash.yearly)} a year` : 'Earning'
  return typeof cash.yearly === 'number' ? `Earn ${rate(cash.yearly)} a year` : 'Dollars in your wallet'
}

const cashRow = () => app.cash && make('button', { class: 'cash', type: 'button', onclick: () => app.go('cash') }, face('cash', tab ? 46 : 42), span('name', make('b', {}, 'Cash'), make('small', {}, earnings(app.cash))), make('strong', {}, cents(app.cash.total)))

function offers(coin) {
  const mine = coin.amount !== '0'
  const { solana, ethereum } = app.staking
  const best = solana && Math.max(solana.liquid && solana.liquidYearly || 0, solana.nativeYearly || 0)
  const sell = app.cash && mine && coin.chain === 'solana' && !coin.cash && { label: 'Sell to cash', act: () => app.go('add', { id: coin.id }) }
  if (coin.id === 'SOL') return [sell, solana && { label: best ? `Stake, earn ${rate(best)}` : 'Stake', act: () => app.go('stake', { chain: 'solana' }) }]
  if (coin.id === 'ETH') return [ethereum && { label: ethereum.yearly ? `Stake, earn ${rate(ethereum.yearly)}` : 'Stake', act: () => app.go('stake', { chain: 'ethereum' }) }]
  if (ethereum && coin.id === ethereum.token) return [mine && { label: 'Unstake', act: () => app.go('stake', { chain: 'ethereum', way: 'leave' }) }, { label: 'Stake', act: () => app.go('stake', { chain: 'ethereum' }) }]
  if (coin.id === JITOSOL && solana?.liquid) return [mine && { label: 'Unstake', act: () => app.go('swap', { from: JITOSOL, to: 'SOL' }) }, { label: 'Stake', act: () => app.go('stake', { chain: 'solana' }) }]
  if (coin.chain === 'solana') return [sell, { label: mine ? 'Buy more' : `Buy ${coin.symbol}`, act: () => app.go('swap', { to: coin.id }) }]
  return []
}

function market(first, { height, wide, more }) {
  let coin = first
  let data
  let chosen = 0
  const price = make('strong', { class: 'price' })
  const move = span('move')
  const chart = plot({ height, onread: (spot) => read(spot) })
  const ranges = div('ranges')
  const under = div('under')
  const element = div('market',
    wide && div('who', face(coin, 36), make('h2', {}, coin.name)),
    div('head', price, move),
    chart.element,
    ranges,
    under,
  )

  function read(spot) {
    const list = data?.line
    const start = list?.[0].price
    const now = spot?.price ?? coin.price ?? list?.at(-1).price
    price.textContent = typeof now === 'number' ? dollars(now, true) : ' '
    const by = start && now ? now - start : null
    const size = by === null ? coin.change : (by / start) * 100
    move.className = `move ${size < 0 ? 'down' : 'up'}`
    move.textContent = typeof size === 'number' ? `${by === null ? '' : `${by < 0 ? '−' : '+'}${dollars(Math.abs(by), true)} `}${by === null ? percent(size) ?? '' : `(${Math.abs(size).toFixed(2)}%)`} ${spot?.when ?? RANGES[app.range].now}` : ''
  }

  function controls() {
    ranges.replaceChildren(
      ...Object.keys(RANGES).map((name) => make('button', { type: 'button', 'aria-pressed': String(name === app.range), onclick: () => {
        app.range = name
        load()
      } }, name)),
      make('button', { class: 'candles', type: 'button', 'aria-label': 'Candles', 'aria-pressed': String(app.candles), disabled: !!data && !data.candles.length, onclick: () => {
        app.candles = !app.candles
        paint()
      } }, icon('candles', 17)),
    )
  }

  function paint() {
    controls()
    read(null)
    if (data) chart.show({ line: data.line, candles: app.candles && data.candles.length ? data.candles : null, short: app.range === '1H' || app.range === '1D', span: RANGES[app.range].now })
  }

  async function load() {
    const turn = ++chosen
    controls()
    chart.wait()
    try {
      const next = await history(coin, app.range)
      if (turn !== chosen) return
      data = next
      paint()
    } catch {
      if (turn !== chosen) return
      data = undefined
      chart.fail()
      read(null)
    }
  }

  const update = () => {
    coin = app.coin(coin.id) ?? coin
    read(null)
    under.replaceChildren(...[more?.(coin)].flat().filter(Boolean))
  }
  update()
  load()
  return { element, update }
}

const own = (coin) => coin.amount !== '0' && div('own', span('', make('small', {}, 'You have'), make('b', {}, typeof coin.value === 'number' ? dollars(coin.value) : held(coin))), tab ? span('', make('small', {}, 'Amount'), make('b', { class: 'count' }, held(coin))) : make('b', {}, held(coin)))
const doubt = (coin) => !coin.trusted && note(`${coin.symbol} isn’t verified. Anyone can make a token with this name.`, 'down')

app.market = (id, more) => {
  const coin = app.coin(id)
  return coin && { key: `${id} ${more ? 'more' : ''}`, make: () => market(coin, { height: 316, wide: true, more }) }
}
app.about = (coin) => [doubt(coin), div('deal', own(coin), ...offers(coin).filter(Boolean).map((one, i, all) => button(i === all.length - 1 ? 'main' : 'side', one.act, one.label)))]

const page = {
  home() {
    const { wallet } = app.now
    const coins = app.coins()
    if (tab && !app.coin(app.picked)) app.picked = 'SOL'
    const some = app.owned().length > 0
    return {
      nav: 'home',
      body: [
        div('balance', make('h1', { class: total(wallet).length > 11 ? 'long' : '' }, total(wallet)), today()),
        div('rounds', round('send', 'Send', () => app.go('send', tab && app.owned().some((coin) => coin.id === app.picked) ? { id: app.picked } : {}), !some), round('receive', 'Receive', () => app.go('receive')), round('swap', 'Swap', () => app.go('swap'), !wallet), tab && round('grown', 'Stake', () => app.go('stake', { chain: 'solana' }), !app.staking.solana)),
        ...pending(),
        cashRow(),
        ...(wallet ? coins.map((coin) => coinLine(coin, { picked: tab && coin.id === app.picked, size: tab ? 42 : 40, act: () => {
          if (!tab) return app.go('coin', { id: coin.id })
          app.picked = coin.id
          draw()
        } })) : [note('Open Spectra on your phone to load your coins.', 'center')]),
      ],
      float: !tab && wallet && make('button', { class: 'find', type: 'button', onclick: () => app.go('search') }, icon('search', 18), 'Search tokens'),
      right: tab && app.market(app.picked, app.about),
    }
  },

  search({ id }, signal) {
    const list = div('')
    const find = results(list, signal, (coin) => {
      app.met.set(coin.id, coin)
      if (tab) app.swap('search', { id: coin.id })
      else app.go('coin', { id: coin.id })
    })
    find(app.query ?? '')
    const input = !tab && field({ id: 'search', hint: 'Search tokens', value: app.query ?? '', ontype: (text) => find(app.query = text) })
    return {
      head: input && [knob('back', 'Back', () => {
        app.query = ''
        app.back()
      }), input.element],
      focus: input?.input,
      find,
      update() {},
      body: [list, note('Tokens on Solana. Paste a token address to find one that isn’t listed.')],
      right: tab && app.market(id ?? app.picked, app.about),
    }
  },

  coin({ id }) {
    const coin = app.coin(id)
    if (!coin) return page.home()
    const lower = div('')
    const foot = div('pair')
    const update = () => {
      const now = app.coin(id) ?? coin
      const mine = now.amount !== '0'
      const solana = now.chain === 'solana'
      const list = offers(now).filter((one) => one && one.label !== 'Sell to cash')
      lower.replaceChildren(...[
        div('rounds', mine && round('send', 'Send', () => app.go('send', { id })), round('receive', 'Receive', () => app.go('receive', { chain: now.chain })), solana && round('swap', 'Swap', () => app.go('swap', mine ? { from: id } : { to: id })), solana && mine && app.cash && round('add', 'To cash', () => app.go('add', { id }))),
        own(now),
        doubt(now),
      ].filter(Boolean))
      foot.replaceChildren(...list.map((one, i) => button(i === list.length - 1 ? 'main' : 'side', one.act, one.label)))
    }
    update()
    return { back: true, title: span('who', face(coin, 26), coin.name), end: knob('grow', 'Open in a tab', grow), body: [market(coin, { height: 122 }).element, lower], foot: [foot], update }
  },

  receive({ chain = 'solana' }) {
    const accounts = app.now.accounts ?? {}
    const list = CHAINS.filter(([name]) => accounts[name])
    const [name, title, id] = list.find(([one]) => one === chain) ?? list[0] ?? []
    if (!name) return { back: true, title: 'Receive', body: [note('Open Spectra on your phone to load your addresses.', 'center')] }
    const { nick } = app.now
    const copy = (look, words, text) => {
      const one = button(look, () => navigator.clipboard.writeText(text).then(() => {
        one.textContent = 'Copied'
        setTimeout(() => (one.textContent = words), 1600)
      }), words)
      return one
    }
    return {
      back: true,
      title: 'Receive',
      body: [
        div('nets', ...list.map(([one, label, coin]) => make('button', { type: 'button', 'aria-label': label, 'aria-pressed': String(one === name), onclick: () => app.swap('receive', { chain: one }) }, face({ id: coin, symbol: coin, trusted: true }, tab ? 44 : 38)))),
        div('scan', code(accounts[name], `QR code with your ${title} address`), face({ id, symbol: id, trusted: true }, 46)),
        nick ? make('h2', { class: 'nick' }, span('light', '@'), nick.replace(/^@/, '')) : make('h2', { class: 'nick' }, title),
        note(`${title} address ${short(accounts[name])}. Check that your phone shows the same ending.`, 'center'),
      ],
      foot: [div('pair', copy(nick ? 'side' : 'main', 'Copy address', accounts[name]), nick && copy('main', `Copy @${nick.replace(/^@/, '')}`, `@${nick.replace(/^@/, '')}`))],
      right: tab && app.market(id, app.about),
    }
  },

  cash() {
    const { cash } = app
    if (!cash) return page.home()
    const some = BigInt(cash.total) >= CENT
    const events = (app.now.activity ?? []).filter((entry) => entry.kind !== 'failed' && [entry.out, entry.into].some((part) => part && isCash(part, cash)))
    return {
      nav: tab ? 'cash' : undefined,
      back: true,
      title: 'Cash',
      end: knob('grow', 'Open in a tab', grow),
      body: [
        div('balance cashed', make('h1', {}, cents(cash.total)), tab ? span('light', earnings(cash)) : button('light', () => app.go('earn'), earnings(cash), icon('next', 16))),
        div('rounds', round('add', 'Add', () => app.go('add')), round('swap', 'Buy', () => app.go('swap', { from: 'cash' }), !some), round('send', 'Send', () => app.go('send', { id: 'cash' }), !some), round('receive', 'Receive', () => app.go('receive', { chain: 'solana' }))),
        make('h2', { class: 'part' }, 'Activity'),
        ...(events.length ? events.map((entry) => event(entry, { under: day(entry.time) })) : [note('Sell a coin or receive dollars, and it shows up here.')]),
      ],
      right: tab && { key: `earn ${JSON.stringify(cash)}`, make: () => ({ element: div('market', ...earn(cash)), update() {} }) },
    }
  },

  earn() {
    if (!app.cash) return page.home()
    const parts = earn(app.cash)
    return { back: true, title: 'Earn', body: [div('market', ...parts.slice(0, -1))], foot: parts.slice(-1) }
  },

  activity({ id }) {
    const list = app.now.activity
    const days = Map.groupBy(list ?? [], (entry) => day(entry.time))
    const chosen = list?.find((entry) => entry.id === id) ?? list?.[0]
    return {
      nav: 'activity',
      body: list?.length ? [...days].flatMap(([name, entries]) => [make('h2', { class: 'day' }, name), ...entries.map((entry) => event(entry, { picked: tab && entry === chosen }))]) : [note(list ? 'No activity yet.' : 'Open Spectra on your phone to load your activity.', 'center')],
      right: tab && chosen && { key: `event ${JSON.stringify(chosen)}`, make: () => ({ element: div('market', ...details(chosen)), update() {} }) },
    }
  },

  event({ id }) {
    const entry = app.now.activity?.find((one) => one.id === id)
    if (!entry) return page.activity({})
    return { back: true, title: 'Details', body: [div('market', ...details(entry))] }
  },

  settings() {
    let sure = false
    const { now } = app
    return {
      back: true,
      title: 'Settings',
      body: [
        ...approving(),
        make('h2', { class: 'part' }, 'Connected sites'),
        ...(now.sites.length ? now.sites.map((origin) => div('site', make('b', {}, new URL(origin).host), button('small', () => ask({ type: 'leave', origin }).then(refresh), 'Disconnect'))) : [note('Sites you connect to show up here.')]),
        make('h2', { class: 'part' }, 'This Mac'),
        note(`Connected to ${now.device}. Anyone who opens this browser can see your balance, but the keys stay on the phone.${now.wallet ? ` ${ago(now.wallet.at)}.` : ''}`),
      ],
      foot: [button('side', ({ currentTarget }) => {
        if (!sure) {
          sure = true
          currentTarget.textContent = 'Tap again to disconnect'
          return
        }
        currentTarget.disabled = true
        ask({ type: 'forget' }).then(() => {
          stack = [{ page: 'home' }]
          return ask({ type: 'look' }).then(take)
        })
      }, 'Disconnect this Mac')],
    }
  },
}

function approving() {
  const { guard, way, lock, asks } = app.now
  const waiting = asks.filter((one) => one.kind === 'guard')
  const name = way === 'password' ? 'Mac password' : 'Touch ID'
  const title = make('h2', { class: 'part' }, 'Approve with')
  if (!guard) return [title, note('Your phone. To use Touch ID here, update Spectra on the phone and open it once.')]
  if (way === 'none') return [title, note('Your phone. This Mac has no Touch ID or password that Spectra can use.')]
  const pick = async (mode, limit) => {
    if (waiting.length || mode === guard.mode && limit === guard.limit) return
    trouble = undefined
    const answer = await ask({ type: 'guard', mode, limit })
    if (answer.wait) settle(answer.wait)
    else trouble = answer.error?.message ?? 'Spectra couldn’t change this. Try again.'
    await refresh()
    draw()
  }
  const says = {
    phone: 'Everything waits for you on the phone.',
    touch: `${name} connects sites right away. It also approves what you send, swap and pay here, while Spectra is open on the phone. Staking, Cash and what sites ask you to sign still wait there.`,
    both: `First ${way === 'password' ? 'your Mac password' : 'Touch ID'}, then the phone. For everything.`,
  }
  return [
    title,
    chips([['Phone', 'phone'], [name, 'touch'], ['Both', 'both']], guard.mode, (mode) => pick(mode, guard.limit)),
    note(says[guard.mode]),
    ...(guard.mode === 'touch' ? [
      make('h2', { class: 'part' }, `Without the phone, up to`),
      chips([20, 50, 100, 250].map((limit) => [`$${limit}`, limit]), guard.limit, (limit) => pick('touch', limit)),
      note(`In 24 hours. ${dollars(guard.left)} left.`),
    ] : []),
    trouble && note(trouble, 'down'),
    waiting.length > 0 && div('waits', ...pending(waiting)),
    make('h2', { class: 'part' }, 'Lock'),
    div('site', make('b', {}, `Ask for ${way === 'password' ? 'your Mac password' : 'Touch ID'} to open`), button('small', async ({ currentTarget }) => {
      currentTarget.disabled = true
      const next = await ask({ type: 'lock', on: !lock })
      trouble = next.trouble
      take(next)
      draw()
    }, lock ? 'Turn off' : 'Turn on')),
    note('Hides your balance from others at this Mac after 10 minutes without use.'),
  ]
}

function settle(id) {
  clearInterval(changing)
  changing = setInterval(async () => {
    const answer = (await ask({ type: 'check', asks: [id] }))[id]
    if (!answer) return
    clearInterval(changing)
    trouble = answer.error && answer.error.code !== 4001 ? answer.error.message : undefined
    await refresh()
    draw()
  }, 800)
}

function results(list, signal, act) {
  let turn
  return (text) => {
    clearTimeout(turn?.wait)
    turn?.stop.abort()
    const now = (turn = { stop: new AbortController() })
    const query = text.trim()
    const mine = query ? app.coins().filter((coin) => [coin.name, coin.symbol].some((word) => word.toLowerCase().includes(query.toLowerCase())) || coin.id === query) : []
    const show = (found, words) => {
      const all = [...mine, ...found.filter((coin) => !mine.some((one) => one.id === coin.id))]
      list.replaceChildren(...all.map((coin) => {
        const have = app.coins().find((one) => one.id === coin.id && one.amount !== '0')
        return line({ mark: coin, name: coin.name, under: have ? `You have ${shown(have.amount, have.decimals)}` : coin.trusted ? coin.symbol : `${coin.symbol}, not verified`, value: typeof coin.price === 'number' ? dollars(coin.price, true) : null, change: percent(coin.change), act: () => act(have ?? coin) })
      }), ...(words ? [note(words, 'center')] : []))
    }
    show([], 'Looking')
    now.wait = setTimeout(async () => {
      try {
        const found = query ? await search(query, AbortSignal.any([signal, now.stop.signal])) : await popular()
        if (turn === now && !signal.aborted) show(found, found.length || mine.length ? null : 'No token matches this.')
      } catch {
        if (turn === now && !signal.aborted) show([], 'Prices aren’t available right now. Try again in a moment.')
      }
    }, query ? 350 : 0)
  }
}
app.results = results

const event = (entry, more = {}) => {
  const words = told(entry, app.cash)
  return line({ mark: words.face, name: words.title, under: words.under, value: words.value, tone: words.tone, act: () => (tab ? app.go('activity', { id: entry.id }) : app.go('event', { id: entry.id })), ...more })
}

function details(entry) {
  const words = told(entry, app.cash)
  const link = explorer(entry.chain, entry.id, app.now.test)
  const incoming = entry.kind === 'received'
  const coin = entry.out && (isCash(entry.out, app.cash) ? 'cash' : app.coin(entry.out.id)?.id)
  const amounts = [entry.out && ['Paid', entry.out], entry.into && ['Got', entry.into]].filter(Boolean)
  return [
    face(words.face, 72),
    make('h1', { class: 'sum' }, words.value ?? words.title),
    words.value && note(words.title, 'lead'),
    facts([
      entry.other && [incoming ? 'From' : 'To', short(entry.other)],
      ...amounts.map(([name, part]) => [amounts.length > 1 ? name : 'Amount', `${shown(part.amount, part.decimals)} ${part.symbol}`]),
      ['When', moment(entry.time)],
      ['Status', words.failed ? 'Failed' : entry.time ? 'Confirmed' : 'Confirming', words.failed ? 'down' : entry.time ? 'up' : 'light'],
    ]),
    div('pair', link && button('side', () => open(link.address), `View on ${link.name}`, icon('out', 17)), entry.kind === 'sent' && entry.other && coin && button('main', () => app.go('send', { id: coin, to: entry.nick ?? entry.other }), 'Send again')),
  ]
}

function earn(cash) {
  const earning = BigInt(cash.earning) >= CENT
  const idle = BigInt(cash.idle) >= CENT
  const have = Number(plain(earning ? cash.earning : cash.total, 6))
  const gain = typeof cash.yearly === 'number' ? (have * cash.yearly) / 100 : null
  const chart = plot({ height: tab ? 210 : 96 })
  if (gain !== null) chart.show({ ahead: true, line: Array.from({ length: 40 }, (_, i) => ({ time: i, price: have * (1 + (cash.yearly / 100) * (i / 39)) })) })
  const problem = make('p', { class: 'problem', role: 'alert' })
  const move = (name, words, big, small, action, done) => button(words === 'Stop earning' ? 'side' : 'main', async ({ currentTarget }) => {
    currentTarget.disabled = true
    problem.textContent = await app.start('cash', { move: name }, { mark: { cash: true }, big, small, action, only: `${big} ${small}`, done }) ?? ''
    currentTarget.disabled = false
  }, words)
  return [
    ...(gain === null ? [] : [
      make('h2', { class: 'quietly' }, 'In a year, if the rate stays'),
      div('head', make('strong', { class: 'price' }, dollars(have + gain)), span('move light', `about +${dollars(gain)}`)),
      chart.element,
    ]),
    facts([
      earning && cash.earned && ['Earned so far', `${BigInt(cash.earned) >= CENT ? '+' : ''}${cents(BigInt(cash.earned) > 0n ? cash.earned : '0')}`, 'up'],
      gain !== null && have > 0 && ['In the next 30 days', `about ${dollars((gain * 30) / 365)}`],
      earning && idle && ['Not earning yet', cents(cash.idle)],
    ]),
    note('Your dollars go to Jupiter Lend, which lends them out and pays you the interest. They aren’t a bank deposit and you can lose them if Jupiter Lend fails.'),
    problem,
    div('pair fit',
      earning && move('stop', 'Stop earning', cents(cash.earning), 'comes back from Jupiter Lend', 'Hold to stop earning', { title: 'Earning stopped', text: `${cents(cash.earning)} is back in your wallet` }),
      idle && move('start', earning ? 'Earn on the rest' : 'Start earning', cents(cash.idle), 'goes to Jupiter Lend', 'Hold to start earning', { title: `${cents(cash.idle)} is earning`, text: 'With Jupiter Lend' }),
    ),
  ]
}

function pair() {
  const tile = make('div', { class: 'code', role: 'img', 'aria-label': 'Code to scan with Spectra' })
  if (app.now.code) tile.append(document.importNode(new DOMParser().parseFromString(renderSVG(app.now.code, { border: 0, ecc: 'M' }), 'image/svg+xml').documentElement, true))
  return div('alone',
    make('h1', {}, 'Scan with your phone'),
    tile,
    note(['In Spectra open ', make('b', {}, 'Settings, Computers'), make('br'), 'Your keys stay on the phone'], 'lead center'),
    button('quiet', () => ask({ type: 'look', test: !app.now.test }).then(take), app.now.test ? 'Use the real network' : 'Use Spectra Test'),
  )
}

function shut() {
  const words = app.now.way === 'password' ? 'your password' : 'Touch ID'
  const problem = make('p', { class: 'note down', role: 'alert' })
  return div('alone', span('medal', icon('lock', 44)), make('h1', {}, 'Spectra is locked'), button('main', async ({ currentTarget }) => {
    currentTarget.disabled = true
    problem.textContent = ''
    const next = await ask({ type: 'unlock' })
    currentTarget.disabled = false
    problem.textContent = next.trouble ?? ''
    if (next.locked) return
    take(next)
    ask({ type: 'fresh' })
  }, `Unlock with ${words}`), problem)
}

const unset = () => div('alone', span('medal', icon('phone', 40)), make('h1', {}, 'Almost there'), note('Spectra’s server isn’t running yet, so this Mac can’t reach your phone.', 'lead center'))

Object.assign(page, forms(app))

const moon = () => drawn('svg', { width: 28, height: 28, viewBox: '31 31 46 46', 'aria-hidden': 'true' }, drawn('path', { fill: '#B18CFF', d: 'M72.536 63.869A21 21 0 1 1 47.644 33.985A19.5006 19.5006 0 0 0 72.536 63.869Z' }))

function shell() {
  const nav = div('middle')
  const find = field({ id: 'find', hint: 'Search tokens', value: '', ontype: (text) => {
    app.query = text
    if (app.route.page !== 'search') app.go('search')
    else view.find(text)
  } })
  find.element.prepend(icon('search', 18))
  const name = make('button', { class: 'brand', type: 'button', onclick: () => app.go('home') })
  const bar = make('header', { class: 'bar' }, name, nav, div('last', find.element, knob('gear', 'Settings', () => app.go('settings'), 46)))
  const stage = div('stage')
  root.replaceChildren(bar, stage)
  return { nav, find: find.input, name, stage }
}

const wrap = (now, ...inside) => (now.submit ? make('form', { class: 'sheet', novalidate: true, onsubmit: (given) => {
  given.preventDefault()
  now.submit()
} }, ...inside) : div('sheet', ...inside))

function drawTab(now) {
  frame ??= shell()
  const top = now.nav ?? (['earn', 'add', 'out'].includes(app.route.page) ? 'cash' : app.route.page === 'settings' ? '' : 'home')
  frame.name.replaceChildren(moon(), app.now.nick ? `@${app.now.nick.replace(/^@/, '')}` : app.now.device, app.now.test && !app.now.nick ? '' : app.now.test ? ' (test)' : '')
  frame.nav.replaceChildren(tabs([['Home', 'home'], ['Swap', 'swap'], ...(app.cash ? [['Cash', 'cash']] : []), ['Activity', 'activity']], top, (name) => app.go(name)))
  if (app.route.page !== 'search') {
    app.query = ''
    frame.find.value = ''
  }
  if (now.full) {
    panel = undefined
    return frame.stage.replaceChildren(now.full)
  }
  const left = wrap(now, now.title && !now.nav && div('titled', knob('back', 'Back', app.back, 44), make('h1', {}, now.title)), ...now.body.filter(Boolean), now.foot && div('foot', ...now.foot))
  if (!now.right) panel = undefined
  else if (panel?.key !== now.right.key) panel = { key: now.right.key, ...now.right.make() }
  else panel.update()
  const split = frame.stage.firstElementChild
  if (split?.classList.contains('split') && panel && split.lastElementChild === panel.element) split.firstElementChild.replaceWith(left)
  else frame.stage.replaceChildren(div('split', left, panel?.element))
}

function drawPopup(now, kept) {
  if (now.full) return root.replaceChildren(now.full)
  const head = now.nav
    ? [knob('gear', 'Settings', () => app.go('settings')), tabs([['Home', 'home'], ['Swap', 'swap'], ['Activity', 'activity']], now.nav, (name) => app.go(name)), knob('grow', 'Open in a tab', grow)]
    : now.head ?? [knob('back', 'Back', app.back), make('h1', {}, now.title), now.end ?? span('blank')]
  const body = div(`body${now.float ? ' floats' : ''}`, ...now.body.filter(Boolean))
  root.replaceChildren(make('header', { class: 'top' }, ...head), wrap(now, body, now.foot && div('foot', ...now.foot)), ...(now.float ? [div('fade'), now.float] : []))
  body.scrollTop = kept
}

function draw() {
  if (!app.now) return
  leaving?.abort()
  leaving = new AbortController()
  const alone = app.now.locked ? shut() : !app.now.set ? unset() : !app.now.device ? pair() : null
  if (alone) {
    frame = undefined
    panel = undefined
    return root.replaceChildren(alone)
  }
  const { page: name, ...more } = app.route
  const old = root.querySelector('.body')
  const kept = root.dataset.page === name ? (tab ? scrollY : old?.scrollTop ?? 0) : 0
  root.dataset.page = name
  view = (page[name] ?? page.home)(more, leaving.signal)
  if (tab) {
    drawTab(view)
    scrollTo(0, kept)
  } else drawPopup(view, kept)
  view.focus?.focus({ preventScroll: true })
}

function take(next) {
  if (!next || next.error) return
  const plainly = (one) => JSON.stringify({ ...one, online: 0 })
  const fresh = plainly(next) !== plainly(app.now)
  const before = app.now
  app.now = next
  if (!next.device) stack = [{ page: 'home' }]
  if (!!next.locked !== !!before?.locked) return draw()
  if (next.own && !app.sending && app.route.page === 'home') {
    app.sending = next.own
    app.go('wait')
    return poll()
  }
  if (!fresh && before) return
  if (!before || !before.device || !next.device || !view?.update) draw()
  else {
    view.update()
    panel?.update()
  }
}

const refresh = () => ask({ type: 'view' }).then(take)

function poll() {
  clearInterval(polling)
  polling = setInterval(async () => {
    const { id, about } = app.sending ?? {}
    const answer = id && (await ask({ type: 'check', asks: [id] }))[id]
    if (!answer || app.sending?.id !== id) return
    clearInterval(polling)
    app.sending = undefined
    if (answer.gone) return app.go('home')
    if (!answer.error) app.drafts = {}
    if (app.route.page === 'wait') app.swap('done', { answer, about })
    else app.go('done', { answer, about })
  }, 800)
}

if (tab) {
  const { page: name, ...more } = Object.fromEntries(new URLSearchParams(location.hash.slice(1)))
  if (name === 'coin' && more.id) app.picked = more.id
  else if (Object.hasOwn(page, name ?? '') && !['wait', 'done', 'pick', 'event', 'search'].includes(name)) stack.push({ page: name, ...more })
  globalThis.history.replaceState(null, '', location.pathname)
}
api.runtime.connect({ name: 'home' })
let touchedAt = 0
for (const name of ['pointerdown', 'keydown']) addEventListener(name, () => {
  if (!app.now?.lock || Date.now() - touchedAt < 20_000) return
  touchedAt = Date.now()
  ask({ type: 'used' })
}, { passive: true })
setInterval(() => app.now?.lock && refresh(), 20_000)
api.runtime.onMessage.addListener((body) => {
  if (body?.type === 'changed') refresh()
})
ask({ type: 'look' }).then((next) => {
  take(next)
  if (next.device) ask({ type: 'fresh' })
})
