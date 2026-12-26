import assert from 'node:assert/strict'
import { test } from 'node:test'
import { day, explorer, isCash, told } from '../extension/lib/events.js'
import { grouped, listing, quote, rows } from '../extension/lib/market.js'
import { dollars, part, spend, worth } from '../extension/lib/money.js'
import { NameError, find, named } from '../extension/lib/names.js'

const USDC = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
const LENT = '9BEcn9aPEmhSPbPQeFGjidRiEKki46fVQDyPpSQXPA2D'
const cash = { dollars: USDC, lent: LENT }
const signal = new AbortController().signal
const letters = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'

function base58(bytes) {
  let value = BigInt(`0x${Buffer.from(bytes).toString('hex')}`)
  let out = ''
  for (; value > 0n; value /= 58n) out = letters[Number(value % 58n)] + out
  return '1'.repeat(bytes.findIndex((byte) => byte !== 0)) + out
}

async function answering(answer, work) {
  const real = globalThis.fetch
  globalThis.fetch = async (address) => answer(String(address))
  try {
    return await work()
  } finally {
    globalThis.fetch = real
  }
}

test('an amount in dollars becomes whole units and back', () => {
  assert.equal(spend('25', 100, 9), 250_000_000n)
  assert.equal(spend('0.01', 0.00001234, 5), 81_037_277n)
  assert.equal(spend('30', 3000, 18), 10n ** 16n)
  assert.equal(spend('x', 100, 9), null)
  assert.equal(spend('5', undefined, 9), null)
  assert.equal(worth('250000000', 9, 100), 25)
  assert.equal(part(101n, 50), 50n)
  assert.equal(dollars(0.197442026, true), '$0.197')
  assert.equal(dollars(0.00002345678, true), '$0.00002346')
  assert.equal(dollars(0.5, true), '$0.50')
  assert.equal(dollars(1234.5, true), '$1,234.50')
})

test('only complete tokens are listed, and hidden characters are removed', () => {
  const token = { id: USDC, name: 'USD\u202eCoin', symbol: 'USDC', decimals: 6, usdPrice: 1, isVerified: true, icon: 'https://a.b/c.png' }
  assert.equal(listing(token).name, 'USDCoin')
  assert.equal(listing({ ...token, isVerified: false }).icon, undefined)
  assert.equal(listing({ ...token, icon: 'javascript:1' }).icon, undefined)
  assert.equal(listing({ ...token, id: 'x' }), null)
  assert.equal(listing({ ...token, decimals: 40 }), null)
})

test('candles keep their order and fill quiet hours', () => {
  const hour = 3_600_000
  const now = 100 * hour + 5
  const list = rows([[100 * hour, '2', '3', '1', '2.5'], [97 * hour, 1, 2, 1, 2], [1, 0, 0, 0, 0]])
  assert.deepEqual(list.map((one) => one.time), [97 * hour, 100 * hour])
  const all = grouped(list, '1D', now)
  assert.equal(all.length, 4)
  assert.deepEqual(all[1], { time: 98 * hour, open: 2, high: 2, low: 2, close: 2 })
  assert.equal(all.at(-1).close, 2.5)
})

test('a price for another swap is not accepted', async () => {
  const good = { inputMint: USDC, outputMint: LENT, inAmount: '5', outAmount: '6', otherAmountThreshold: '4', priceImpactPct: '-0.01' }
  const wanted = { from: USDC, to: LENT, amount: 5n, owner: 'me' }
  const answer = (body, status = 200) => () => new Response(JSON.stringify(body), { status })
  assert.deepEqual(await answering(answer(good), () => quote(wanted, signal)), { gets: 6n, least: 4n, impact: 1 })
  await assert.rejects(answering(answer({ ...good, inAmount: '50' }), () => quote(wanted, signal)))
  await assert.rejects(answering(answer({ ...good, outAmount: '-6' }), () => quote(wanted, signal)))
  assert.equal(await answering(answer({}, 400), () => quote(wanted, signal)), null)
  await assert.rejects(answering(answer({}, 500), () => quote(wanted, signal)))
})

test('a nick is used only with the right signature', async () => {
  const pair = await crypto.subtle.generateKey('Ed25519', true, ['sign', 'verify'])
  const owner = base58(new Uint8Array(await crypto.subtle.exportKey('raw', pair.publicKey)))
  const record = { version: 1, nick: 'kuba', wallet: 'spectra', network: 'mainnet', owner, addresses: { solana: USDC }, serial: 1, updated: '2026-12-26T10:00:00Z' }
  const words = ['Wallet Names v1', 'name: kuba@spectra', 'network: mainnet', `owner: ${owner}`, `address solana: ${USDC}`, 'serial: 1', 'updated: 2026-12-26T10:00:00Z'].join('\n')
  record.signature = base58(new Uint8Array(await crypto.subtle.sign('Ed25519', pair.privateKey, new TextEncoder().encode(words))))
  const setup = { servers: { spectra: 'https://names.example' }, test: false }
  const asked = named('@Kuba')
  const answer = (body, status = 200) => () => new Response(JSON.stringify(body), { status })
  assert.equal(asked.title, '@kuba')
  assert.equal(await answering(answer(record), () => find(asked, 'solana', setup, signal)), USDC)
  await assert.rejects(answering(answer({ ...record, addresses: { solana: LENT } }), () => find(asked, 'solana', setup, signal)), NameError)
  await assert.rejects(answering(answer(record), () => find(named('@other'), 'solana', setup, signal)), NameError)
  await assert.rejects(answering(answer(record), () => find(asked, 'bitcoin', setup, signal)), /no Bitcoin address/)
  await assert.rejects(answering(answer({}, 404), () => find(asked, 'solana', setup, signal)), /Nobody has/)
  await assert.rejects(find(named('kuba@other'), 'solana', setup, signal), /doesn’t know the wallet/)
  for (const wrong of ['', 'a', '@Ku ba', 'x@y@z', '9abc']) assert.equal(named(wrong), null, wrong)
})

test('activity says what happened', () => {
  const usdc = { id: USDC, symbol: 'USDC', name: 'USD Coin', amount: '142000000', decimals: 6, dollars: '142000000' }
  const sol = { id: 'SOL', symbol: 'SOL', name: 'Solana', amount: '1000000000', decimals: 9 }
  const lent = { ...usdc, id: LENT }
  const say = (entry) => told({ chain: 'solana', time: 1, ...entry }, cash)
  assert.equal(say({ kind: 'swapped', out: sol, into: usdc }).title, 'Sold Solana')
  assert.equal(say({ kind: 'swapped', out: usdc, into: sol }).title, 'Bought Solana')
  assert.equal(say({ kind: 'swapped', out: usdc, into: lent }).title, 'Started earning')
  assert.equal(say({ kind: 'sent', out: sol, nick: '@kuba', other: USDC }).title, 'To @kuba')
  assert.equal(say({ kind: 'received', into: sol, other: USDC }).value, '+1 SOL')
  assert.equal(say({ kind: 'failed' }).failed, true)
  assert.equal(isCash(sol, cash), false)
  assert.equal(day(Date.now() / 1000), 'Today')
  assert.equal(explorer('solana', '<script>', false), null)
  assert.equal(explorer('ethereum', `0x${'a'.repeat(64)}`, false).name, 'Etherscan')
})
