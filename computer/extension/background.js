import { NAME, NETWORKS, RELAY, STORES } from './config.js'
import { createCode, finish, open, seal } from './lib/link.js'
import { Post } from './lib/post.js'
import { Refused, ethereum, keyed, shape, solana } from './lib/requests.js'
import { bare, listed, lookalike } from './lib/scams.js'
import { load, save } from './lib/store.js'

const api = globalThis.browser ?? globalThis.chrome
const HOME = api.runtime.getURL('')
const LIFE = 300
const FORGET = 86_400
const MOST_ASKS = 8
const MOST_FROM_SITE = 3
const MOST_SITES = 200
const CODE_LIFE = 600
const MOST_LINES = 80
const OWN = { send: ['coin', 'to', 'amount'], swap: ['from', 'to', 'amount', 'slippage'], cash: ['move', 'coin', 'amount'], stake: ['chain', 'way', 'amount'], release: ['chain', 'stake'] }
const TOUCHED = new Set(['connect', 'send', 'swap', 'pay'])
const MODES = new Set(['phone', 'touch', 'both'])
const LIMITS = [20, 50, 100, 250]
const LOCKS_AFTER = 600
const CALM = 5
const PAY = /^\/(pay\/pay_[0-9A-Za-z]{24}|l\/lnk_[0-9A-Za-z]{24})\/?$/

let state
let post
let online = false
let lists
let queue = Promise.resolve()
let watching = 0
const warned = new Map()
const cancelled = new Map()
let touching = Promise.resolve()
let sensor

const now = () => Math.floor(Date.now() / 1000)

const turn = (work) => {
  const done = queue.then(work)
  queue = done.catch(() => {})
  return done
}

const ready = () => (state ??= (async () => {
  const [link, code, wallet, activity, sites, asks, fine, lock] = await Promise.all(['link', 'code', 'wallet', 'activity', 'sites', 'asks', 'fine', 'lock'].map(load))
  for (const one of Object.values(asks ?? {})) {
    if (!one.touch || one.answer) continue
    one.answer = { error: { code: -32000, message: 'This request is gone. Try again.' } }
    one.done = now()
  }
  return { link, code, wallet, activity, sites: sites ?? {}, asks: asks ?? {}, fine: fine ?? [], lock }
})())

async function native(body) {
  try {
    const answer = await api.runtime.sendNativeMessage('pl.adixlink.spectra', body)
    return answer && typeof answer === 'object' ? answer : { error: 'failed' }
  } catch {
    return { error: 'failed' }
  }
}

async function reader() {
  if (sensor && now() - sensor.at < 30) return sensor.way
  const { way } = await Promise.race([native({ do: 'look' }), new Promise((done) => setTimeout(done, 3000, {}))])
  sensor = { way: way === 'touch' || way === 'password' ? way : 'none', at: now() }
  return sensor.way
}

const finger = (way) => (way === 'password' ? 'your Mac password' : 'Touch ID')
const guard = (all) => (all.wallet?.guard && MODES.has(all.wallet.guard.mode) ? all.wallet.guard : { mode: 'phone', limit: 50 })
const needsTouch = (all, kind) => kind !== 'guard' && (guard(all).mode === 'both' || guard(all).mode === 'touch' && TOUCHED.has(kind) && !!all.link.touch)
const locked = (all) => !!all.lock?.on && now() - all.lock.seen > LOCKS_AFTER

const network = (all) => NETWORKS[all.link?.test ? 'test' : 'main']

function badge(all) {
  const count = Object.values(all.asks).filter((ask) => !ask.answer).length
  api.action.setBadgeBackgroundColor?.({ color: '#8c62f0' })
  api.action.setBadgeText({ text: count ? String(count) : '' })
}

function line(all) {
  const channel = all.link?.channel ?? all.code?.channel
  if (!channel || !RELAY) return undefined
  if (post?.channel !== channel) {
    post?.stop()
    online = false
    post = new Post(RELAY, channel, (body) => turn(() => heard(channel, body)), (_, peer) => {
      online = peer
      tell()
    })
  }
  return post
}

const tell = () => watching > 0 && api.runtime.sendMessage({ type: 'changed' }).catch(() => {})

async function say(all, id, body, life = LIFE) {
  const sealed = await seal(all.link, body)
  await save('link', all.link)
  line(all).send(id, sealed, life).catch(() => {})
}

async function heard(channel, text) {
  const all = await ready()
  if (all.code?.channel === channel) return paired(all, text)
  if (all.link?.channel !== channel) return
  const body = await open(all.link, text)
  if (!body) return
  await save('link', all.link)
  if (body.type === 'wallet') await keepWallet(all, body)
  else if (body.type === 'activity') await keepActivity(all, body)
  else if (body.type === 'answer') await answered(all, body)
  else if (body.type === 'leave') await leave(all, String(body.origin), false)
  else if (body.type === 'forget') await reset(all)
  tell()
}

async function paired(all, text) {
  const done = await finish(all.code, text)
  if (done?.body?.type !== 'hello' || (done.body.network === 'test') !== all.code.test) return
  all.link = { ...done.link, test: all.code.test, device: String(done.body.device ?? 'Your phone').slice(0, 40), nick: done.body.nick, accounts: done.body.accounts ?? {} }
  all.code = undefined
  all.wallet = undefined
  all.activity = undefined
  all.sites = {}
  all.asks = {}
  await Promise.all([save('link', all.link), save('code'), save('wallet'), save('activity'), save('sites', {}), save('asks', {})])
  await say(all, 'hello', { type: 'hello', name: NAME })
  tell()
}

async function keepWallet(all, { at, nick, total, coins, accounts, slippage, cash, staking, guard }) {
  if (!Array.isArray(coins)) return
  all.wallet = { at, nick, total, coins, accounts, slippage, cash, staking, guard }
  await save('wallet', all.wallet)
}

async function keepActivity(all, { list }) {
  if (!Array.isArray(list)) return
  all.activity = list.slice(0, MOST_LINES)
  await save('activity', all.activity)
}

async function reset(all) {
  const sites = Object.keys(all.sites)
  Object.assign(all, { link: undefined, code: undefined, wallet: undefined, activity: undefined, sites: {}, asks: {}, lock: undefined })
  await Promise.all([save('lock'), save('link'), save('code'), save('wallet'), save('activity'), save('sites', {}), save('asks', {})])
  badge(all)
  sites.forEach(left)
}

async function answered(all, body) {
  const ask = all.asks[body.id]
  if (!ask || ask.answer) {
    const [origin] = Object.entries(all.sites).find(([, site]) => site.by === body.id) ?? []
    if (origin && body.error) await leave(all, origin, false)
    return
  }
  ask.answer = await result(all, ask, body)
  ask.done = now()
  delete ask.next
  await save('asks', all.asks)
  badge(all)
}

async function result(all, ask, body) {
  if (body.error) {
    const code = Number.isInteger(body.error.code) ? body.error.code : -32603
    if (code === 4100 && all.sites[ask.origin]) await leave(all, ask.origin, false)
    return { error: { code, message: String(body.error.message ?? 'Spectra couldn’t do this.').slice(0, 300) } }
  }
  if (ask.kind === 'guard') {
    all.link.touch = ask.next
    if (all.wallet && body.guard) all.wallet.guard = body.guard
    await Promise.all([save('link', all.link), save('wallet', all.wallet)])
    return { changed: true }
  }
  if (ask.kind === 'connect') {
    const accounts = body.accounts ?? {}
    const site = all.sites[ask.origin] ?? { since: now(), accounts: {} }
    site.accounts = { ...site.accounts, ...accounts }
    all.sites = Object.fromEntries([...Object.entries(all.sites).filter(([origin]) => origin !== ask.origin), [ask.origin, site]].slice(-MOST_SITES))
    await save('sites', all.sites)
    if (ask.shape === 'solana') return accounts.solana ? { result: keyed(accounts.solana) } : { error: { code: 4001, message: 'Spectra has no Solana account to share.' } }
    return accounts.ethereum ? { result: shape[ask.shape](accounts) } : { error: { code: 4001, message: 'Spectra has no Ethereum account to share.' } }
  }
  if (ask.kind.startsWith('ethereum.')) return { result: body.result }
  if (OWN[ask.kind] || ask.kind === 'pay') return { sent: body.sent === true, hash: body.hash }
  return { result: { signed: body.signed, signatures: body.signatures } }
}

function reason({ kind, origin, link, about }) {
  const host = (origin || link) && new URL(origin || link).host.slice(0, 60)
  if (kind === 'connect') return `connect your wallet to ${host}`
  if (kind === 'pay') return `pay on ${host}`
  if (kind === 'guard') return 'approve requests from this Mac'
  if (origin) return `pass a request from ${host} to your phone`
  const what = typeof about?.only === 'string' ? about.only.slice(0, 90) : 'this'
  return kind === 'send' ? `send ${what}` : kind === 'swap' ? `swap to get ${what}` : `ask your phone for ${what}`
}

function prove(id, letter, words, key) {
  const work = touching.then(async () => {
    const all = await ready()
    const waiting = () => all.asks[id] && !all.asks[id].answer
    if (!waiting()) return
    const text = JSON.stringify({ ...letter, at: now() })
    const told = key ? await native({ do: 'sign', key, text: `Spectra Touch v1|${all.link.channel}|${text}`, reason: words }) : { error: 'failed' }
    const way = await reader()
    await turn(async () => {
      if (!waiting() || !all.link) return
      const one = all.asks[id]
      delete one.touch
      one.at = now()
      if (told.proof) {
        const alone = letter.kind === 'connect' && guard(all).mode === 'touch'
        if (alone) {
          const mine = { ...all.link.accounts, ...all.wallet?.accounts }
          one.answer = await result(all, one, { accounts: Object.fromEntries(letter.chains.filter((chain) => mine[chain]).map((chain) => [chain, mine[chain]])) })
          one.done = now()
          all.sites[one.origin].by = id
          await save('sites', all.sites)
          badge(all)
        }
        await say(all, id, { type: 'touch', ask: text, proof: told.proof }, alone ? FORGET : LIFE)
      }
      else if (told.error !== 'cancelled' && letter.kind !== 'guard' && guard(all).mode === 'touch') await say(all, id, letter)
      else {
        if (one.origin) cancelled.set(one.origin, now())
        one.answer = { error: told.error === 'cancelled' ? { code: 4001, message: 'You rejected this request.' } : { code: -32000, message: `${way === 'password' ? 'Your Mac password' : 'Touch ID'} didn’t work. If you changed your fingerprints, choose it again in Spectra’s settings.` } }
        one.done = now()
        delete one.next
        badge(all)
      }
      await save('asks', all.asks)
      tell()
    })
  })
  touching = work.catch(() => {})
}

async function ask(all, { origin, title, tab, shape: wanted, about, next, ...body }) {
  if (!all.link) throw new Refused(4100, 'Connect Spectra to your phone first.')
  prune(all)
  const open = Object.values(all.asks).filter((one) => !one.answer)
  if (open.length >= MOST_ASKS || origin && open.filter((one) => one.origin === origin).length >= MOST_FROM_SITE) throw new Refused(-32005, 'Too many requests are waiting in Spectra.')
  const same = body.kind === 'connect' && Object.entries(all.asks).find(([, one]) => !one.answer && one.kind === 'connect' && one.origin === origin && one.shape === wanted && one.tab === tab)
  if (same) return { wait: same[0] }
  const touch = next ? true : needsTouch(all, body.kind)
  if (touch && origin) {
    if (now() - (cancelled.get(origin) ?? 0) < CALM) throw new Refused(4001, 'You rejected this request.')
    const here = await api.tabs.get(tab).catch(() => null)
    if (here?.active === false) throw new Refused(4001, 'Open this tab to use your wallet.')
  }
  const id = crypto.randomUUID()
  const letter = { type: 'ask', id, at: now(), origin, title, ...body }
  all.asks[id] = { at: now(), kind: body.kind, origin, tab, shape: wanted, about, next, ...(touch ? { touch: await reader() } : {}) }
  await save('asks', all.asks)
  badge(all)
  if (touch) prove(id, letter, reason({ ...body, origin, about }), next?.key ?? all.link.touch?.key)
  else await say(all, id, letter)
  tell()
  return { wait: id, now: all.asks[id].touch ?? 'phone' }
}

function prune(all) {
  for (const [id, one] of Object.entries(all.asks)) {
    if (one.answer ? now() - one.done > LIFE : now() - one.at > LIFE * 2) delete all.asks[id]
  }
}

async function withdraw(all, ids) {
  for (const id of ids) {
    const one = all.asks[id]
    if (!one) continue
    delete all.asks[id]
    if (!one.answer) {
      post?.forget(id)
      if (all.link && !one.touch) await say(all, `c.${id}`, { type: 'cancel', id })
    }
  }
  await save('asks', all.asks)
  badge(all)
  rest(all)
}

async function collect(all, ids, mine) {
  const out = {}
  let old = false
  for (const id of ids) {
    const one = all.asks[id]
    if (one && !mine(one)) continue
    if (!one) out[id] = { gone: true, error: { code: -32000, message: 'This request is gone. Try again.' } }
    else if (one.answer) {
      out[id] = one.answer
      delete all.asks[id]
      old = true
    } else if (now() - one.at > LIFE) {
      out[id] = { error: { code: -32000, message: 'Your phone didn’t answer in time.' } }
      await withdraw(all, [id])
    }
  }
  if (old) await save('asks', all.asks)
  if (ids.length) out.now = ids.map((id) => all.asks[id]?.touch).find(Boolean) ?? 'phone'
  if (Object.values(all.asks).some((one) => !one.answer)) line(all)?.start()
  else rest(all)
  return out
}

function rest(all) {
  if (watching > 0 || Object.values(all.asks).some((one) => !one.answer)) return
  if (post && !post.outbox.size) post.stop()
}

async function left(origin) {
  const tabs = await api.tabs.query({}).catch(() => [])
  for (const tab of tabs) if (tab.id !== undefined) api.tabs.sendMessage(tab.id, { type: 'left', origin }, { frameId: 0 }).catch(() => {})
}

async function leave(all, origin, tellPhone = true) {
  if (!all.sites[origin]) return
  delete all.sites[origin]
  await save('sites', all.sites)
  if (tellPhone && all.link) await say(all, `l.${origin}`.slice(0, 64), { type: 'leave', origin }, FORGET)
  left(origin)
}

const scams = () => (lists ??= Promise.all(['scams', 'fine'].map(async (name) => new Set((await (await fetch(api.runtime.getURL(`data/${name}.txt`))).text()).split('\n')))).catch((error) => {
  lists = undefined
  throw error
}))

async function risk(all, host) {
  if (all.fine.includes(bare(host))) return null
  const [bad, fine] = await scams()
  if (listed(host, bad, fine)) return { kind: 'listed' }
  const real = lookalike(host)
  return real && ![...bare(host).split('.').map((_, at, parts) => parts.slice(at).join('.'))].some((name) => fine.has(name)) ? { kind: 'similar', real } : null
}

const warning = (kind, address, real) => api.runtime.getURL('warn.html') + '#' + new URLSearchParams({ kind, address, ...(real ? { real } : {}) })

async function read(all, { method, params }) {
  for (const node of network(all).nodes) {
    try {
      const answer = await fetch(node, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ jsonrpc: '2.0', id: 1, method, params }), credentials: 'omit', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15_000) })
      const body = await answer.json()
      if (body.error) {
        if (body.error.code === 3 || body.error.data !== undefined || body.error.code === -32602) return { error: { code: body.error.code, message: String(body.error.message).slice(0, 300) } }
        continue
      }
      if ('result' in body) return { result: body.result }
    } catch {}
  }
  throw new Refused(-32603, 'Ethereum doesn’t answer right now. Try again in a moment.')
}

async function called(all, { body, title }, page, tab) {
  const { origin, host } = page
  if (body?.method === 'setup') return { result: all.link ? { solana: network(all).solana, ethereum: network(all).ethereum } : null }
  if (!all.link) throw new Refused(4100, 'Connect Spectra to your phone first.')
  const site = all.sites[origin]
  const wanted = body.method === 'ethereum' ? ethereum(body.name, body.params, site, network(all).ethereum) : solana(body, site, network(all).solana)
  if (wanted.read) return { read: wanted.read }
  if (wanted.leave) await leave(all, origin)
  if ('result' in wanted) return { result: wanted.result }
  const danger = await risk(all, host)
  if (danger) {
    if (now() - (warned.get(host) ?? 0) > 30) {
      warned.set(host, now())
      api.tabs.create({ url: warning(danger.kind, page.href, danger.real) }).catch(() => {})
    }
    throw new Refused(4001, 'Spectra stopped this. The site looks fake.')
  }
  if (wanted.connect) return ask(all, { kind: 'connect', chains: wanted.connect, shape: wanted.shape, origin, title, tab })
  return ask(all, { ...wanted.ask, origin, title, tab })
}

function store(address) {
  const page = new URL(address)
  return page.protocol === 'https:' && !page.username && STORES.includes(page.host) && PAY.test(page.pathname) ? page.origin + page.pathname.replace(/\/$/, '') : null
}

async function fromPage(body, sender) {
  const page = new URL(sender.url)
  const tab = sender.tab?.id
  if (sender.frameId || page.protocol !== 'https:' || tab === undefined) return undefined
  const all = await ready()
  const mine = (one) => one.tab === tab && (one.origin ?? one.from) === page.origin
  const ids = Array.isArray(body.asks) ? body.asks.map(String).slice(0, 20) : []
  switch (body.type) {
    case 'visit': {
      const danger = await risk(all, page.host)
      if (danger?.kind === 'listed') api.tabs.update(tab, { url: warning('listed', page.href) }).catch(() => {})
      return { pay: !!all.link && !!store(page.href) }
    }
    case 'call': {
      const told = await turn(() => called(all, body, page, tab))
      return told.read ? read(all, told.read) : told
    }
    case 'pay': {
      const link = store(page.href)
      if (!link) return undefined
      return turn(async () => {
        const told = await ask(all, { kind: 'pay', link, tab })
        all.asks[told.wait].from = page.origin
        await save('asks', all.asks)
        return told
      })
    }
    case 'check': return turn(() => collect(all, ids, mine))
    case 'cancel': return turn(() => withdraw(all, ids.filter((id) => all.asks[id] && mine(all.asks[id]))))
  }
}

const view = async (all) => locked(all) ? { set: true, locked: true, device: all.link?.device, way: await reader(), sites: [], asks: [] } : {
  set: !!RELAY,
  way: await reader(),
  lock: !!all.lock?.on,
  guard: all.wallet?.guard && guard(all),
  code: all.link ? undefined : all.code?.code,
  test: all.link?.test ?? all.code?.test ?? false,
  device: all.link?.device,
  nick: all.wallet?.nick ?? all.link?.nick,
  accounts: { ...all.link?.accounts, ...all.wallet?.accounts },
  wallet: all.wallet,
  activity: all.activity,
  online,
  sites: Object.keys(all.sites).reverse(),
  own: Object.entries(all.asks).filter(([, one]) => OWN[one.kind]).map(([id, one]) => ({ id, about: one.about })).at(-1),
  asks: Object.entries(all.asks).filter(([, one]) => !one.answer).map(([id, { kind, origin, at, touch }]) => ({ id, kind, origin, at, touch })),
}

async function choose({ mode, limit }) {
  if (!MODES.has(mode) || !LIMITS.includes(limit)) return undefined
  const made = mode === 'phone' ? undefined : await native({ do: 'make' })
  if (made && !made.key) return { error: { code: -32603, message: 'This Mac couldn’t set this up. Try again.' } }
  return turn(async () => {
    const all = await ready()
    if (Object.values(all.asks).some((one) => one.kind === 'guard' && !one.answer)) return { error: { code: -32005, message: 'Your phone already has a change to confirm.' } }
    return ask(all, { kind: 'guard', mode, limit: String(limit), ...(made ? { key: made.public, way: made.way, next: { key: made.key } } : {}) })
  })
}

async function lock(all, on) {
  const told = await native({ do: 'open', reason: on === undefined ? 'open your wallet' : on ? 'lock your wallet on this Mac' : 'stop locking your wallet' })
  if (told.open === true) {
    all.lock = { on: on ?? true, seen: now() }
    await save('lock', all.lock)
    tell()
  }
  return { ...await view(all), ...(told.open === true || told.error === 'cancelled' ? {} : { trouble: `${(await reader()) === 'password' ? 'Your Mac password' : 'Touch ID'} didn’t work. Try again.` }) }
}

async function used(all) {
  if (!all.lock?.on || locked(all)) return
  all.lock.seen = now()
  await save('lock', all.lock)
}

async function fromHome(body) {
  const all = await ready()
  if (body.type === 'unlock') return all.lock?.on ? lock(all) : view(all)
  if (locked(all)) return ['look', 'view'].includes(body.type) ? view(all) : { error: { code: -32603, message: 'Spectra is locked.' } }
  switch (body.type) {
    case 'used': return used(all)
    case 'lock': return typeof body.on === 'boolean' && (await reader()) !== 'none' ? lock(all, body.on) : view(all)
    case 'guard': return choose(body)
    case 'look':
      await used(all)
      return turn(async () => {
        const stale = !all.code || body.test !== undefined && all.code.test !== !!body.test || now() - all.code.made > CODE_LIFE
        if (!all.link && stale) {
          all.code = { ...await createCode(body.test === undefined ? !!all.code?.test : !!body.test), made: now() }
          await save('code', all.code)
        }
        line(all)?.start()
        return view(all)
      })
    case 'fresh': return turn(() => all.link && say(all, 'look', { type: 'look' }, 30))
    case 'view': return view(all)
    case 'own': return Object.hasOwn(OWN, body.kind) ? turn(() => ask(all, { kind: body.kind, about: body.about, ...Object.fromEntries(OWN[body.kind].flatMap((name) => (typeof body[name] === 'string' ? [[name, body[name].trim().slice(0, 200)]] : []))) })) : undefined
    case 'check': return turn(() => collect(all, body.asks, (one) => !!OWN[one.kind] || one.kind === 'guard'))
    case 'cancel': return turn(() => withdraw(all, body.asks))
    case 'leave': return turn(() => leave(all, String(body.origin)))
    case 'trust': return turn(async () => {
      all.fine = [...new Set([...all.fine, bare(new URL(body.address).host)])].slice(-MOST_SITES)
      await save('fine', all.fine)
    })
    case 'forget': return turn(async () => {
      const line = post
      const sealed = all.link && await seal(all.link, { type: 'forget' })
      const farewell = sealed && line?.send('forget', sealed, FORGET)
      await reset(all)
      if (farewell) await Promise.race([farewell.catch(() => {}), new Promise((done) => setTimeout(done, 4000))])
      line?.stop()
      post = undefined
    })
  }
}

api.runtime.onMessage.addListener((body, sender, respond) => {
  if (typeof body?.type !== 'string' || body.type === 'changed') return undefined
  const home = sender.url?.startsWith(HOME)
  Promise.resolve(home ? fromHome(body) : sender.url ? fromPage(body, sender) : undefined).then(
    (answer) => respond(answer ?? {}),
    (error) => respond({ error: { code: error instanceof Refused ? error.code : -32603, message: error instanceof Refused ? error.message : 'Spectra couldn’t do this. Try again.' } }),
  )
  return true
})

api.runtime.onConnect.addListener((port) => {
  if (port.name !== 'home' || !port.sender?.url?.startsWith(HOME)) return
  watching += 1
  port.onDisconnect.addListener(() => {
    watching -= 1
    ready().then((all) => setTimeout(() => rest(all), 2000))
  })
})
