import { createInterface } from 'node:readline'
import { createCode, finish, open, seal } from '../extension/lib/link.js'

const waiting = await createCode(true)
let link
console.log(waiting.code)
for await (const line of createInterface({ input: process.stdin })) {
  if (!link) {
    const met = await finish(waiting, line)
    link = met?.link
    console.log(met ? await seal(link, { heard: met.body }) : 'refused')
  } else {
    const body = await open(link, line)
    console.log(body ? await seal(link, { heard: body }) : 'refused')
  }
}
