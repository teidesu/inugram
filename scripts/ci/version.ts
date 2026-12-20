import fs from 'node:fs/promises'

const worktree = process.argv.includes('--pluginless') ? 'worktree-pluginless' : 'worktree'
const props = await fs.readFile(`${worktree}/gradle.properties`, 'utf8')
const appVerName = /^APP_VERSION_NAME=(.+)$/m.exec(props)?.[1]
if (!appVerName) throw new Error('failed to read APP_VERSION_NAME')
const appVerCode = /^APP_VERSION_CODE=(\d+)$/m.exec(props)?.[1]
if (!appVerCode) throw new Error('failed to read APP_VERSION_CODE')

const buildNum = Number(process.env.INU_BUILD ?? '1')
if (!Number.isInteger(buildNum) || buildNum < 1) {
  throw new Error(`invalid INU_BUILD: ${process.env.INU_BUILD}`)
}

const sha = process.env.GITHUB_SHA ?? ''
const shortSha = sha.slice(0, 7)
const verName = `${appVerName}-${shortSha}`
const verCode = buildNum
const apkFullName = `inugram-${verName}-${verCode}-full.apk`
const apkPluginlessName = `inugram-${verName}-${verCode}-pluginless.apk`
const apkFdroidName = `inugram-${verName}-${verCode}-fdroid.apk`
const tag = `v${appVerName}-${buildNum}`

const out = {
  'app-ver-name': appVerName,
  'app-ver-code': appVerCode,
  'build-num': String(buildNum),
  'ver-name': verName,
  'ver-code': String(verCode),
  'apk-full-name': apkFullName,
  'apk-pluginless-name': apkPluginlessName,
  'apk-fdroid-name': apkFdroidName,
  tag,
}

const githubOutput = process.env.GITHUB_OUTPUT
if (githubOutput) {
  const lines = `${Object.entries(out).map(([k, v]) => `${k}=${v}`).join('\n')}\n`
  await fs.appendFile(githubOutput, lines)
}

console.log(JSON.stringify(out, null, 2))
