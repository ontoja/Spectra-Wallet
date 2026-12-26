import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after, before, test } from 'node:test'

const folder = new URL('..', import.meta.url).pathname
const state = mkdtempSync(join(tmpdir(), 'spectra-link-'))
const host = '127.0.0.1:8798'
let server

const channel = () => randomBytes(32).toString('base64url')
const pause = (time) => new Promise((ready) => setTimeout(ready, time))

async function open(name, side) {
  const socket = new WebSocket(`ws://${host}/v1/link/${name}/${side}`)
  const frames = []
  const waiting = []
  let closed
  const gone = new Promise((ready) => socket.addEventListener('close', (event) => ready((closed = event.code))))
  socket.addEventListener('message', ({ data }) => {
    const frame = data === 'pong' ? data : JSON.parse(data)
    const at = waiting.findIndex((one) => one.fits(frame))
    if (at >= 0) waiting.splice(at, 1)[0].ready(frame)
    else frames.push(frame)
  })
  await new Promise((ready, fail) => {
    socket.addEventListener('open', ready)
    socket.addEventListener('error', () => fail(new Error('refused')))
  })
  return {
    frames,
    gone,
    get closed() { return closed },
    send: (frame) => socket.send(typeof frame === 'string' ? frame : JSON.stringify(frame)),
    close: () => socket.close(),
    next: (fits) => {
      const at = frames.findIndex(fits)
      if (at >= 0) return Promise.resolve(frames.splice(at, 1)[0])
      return Promise.race([new Promise((ready) => waiting.push({ fits, ready })), pause(4000).then(() => { throw new Error('nothing came') })])
    },
  }
}

const mail = (frame) => 'mail' in frame
const kept = (id) => (frame) => frame.kept === id

before(async () => {
  const { ratelimits, ...config } = JSON.parse(readFileSync(join(folder, 'wrangler.jsonc'), 'utf8'))
  const unlimited = join(state, 'wrangler.json')
  writeFileSync(unlimited, JSON.stringify({ ...config, main: join(folder, config.main) }))
  server = spawn('npx', ['wrangler', 'dev', '--port', '8798', '--ip', '127.0.0.1', '--config', unlimited, '--persist-to', join(state, 'data')], { cwd: folder, env: { ...process.env, CI: '1', WRANGLER_SEND_METRICS: 'false' }, stdio: 'ignore', detached: true })
  for (let i = 0; i < 80; i++) {
    try {
      if ((await fetch(`http://${host}/`)).status === 404) return
    } catch {}
    await pause(300)
  }
  throw new Error('The server did not start')
}, { timeout: 40_000 })

after(() => {
  if (server) process.kill(-server.pid)
  rmSync(state, { recursive: true, force: true })
})

test('mail waits for the other side and goes away once taken', async () => {
  const name = channel()
  const desk = await open(name, 'desk')
  assert.deepEqual(await desk.next((frame) => 'peer' in frame), { peer: false })
  desk.send({ put: 'one', id: 'a', life: 60 })
  desk.send({ put: 'two', id: 'b', life: 60 })
  await desk.next(kept('b'))
  const phone = await open(name, 'phone')
  const first = await phone.next(mail)
  const second = await phone.next(mail)
  assert.deepEqual([first.body, second.body], ['one', 'two'])
  assert.equal((await desk.next((frame) => frame.peer === true)).peer, true)
  phone.send({ got: first.mail })
  phone.send('ping')
  await phone.next((frame) => frame === 'pong')
  await pause(100)
  phone.close()
  await desk.next((frame) => frame.peer === false)
  const again = await open(name, 'phone')
  assert.equal((await again.next(mail)).body, 'two')
  await pause(150)
  assert.equal(again.frames.filter(mail).length, 0)
  desk.close()
  again.close()
})

test('mail goes both ways at once and never comes back to the sender', async () => {
  const name = channel()
  const [desk, phone] = await Promise.all([open(name, 'desk'), open(name, 'phone')])
  desk.send({ put: 'from desk', id: '1' })
  phone.send({ put: 'from phone', id: '1' })
  assert.equal((await phone.next(mail)).body, 'from desk')
  assert.equal((await desk.next(mail)).body, 'from phone')
  await pause(150)
  assert.equal(desk.frames.filter(mail).length + phone.frames.filter(mail).length, 0)
  desk.close()
  phone.close()
})

test('nobody can take mail that is not theirs', async () => {
  const name = channel()
  const [desk, stranger] = await Promise.all([open(name, 'desk'), open(channel(), 'phone')])
  desk.send({ put: 'secret', id: '1', life: 60 })
  await desk.next(kept('1'))
  desk.send({ got: 1 })
  await pause(200)
  assert.equal(stranger.frames.filter(mail).length, 0)
  const phone = await open(name, 'phone')
  assert.equal((await phone.next(mail)).body, 'secret')
  for (const one of [desk, stranger, phone]) one.close()
})

test('old mail is dropped', async () => {
  const name = channel()
  const desk = await open(name, 'desk')
  desk.send({ put: 'short', id: '1', life: 1 })
  desk.send({ put: 'long', id: '2', life: 60 })
  await desk.next(kept('2'))
  await pause(1200)
  const phone = await open(name, 'phone')
  assert.equal((await phone.next(mail)).body, 'long')
  desk.close()
  phone.close()
})

test('a full box says so', async () => {
  const desk = await open(channel(), 'desk')
  for (let i = 0; i < 33; i++) desk.send({ put: `${i}`, id: `${i}`, life: 60 })
  assert.deepEqual(await desk.next((frame) => 'full' in frame), { full: '32' })
  desk.close()
})

test('a heavy box says so', async () => {
  const desk = await open(channel(), 'desk')
  for (let i = 0; i < 5; i++) desk.send({ put: 'x'.repeat(260_000), id: `${i}`, life: 60 })
  assert.deepEqual(await desk.next((frame) => 'full' in frame), { full: '4' })
  desk.close()
})

test('a flood closes the connection', async () => {
  const desk = await open(channel(), 'desk')
  for (let i = 0; i < 500; i++) desk.send({ got: i })
  assert.equal(await desk.gone, 4429)
})

test('a newer connection replaces the older one', async () => {
  const name = channel()
  const phone = await open(name, 'phone')
  await phone.next((frame) => frame.peer === false)
  const old = await open(name, 'desk')
  await phone.next((frame) => frame.peer === true)
  const fresh = await open(name, 'desk')
  assert.deepEqual(await old.next((frame) => frame.replaced), { replaced: true })
  await pause(400)
  assert.equal((await phone.next((frame) => frame.peer === true)).peer, true)
  assert.equal(phone.frames.some((frame) => frame.peer === false), false)
  fresh.close()
  phone.close()
})

test('nonsense closes the connection', async () => {
  for (const wrong of ['not json', '[]', '{"put":5,"id":"1"}', JSON.stringify({ put: 'x'.repeat(262_145), id: '1' })]) {
    const desk = await open(channel(), 'desk')
    desk.send(wrong)
    assert.equal(await desk.gone, 4400)
  }
  const wrong = [`/v1/link/short/desk`, `/v1/link/${channel()}/tablet`]
  for (const path of wrong) assert.equal((await fetch(`http://${host}${path}`)).status, 404)
  assert.equal((await fetch(`http://${host}/v1/link/${channel()}/desk`)).status, 426)
})

test('a newer balance takes the place of the waiting one', async () => {
  const name = channel()
  const phone = await open(name, 'phone')
  for (const body of ['one', 'two', 'three']) {
    phone.send({ put: body, id: 'wallet', life: 60, swap: true })
    await phone.next(kept('wallet'))
  }
  phone.send({ put: 'answer', id: 'a', life: 60 })
  await phone.next(kept('a'))
  const desk = await open(name, 'desk')
  assert.equal((await desk.next(mail)).body, 'three')
  assert.equal((await desk.next(mail)).body, 'answer')
  await pause(200)
  assert.equal(desk.frames.filter(mail).length, 0)
  desk.close()
  phone.close()
})
