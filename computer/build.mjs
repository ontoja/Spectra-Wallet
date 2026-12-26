import { cpSync, readFileSync, rmSync, writeFileSync } from 'node:fs'

const here = new URL('.', import.meta.url)
const given = Object.fromEntries(process.argv.slice(2).map((one) => one.replace(/^--/, '').split(/=(.*)/s)))
let kept = {}
try {
  kept = Object.fromEntries(readFileSync(new URL('../local.properties', here), 'utf8').split('\n').filter((line) => /^[\w.]+=/.test(line)).map((line) => line.split(/=(.*)/s)))
} catch {}

const relay = (given.relay ?? kept['link.relay'] ?? '').trim()
const stores = (given.stores ?? kept['pay.hosts'] ?? '').split(',').map((one) => one.trim().toLowerCase()).filter(Boolean)
const names = Object.fromEntries((given.names ?? kept['names.servers'] ?? '').split(',').map((one) => one.trim().split(/=(.*)/s)).filter(([wallet, server]) => /^[a-z][a-z0-9-]{1,19}$/.test(wallet) && server).map(([wallet, server]) => [wallet, server.trim().replace(/\/$/, '')]))
if (!given.names && Object.values(names).some((server) => !/^https:\/\/[a-z0-9.-]+(:\d+)?$/.test(server))) throw new Error('names.servers must start with https://')
if (relay && !/^https:\/\/[a-z0-9.-]+(:\d+)?\/?$/.test(relay) && !given.relay) throw new Error('link.relay must start with https://')

const out = new URL(given.out ? `file://${given.out}/` : 'dist/extension/', here)
rmSync(out, { recursive: true, force: true })
cpSync(new URL('extension/', here), out, { recursive: true })
const file = new URL('config.js', out)
const config = readFileSync(file, 'utf8').replace("RELAY = ''", `RELAY = ${JSON.stringify(relay)}`).replace('STORES = []', `STORES = ${JSON.stringify(stores)}`).replace('NAMES = {}', `NAMES = ${JSON.stringify(names)}`)
writeFileSync(file, config)
console.log(`Extension ready in ${out.pathname}${relay ? '' : ', without a server address'}`)
