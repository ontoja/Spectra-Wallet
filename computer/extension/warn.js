const api = globalThis.browser ?? globalThis.chrome
const given = new URLSearchParams(location.hash.slice(1))
const byId = (id) => document.getElementById(id)

let page
try {
  page = new URL(given.get('address'))
  if (page.protocol !== 'https:') page = undefined
} catch {}

const real = /^[a-z0-9.-]+$/.test(given.get('real') ?? '') ? given.get('real') : null
const similar = given.get('kind') === 'similar' && real

byId('title').textContent = similar ? `This isn’t ${real}` : 'This site steals crypto'
byId('words').textContent = similar ? 'The address only looks similar. Fake sites copy real ones to empty your wallet, so Spectra stopped its request.' : 'It’s on a public list of scam sites. Don’t connect your wallet, and never type your recovery phrase.'
byId('site').textContent = page?.host ?? ''
byId('leave').textContent = similar ? `Go to ${real}` : 'Leave this site'
byId('stay').textContent = similar ? 'I trust this site' : 'Open it anyway'

byId('leave').addEventListener('click', async () => {
  if (similar) return location.replace(`https://${real}`)
  const tab = await api.tabs.getCurrent().catch(() => null)
  if (tab?.id !== undefined) {
    await api.tabs.create({})
    await api.tabs.remove(tab.id)
  } else history.go(-2)
})

byId('stay').addEventListener('click', async () => {
  if (!page) return
  await api.runtime.sendMessage({ type: 'trust', address: page.href })
  location.replace(page.href)
})
