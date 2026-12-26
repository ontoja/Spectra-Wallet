import assert from 'node:assert/strict'
import { afterEach, test } from 'node:test'
import worker from '../src/worker.mjs'

const env = { HELIUS_KEY: 'helius-secret', ETHERSCAN_KEY: 'ether-secret' }
const sent = []
let answer = () => Response.json({ jsonrpc: '2.0', id: 1, result: 7 })

globalThis.fetch = async (address, init) => {
  sent.push({ address, init })
  return answer()
}

afterEach(() => {
  sent.length = 0
  answer = () => Response.json({ jsonrpc: '2.0', id: 1, result: 7 })
})

const post = (path, body, settings = env) => worker.fetch(new Request(`https://api.test${path}`, { method: 'POST', body: typeof body === 'string' ? body : JSON.stringify(body) }), settings)
const get = (path, settings = env) => worker.fetch(new Request(`https://api.test${path}`), settings)
const me = '0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed'

test('a known call goes through with the key', async () => {
  const back = await post('/solana/mainnet', { jsonrpc: '2.0', id: 1, method: 'getBalance', params: ['x'] })
  assert.deepEqual(await back.json(), { jsonrpc: '2.0', id: 1, result: 7 })
  assert.equal(sent[0].address, 'https://mainnet.helius-rpc.com/?api-key=helius-secret')
  assert.deepEqual(JSON.parse(sent[0].init.body), { jsonrpc: '2.0', id: 1, method: 'getBalance', params: ['x'] })
})

test('anything else is refused before it costs something', async () => {
  const wrong = [
    { method: 'getAssetsByOwner', params: [] },
    [{ method: 'getBalance', params: ['x'] }],
    { method: 'getProgramAccounts', params: ['TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA', { filters: [{}] }] },
    { method: 'getProgramAccounts', params: ['Stake11111111111111111111111111111111111111'] },
    { method: 'getBalance', params: 'x' },
    null,
  ]
  for (const body of wrong) assert.equal((await post('/solana/mainnet', body)).status, 400)
  assert.equal((await post('/solana/mainnet', 'not json')).status, 400)
  assert.equal((await post('/solana/mainnet', 'x'.repeat(20_000))).status, 413)
  assert.equal((await post('/solana/other', { method: 'getBalance' })).status, 404)
  assert.equal((await get('/solana/mainnet')).status, 404)
  assert.equal(sent.length, 0)
})

test('only an account history can be read from Etherscan', async () => {
  assert.equal((await get(`/etherscan?chainid=1&module=account&action=txlist&address=${me}&page=9&offset=10000`)).status, 200)
  const asked = new URL(sent[0].address).searchParams
  assert.deepEqual([asked.get('offset'), asked.get('page'), asked.get('apikey')], ['60', '1', 'ether-secret'])
  for (const path of [`chainid=1&module=contract&action=txlist&address=${me}`, `chainid=5&module=account&action=txlist&address=${me}`, `chainid=1&module=account&action=balance&address=${me}`, 'chainid=1&module=account&action=txlist&address=me']) {
    assert.equal((await get(`/etherscan?${path}`)).status, 400)
  }
  assert.equal(sent.length, 1)
})

test('keys never come back', async () => {
  answer = () => { throw new Error('https://mainnet.helius-rpc.com/?api-key=helius-secret') }
  const broken = await post('/solana/mainnet', { method: 'getBalance', params: [] })
  assert.deepEqual([broken.status, await broken.json()], [502, { error: 'no_answer' }])
  answer = () => new Response('wrong key helius-secret', { status: 401 })
  assert.deepEqual(await (await post('/solana/mainnet', { method: 'getBalance', params: [] })).json(), { error: 'no_answer' })
  assert.equal((await get(`/etherscan?chainid=1&module=account&action=txlist&address=${me}`, {})).status, 424)
  assert.equal((await post('/solana/mainnet', { method: 'getBalance', params: [] }, {})).status, 424)
})

test('too many calls are told to wait', async () => {
  const full = { limit: async () => ({ success: false }) }
  const back = await post('/solana/mainnet', { method: 'getBalance', params: [] }, { ...env, SOLANA: full })
  assert.deepEqual([back.status, back.headers.get('retry-after')], [429, '20'])
  answer = () => new Response('{}', { status: 429, headers: { 'retry-after': '3' } })
  assert.equal((await post('/solana/devnet', { method: 'getBalance', params: [] })).headers.get('retry-after'), '3')
})

