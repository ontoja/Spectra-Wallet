import { readFileSync, readdirSync } from 'node:fs'

const made = new URL('dist/extension/', import.meta.url)
const inside = new URL('dist/xcode/Build/Products/Release/Spectra%20for%20Safari.app/Contents/PlugIns/Spectra%20for%20Safari%20Extension.appex/Contents/Resources/', import.meta.url)
const files = readdirSync(made, { recursive: true, withFileTypes: true }).filter((one) => one.isFile() && !one.name.startsWith('.')).map((one) => `${one.parentPath}/${one.name}`.replaceAll('//', '/').slice(decodeURIComponent(made.pathname).length))
const same = (file) => {
  try {
    return readFileSync(new URL(encodeURI(file), made)).equals(readFileSync(new URL(encodeURI(file), inside)))
  } catch {
    return false
  }
}
const wrong = files.filter((file) => !same(file))
if (wrong.length) {
  console.error(`Missing or old in the Mac app: ${wrong.join(', ')}. Add new files to safari/Spectra for Safari.xcodeproj/project.xcproj.`)
  process.exit(1)
}
console.log(`The Mac app has all ${files.length} files`)
