import assert from 'node:assert/strict'
import { phone } from './phone.mjs'
import { openSafari, sleep } from './shell.mjs'

const [shell, extension, shots, relay = 'http://127.0.0.1:8787'] = process.argv.slice(2)
const safari = await openSafari(shell, extension, shots)
const { js, text, until, popup, press, shot, page, events, tell, say } = safari
const step = (words) => console.log('ok', words)
const me = '0xCc6685420EB55C8861C89076031a597dCac67Cfd'
const sol = 'EBc5GzGxwaBUMsZvNA3Jd6v2nTcpGkQxF6wnkXtNMApd'
const coins = [
  { id: 'SOL', chain: 'solana', symbol: 'SOL', name: 'Solana', amount: '12500000000', decimals: 9, trusted: true, price: 142.1, change: 3.4, value: 1776.25 },
  { id: 'ETH', chain: 'ethereum', symbol: 'ETH', name: 'Ethereum', amount: '412000000000000000', decimals: 18, trusted: true, price: 3100, change: -1.2, value: 1277.2 },
  { id: 'BTC', chain: 'bitcoin', symbol: 'BTC', name: 'Bitcoin', amount: '1034500', decimals: 8, trusted: true, price: 98_000, change: 0.8, value: 1013.81 },
  { id: 'USDC', chain: 'solana', symbol: 'USDC', name: 'USD Coin', amount: '240500000', decimals: 6, trusted: true, price: 1, change: 0, value: 240.5 },
  { id: 'fake', chain: 'solana', symbol: 'SOL', name: '<img src=x onerror=alert(1)>', amount: '5', decimals: 0, trusted: false },
]
const store = 'https://pay.example.com/pay/pay_Pb2EPP17fpJLlrHLFncqJlWW'
const plain = '<!doctype html><title>Shop</title><style>body{background:#f4f4f6;font:16px system-ui;padding:60px}</style><h1>Umbra, the full game</h1><p>14.00 EUR</p>'

try {
  await popup()
  const code = await js('return (await browser.runtime.sendMessage({ type: "view" })).code', 'popup')
  const mine = phone(code, relay)
  await mine.connect()
  mine.say({ type: 'hello', device: 'vivo X200', network: 'main', nick: 'adix', accounts: { solana: sol, ethereum: me } })
  assert.equal((await mine.next('hello')).name, 'Safari on this Mac')
  mine.say({ type: 'wallet', at: Math.floor(Date.now() / 1000), nick: 'adix', total: 4307.76, coins })
  await until(async () => (await text()).includes('$4,307.76'), 'the balance')
  assert.equal(await js('return document.querySelectorAll("img[src=x]").length', 'popup'), 0)
  await shot('r1', 'popup')
  step('a coin with code in its name stays text')

  const old = mine.envelope({ type: 'wallet', at: 1, total: 1, coins: [] })
  mine.post(old)
  await until(async () => (await text()).includes('$1.00'), 'the small balance')
  mine.say({ type: 'wallet', at: Math.floor(Date.now() / 1000), nick: 'adix', total: 4307.76, coins })
  await until(async () => (await text()).includes('$4,307.76'), 'the balance again')
  mine.post(old, 'again')
  mine.post(JSON.stringify({ n: 99, box: 'AAAA' }), 'junk')
  mine.post('not json', 'junk2')
  await sleep(600)
  assert.ok((await text()).includes('$4,307.76'))
  step('repeated and broken letters change nothing')

  tell({ do: 'close' })
  await page('https://app.example.com/', plain)
  await until(() => js('return !!window.ethereum'), 'the provider')
  assert.equal(await js('return ethereum.chainId'), '0x1')
  await js('window.got = ethereum.request({ method: "eth_requestAccounts" }).catch((e) => e.code); return 1')
  const asked = await mine.next('ask')
  assert.equal(asked.origin, 'https://app.example.com')
  assert.equal(asked.title, 'Shop')
  await sleep(500)
  await shot('r2')
  await sleep(Number(process.env.SILENCE ?? 40_000))
  mine.say({ type: 'answer', id: asked.id, accounts: { ethereum: me } })
  assert.deepEqual(await js('return await got'), [me])
  step('an answer after a long silence still arrives')

  await js(`window.got = ethereum.request({ method: "personal_sign", params: ["0x6869", "${me}"] }).catch((e) => e.code); return 1`)
  const signing = await mine.next('ask')
  await page('https://other.example.com/', plain)
  assert.equal((await mine.next('cancel')).id, signing.id)
  step('leaving the page takes the request back')

  await page('https://uniswap-claim.example.net/'.replace('uniswap-claim.example.net', 'uniswap-claim.net'), plain)
  await until(() => js('return !!window.ethereum'), 'the provider')
  assert.equal(await js('return await ethereum.request({ method: "eth_requestAccounts" }).catch((e) => e.code)'), 4001)
  assert.ok(events.some((one) => one.opens?.includes('kind=similar') && one.opens.includes('real=uniswap.org')))
  assert.equal(mine.heard.filter((one) => one.type === 'ask').length, 0)
  step('a lookalike site never reaches the phone')

  await page(store, plain)
  await sleep(900)
  await shot('r3')
  await say({ do: 'click', x: 846, y: 53 })
  const pay = await mine.next('ask')
  assert.equal(pay.kind, 'pay')
  assert.equal(pay.link, store)
  assert.equal(pay.origin, undefined)
  await sleep(300)
  await shot('r4')
  mine.say({ type: 'answer', id: pay.id, sent: true })
  await sleep(1800)
  await shot('r5')
  step('a store payment goes to the phone')

  assert.equal(await js('return await ethereum.request({ method: "eth_blockNumber" }).then((n) => /^0x/.test(n), (e) => e.message)'), true)
  step('a site can read Ethereum')

  await popup()
  mine.say({ type: 'forget' })
  await until(async () => (await text()).includes('Scan with your phone'), 'the code')
  step('the phone can disconnect the Mac')
  assert.deepEqual((await say({ do: 'errors' })).errors, [])
} catch (error) {
  console.log('FAILED', error.message)
  process.exitCode = 1
} finally {
  safari.close()
  process.exit()
}
