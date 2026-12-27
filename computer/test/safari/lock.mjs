import assert from 'node:assert/strict'
import { phone } from './phone.mjs'
import { openSafari, sleep } from './shell.mjs'

const [shell, extension, shots, relay = 'http://127.0.0.1:8787'] = process.argv.slice(2)
const safari = await openSafari(shell, extension, shots)
const { js, text, until, popup, press, shot, say } = safari
const step = (words) => console.log('ok', words)
const has = (words, limit = 12_000) => until(async () => (await text()).includes(words), words, limit)
const finger = async (answer) => (await say({ do: 'finger', answer })).value
const ask = (body) => js(`return await browser.runtime.sendMessage(${JSON.stringify(body)})`, 'popup')
const accounts = { solana: 'EBc5GzGxwaBUMsZvNA3Jd6v2nTcpGkQxF6wnkXtNMApd' }

try {
  await popup()
  const code = await until(() => js('return (await browser.runtime.sendMessage({ type: "view" })).code', 'popup'), 'a code')
  const mine = phone(code, relay)
  await mine.connect()
  mine.say({ type: 'hello', device: 'vivo X200', network: 'main', nick: '@adix', accounts })
  await mine.next('hello')
  mine.say({ type: 'wallet', at: Math.floor(Date.now() / 1000), nick: '@adix', total: 1250, guard: { mode: 'phone', limit: 50, left: 50 }, accounts, coins: [], staking: {} })
  await has('$1,250.00')
  await press('Settings')
  await has('Ask for Touch ID to open')
  await finger('cancelled')
  await press('Turn on')
  await sleep(1000)
  assert.equal((await ask({ type: 'view' })).lock, false)
  await finger('yes')
  await press('Turn on')
  await has('Turn off')
  step('a finger turns the lock on')

  await has('Spectra is locked', 40_000)
  await shot('lock', 'popup')
  const hidden = await ask({ type: 'view' })
  assert.deepEqual(Object.keys(hidden).sort(), ['asks', 'device', 'locked', 'set', 'sites', 'way'])
  for (const type of ['own', 'guard', 'forget', 'lock', 'check']) assert.match((await ask({ type, on: false, mode: 'phone', limit: 50 })).error.message, /locked/)
  step('a locked wallet shows nothing and does nothing')

  await finger('failed')
  await press('Unlock with Touch ID')
  await has('didn’t work')
  await finger('yes')
  await press('Unlock with Touch ID')
  await has('Turn off')
  assert.equal((await ask({ type: 'view' })).wallet.total, 1250)
  step('a finger opens it again')
} catch (error) {
  console.error(error)
  await shot('lock-wrong', 'popup').catch(() => {})
  process.exitCode = 1
}
safari.close()
setTimeout(() => process.exit(), 200)
