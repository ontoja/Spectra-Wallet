import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { ago, change, plain, shown, units } from '../extension/lib/money.js'
import { bytes58, ethereum, keyed, solana } from '../extension/lib/requests.js'
import { listed, lookalike } from '../extension/lib/scams.js'

const list = (name) => new Set(readFileSync(new URL(`../extension/data/${name}.txt`, import.meta.url), 'utf8').split('\n'))
const scams = list('scams')
const fine = list('fine')
const me = '0xCc6685420EB55C8861C89076031a597dCac67Cfd'
const site = { accounts: { ethereum: me, solana: 'So11111111111111111111111111111111111111112' } }
const refuses = (code, work) => assert.throws(work, (error) => error.code === code)

test('real sites pass and fake ones do not', () => {
  for (const host of ['uniswap.org', 'app.uniswap.org', 'jup.ag', 'www.jup.ag', 'raydium.io', 'opensea.io', 'magiceden.io', 'phantom.com', 'lido.fi', 'stake.lido.fi', 'app.aave.com', 'metamask.io', 'portfolio.metamask.io', 'pump.fun', 'google.com', 'github.com', 'orca.so', 'pancakeswap.finance', 'solscan.io', 'youtube.com', 'x.com', 'allegro.pl', 'adixlink.pl']) {
    assert.equal(lookalike(host), null, host)
    assert.equal(listed(host, scams, fine), false, host)
  }
  for (const [host, real] of [['uniswaq.org', 'uniswap.org'], ['app.uniswap-claim.com', 'uniswap.org'], ['raydiurn.io', 'raydium.io'], ['jupiter-airdrop.xyz', 'jup.ag'], ['0pensea.com', 'opensea.io'], ['xn--unswap-4va.org', 'uniswap.org'], ['xn--unswap-qvf.org', 'uniswap.org'], ['metarnask.io', 'metamask.io'], ['phantom.com.evil.io', null], ['magiceden.co.uk', 'magiceden.io']]) assert.equal(lookalike(host), real, host)
  for (const host of ['trezor.us', 'suite.trezor.run', 'deep.under.nfts-mints.com']) assert.ok(listed(host, scams, fine), host)
})

test('decodes international names like the platform does', async () => {
  const { domainToUnicode } = await import('node:url')
  for (const host of ['xn--unswap-4va.org', 'xn--e1afmkfd.com', 'xn--80ak6aa92e.com']) assert.ok(domainToUnicode(host))
  assert.equal(lookalike('xn--80ak6aa92e.com'), null)
})

test('ethereum requests', () => {
  assert.deepEqual(ethereum('eth_accounts', [], undefined, '0x1'), { result: [] })
  assert.deepEqual(ethereum('eth_requestAccounts', undefined, site, '0x1'), { result: [me] })
  assert.deepEqual(ethereum('eth_requestAccounts', [], undefined, '0x1').connect, ['ethereum'])
  refuses(4100, () => ethereum('personal_sign', ['0x68', me], undefined, '0x1'))
  refuses(4100, () => ethereum('personal_sign', ['0x68', me.replace('C', '1')], site, '0x1'))
  assert.equal(ethereum('personal_sign', ['0x6869', me.toLowerCase()], site, '0x1').ask.message, '0x6869')
  assert.equal(ethereum('personal_sign', [me, 'hi'], site, '0x1').ask.message, '0x6869')
  assert.equal(ethereum('personal_sign', ['żółw', me], site, '0x1').ask.message, '0xc5bcc3b3c58277')
  const sent = ethereum('eth_sendTransaction', [{ from: me, to: me, value: '0x0de0b6b3a7640000' }], site, '0x1').ask
  assert.equal(sent.value, '0xde0b6b3a7640000')
  assert.equal(sent.data, '0x')
  refuses(-32602, () => ethereum('eth_sendTransaction', [{ from: me, data: '0x60' }], site, '0x1'))
  refuses(-32602, () => ethereum('eth_sendTransaction', [{ to: me, data: '0x60', input: '0x61' }], site, '0x1'))
  refuses(-32602, () => ethereum('eth_sendTransaction', [{ to: me, value: '-1' }], site, '0x1'))
  refuses(4901, () => ethereum('eth_sendTransaction', [{ to: me, chainId: '0x89' }], site, '0x1'))
  refuses(4902, () => ethereum('wallet_switchEthereumChain', [{ chainId: '0x89' }], site, '0x1'))
  assert.deepEqual(ethereum('wallet_switchEthereumChain', [{ chainId: '0x1' }], site, '0x1'), { result: null })
  refuses(4200, () => ethereum('eth_sign', [me, '0x00'], site, '0x1'))
  refuses(4200, () => ethereum('eth_sendRawTransaction', ['0x00'], site, '0x1'))
  assert.equal(ethereum('eth_signTypedData_v4', [me, { a: 1 }], site, '0x1').ask.data, '{"a":1}')
  assert.equal(ethereum('eth_call', [{}, 'latest'], undefined, '0x1').read.method, 'eth_call')
})

test('solana requests', () => {
  const mine = site.accounts.solana
  assert.equal(bytes58(mine).length, 32)
  assert.equal(bytes58('11111111111111111111111111111111').length, 32)
  assert.equal(atob(keyed(mine).accounts[0].publicKey).length, 32)
  assert.deepEqual(solana({ method: 'connect', silent: true }, undefined, 'solana:mainnet'), { result: { accounts: [] } })
  assert.deepEqual(solana({ method: 'connect' }, undefined, 'solana:mainnet').connect, ['solana'])
  refuses(4100, () => solana({ method: 'signMessage', accounts: ['other'], messages: ['aGk='] }, site, 'solana:mainnet'))
  refuses(4901, () => solana({ method: 'signTransaction', chain: 'solana:devnet', accounts: [mine], transactions: ['aGk='] }, site, 'solana:mainnet'))
  refuses(-32602, () => solana({ method: 'signTransaction', accounts: [], transactions: ['aGk='] }, site, 'solana:mainnet'))
  assert.equal(solana({ method: 'signAndSendTransaction', accounts: [mine], transactions: ['aGk='] }, site, 'solana:mainnet').ask.kind, 'solana.send')
})

test('money', () => {
  assert.equal(units('1.5', 9), 1500000000n)
  assert.equal(units('0,25', 18), 250000000000000000n)
  assert.equal(units('.5', 6), 500000n)
  for (const bad of ['', '.', '1.2.3', '-1', '1e5', 'abc', '1.0000001']) assert.equal(units(bad, 6), null, bad)
  assert.equal(plain('250000000000000000', 18), '0.25')
  assert.equal(plain('5', 0), '5')
  assert.equal(shown('1234567891234', 6), '1,234,567')
  assert.equal(shown('1500000000', 9), '1.5')
  assert.equal(shown('33171', 8), '0.0003317')
  assert.equal(shown('0', 9), '0')
  const day = change({ coins: [{ value: 110, change: 10 }, { value: 50 }] })
  assert.ok(Math.abs(day.by - 10) < 1e-9 && Math.abs(day.percent - 10) < 1e-9)
  assert.equal(ago(1000, 1030), 'Updated just now')
  assert.equal(ago(1000, 1000 + 7200), 'Updated 2 h ago')
})
