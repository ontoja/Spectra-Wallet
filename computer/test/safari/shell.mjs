import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { createInterface } from 'node:readline'

export const sleep = (time) => new Promise((done) => setTimeout(done, time))

export async function openSafari(shell, extension, shots) {
  const safari = spawn(shell, [extension, randomUUID()], { stdio: ['pipe', 'pipe', 'ignore'] })
  const waiting = []
  const events = []
  createInterface({ input: safari.stdout }).on('line', (line) => {
    if (!line.startsWith('{')) return
    const body = JSON.parse(line)
    if ('loaded' in body || 'opens' in body || 'loads' in body) return events.push(body)
    waiting.shift()?.(body)
  })
  const tell = (body) => safari.stdin.write(JSON.stringify(body) + '\n')
  const say = (body) => new Promise((done) => {
    waiting.push(done)
    tell(body)
  })
  const js = async (code, where) => {
    const answer = await say({ do: 'js', code, in: where })
    if (answer.error) throw new Error(answer.error)
    return answer.value
  }
  const text = () => js('return document.body.innerText', 'popup')
  const until = async (work, what, limit = 40_000) => {
    for (const end = Date.now() + limit; Date.now() < end; await sleep(200)) {
      const found = await work().catch(() => null)
      if (found) return found
    }
    throw new Error(`Waited too long for ${what}: ${await text().catch(() => '')}`)
  }
  const popup = async (path, wide = 380, high = 600) => {
    tell({ do: 'popup', path, wide, high })
    await until(() => js('return document.body.innerText.trim().length > 5', 'popup'), 'the popup')
    await js('const still = document.createElement("style"); still.textContent = "* { animation: none !important; transition: none !important }"; document.head.append(still); return true', 'popup')
  }
  const press = (words) => js(`const one = [...document.querySelectorAll('button')].find((b) => b.textContent.includes(${JSON.stringify(words)}) || b.getAttribute('aria-label') === ${JSON.stringify(words)}); if (!one) throw new Error('No button ' + ${JSON.stringify(words)}); one.click(); return true`, 'popup')
  const shot = (name, where) => say({ do: 'shot', in: where, path: `${shots}/${name}.png` })
  const page = async (url, html) => {
    const seen = events.length
    tell({ do: 'page', url, html })
    await until(async () => events.slice(seen).some((one) => one.loaded?.startsWith(url)), url)
  }
  const started = await new Promise((done) => waiting.push(done))
  return { started, tell, say, js, text, until, popup, press, shot, page, events, close: () => safari.kill() }
}
