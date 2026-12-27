(function () {
  'use strict'
  if (window.top !== window || location.protocol !== 'https:') return

  const api = globalThis.browser ?? globalThis.chrome
  const waiting = new Map()
  let timer
  let note
  let phase

  const say = (body) => api.runtime.sendMessage(body).catch(() => null)
  const reply = (id, body) => window.postMessage({ spectra: 'page', id, ...body }, location.origin)

  const STYLE = `
    :host { all: initial; position: fixed; z-index: 2147483647; top: 16px; right: 16px; }
    .note { display: flex; align-items: center; gap: 14px; box-sizing: border-box; width: 340px; max-width: calc(100vw - 32px); padding: 16px; border-radius: 26px; background: #000; color: #fafafa; font: 500 14px/1.35 -apple-system, system-ui, sans-serif; box-shadow: 0 16px 48px rgba(0, 0, 0, .45); animation: in .35s cubic-bezier(.3, .9, .3, 1); }
    svg { flex: none; width: 40px; height: 40px; }
    .words { flex: 1; min-width: 0; }
    b { display: block; font-weight: 650; font-size: 15px; }
    span { color: #a5a5ae; }
    button { flex: none; height: 38px; padding: 0 16px; border: 0; border-radius: 19px; background: #26262b; color: #fafafa; font: 600 14px -apple-system, system-ui, sans-serif; cursor: pointer; }
    button.main { background: #b18cff; color: #1b1033; }
    button:focus-visible { outline: 2px solid #cdb5ff; outline-offset: 2px; }
    @keyframes in { from { transform: translateY(-12px) } }
    @media (prefers-reduced-motion: reduce) { .note { animation: none } }
  `

  const element = (name, words, kind) => {
    const made = document.createElement(name)
    if (words) made.textContent = words
    if (kind) made.className = kind
    return made
  }

  function logo() {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
    svg.setAttribute('viewBox', '27 25 54 54')
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path')
    path.setAttribute('fill', '#b18cff')
    path.setAttribute('d', 'M72.536 63.869A21 21 0 1 1 47.644 33.985A19.5006 19.5006 0 0 0 72.536 63.869Z')
    svg.append(path)
    return svg
  }

  function show(title, words, buttons) {
    hide()
    const host = document.createElement('div')
    const root = host.attachShadow({ mode: 'closed' })
    const style = new CSSStyleSheet()
    style.replaceSync(STYLE)
    root.adoptedStyleSheets = [style]
    const box = element('div', '', 'note')
    box.setAttribute('role', 'status')
    const text = element('div', '', 'words')
    text.append(element('b', title), element('span', words))
    box.append(logo(), text)
    for (const { name, main, act } of buttons) {
      const button = element('button', name, main ? 'main' : '')
      button.addEventListener('click', (event) => event.isTrusted && act())
      box.append(button)
    }
    root.append(box)
    document.documentElement.append(host)
    note = host
  }

  function hide() {
    note?.remove()
    note = undefined
  }

  function settle(ask, body) {
    const found = waiting.get(ask)
    if (!found) return
    waiting.delete(ask)
    found(body)
    if (!waiting.size) {
      clearInterval(timer)
      timer = undefined
      hide()
    }
  }

  async function check() {
    if (!waiting.size) return
    const answers = await say({ type: 'check', asks: [...waiting.keys()] })
    if (!answers) return
    const { now, ...rest } = answers
    for (const [ask, body] of Object.entries(rest)) settle(ask, body)
    if (waiting.size && now && now !== phase) explain(now)
  }

  function explain(now) {
    phase = now
    const [title, words] = now === 'phone' ? ['Open Spectra', 'Your phone has the request.'] : now === 'password' ? ['Enter your password', 'Your Mac asks for it.'] : ['Use Touch ID', 'Your Mac asks for your finger.']
    show(title, words, [{ name: 'Cancel', act: cancel }])
  }

  function wait(ask, now, done) {
    waiting.set(ask, done)
    timer ??= setInterval(check, 1000)
    explain(now ?? 'phone')
  }

  function cancel() {
    const asks = [...waiting.keys()]
    say({ type: 'cancel', asks })
    asks.forEach((ask) => settle(ask, { error: { code: 4001, message: 'You rejected this request.' } }))
  }

  window.addEventListener('message', async (event) => {
    if (event.source !== window || event.data?.spectra !== 'wallet' || !event.data.body) return
    const { id, body } = event.data
    const answer = await say({ type: 'call', body, title: document.title.slice(0, 80) })
    if (!answer) return reply(id, { error: { code: -32603, message: 'Spectra isn’t ready. Reload the page.' } })
    if (answer.wait) return wait(answer.wait, answer.now, (done) => reply(id, done))
    reply(id, answer)
  })

  window.addEventListener('pagehide', () => {
    if (waiting.size) say({ type: 'cancel', asks: [...waiting.keys()] })
  })

  api.runtime.onMessage.addListener((body) => {
    if (body?.type === 'left' && body.origin === location.origin) window.postMessage({ spectra: 'page', left: true }, location.origin)
  })

  function offer() {
    show('Pay with Spectra', 'Confirm it on your phone.', [{
      name: 'Pay',
      main: true,
      act: async () => {
        const answer = await say({ type: 'pay' })
        if (answer?.wait) return wait(answer.wait, answer.now, (done) => done.sent ? thank() : fail(done.error?.code === 4001 ? 'Nothing was paid.' : done.error?.message))
        fail(answer?.error?.message)
      },
    }])
  }

  const thank = () => setTimeout(() => show('Payment sent', 'The store confirms it here.', [{ name: 'Done', act: hide }]))
  const fail = (words) => setTimeout(() => show('Not paid', words || 'Try again in a moment.', [{ name: 'Try again', main: true, act: offer }]))

  say({ type: 'visit' }).then((told) => {
    if (told?.pay) document.body ? offer() : addEventListener('DOMContentLoaded', offer, { once: true })
  })
})()
