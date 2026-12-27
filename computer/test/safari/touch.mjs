import assert from 'node:assert/strict'
import { createPublicKey, verify } from 'node:crypto'
import { phone } from './phone.mjs'
import { openSafari, sleep } from './shell.mjs'

const [shell, extension, shots, relay = 'http://127.0.0.1:8787'] = process.argv.slice(2)
const safari = await openSafari(shell, extension, shots)
const { js, text, until, popup, press, shot, say, page } = safari
const step = (words) => console.log('ok', words)
const now = () => Math.floor(Date.now() / 1000)
const sol = 'EBc5GzGxwaBUMsZvNA3Jd6v2nTcpGkQxF6wnkXtNMApd'
const ether = '0xCc6685420EB55C8861C89076031a597dCac67Cfd'
const friend = '9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM'
const HEAD = Buffer.from('3059301306072a8648ce3d020106082a8648ce3d030107034200', 'hex')
const has = (words, limit = 12_000) => until(async () => (await text()).includes(words), words, limit)
const gone = (words) => until(async () => !(await text()).includes(words), `${words} to go`, 12_000)
const finger = async (answer, way) => (await say({ do: 'finger', answer, way })).value
const chosen = () => js('return [...document.querySelectorAll(".chips [aria-pressed=true]")].map((one) => one.textContent).join()', 'popup')
const type = (id, words) => js(`const one = document.getElementById(${JSON.stringify(id)}); one.focus(); one.value = ${JSON.stringify(words)}; one.dispatchEvent(new InputEvent('input', { bubbles: true })); return true`, 'popup')
let mine
let channel
let key
let rule = { mode: 'phone', limit: 50, left: 50 }
const wallet = () => ({ type: 'wallet', at: now(), nick: '@adix', total: 1250, guard: rule, accounts: { solana: sol, ethereum: ether }, coins: [{ id: 'SOL', chain: 'solana', symbol: 'SOL', name: 'Solana', amount: '12500000000', free: '12494000000', decimals: 9, trusted: true, price: 100, change: 1, value: 1250 }], staking: {} })

function proven({ ask, proof }, given) {
  const signer = createPublicKey({ key: Buffer.concat([HEAD, Buffer.from(given, 'base64url')]), format: 'der', type: 'spki' })
  assert.ok(verify('sha256', Buffer.from(`Spectra Touch v1|${channel}|${ask}`), signer, Buffer.from(proof, 'base64url')), 'the finger signed this request')
  return JSON.parse(ask)
}

async function allow(mode, limit = '50') {
  const letter = await mine.next('touch')
  const body = JSON.parse(letter.ask)
  assert.deepEqual([body.kind, body.mode, body.limit, body.way, body.origin], ['guard', mode, limit, 'touch', undefined])
  proven(letter, body.key)
  key = body.key
  rule = { mode, limit: Number(limit), left: Number(limit) }
  mine.say({ type: 'answer', id: body.id, guard: rule })
}

const site = (code) => js(code)
const connect = () => site(`window.told = undefined; window.ethereum.request({ method: 'eth_requestAccounts' }).then((list) => (window.told = { list }), (error) => (window.told = { code: error.code, message: error.message })); return true`)
const told = () => until(() => site('return window.told'), 'the site to hear back', 15_000)
const settings = async () => {
  await popup('popup.html')
  await press('Settings')
  await has('Approve with')
}

try {
  await popup()
  const code = await until(() => js('return (await browser.runtime.sendMessage({ type: "view" })).code', 'popup'), 'a code')
  mine = phone(code, relay)
  await mine.connect()
  mine.say({ type: 'hello', device: 'vivo X200', network: 'main', nick: '@adix', accounts: { solana: sol, ethereum: ether } })
  await mine.next('hello')
  channel = mine.channel
  const old = wallet()
  delete old.guard
  mine.say(old)
  await has('$1,250.00')
  await press('Settings')
  await has('update Spectra on the phone')
  step('an old phone app is asked to update')

  mine.say(wallet())
  await has('Everything waits for you on the phone.')
  assert.equal(await chosen(), 'Phone')
  await shot('t1', 'popup')

  await finger('cancelled')
  await press('Touch ID')
  await until(async () => (await finger('cancelled')).some((one) => one.do === 'sign'), 'the sensor')
  await sleep(1200)
  assert.equal(mine.heard.filter((one) => one.type === 'touch' || one.type === 'ask').length, 0)
  assert.equal(await chosen(), 'Phone')
  step('a cancelled finger changes nothing and tells the phone nothing')

  await finger('yes')
  await press('Touch ID')
  await has('To change how you approve')
  await shot('t2', 'popup')
  await allow('touch')
  await has('$50.00 left')
  assert.equal(await chosen(), 'Touch ID,$50')
  await shot('t3', 'popup')
  step('the phone allows Touch ID')

  await finger('wait')
  await page('https://app.example.com/', '<title>Example</title><body style="background:#fff">hi</body>')
  await connect()
  await sleep(1500)
  await shot('t4')
  const [prompt] = (await finger('yes')).filter((one) => one.do === 'sign')
  assert.equal(prompt.reason, 'connect your wallet to app.example.com')
  assert.deepEqual((await told()).list.map((one) => one.toLowerCase()), [ether.toLowerCase()])
  const joined = proven(await mine.next('touch'), key)
  assert.deepEqual([joined.kind, joined.origin], ['connect', 'https://app.example.com'])
  step('a site connects with a finger, without waiting for the phone')

  mine.say({ type: 'answer', id: joined.id, error: { code: 4001, message: 'no' } })
  await settings()
  await has('Sites you connect to show up here.')
  step('the phone can take a site back')

  await finger('cancelled')
  await connect()
  assert.equal((await told()).code, 4001)
  await finger('yes')
  await connect()
  assert.equal((await told()).code, 4001)
  assert.equal((await finger('yes')).length, 0)
  step('a site can’t nag right after a cancel')
  await sleep(5500)
  await finger('failed')
  await connect()
  const plainly = await mine.next('ask')
  assert.equal(plainly.kind, 'connect')
  mine.say({ type: 'answer', id: plainly.id, accounts: { ethereum: ether } })
  assert.ok((await told()).list)
  step('without a working sensor the phone decides')

  await finger('yes')
  await site(`window.told = undefined; window.ethereum.request({ method: 'personal_sign', params: ['0x6869', ${JSON.stringify(ether)}] }).then((sign) => (window.told = { sign }), (error) => (window.told = { code: error.code })); return true`)
  const sign = await mine.next('ask')
  assert.equal(sign.kind, 'ethereum.message')
  mine.say({ type: 'answer', id: sign.id, result: '0x12' })
  await told()
  assert.equal((await finger('yes')).length, 0)
  step('what a site asks to sign always goes to the phone')

  await popup('popup.html')
  await has('$1,250.00')
  await press('Send')
  await has('Solana')
  if (!(await js('return !!document.getElementById("to")', 'popup'))) await press('Solana')
  await until(() => js('return !!document.getElementById("to")', 'popup'), 'the send form')
  await type('to', friend)
  await type('amount', '10')
  await finger('wait')
  await until(() => js('const one = document.querySelector(".main[type=submit]"); return one && !one.disabled', 'popup'), 'the button')
  await js('document.querySelector(".main[type=submit]").click(); return true', 'popup')
  await has('Use Touch ID')
  await shot('t5', 'popup')
  const [send] = (await finger('yes')).filter((one) => one.do === 'sign')
  assert.match(send.reason, /^send .* to /)
  const sending = proven(await mine.next('touch'), key)
  assert.deepEqual([sending.kind, sending.coin, sending.to, sending.origin], ['send', 'SOL', friend, undefined])
  await has('It goes through by itself')
  await shot('t6', 'popup')
  mine.say({ type: 'answer', id: sending.id, sent: true, hash: 'x' })
  await gone('It goes through by itself')
  step('a transfer is signed by the finger')

  await settings()
  await press('Both')
  await allow('both')
  await has('First Touch ID, then the phone.')
  await shot('t7', 'popup')
  await site(`window.told = undefined; window.ethereum.request({ method: 'personal_sign', params: ['0x6869', ${JSON.stringify(ether)}] }).then((sign) => (window.told = { sign }), (error) => (window.told = { code: error.code, message: error.message })); return true`)
  const both = proven(await mine.next('touch'), key)
  assert.equal(both.kind, 'ethereum.message')
  mine.say({ type: 'answer', id: both.id, result: '0x12' })
  assert.equal((await told()).sign, '0x12')
  await finger('failed')
  await site(`window.told = undefined; window.ethereum.request({ method: 'personal_sign', params: ['0x6869', ${JSON.stringify(ether)}] }).then((sign) => (window.told = { sign }), (error) => (window.told = { code: error.code, message: error.message })); return true`)
  assert.match((await told()).message, /Touch ID didn’t work/)
  assert.equal(mine.heard.filter((one) => one.type === 'ask').length, 0)
  step('both means both')

  await finger('yes')
  await press('Phone')
  const plain = await mine.next('ask')
  assert.deepEqual([plain.kind, plain.mode, plain.key], ['guard', 'phone', undefined])
  rule = { mode: 'phone', limit: 50, left: 50 }
  mine.say({ type: 'answer', id: plain.id, guard: rule })
  await has('Everything waits for you on the phone.')
  step('back to the phone')

  await press('Turn on')
  await has('Turn off')
  await js(`const base = await new Promise((done) => { const one = indexedDB.open('spectra', 1); one.onsuccess = () => done(one.result) }); await new Promise((done) => { const change = base.transaction('all', 'readwrite'); change.objectStore('all').put({ on: true, seen: 1 }, 'lock'); change.oncomplete = done }); return true`, 'popup')
  safari.close()
  mine.close()
  step('everything')
} catch (error) {
  console.error(error)
  await shot('t-wrong', 'popup').catch(() => {})
  await shot('t-wrong-page').catch(() => {})
  safari.close()
  process.exitCode = 1
}
setTimeout(() => process.exit(), 200)
