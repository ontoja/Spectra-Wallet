import assert from 'node:assert/strict'
import { phone } from './phone.mjs'
import { openSafari, sleep } from './shell.mjs'
import { spend } from '../../extension/lib/money.js'
import { quote } from '../../extension/lib/market.js'

const [shell, extension, shots, relay = 'http://127.0.0.1:8787'] = process.argv.slice(2)
const safari = await openSafari(shell, extension, shots)
const { js, text, until, popup, press, shot, say } = safari
const step = (words) => console.log('ok', words)
const now = () => Math.floor(Date.now() / 1000)
const ether = '0xCc6685420EB55C8861C89076031a597dCac67Cfd'
const sol = 'EBc5GzGxwaBUMsZvNA3Jd6v2nTcpGkQxF6wnkXtNMApd'
const friend = '9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM'
const USDC = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
const LENT = '9BEcn9aPEmhSPbPQeFGjidRiEKki46fVQDyPpSQXPA2D'
const JITO = 'J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn'
const JUP = 'JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN'
const STETH = '0xae7ab96520de3a18e5e111b5eaab095312d7fe84'
const price = Number((await quote({ from: 'SOL', to: USDC, amount: 10n ** 9n, owner: sol }, AbortSignal.timeout(15_000))).gets) / 1e6
const coins = [
  { id: 'SOL', chain: 'solana', symbol: 'SOL', name: 'Solana', amount: '12500000000', free: '12494000000', decimals: 9, trusted: true, price, change: 3.4, value: 12.5 * price },
  { id: 'ETH', chain: 'ethereum', symbol: 'ETH', name: 'Ethereum', amount: '412000000000000000', decimals: 18, trusted: true, price: 3100, change: -1.2, value: 1277.2 },
  { id: 'BTC', chain: 'bitcoin', symbol: 'BTC', name: 'Bitcoin', amount: '1034500', decimals: 8, trusted: true, price: 98_000, change: 0.8, value: 1013.81 },
  { id: 'LTC', chain: 'litecoin', symbol: 'LTC', name: 'Litecoin', amount: '0', decimals: 8, trusted: true, price: 100, change: 0.2, value: 0 },
  { id: JITO, chain: 'solana', symbol: 'JitoSOL', name: 'Jito Staked SOL', amount: '1000000000', free: '1000000000', decimals: 9, trusted: true, price: 1.27 * price, change: 3.1, value: 1.27 * price },
  { id: STETH, chain: 'ethereum', symbol: 'stETH', name: 'Lido Staked Ether', amount: '100000000000000000', decimals: 18, trusted: true, price: 3098, change: -1.1, value: 309.8 },
  { id: USDC, chain: 'solana', symbol: 'USDC', name: 'USD Coin', amount: '40500000', free: '40500000', decimals: 6, trusted: true, price: 1, change: 0, value: 40.5 },
  { id: LENT, chain: 'solana', symbol: 'jlUSDC', name: 'Jupiter Lend USDC', amount: '190000000', free: '190000000', decimals: 6, trusted: true, price: 1.05, change: 0, value: 200 },
  { id: 'fake', chain: 'solana', symbol: 'SOL', name: '<img src=x onerror=alert(1)>', amount: '5', free: '5', decimals: 0, trusted: false },
]
const part = (id, symbol, amount, decimals, dollars) => ({ id, symbol, name: symbol, trusted: true, amount, decimals, dollars: String(Math.round(dollars * 1e6)) })
const wallet = () => ({
  type: 'wallet', at: now(), nick: '@adix', total: 4793.56, coins, accounts: { solana: sol, ethereum: ether, bitcoin: 'bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4', litecoin: 'ltc1qw508d6qejxtdg4y5r3zarvary0c5xw7kgmn4n9' },
  cash: { total: '240500000', idle: '40500000', earning: '200000000', dollars: USDC, lent: LENT, yearly: 6.2, earned: '1230000' },
  staking: {
    solana: { free: '12490000000', liquid: true, liquidYearly: 7.1, nativeYearly: 6.8, least: '1000000000', stakes: [{ id: 'StakeOne', amount: '2000000000', state: 'active', name: 'Helius', action: 'unstake' }, { id: 'StakeTwo', amount: '1500000000', state: 'inactive', action: 'withdraw' }] },
    ethereum: { free: '410000000000000000', held: '100000000000000000', yearly: 2.9, token: STETH, stakes: [{ id: '77', amount: '50000000000000000', action: 'wait' }] },
  },
})
const list = [
  { id: 'a1', chain: 'solana', kind: 'sent', time: now() - 600, out: part('SOL', 'SOL', '150000000', 9, 21.3), other: friend, nick: '@kuba' },
  { id: 'a2', chain: 'solana', kind: 'swapped', time: now() - 7200, out: part('SOL', 'SOL', '1000000000', 9, 142), into: part(USDC, 'USDC', '142000000', 6, 142) },
  { id: 'a3', chain: 'ethereum', kind: 'received', time: now() - 90_000, into: part('ETH', 'ETH', '100000000000000000', 18, 310), other: ether },
  { id: 'a4', chain: 'solana', kind: 'failed', time: now() - 100_000, other: friend },
]
const type = (id, words) => js(`const one = document.getElementById(${JSON.stringify(id)}); one.focus(); one.value = ${JSON.stringify(words)}; one.dispatchEvent(new InputEvent('input', { bubbles: true })); return true`, 'popup')
const has = (words) => until(async () => (await text()).includes(words), words, 12_000)
const open = () => js(`const one = document.querySelector('.main[type=submit]'); return one && !one.disabled`, 'popup')
const onward = async () => {
  await until(open, 'the button to wake up')
  await press('Continue on phone')
}
const wide = (hash = '') => popup(`wallet.html${hash}`, 1280, 800)
let mine

async function finish(body, answer = { sent: true, hash: 'x' }) {
  const asked = await mine.next('ask')
  const { type: _, id, at, ...rest } = asked
  assert.deepEqual(rest, body)
  await has('Open Spectra on your phone')
  mine.say({ type: 'answer', id, ...answer })
  await until(async () => !(await text()).includes('Open Spectra on your phone'), 'the answer', 12_000)
}

try {
  await popup()
  mine = phone(await js('return (await browser.runtime.sendMessage({ type: "view" })).code', 'popup'), relay)
  await mine.connect()
  await shot('w00', 'popup')
  mine.say({ type: 'hello', device: 'vivo X200', network: 'main', nick: '@adix', accounts: { solana: sol, ethereum: ether } })
  await mine.next('hello')
  mine.say(wallet())
  mine.say({ type: 'activity', list })
  await has('$4,793.56')
  await sleep(700)
  await shot('w01', 'popup')
  assert.equal(await js('return document.querySelectorAll("img[src=x]").length', 'popup'), 0)
  assert.ok(!(await text()).includes('jlUSDC'))
  assert.ok((await text()).includes('$240.50'))
  step('home shows coins, and cash only once')

  await press('Solana')
  await sleep(2500)
  await shot('w02', 'popup')
  await press('Receive')
  await has('@adix')
  await shot('w03', 'popup')
  await press('Bitcoin')
  await has('bc1q…f3t4')
  await press('Back')
  await press('Back')
  step('a coin page and receive')

  await press('Send')
  await type('to', friend)
  await has('This isn’t an Ethereum address.')
  await press('Back')
  await press('Solana')
  await press('Send')
  await type('amount', '25')
  await type('to', friend)
  await sleep(300)
  await shot('w04', 'popup')
  await onward()
  await has('Hold to send only if')
  await shot('w05', 'popup')
  await finish({ kind: 'send', coin: 'SOL', to: friend, amount: String(spend('25', price, 9)) })
  await has('sent')
  await sleep(700)
  await shot('w06', 'popup')
  await press('Done')
  step('a transfer')

  await press('Swap')
  await sleep(300)
  await type('amount', '50')
  await until(async () => (await text()).includes('You get at least'), 'a quote')
  await shot('w07', 'popup')
  await press('Slippage, Auto')
  await press('1%')
  await until(async () => (await text()).includes('You get at least'), 'a quote with slippage')
  await shot('w08', 'popup')
  await onward()
  await has('Hold to swap only if')
  await shot('w09', 'popup')
  await finish({ kind: 'swap', from: 'SOL', to: USDC, amount: String(spend('50', price, 9)), slippage: '100' }, { error: { code: 4001, message: 'No' } })
  await has('Not approved')
  await sleep(700)
  await shot('w10', 'popup')
  await press('Back')
  await sleep(200)
  assert.equal(await js('return document.getElementById("amount").value', 'popup'), '50')
  step('a swap, and a refusal keeps the draft')

  await press('Home')
  await press('Cash')
  await has('Activity')
  await shot('w11', 'popup')
  await press('Earning 6.2% a year')
  await has('Earned so far')
  await shot('w12', 'popup')
  await press('Stop earning')
  await finish({ kind: 'cash', move: 'stop' })
  await has('Earning stopped')
  await press('Done')
  await press('Cash')
  await press('Send')
  await type('amount', '100')
  await has('is earning. Take it out')
  await shot('w13', 'popup')
  await press('Take cash out')
  await press('Max')
  await onward()
  await finish({ kind: 'cash', move: 'out', amount: 'max' })
  await has('is out')
  await press('Done')
  await press('Cash')
  await press('Add')
  await press('Max')
  await until(async () => (await text()).includes('At least $'), 'a sale quote')
  await shot('w14', 'popup')
  await onward()
  await finish({ kind: 'cash', move: 'sell', coin: 'SOL', amount: 'max' })
  await press('Done')
  step('cash: stop earning, take out, sell')

  await press('Ethereum')
  await press('Stake, earn 2.9%')
  await press('25%')
  await onward()
  await finish({ kind: 'stake', chain: 'ethereum', way: 'stake', amount: '102500000000000000' })
  await press('Done')
  await press('Solana')
  await press('Stake, earn 7.1%')
  await type('amount', '0.5')
  await press('Native')
  await has('has to be at least 1 SOL')
  await shot('w15', 'popup')
  await press('Withdraw')
  await finish({ kind: 'release', chain: 'solana', stake: 'StakeTwo' })
  await press('Done')
  step('staking')

  await press('Activity')
  await has('Yesterday')
  await shot('w16', 'popup')
  await press('To @kuba')
  await sleep(200)
  await shot('w17', 'popup')
  await press('Send again')
  assert.equal(await js('return document.getElementById("to").value', 'popup'), '@kuba')
  await press('Back')
  await press('Back')
  await press('Home')
  await press('Search tokens')
  await type('search', 'jup')
  await has('Jupiter')
  await sleep(600)
  await shot('w18', 'popup')
  await press('Jupiter')
  await has('Buy JUP')
  await sleep(1500)
  await shot('w19', 'popup')
  await press('Buy JUP')
  await has('Jupiter')
  await press('Home')
  await press('Settings')
  await shot('w20', 'popup')
  step('activity, search and settings')

  await wide()
  await has('$4,793.56')
  await sleep(2500)
  await shot('x01', 'popup')
  await press('Candles')
  await press('Send')
  await type('amount', '25')
  await type('to', friend)
  await sleep(500)
  await shot('x02', 'popup')
  await onward()
  await has('If anything is different')
  await shot('x03', 'popup')
  const cancelled = await mine.next('ask')
  await press('Cancel')
  assert.equal((await mine.next('cancel')).id, cancelled.id)
  await sleep(300)
  for (const [name, page] of [['x04', 'Swap'], ['x05', 'Cash'], ['x06', 'Activity'], ['x07', 'Settings']]) {
    await press(page)
    if (page === 'Swap') {
      await type('amount', '50')
      await until(async () => (await text()).includes('You get at least'), 'a quote')
    }
    await sleep(1800)
    await shot(name, 'popup')
  }
  await press('Home')
  await press('Stake')
  await sleep(1500)
  await shot('x08', 'popup')
  await press('Home')
  await press('Receive')
  await sleep(1500)
  await shot('x09', 'popup')
  await type('find', 'bonk')
  await has('Bonk')
  await sleep(1500)
  await shot('x10', 'popup')
  step('the large tab')
  assert.deepEqual((await say({ do: 'errors' })).errors, [])
} catch (error) {
  await shot('wrong', 'popup')
  console.log('FAILED', error.message, error.stack?.split('\n')[1])
  process.exitCode = 1
} finally {
  safari.close()
  process.exit()
}
