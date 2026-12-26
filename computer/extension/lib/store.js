const NAME = 'spectra'
let opening

const open = () => (opening ??= new Promise((ready, fail) => {
  const request = indexedDB.open(NAME, 1)
  request.onupgradeneeded = () => request.result.createObjectStore('all')
  request.onsuccess = () => ready(request.result)
  request.onerror = () => {
    opening = undefined
    fail(request.error)
  }
}))

async function run(mode, work) {
  const base = await open()
  return new Promise((ready, fail) => {
    const change = base.transaction('all', mode)
    const request = work(change.objectStore('all'))
    change.oncomplete = () => ready(request.result)
    change.onerror = () => fail(change.error)
    change.onabort = () => fail(change.error)
  })
}

export const load = (key) => run('readonly', (all) => all.get(key))
export const save = (key, value) => run('readwrite', (all) => (value === undefined ? all.delete(key) : all.put(value, key)))
