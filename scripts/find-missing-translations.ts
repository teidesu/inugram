import fs from 'node:fs/promises'
import { join, relative } from 'node:path'
import { $ } from 'zx'
import { rootDir } from './config.js'

$.verbose = false

const iso = process.argv[2]
if (!iso) {
  throw new Error('ISO code required, e.g. `tsx scripts/find-missing-translations.ts ru`')
}

const baseFile = join(rootDir, 'src/res/values/strings_inu.xml')
const langFile = join(rootDir, `src/res/values-${iso}/strings_inu.xml`)

const entryRe = /<(string|plurals)\s+name="([^"]+)">[\s\S]*?<\/\1>/g
const entryNameRe = /<(?:string|plurals)\s+name="([^"]+)">/

async function parseEntries(file: string) {
  const text = await fs.readFile(file, 'utf8')
  const map = new Map<string, string>()
  for (const m of text.matchAll(entryRe)) {
    map.set(m[2], m[0])
  }
  return map
}

async function blameKeyTimes(file: string) {
  const rel = relative(rootDir, file)
  // blame the working tree (not HEAD) so uncommitted edits count as touched-now
  const out = (await $({ cwd: rootDir })`git blame --line-porcelain -w -M -C -- ${rel}`).stdout
  const map = new Map<string, number>()
  let time = 0
  let plural: string | null = null
  for (const line of out.split('\n')) {
    if (line.startsWith('author-time ')) {
      time = Number.parseInt(line.slice(12), 10)
    } else if (line.startsWith('\t')) {
      const key = line.slice(1).match(entryNameRe)?.[1] ?? plural
      if (key) map.set(key, Math.max(map.get(key) ?? 0, time))
      if (line.includes('<plurals')) plural = key
      if (line.includes('</plurals>')) plural = null
    }
  }
  return map
}

const [base, lang, baseTimes, langTimes] = await Promise.all([
  parseEntries(baseFile),
  parseEntries(langFile),
  blameKeyTimes(baseFile),
  blameKeyTimes(langFile),
])

const missing = [...base.keys()].filter(key => !lang.has(key))
const extra = [...lang.keys()].filter(key => !base.has(key))

console.log(`# Missing translations (${missing.length}) — present in values/ but not in values-${iso}/`)
console.log()
if (missing.length === 0) {
  console.log('(none)')
} else {
  for (const key of missing) {
    console.log(base.get(key))
  }
}

console.log()
console.log(`# Extra translations (${extra.length}) — present in values-${iso}/ but not in values/`)
console.log()
if (extra.length === 0) {
  console.log('(none)')
} else {
  for (const key of extra) {
    console.log(lang.get(key))
  }
}

const stale: string[] = []
for (const key of base.keys()) {
  if (!lang.has(key)) continue
  const bt = baseTimes.get(key)
  const lt = langTimes.get(key)
  if (bt !== undefined && lt !== undefined && bt > lt) stale.push(key)
}

console.log()
console.log(`# Stale translations (${stale.length}) — base line touched after translation, may need re-check`)
console.log()
if (stale.length === 0) {
  console.log('(none)')
} else {
  for (const key of stale) {
    console.log(`<!-- ${key} -->`)
    console.log(base.get(key))
    console.log(lang.get(key))
    console.log()
  }
}
