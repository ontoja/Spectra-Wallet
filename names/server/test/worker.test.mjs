import assert from 'node:assert/strict'
import { execFileSync, spawn } from 'node:child_process'
import { generateKeyPairSync, sign } from 'node:crypto'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after, before, test } from 'node:test'
import { encode, lookup, order, signed } from '../../example/names.mjs'
import worker from '../src/worker.mjs'

const folder = new URL('..', import.meta.url).pathname
const state = mkdtempSync(join(tmpdir(), 'spectra-names-'))
const base = 'http://127.0.0.1:8799'
const env = { ...process.env, CI: '1', WRANGLER_SEND_METRICS: 'false' }
let server

const now = (shift = 0) => new Date(Date.now() + shift).toISOString().replace(/\.\d+Z$/, 'Z')

function person() {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519')
  return { key: privateKey, owner: encode(Buffer.from(publicKey.export({ format: 'jwk' }).x, 'base64url')) }
}

const record = (who, nick, serial, more = {}) =>
  signed({ version: 1, nick, wallet: 'spectra', network: 'testnet', owner: who.owner, addresses: { solana: who.owner, ethereum: '0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed' }, serial, updated: now(), ...more }, who.key)

async function post(path, body) {
  const answer = await fetch(base + path, { method: 'POST', body: JSON.stringify(body) })
  return [answer.status, await answer.json()]
}

const claim = (made) => post(`/v1/names/${made.nick}`, made)
const status = async (nick, network = 'testnet') => (await fetch(`${base}/v1/names/${nick}?network=${network}`)).status

function act(who, action, serial, updated = now()) {
  const request = { network: 'testnet', owner: who.owner, serial, updated }
  return post(`/v1/${action}`, { ...request, signature: encode(sign(null, Buffer.from(order(action, request)), who.key)) })
}

before(async () => {
  const { ratelimits, ...config } = JSON.parse(readFileSync(join(folder, 'wrangler.jsonc'), 'utf8'))
  const unlimited = join(state, 'wrangler.json')
  const databases = config.d1_databases.map((database) => ({ ...database, migrations_dir: join(folder, 'migrations') }))
  writeFileSync(unlimited, JSON.stringify({ ...config, main: join(folder, config.main), d1_databases: databases }))
  const shared = ['--config', unlimited, '--persist-to', join(state, 'data')]
  execFileSync('npx', ['wrangler', 'd1', 'migrations', 'apply', 'spectra-names', '--local', ...shared], { cwd: folder, env, stdio: 'ignore' })
  server = spawn('npx', ['wrangler', 'dev', '--port', '8799', '--ip', '127.0.0.1', ...shared], { cwd: folder, env, stdio: 'ignore', detached: true })
  for (let i = 0; i < 60; i++) {
    try {
      if ((await fetch(`${base}/v1/names/nobody?network=testnet`)).status === 404) return
    } catch {}
    await new Promise((ready) => setTimeout(ready, 500))
  }
  throw new Error('The server did not start')
}, { timeout: 60_000 })

after(() => {
  if (server) process.kill(-server.pid)
  rmSync(state, { recursive: true, force: true })
})

test('a name can be taken, found and is refused to others', async () => {
  const ola = person()
  const [code] = await claim(record(ola, 'ola', 1))
  assert.equal(code, 200)
  const found = await lookup('@ola', { own: 'spectra', network: 'testnet', wallets: { spectra: base } })
  assert.equal(found.owner, ola.owner)
  assert.equal(await status('ola', 'mainnet'), 404)
  assert.deepEqual(await claim(record(person(), 'ola', 1)), [409, { error: 'taken' }])
  assert.equal((await lookup('ola', { own: 'spectra', network: 'testnet', wallets: { spectra: base } })).owner, ola.owner)
})

test('a changed name stays locked and only its owner can go back', async () => {
  const kuba = person()
  await claim(record(kuba, 'kuba', 1))
  assert.equal((await claim(record(kuba, 'jakub', 2)))[0], 200)
  assert.equal(await status('kuba'), 410)
  assert.equal(await status('jakub'), 200)
  assert.deepEqual(await claim(record(person(), 'kuba', 1)), [409, { error: 'taken' }])
  assert.equal((await claim(record(kuba, 'kuba', 3)))[0], 200)
  assert.equal(await status('jakub'), 410)
})

test('a failed change keeps the current name', async () => {
  const [one, two] = [person(), person()]
  await claim(record(one, 'first_one', 1))
  await claim(record(two, 'second_one', 1))
  assert.equal((await claim(record(one, 'second_one', 2)))[0], 409)
  assert.equal(await status('first_one'), 200)
  assert.equal(await status('second_one'), 200)
})

test('old, unsigned and late requests are refused', async () => {
  const who = person()
  const first = record(who, 'replayed', 1)
  await claim(first)
  assert.deepEqual(await claim(first), [412, { error: 'old_serial' }])
  assert.deepEqual(await claim({ ...record(who, 'replayed', 2), addresses: { solana: who.owner } }), [400, { error: 'bad_signature' }])
  assert.deepEqual(await claim(record(who, 'replayed', 2, { updated: now(-3_600_000) })), [422, { error: 'wrong_time' }])
  assert.deepEqual(await claim(record(who, 'replayed', 2, { addresses: { solana: person().owner } })), [400, { error: 'bad_record' }])
  assert.deepEqual(await post('/v1/names/other', record(who, 'replayed', 2)), [400, { error: 'bad_record' }])
  assert.equal((await fetch(`${base}/v1/names/replayed`, { method: 'POST', body: 'x' })).status, 400)
})

test('a change signed for later cannot be used', async () => {
  const who = person()
  await claim(record(who, 'steady', 1))
  assert.deepEqual(await claim(record(who, 'steady', 3)), [412, { error: 'old_serial' }])
  assert.deepEqual(await claim(record(who, 'steady', 9_000_000_000)), [412, { error: 'old_serial' }])
  assert.deepEqual(await act(who, 'remove', 3), [412, { error: 'old_serial' }])
  assert.deepEqual(await claim(record(who, 'steady', 2, { updated: '2026-99-99T99:99:99Z' })), [422, { error: 'wrong_time' }])
  assert.equal((await claim(record(who, 'steady', 2)))[0], 200)
})

test('a long body is refused', async () => {
  assert.equal((await fetch(`${base}/v1/mine`, { method: 'POST', body: 'x'.repeat(5000) })).status, 413)
})

test('one IPv6 network counts as one visitor', async () => {
  const keys = []
  const seen = { limit: async ({ key }) => ({ success: keys.push(key) < 0 }) }
  for (const address of ['2001:db8:0:1::5', '2001:db8:0:1:9:8:7:6', '2001:0db8::1:0:0:0:9', '1.2.3.4']) {
    await worker.fetch(new Request(`${base}/v1/names/ola?network=testnet`, { headers: { 'cf-connecting-ip': address } }), { LOOKUPS: seen })
  }
  assert.deepEqual(keys, ['2001:db8:0:1', '2001:db8:0:1', '2001:db8:0:1', '1.2.3.4'])
})

test('names that could mislead people are locked', async () => {
  for (const nick of ['spectra', 'support', 'bc1qabc']) {
    assert.equal(await status(nick), 410)
    assert.equal((await claim(record(person(), nick, 1)))[0], 409)
  }
  assert.equal(await status('ab'), 400)
  assert.equal(await status('Adix'), 400)
})

test('the owner can find and remove a name, others cannot', async () => {
  const who = person()
  assert.deepEqual(await act(who, 'mine', 0), [200, { serial: 0, left: 5, names: [], record: null }])
  await claim(record(who, 'removable', 1))
  const [, own] = await act(who, 'mine', 0)
  assert.equal(own.record.nick, 'removable')
  assert.equal(own.serial, 1)
  assert.deepEqual(own.names, ['removable'])
  const stranger = person()
  const request = { network: 'testnet', owner: who.owner, serial: 2, updated: now() }
  assert.deepEqual(await post('/v1/remove', { ...request, signature: encode(sign(null, Buffer.from(order('remove', request)), stranger.key)) }), [400, { error: 'bad_signature' }])
  assert.deepEqual(await post('/v1/remove', { ...request, signature: encode(sign(null, Buffer.from(order('mine', request)), who.key)) }), [400, { error: 'bad_signature' }])
  assert.equal((await act(who, 'remove', 2))[0], 200)
  assert.equal(await status('removable'), 410)
  assert.equal((await claim(record(person(), 'removable', 1)))[0], 409)
  assert.equal((await claim(record(who, 'removable', 3)))[0], 200)
})

test('one owner cannot lock more than five names', async () => {
  const who = person()
  for (let i = 1; i <= 5; i++) assert.equal((await claim(record(who, `many_${i}`, i)))[0], 200)
  assert.deepEqual(await claim(record(who, 'many_6', 6)), [403, { error: 'too_many_names' }])
  assert.equal(await status('many_5'), 200)
  assert.equal((await claim(record(who, 'many_1', 6)))[0], 200)
})

test('too many requests are told to wait', async () => {
  const full = { limit: async () => ({ success: false }) }
  for (const request of [new Request(`${base}/v1/names/ola?network=testnet`), new Request(`${base}/v1/mine`, { method: 'POST', body: '{}' })]) {
    const answer = await worker.fetch(request, { LOOKUPS: full, CHANGES: full })
    assert.equal(answer.status, 429)
    assert.equal(answer.headers.get('retry-after'), '60')
  }
})

test('two people asking at once get one name', async () => {
  const codes = await Promise.all(Array.from({ length: 4 }, () => claim(record(person(), 'race', 1)).then(([code]) => code)))
  assert.deepEqual(codes.sort(), [200, 409, 409, 409])
})
