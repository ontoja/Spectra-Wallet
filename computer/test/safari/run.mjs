import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { openSafari, sleep } from './shell.mjs'

const [shell, extension, adb, shots] = process.argv.slice(2)
const safari = await openSafari(shell, extension, shots)
const { tell, say, js, text, until, popup, press, shot, events } = safari
const step = (words) => console.log('ok', words)

assert.deepEqual(safari.started.errors, [])
await popup()
await press('Use Spectra Test')
await until(async () => (await text()).includes('real network'), 'the test code')
const code = (await js('return (await browser.runtime.sendMessage({ type: "view" })).code', 'popup'))
assert.match(code, /^spectra-computer:1:test:/)
const phone = spawn(adb, ['-s', 'emulator-5554', 'shell', `am instrument -w -e class pl.adixlink.spectra.ComputerTest#aRealExtensionTalksToThePhone -e code ${code} pl.adixlink.spectra.test/androidx.test.runner.AndroidJUnitRunner`])
let told = ''
phone.stdout.on('data', (data) => (told += data))
const ended = new Promise((done) => phone.on('exit', done))
try {
  await until(async () => (await text()).includes('$'), 'the balance', 60_000)
  await until(async () => (await text()).includes('Ethereum'), 'the coins')
  await shot('d1', 'popup')
  step('paired, the balance is on the Mac')

  tell({ do: 'page', url: 'https://app.example.com/', html: '<!doctype html><title>Example Swap</title><style>body{background:#f4f4f6;font:16px system-ui;padding:60px}</style><h1>Example Swap</h1>' })
  await until(() => js('return !!window.ethereum?.isSpectra'), 'the provider')
  assert.equal(await js('return window.ethereum.chainId'), '0x88bb0')
  assert.deepEqual(await js('return await ethereum.request({ method: "eth_accounts" })'), [])
  const wallets = await js('const all = []; addEventListener("eip6963:announceProvider", (e) => all.push(e.detail.info.name)); dispatchEvent(new Event("eip6963:requestProvider")); const names = []; dispatchEvent(new CustomEvent("wallet-standard:app-ready", { detail: { register: (w) => { names.push(w.name); window.sol = w } } })); return [...all, ...names]')
  assert.deepEqual(wallets, ['Spectra', 'Spectra'])
  assert.equal(await js('return await ethereum.request({ method: "personal_sign", params: ["0x68", "0x1111111111111111111111111111111111111111"] }).catch((e) => e.code)'), 4100)
  await js('window.seen = []; ethereum.on("accountsChanged", (a) => seen.push(a.length)); window.got = ethereum.request({ method: "eth_requestAccounts" }); return 1')
  await sleep(350)
  await shot('d2')
  const [me] = await js('return await got')
  assert.match(me, /^0x[0-9a-fA-F]{40}$/)
  assert.deepEqual(await js('return seen'), [1])
  step('connected a site')

  const message = '0x' + Buffer.from('Hello from the page').toString('hex')
  assert.equal((await js(`return await ethereum.request({ method: "personal_sign", params: ["${message}", "${me}"] })`)).length, 132)
  const approve = '0x095ea7b3' + '3fC91A3afd70395Cd496C647d5a6CC9D4B2b7FAD'.toLowerCase().padStart(64, '0') + 'f'.repeat(64)
  assert.match(await js(`return await ethereum.request({ method: "eth_sendTransaction", params: [{ from: "${me}", to: "0x1111111111111111111111111111111111111111", data: "${approve}" }] })`), /^0x[0-9a-f]{64}$/)
  step('signed a message and a transaction on Ethereum')

  assert.equal(await js('const { accounts } = await sol.features["standard:connect"].connect(); return accounts.length'), 1)
  assert.equal(await js('const [r] = await sol.features["solana:signMessage"].signMessage({ account: sol.accounts[0], message: new TextEncoder().encode("Hello Solana") }); const key = await crypto.subtle.importKey("raw", sol.accounts[0].publicKey, "Ed25519", false, ["verify"]); return await crypto.subtle.verify("Ed25519", key, r.signature, r.signedMessage)'), true)
  step('signed a message on Solana, the signature is right')

  assert.equal(await js(`return await ethereum.request({ method: "personal_sign", params: ["Say no to this", "${me}"] }).catch((e) => e.code)`), 4001)
  step('a refusal reaches the site')

  await popup()
  await until(async () => (await text()).includes('Search tokens'), 'home')
  await press('Send')
  await js('const amount = document.getElementById("amount"), to = document.getElementById("to"); amount.value = "375"; amount.dispatchEvent(new Event("input")); to.value = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"; to.dispatchEvent(new Event("input")); return 1', 'popup')
  await shot('d3', 'popup')
  await press('Continue on phone')
  await until(async () => (await text()).includes('Hold to send'), 'the wait')
  await sleep(300)
  await shot('d4', 'popup')
  await until(async () => (await text()).includes('$375 sent'), 'the result')
  await shot('d5', 'popup')
  step('sent a transfer started on the Mac')

  await press('Done')
  await press('Settings')
  await until(async () => (await text()).includes('app.example.com'), 'the site list')
  await shot('d6', 'popup')
  await press('Disconnect')
  await until(async () => (await text()).includes('show up here'), 'an empty site list')
  assert.deepEqual(await js('return seen'), [1, 0])
  step('disconnected the site and it noticed')
  await press('Disconnect this Mac')
  await press('Tap again')
  await until(async () => (await text()).includes('Scan with your phone'), 'the code again')
  step('disconnected the Mac')

  tell({ do: 'page', url: 'https://trezor.us/', html: '<title>bad</title>bad' })
  await until(async () => events.some((one) => one.loads?.includes('warn.html')), 'the warning')
  step('a listed scam site is stopped')
  await popup(events.find((one) => one.loads?.includes('warn.html')).loads.split('/').pop())
  await shot('d7', 'popup')
  assert.deepEqual((await say({ do: 'errors' })).errors, [])
} catch (error) {
  console.log('FAILED', error.message)
  process.exitCode = 1
} finally {
  await Promise.race([ended, sleep(process.exitCode ? 2000 : 30_000)])
  console.log(told.trim().split('\n').slice(-12).join('\n'))
  safari.close()
}
