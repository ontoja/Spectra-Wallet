import { execFileSync } from 'node:child_process'
import { cpSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'

const here = new URL('.', import.meta.url).pathname
const out = resolve(process.argv[2] ?? join(here, 'dist/public'))
const { version } = JSON.parse(readFileSync(join(here, 'extension/manifest.json'), 'utf8'))
const kept = Object.fromEntries(readFileSync(join(here, '../local.properties'), 'utf8').split('\n').filter((line) => line.includes('=')).map((line) => line.split(/=(.*)/s)))
const secrets = ['helius.key', 'etherscan.key', 'signing.password'].map((name) => kept[name]?.trim()).filter(Boolean)
const run = (program, ...rest) => execFileSync(program, rest, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })

const sign = (bundle, rights) => {
  const file = join(work, 'rights.plist')
  writeFileSync(file, `<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict>${rights.map((one) => `<key>com.apple.security.${one}</key><true/>`).join('')}</dict></plist>`)
  run('codesign', '--force', '--sign', '-', '--options', 'runtime', '--entitlements', file, bundle)
}

const work = mkdtempSync(join(tmpdir(), 'spectra-public-'))
try {
  for (const name of ['extension', 'safari', 'build.mjs', 'check.mjs']) cpSync(join(here, name), join(work, name), { recursive: true })
  run('node', join(work, 'build.mjs'), `--relay=${kept['link.relay']}`, `--names=${kept['names.servers']}`, `--stores=${kept['pay.hosts'] ?? ''}`)
  run(
    'xcodebuild', '-quiet', '-project', join(work, 'safari/Spectra for Safari.xcodeproj'), '-scheme', 'Spectra for Safari', '-configuration', 'Release', '-derivedDataPath', join(work, 'dist/xcode'), '-destination', 'generic/platform=macOS',
    'CODE_SIGN_STYLE=Manual', 'CODE_SIGN_IDENTITY=-', 'DEVELOPMENT_TEAM=', 'CODE_SIGN_INJECT_BASE_ENTITLEMENTS=NO', 'ARCHS=arm64 x86_64', 'ONLY_ACTIVE_ARCH=NO', `MARKETING_VERSION=${version}`, 'build',
  )
  run('node', join(work, 'check.mjs'))
  const app = join(work, 'dist/xcode/Build/Products/Release/Spectra for Safari.app')
  const inside = join(app, 'Contents/PlugIns/Spectra for Safari Extension.appex')
  sign(inside, ['app-sandbox', 'files.user-selected.read-only'])
  sign(app, ['app-sandbox', 'files.user-selected.read-only', 'network.client'])
  run('codesign', '--verify', '--deep', '--strict', app)
  const signed = run('sh', '-c', 'codesign -d --entitlements - --xml "$1" 2>&1; codesign -dvv "$1" 2>&1', 'sh', inside)
  if (!signed.includes('com.apple.security.app-sandbox')) throw new Error('The extension has no sandbox, so Safari would not load it')
  if (signed.includes('get-task-allow') || !signed.includes('Signature=adhoc')) throw new Error('The extension is signed for development')
  const hidden = [...secrets, 'workers.dev', 'Apple Development', process.env.USER && `/Users/${process.env.USER}`].filter(Boolean)
  for (const file of readdirSync(app, { recursive: true, withFileTypes: true }).filter((one) => one.isFile())) {
    const bytes = readFileSync(join(file.parentPath, file.name))
    const found = hidden.findIndex((text) => bytes.includes(text))
    if (found >= 0) throw new Error(`${file.name} holds something private (${found < secrets.length ? 'a key' : hidden[found]})`)
  }
  mkdirSync(out, { recursive: true })
  const zip = join(out, `Spectra-${version}-mac.zip`)
  rmSync(zip, { force: true })
  run('ditto', '-c', '-k', '--keepParent', '--norsrc', '--noextattr', app, zip)
  console.log(`${zip}\n${run('lipo', '-archs', join(app, 'Contents/MacOS/Spectra for Safari')).trim()}`)
} finally {
  rmSync(work, { recursive: true, force: true })
}
