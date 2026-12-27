import { NAMES } from './config.js'
import { short } from './lib/events.js'
import { quote } from './lib/market.js'
import { dollars, part, plain, shown, spend, units, worth } from './lib/money.js'
import { NameError, find, named } from './lib/names.js'
import { amount, button, chips, coinLine, div, face, facts, field, handset, icon, make, note, onward, pill, span, whole } from './lib/ui.js'

const SHARES = [['25%', 25], ['50%', 50], ['Max', 100]]
const SLIPPAGES = [['Auto', 'auto'], ['0.5%', '50'], ['1%', '100'], ['3%', '300']]
const LOOKS = 20_000
const OFFLINE = 'Can’t check the price right now. Your phone checks it again.'

const ADDRESS = {
  solana: /^[1-9A-HJ-NP-Za-km-z]{32,44}$/,
  ethereum: /^0x[0-9a-fA-F]{40}$/,
  bitcoin: /^(bc1[02-9ac-hj-np-z]{11,71}|tb1[02-9ac-hj-np-z]{11,71}|[123mn][1-9A-HJ-NP-Za-km-z]{25,34})$/i,
  litecoin: /^(ltc1[02-9ac-hj-np-z]{11,71}|tltc1[02-9ac-hj-np-z]{11,71}|[LM3mn2Q][1-9A-HJ-NP-Za-km-z]{25,34})$/i,
}
const TITLES = { solana: 'a Solana', ethereum: 'an Ethereum', bitcoin: 'a Bitcoin', litecoin: 'a Litecoin' }

const seen = ({ id, symbol, trusted, icon: picture, cash, nick }) => ({ id, symbol, trusted, icon: picture, cash, nick })
const pause = (time, signal) => new Promise((done, stopped) => {
  const wait = setTimeout(done, time)
  signal.addEventListener('abort', () => {
    clearTimeout(wait)
    stopped(signal.reason)
  }, { once: true })
})
const cut = (text) => text.replace(/\.00$/, '')
const count = (value, coin) => `${shown(value, coin.decimals)} ${coin.symbol}`

function entry(draft, { coin, room, whole, onchange }) {
  const price = () => coin().price
  const box = amount({
    ontype(text) {
      const given = text.replace(',', '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1')
      const [before, after] = given.split('.')
      draft.text = (before.replace(/^0+(?=\d)/, '') || (after === undefined ? '' : '0')) + (after === undefined ? '' : `.${after.slice(0, draft.money ? 2 : Math.min(coin().decimals, 9))}`)
      draft.share = undefined
      onchange()
    },
    onturn() {
      const value = self.units()
      draft.money = !draft.money
      if (value !== null && value > 0n) draft.text = self.write(value)
      onchange()
      box.input.focus()
    },
  })
  const self = {
    element: box.element,
    input: box.input,
    max: () => draft.share === 100,
    units: () => (draft.share === 100 ? room() : draft.share ? part(room(), draft.share) : draft.text === '' ? 0n : draft.money ? spend(draft.text, price(), coin().decimals) : units(draft.text, coin().decimals)),
    write(value) {
      if (draft.money) return (Math.floor(worth(value, coin().decimals, price()) * 100 + 1e-6) / 100).toFixed(2).replace(/\.?0+$/, '')
      const [before, after = ''] = plain(value, coin().decimals).split('.')
      return after ? `${before}.${after.slice(0, 9)}`.replace(/\.?0+$/, '') : before
    },
    share(value) {
      draft.share = value
      if (draft.money && worth(self.units(), coin().decimals, price()) < 0.01) draft.money = false
      draft.text = self.write(self.units())
      onchange()
    },
    over: () => (self.units() ?? 0n) > room(),
    problem() {
      if (!self.over()) return null
      return self.units() <= (whole?.() ?? 0n) ? 'Leave some for the fee.' : `You have ${coin().cash ? dollars(worth(room(), coin().decimals, price())) : count(room(), coin())}.`
    },
    show() {
      const value = self.units() ?? 0n
      const priced = typeof price() === 'number' && price() > 0
      if (!priced) draft.money = false
      const other = coin().cash ? `of ${dollars(worth(room(), coin().decimals, price()))} Cash` : draft.money ? count(value, coin()) : priced ? dollars(worth(value, coin().decimals, price())) : `of ${count(room(), coin())}`
      box.show({ text: draft.text, money: draft.money, symbol: coin().symbol, other, turns: priced && !coin().cash, bad: self.over() })
    },
    worded() {
      const value = self.units()
      const money = worth(value, coin().decimals, price())
      return self.max() && !coin().cash ? { big: `All ${coin().symbol}`, plain: `all your ${coin().symbol}`, exact: `all your ${coin().symbol}` } : { big: money === null ? count(value, coin()) : cut(dollars(money)), plain: money === null ? count(value, coin()) : cut(dollars(money)), exact: coin().cash ? cut(dollars(money)) : count(value, coin()) }
    },
  }
  return self
}

export const forms = (app) => {
  const roomOf = (coin) => BigInt(coin?.free ?? coin?.amount ?? 0)
  const fresh = (id) => ({ id, text: '', money: true, share: undefined })
  const spendable = () => app.owned().filter((coin) => coin.chain === 'solana')
  const priceless = () => app.now.test

  function action(submit) {
    const go = onward()
    const problem = make('p', { class: 'problem', role: 'alert' })
    let busy = false
    return {
      foot: [go],
      problem,
      show(words, ready, bad) {
        problem.textContent = words ?? ''
        problem.classList.toggle('calm', !bad)
        go.disabled = !ready || busy
      },
      async submit() {
        if (go.disabled) return
        busy = go.disabled = true
        const failed = await submit()
        busy = false
        if (failed) {
          problem.textContent = failed
          problem.classList.remove('calm')
          go.disabled = false
        }
      },
    }
  }

  function watch(signal, wanted, onquote) {
    let turn = 0
    const run = async () => {
      const mine = ++turn
      const alive = () => mine === turn && !signal.aborted
      try {
        await pause(500, signal)
        while (alive()) {
          const now = wanted()
          if (!now) return
          try {
            const found = await quote({ ...now, owner: app.now.accounts.solana }, signal)
            if (alive()) onquote(found, null)
          } catch {
            if (alive()) onquote(undefined, OFFLINE)
          }
          await pause(LOOKS, signal)
        }
      } catch {}
    }
    return () => {
      onquote(undefined, null)
      run()
    }
  }

  function send({ id, to }, signal) {
    const draft = (app.drafts.send ??= { ...fresh(undefined), to: '' })
    const route = app.route
    if (id && route.id) {
      if (draft.id !== id) Object.assign(draft, fresh(id))
      delete route.id
    }
    if (to) {
      draft.to = to
      delete route.to
    }
    if (!draft.id || draft.id !== 'cash' && !app.coin(draft.id)) draft.id = app.owned().toSorted((a, b) => (b.value ?? 0) - (a.value ?? 0))[0]?.id ?? (app.idleCoin() ? 'cash' : undefined)
    const coin = () => (draft.id === 'cash' ? app.idleCoin() ?? { ...app.cashCoin(), id: app.cash.dollars, amount: '0', free: '0', price: 1 } : app.coin(draft.id))
    if (!draft.id || !coin()) return { back: true, title: 'Send', body: [note('You have nothing to send yet.', 'center')] }
    if (draft.id === 'cash') draft.money = true
    let person = { state: 'empty' }

    const type = entry(draft, { coin, room: () => roomOf(coin()), whole: () => BigInt(coin().amount), onchange: () => update() })
    const from = div('')
    const whom = field({ id: 'to', label: 'To', hint: 'Nick or address', value: draft.to, ontype: (text) => {
      draft.to = text
      look()
    } })
    const parts = div('')
    const send = action(() => {
      const words = type.worded()
      const title = person.title ?? short(person.address)
      return app.start('send', { coin: coin().id, to: draft.to.trim(), amount: type.max() ? 'max' : String(type.units()) }, {
        mark: person.title ? { nick: person.title } : seen(coin()),
        big: words.big,
        small: words.exact === words.plain ? `to ${title}` : `${words.exact} to ${title}`,
        lines: [person.address && ['To', short(person.address)]].filter(Boolean),
        action: 'Hold to send',
        only: `${words.plain} to ${title}`,
        ending: person.title && person.address ? person.address.slice(-4) : undefined,
        done: { title: words.big.startsWith('All') ? 'Sent' : `${words.big} sent`, text: words.exact === words.plain ? `To ${title}` : `${words.exact} to ${title}` },
      })
    })

    let turn = 0
    async function look() {
      const mine = ++turn
      const text = draft.to.trim()
      const query = named(text)
      person = !text ? { state: 'empty' } : query && text.length < 42 ? { state: 'looking', title: query.title } : ADDRESS[coin().chain].test(text) ? { state: 'ready', address: text } : { state: Object.values(ADDRESS).some((one) => one.test(text)) ? 'other' : 'wrong' }
      update()
      if (person.state !== 'looking') return
      const { title } = person
      try {
        await pause(400, signal)
        if (mine !== turn) return
        const address = await find(query, coin().chain, { servers: NAMES, test: app.now.test }, signal)
        if (mine === turn) person = { state: 'ready', title, address }
      } catch (failure) {
        if (mine !== turn || signal.aborted) return
        person = failure instanceof NameError ? { state: 'refused', words: failure.message } : { state: 'ready', title, words: 'Can’t look up nicks right now. Your phone checks it before you send.' }
      }
      update()
    }

    function known() {
      if (person.state === 'wrong') return ['Write a nick like @kuba or a whole address.', true]
      if (person.state === 'other') return [`This isn’t ${TITLES[coin().chain]} address.`, true]
      if (person.words) return [person.words, person.state === 'refused']
      if (person.state !== 'ready') return [person.state === 'looking' ? 'Looking for this nick' : null]
      const times = (app.now.activity ?? []).filter((one) => one.kind === 'sent' && (one.other === person.address || person.title && one.nick === person.title)).length
      const title = person.title ?? short(person.address)
      return [times ? `You sent to ${title} ${times === 1 ? 'once' : `${times} times`} before.` : `You haven’t sent to ${title} from this wallet lately.`]
    }

    function update() {
      const now = coin()
      from.replaceChildren(pill({ mark: now, label: 'You send', title: now.name, value: typeof now.value === 'number' ? dollars(now.value) : count(now.amount, now), act: () => app.go('pick', { use: 'send' }) }))
      whom.end.replaceChildren(...(person.address && person.title ? [span('person', face({ nick: person.title }, 30), short(person.address))] : []))
      parts.replaceChildren(chips(SHARES, draft.share, type.share))
      type.show()
      const [words, bad] = known()
      const earning = draft.id === 'cash' && type.over() && type.units() <= BigInt(app.cash.total)
      const problem = type.problem()
      send.show(earning ? `${dollars(Number(plain(app.cash.earning, 6)))} of your cash is earning. Take it out before you send it.` : problem ?? words, type.units() > 0n && !problem && person.state === 'ready', problem || bad)
      extra.hidden = !earning
      send.foot[0].hidden = earning
      extra.replaceChildren(...(earning ? [button('side', () => app.go('out'), 'Take cash out')] : []))
    }
    const extra = div('')
    look()
    return { back: true, title: 'Send', body: [type.element, from, whom.element, parts, send.problem], foot: [extra, ...send.foot], submit: send.submit, update, focus: draft.text ? whom.input : type.input, right: app.tab && app.market(draft.id === 'cash' ? app.cash.dollars : draft.id) }
  }

  function swap({ from, to }, signal) {
    const draft = (app.drafts.swap ??= { ...fresh(undefined), from: undefined, to: undefined, slippage: app.now.wallet?.slippage ? String(app.now.wallet.slippage) : 'auto' })
    const route = app.route
    if (from) {
      if (draft.from !== from) Object.assign(draft, fresh(undefined), { from })
      if (!to && draft.to === from) draft.to = undefined
      delete route.from
    }
    if (to) {
      draft.to = to
      if (draft.from === to) Object.assign(draft, fresh(undefined), { from: undefined })
      delete route.to
    }
    const best = spendable().filter((coin) => coin.id !== draft.to).toSorted((a, b) => (b.value ?? 0) - (a.value ?? 0))
    if (!draft.from || !app.coin(draft.from) || draft.from !== 'cash' && app.coin(draft.from).amount === '0') draft.from = (best.find((coin) => coin.id === 'SOL') ?? best[0])?.id ?? (app.cashCoin() && draft.to !== 'cash' ? 'cash' : undefined)
    if (!draft.to || draft.to !== 'cash' && !app.coin(draft.to)) draft.to = draft.from !== 'SOL' ? 'SOL' : app.cash ? 'cash' : undefined
    const pay = () => app.coin(draft.from)
    const get = () => (draft.to === 'cash' ? { id: app.cash.dollars, symbol: 'USDC', name: 'Cash', cash: true, decimals: 6, price: 1, trusted: true, amount: app.cash.total } : draft.to && app.coin(draft.to))
    if (!pay()) return { nav: 'swap', body: [note(app.now.wallet ? 'You need a coin on Solana to swap.' : 'Open Spectra on your phone to load your coins.', 'center')] }
    if (draft.from === 'cash') draft.money = true
    let found
    let failed
    const type = entry(draft, { coin: pay, room: () => roomOf(pay()), whole: () => BigInt(pay().amount), onchange: () => change() })
    const sides = div('sides')
    const parts = div('')
    const deal = div('')
    const wave = make('button', { type: 'button', class: 'wave', onclick: () => {
      draft.tuning = !draft.tuning
      update()
    } }, icon('wave', 17))
    const send = action(() => {
      const words = type.worded()
      const goal = get()
      const got = found ? `About ${count(found.gets, goal)}` : goal.symbol
      return app.start('swap', { from: pay().id, to: goal.id, amount: type.max() ? 'max' : String(type.units()), ...(app.now.wallet.slippage === Number(draft.slippage) || !app.now.wallet.slippage && draft.slippage === 'auto' ? {} : { slippage: draft.slippage }) }, {
        mark: seen(goal),
        big: found ? count(found.gets, goal) : goal.symbol,
        small: `for ${words.exact}`,
        lines: [found && ['At least', count(found.least, goal)]].filter(Boolean),
        action: 'Hold to swap',
        only: `${got.toLowerCase().startsWith('about') ? `about ${count(found.gets, goal)}` : goal.symbol} for ${words.exact}`,
        done: { title: found ? `+${count(found.gets, goal)}` : 'Swapped', text: `for ${words.exact}` },
      })
    })
    const wanted = () => {
      const value = type.units()
      return !priceless() && get() && value > 0n && !type.over() ? { from: pay().id, to: get().id, amount: value, slippage: draft.slippage === 'auto' ? undefined : draft.slippage } : null
    }
    const ask = watch(signal, wanted, (now, words) => {
      found = now
      failed = words
      update()
    })
    const change = () => ask()

    function update() {
      const [a, b] = [pay(), get()]
      const gets = found ? worth(found.gets, b.decimals, b.price) : null
      sides.replaceChildren(
        pill({ mark: a, label: 'You pay with', title: a.name, value: typeof a.value === 'number' ? dollars(a.value) : count(a.amount, a), act: () => app.go('pick', { use: 'from' }) }),
        pill({ mark: b ?? { symbol: '?' }, label: 'You get', title: !b ? 'Choose a token' : found ? (b.cash ? `${dollars(gets)} Cash` : count(found.gets, b)) : b.name, value: gets !== null && !b.cash ? dollars(gets) : '', act: () => app.go('pick', { use: 'to' }) }),
        make('button', { class: 'flip', type: 'button', 'aria-label': 'Swap the other way', disabled: !b || b.amount === '0' || !b.cash && !app.coin(b.id), onclick: () => {
          Object.assign(draft, fresh(undefined), { from: draft.to, to: draft.from })
          app.swap('swap')
        } }, icon('flip', 17)),
      )
      wave.setAttribute('aria-label', `Slippage, ${SLIPPAGES.find(([, value]) => value === draft.slippage)?.[0] ?? 'Auto'}`)
      wave.setAttribute('aria-expanded', String(!!draft.tuning))
      parts.replaceChildren(chips(SHARES, draft.share, type.share, wave), ...(draft.tuning ? [note('Slippage. If the price moves further than this, nothing is swapped.', 'tuning'), chips(SLIPPAGES, draft.slippage, (value) => {
        draft.slippage = value
        ask()
      })] : []))
      type.show()
      const paid = worth(type.units() ?? 0n, a.decimals, a.price)
      const loss = gets !== null && paid > 0 ? (1 - gets / paid) * 100 : 0
      const each = found && Number(plain(found.gets, b.decimals)) / Number(plain(type.units(), a.decimals))
      deal.replaceChildren(facts(found ? [
        app.tab && ['Price', `1 ${a.symbol} = ${each >= 1 ? new Intl.NumberFormat('en-US', { maximumFractionDigits: 2 }).format(each) : each.toPrecision(3)} ${b.symbol}`],
        ['You get at least', count(found.least, b)],
        app.tab && ['Slippage', SLIPPAGES.find(([, value]) => value === draft.slippage)?.[0] ?? 'Auto'],
        ['Price impact', found.impact < 0.1 ? 'under 0.1%' : `${found.impact.toFixed(1)}%`, found.impact >= 3 ? 'down' : ''],
      ] : []))
      const problem = priceless() ? 'Swaps only work on the real network.' : type.problem() ?? (found === null ? 'There’s no way to swap these two right now.' : loss >= 3 ? `You get about ${Math.floor(loss)}% less than the market price.` : b && !b.trusted ? `${b.symbol} isn’t verified. Anyone can make a token with this name.` : null)
      send.show(problem ?? failed ?? (type.units() > 0n && !found ? 'Checking the price' : null), !priceless() && b && type.units() > 0n && !type.over() && found !== null && (found || failed), !!problem)
    }
    update()
    if (type.units() > 0n) ask()
    return { nav: 'swap', body: [type.element, sides, parts, deal, send.problem], foot: send.foot, submit: send.submit, update, focus: type.input, right: app.tab && app.market(draft.to === 'cash' ? pay().id : get()?.id ?? pay().id, (coin) => (coin.trusted ? null : note(`${coin.symbol} isn’t verified. Anyone can make a token with this name.`, 'down'))) }
  }

  function add({ id }, signal) {
    const draft = (app.drafts.add ??= fresh(undefined))
    const route = app.route
    if (id) {
      if (draft.id !== id) Object.assign(draft, fresh(id))
      delete route.id
    }
    const list = spendable()
    if (!draft.id || !list.some((coin) => coin.id === draft.id)) draft.id = (list.find((coin) => coin.id === 'SOL') ?? list[0])?.id
    if (!draft.id || !app.cash) return { back: true, title: 'Add cash', body: [note('You have no coins on Solana to sell yet. You can still receive dollars.', 'center')] }
    const coin = () => app.coin(draft.id)
    let found
    let failed
    const type = entry(draft, { coin, room: () => roomOf(coin()), whole: () => BigInt(coin().amount), onchange: () => ask() })
    const [from, into, parts] = [div(''), div('next'), div('')]
    const send = action(() => {
      const words = type.worded()
      return app.start('cash', { move: 'sell', coin: coin().id, amount: type.max() ? 'max' : String(type.units()) }, {
        mark: seen(coin()),
        big: words.big,
        small: words.exact === words.plain ? `of ${coin().name}` : words.exact,
        lines: [found && ['You get', `${dollars(Number(plain(found.gets, 6)))} Cash`]].filter(Boolean),
        action: 'Hold to sell',
        only: `${words.exact}${found ? ` for about ${dollars(Number(plain(found.gets, 6)))}` : ''}`,
        done: { title: found ? `+${dollars(Number(plain(found.gets, 6)))} Cash` : 'Sold', text: `for ${words.exact}` },
      })
    })
    const ask = watch(signal, () => (type.units() > 0n && !type.over() ? { from: coin().id, to: app.cash.dollars, amount: type.units(), slippage: app.now.wallet.slippage } : null), (now, words) => {
      found = now
      failed = words
      update()
    })
    function update() {
      const now = coin()
      if (!now) return app.back()
      from.replaceChildren(pill({ mark: now, label: 'You sell', title: now.name, value: typeof now.value === 'number' ? dollars(now.value) : count(now.amount, now), act: () => app.go('pick', { use: 'add' }) }))
      into.replaceChildren(pill({ mark: 'cash', label: BigInt(app.cash.earning) > 0n ? 'You get, earning right away' : 'You get', title: `${dollars(found ? Number(plain(found.gets, 6)) : 0)} Cash` }))
      parts.replaceChildren(chips(SHARES, draft.share, type.share))
      type.show()
      const paid = worth(type.units() ?? 0n, now.decimals, now.price)
      const loss = found && paid > 0 ? (1 - Number(plain(found.gets, 6)) / paid) * 100 : 0
      const problem = type.problem() ?? (found === null ? 'You can’t sell this right now.' : loss >= 3 ? `You lose about ${loss.toFixed(1)}% on this. Try a smaller amount.` : null)
      send.show(problem ?? failed ?? (found ? `At least ${dollars(Number(plain(found.least, 6)))} if the price moves` : type.units() > 0n ? 'Checking the price' : null), type.units() > 0n && !type.over() && found !== null && (found || failed), !!problem)
    }
    update()
    if (type.units() > 0n) ask()
    return { back: true, title: 'Add cash', body: [type.element, from, into, parts, send.problem], foot: send.foot, submit: send.submit, update, focus: type.input, right: app.tab && app.market(draft.id) }
  }

  function out() {
    const draft = (app.drafts.out ??= fresh('out'))
    if (!app.cash) return { back: true, title: 'Take cash out', body: [note('You have no cash.', 'center')] }
    const coin = () => ({ id: 'cash', symbol: 'Cash', name: 'Cash', cash: true, decimals: 6, price: 1 })
    const type = entry(draft, { coin, room: () => BigInt(app.cash.earning), onchange: () => update() })
    const parts = div('')
    const send = action(() => {
      const { big } = type.worded()
      return app.start('cash', { move: 'out', amount: type.max() ? 'max' : String(type.units()) }, { mark: { cash: true }, big, small: 'comes back from Jupiter Lend', action: 'Hold to take it out', only: `${big} from Jupiter Lend`, done: { title: `${big} is out`, text: 'Now you can send it.' } })
    })
    function update() {
      parts.replaceChildren(chips(SHARES, draft.share, type.share))
      type.show()
      const problem = type.problem()
      send.show(problem ?? 'Cash has to stop earning before you can send it.', type.units() > 0n && !problem, !!problem)
    }
    update()
    return { back: true, title: 'Take cash out', body: [type.element, parts, send.problem], foot: send.foot, submit: send.submit, update, focus: type.input }
  }

  function stake({ chain = 'solana', way }) {
    const ether = chain === 'ethereum'
    const leaving = ether && way === 'leave'
    const facts = () => app.staking[chain]
    const title = leaving ? 'Unstake stETH' : ether ? 'Stake Ethereum' : 'Stake Solana'
    if (!facts()) return { back: true, title, body: [note('Open Spectra on your phone to load staking.', 'center')] }
    const draft = (app.drafts[`stake ${chain} ${leaving}`] ??= { ...fresh(undefined), money: false, way: ether ? 'stake' : facts().liquid ? 'liquid' : 'native' })
    const coin = () => app.coin(leaving ? facts().token : ether ? 'ETH' : 'SOL')
    if (!coin()) return { back: true, title, body: [note('You have nothing to stake yet.', 'center')] }
    const type = entry(draft, { coin, room: () => BigInt(leaving ? facts().held : facts().free), whole: () => BigInt(coin().amount), onchange: () => update() })
    const [parts, ways, mine] = [div(''), div('ways'), div('mine')]
    const yearly = () => (ether ? facts().yearly : draft.way === 'native' ? facts().nativeYearly : facts().liquidYearly)
    const send = action(() => {
      const words = type.worded()
      const goal = leaving ? 'from Lido' : ether ? 'with Lido' : draft.way === 'native' ? 'with a validator' : 'for JitoSOL'
      return app.start('stake', { chain, way: leaving ? 'leave' : draft.way, amount: type.max() ? 'max' : String(type.units()) }, {
        mark: seen(coin()),
        big: type.max() ? words.big : count(type.units(), coin()),
        small: `${leaving ? 'Unstake' : 'Stake'} ${goal}`,
        action: leaving ? 'Hold to unstake' : 'Hold to stake',
        only: `${words.exact} ${goal}`,
        done: { title: leaving ? 'Started unstaking' : `${type.max() ? coin().symbol : count(type.units(), coin())} staked`, text: goal[0].toUpperCase() + goal.slice(1) },
      })
    })
    const choice = (name, words, value, picture, pick) => make('button', { class: 'way', type: 'button', 'aria-pressed': String(draft.way === pick), onclick: () => {
      draft.way = pick
      update()
    } }, span('disc', icon(picture, 20)), span('name', make('b', {}, name), make('small', {}, words)), typeof value === 'number' && make('b', { class: 'rate' }, `${value.toFixed(1)}%`))
    const release = (one) => button('small', async ({ currentTarget }) => {
      currentTarget.disabled = true
      const taking = one.action === 'withdraw'
      const big = count(one.amount, ether ? { decimals: 18, symbol: 'ETH' } : { decimals: 9, symbol: 'SOL' })
      const failed = await app.start('release', { chain, stake: one.id }, { mark: seen(app.coin(ether ? 'ETH' : 'SOL')), big, small: taking ? 'Withdraw to your wallet' : `Unstake from ${one.name ?? 'your validator'}`, action: taking ? 'Hold to withdraw' : 'Hold to unstake', only: `${big} ${taking ? 'to your wallet' : 'to unstake'}`, done: { title: taking ? `+${big}` : 'Started unstaking', text: taking ? 'Back in your wallet' : 'You can withdraw it when this epoch ends.' } })
      if (failed) send.show(failed, false, true)
      currentTarget.disabled = false
    }, one.action === 'withdraw' ? 'Withdraw' : 'Unstake')
    function update() {
      parts.replaceChildren(chips(SHARES, draft.share, type.share))
      ways.replaceChildren(...(ether ? [] : [facts().liquid && choice('JitoSOL', 'Sell or send it anytime', facts().liquidYearly, 'drop', 'liquid'), choice('Native', 'About 2 days to get back', facts().nativeYearly, 'lock', 'native')].filter(Boolean)))
      mine.replaceChildren(...(facts().stakes.length ? [make('h2', { class: 'part' }, 'Your stakes'), ...facts().stakes.map((one) => div('line still', face(coin(), 40), span('name', make('b', {}, ether ? `${shown(one.amount, 18)} ETH` : `${shown(one.amount, 9)} SOL`), make('small', {}, { withdraw: 'Ready to withdraw', wait: 'Unstaking', unstake: one.state === 'activating' ? 'Starts earning soon' : one.name ?? 'Earning' }[one.action])), one.action !== 'wait' && release(one)))] : []))
      type.show()
      const value = type.units() ?? 0n
      const small = !leaving && !ether && draft.way === 'native' && facts().least && value > 0n && value < BigInt(facts().least)
      const problem = type.problem() ?? (small ? `A validator stake has to be at least ${count(facts().least, coin())}.` : null)
      const gain = yearly() && value > 0n ? (Number(plain(value, coin().decimals)) * yearly()) / 100 : null
      send.show(problem ?? (leaving ? 'It waits in Lido’s queue, then you withdraw it here.' : gain ? `About ${Number(gain.toPrecision(2))} ${ether ? 'ETH' : 'SOL'} a year at today’s rate` : null), value > 0n && !problem, !!problem)
    }
    update()
    const token = ether ? facts().token : app.coins().find((one) => one.symbol === 'JitoSOL' && one.trusted)?.id
    return { back: true, title, body: [type.element, parts, ways, send.problem, !app.tab && mine], foot: app.tab ? [...send.foot, mine] : send.foot, submit: send.submit, update, focus: type.input, right: app.tab && app.market(token && app.coin(token) ? token : coin().id, app.about) }
  }

  function pick({ use }, signal) {
    const done = (coin) => {
      if (!coin.cash) app.met.set(coin.id, coin)
      const id = coin.cash ? 'cash' : coin.id
      app.back()
      if (use === 'send') app.swap('send', { id })
      else if (use === 'add') app.swap('add', { id })
      else app.swap('swap', { [use]: id })
    }
    const line = (coin) => coinLine(coin, { act: () => done(coin) })
    const cash = use === 'send' ? app.idleCoin() : app.cashCoin()
    if (use !== 'to') {
      const coins = use === 'send' ? app.owned() : spendable()
      return { back: true, title: { send: 'What do you send?', add: 'What do you sell?', from: 'What do you pay with?' }[use], body: [use !== 'add' && cash && cash.amount !== '0' && coinLine(cash, { under: 'Dollars', change: null, act: () => done(cash) }), ...coins.map(line)] }
    }
    const list = div('')
    const find = app.results(list, signal, done)
    const input = field({ id: 'token', hint: 'Name or token address', value: '', ontype: find })
    find('')
    return { back: true, title: 'What do you get?', update() {}, focus: input.input, body: [input.element, div('next'), app.cash && coinLine({ name: 'Cash', cash: true, amount: '0', decimals: 6 }, { under: 'Dollars', act: () => done({ cash: true }) }), app.coin('SOL') && line(app.coin('SOL')), list] }
  }

  function wait() {
    const about = app.sending?.about ?? { mark: { symbol: 'S' }, big: 'Your request', small: '', action: 'Hold to confirm' }
    const title = make('h1', {})
    const words = make('p', { class: 'lead' })
    const check = () => (about.only ? [`${about.action} only if it shows `, make('b', {}, whole(about.only)), `${about.ending ? `, ending ${about.ending}` : ''}.`, app.tab && ' If anything is different, don’t approve it.'].filter(Boolean) : ['Check the details before you approve it.'])
    let shown
    const update = () => {
      const one = app.now.asks.find(({ id }) => id === app.sending?.id)
      const alone = app.now.guard?.mode === 'touch' && ['send', 'swap', 'pay'].includes(one?.kind)
      const next = one?.touch ?? (alone ? 'alone' : 'phone')
      if (next === shown || !one && shown) return
      shown = next
      title.textContent = { touch: 'Use Touch ID', password: 'Enter your Mac password' }[next] ?? 'Open Spectra on your phone'
      words.replaceChildren(...(next === 'touch' || next === 'password' ? [`Approve only if you want to ${{ send: 'send', swap: 'get' }[one.kind] ?? 'approve'} `, make('b', {}, whole(about.only ?? about.big)), '.'] : next === 'alone' ? [`It goes through by itself while Spectra is open, up to $${app.now.guard.limit} a day. Above that you approve it there.`] : check()))
    }
    update()
    return { update, full: div('wait', handset(about, app.tab ? 286 : 164), div('says', title, words, button('side', app.cancel, 'Cancel'))) }
  }

  function done({ answer, about }) {
    const { error } = answer
    const title = error ? (error.code === 4001 ? 'Not approved' : 'Nothing was sent') : answer.sent ? about?.done?.title ?? 'Done' : 'Still sending'
    const text = error ? (error.code === 4001 ? 'Nothing left your wallet.' : error.message) : answer.sent ? about?.done?.text ?? 'It left your wallet.' : 'The network hasn’t confirmed it yet. Check Activity before you try again.'
    return {
      update() {},
      full: div(`over${error ? ' bad' : ''}`, div('flood'), span('medal', icon(error ? 'bad' : answer.sent ? 'done' : 'phone', 70, 2.6)), make('h1', {}, title), note(text, 'lead center'), div('pair', error ? button('side', () => app.back(), 'Back') : button('side', () => app.go('activity'), 'Details'), button('main', () => app.go('home'), 'Done'))),
    }
  }

  return { send, swap, add, out, stake, pick, wait, done }
}
