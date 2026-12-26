import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { test } from 'node:test'
import { check, lookup, message, NameError, parse } from './names.mjs'

const vectors = JSON.parse(readFileSync(new URL('./vectors.json', import.meta.url), 'utf8'))
const asked = { nick: 'adix', wallet: 'spectra', network: 'mainnet' }
const fails = (run, code) => assert.throws(run, (error) => error instanceof NameError && error.code === code)

test('the signed text matches the documentation', () => {
  assert.equal(message(vectors.record), vectors.message)
  assert.equal(check(vectors.record, asked), vectors.record)
})

test('every changed field is refused', () => {
  const swapped = { ...vectors.record, addresses: { ...vectors.record.addresses, bitcoin: 'bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq' } }
  fails(() => check(swapped, asked), 'bad_signature')
  const { ethereum, ...fewer } = vectors.record.addresses
  fails(() => check({ ...vectors.record, addresses: fewer }, asked), 'bad_signature')
  fails(() => check({ ...vectors.record, serial: 4 }, asked), 'bad_signature')
  fails(() => check({ ...vectors.record, updated: '2027-01-01T00:00:00Z' }, asked), 'bad_signature')
  fails(() => check({ ...vectors.record, network: 'testnet' }, asked), 'bad_record')
  fails(() => check({ ...vectors.record, addresses: { bitcoin: 'a\nserial: 9' } }, asked), 'bad_record')
  fails(() => check(vectors.record, { ...asked, nick: 'ola' }), 'bad_record')
})

test('a new owner and an older record are refused', () => {
  fails(() => check(vectors.other, asked, { owner: vectors.record.owner, serial: 3 }), 'owner_changed')
  fails(() => check(vectors.record, asked, { owner: vectors.record.owner, serial: 4 }), 'old_record')
  check(vectors.record, asked, { owner: vectors.record.owner, serial: 3 })
})

test('names are read the same way', () => {
  assert.deepEqual(parse(' @Adix ', 'spectra'), { nick: 'adix', wallet: 'spectra' })
  assert.deepEqual(parse('ola@partner', 'spectra'), { nick: 'ola', wallet: 'partner' })
  for (const text of ['ab', '1adix', 'ad ix', 'аdix', 'adix@', 'a@b@c', 'x'.repeat(21)]) fails(() => parse(text, 'spectra'), 'bad_name')
})

test('a lookup works over the network', async () => {
  const server = createServer((request, response) => {
    const known = request.url === '/v1/names/adix?network=mainnet'
    const gone = request.url === '/v1/names/old_adix?network=mainnet'
    response.writeHead(known ? 200 : gone ? 410 : 404, { 'content-type': 'application/json' })
    response.end(JSON.stringify(known ? vectors.record : { error: gone ? 'retired' : 'not_found' }))
  })
  await new Promise((ready) => server.listen(0, '127.0.0.1', ready))
  const settings = { own: 'spectra', network: 'mainnet', wallets: { spectra: `http://127.0.0.1:${server.address().port}` } }
  try {
    assert.equal((await lookup('@adix', settings)).addresses.solana, vectors.record.owner)
    await assert.rejects(lookup('nobody', settings), { code: 'not_found' })
    await assert.rejects(lookup('old_adix', settings), { code: 'retired' })
    await assert.rejects(lookup('ola@partner', settings), { code: 'unknown_wallet' })
  } finally {
    server.close()
    server.closeAllConnections()
  }
})
