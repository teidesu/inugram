import type { TelegramClient } from '@mtcute/node'
import type { Expression } from '@oxc-project/types'
import type { ResolvedPluginConfig } from '../utils/config.js'
import type { Manifest } from '../utils/manifest.js'
import { spawn } from 'node:child_process'
import { existsSync } from 'node:fs'
import fs from 'node:fs/promises'
import { homedir } from 'node:os'
import { dirname, join, relative } from 'node:path'
import process from 'node:process'
import { createInterface } from 'node:readline/promises'
import { parseFile } from '../routines/find.js'
import { configArgs, defineCommand } from '../utils/args.js'
import { findManifestDeclarator } from '../utils/config.js'
import { CliError, color, step, success, warn } from '../utils/log.js'
import { resolveManifestId } from '../utils/manifest.js'
import { loadProject } from '../utils/project.js'
import { buildOnce, reportOutcome } from './build.js'

type Mtcute = typeof import('@mtcute/node')

/** the app reads a repo post's manifest from at most this much of the file: `PluginRepos.HEADER_MAX` */
const HEADER_MAX = 64 * 1024
const BUMPS = ['major', 'minor', 'patch'] as const

const configDir = join(process.env.XDG_CONFIG_HOME ?? join(homedir(), '.config'), 'inugram')
const headerCacheFile = join(process.env.XDG_CACHE_HOME ?? join(homedir(), '.cache'), 'inugram', 'repo-headers.json')

interface Release {
  plugin: ResolvedPluginConfig
  repo: string
  id: string
  version: string
}

interface Published {
  version: string | null
  link: string
}

async function prompt(question: string): Promise<string> {
  const rl = createInterface({ input: process.stdin, output: process.stdout })
  try {
    return (await rl.question(question)).trim()
  } finally {
    rl.close()
  }
}

function detectPackageManager(root: string): string {
  const agent = process.env.npm_config_user_agent?.split('/')[0]
  if (agent === 'pnpm' || agent === 'yarn' || agent === 'bun' || agent === 'npm') return agent
  if (existsSync(join(root, 'pnpm-lock.yaml'))) return 'pnpm'
  if (existsSync(join(root, 'yarn.lock'))) return 'yarn'
  if (existsSync(join(root, 'bun.lock')) || existsSync(join(root, 'bun.lockb'))) return 'bun'
  return 'npm'
}

async function installDevDependency(root: string, name: string) {
  const manager = detectPackageManager(root)
  const args = [manager === 'npm' ? 'install' : 'add', '-D', name]
  step(`${manager} ${args.join(' ')}`)
  const child = spawn(manager, args, { cwd: root, stdio: 'inherit', shell: process.platform === 'win32' })
  const code = await new Promise<number | null>((resolve, reject) => {
    child.once('error', reject)
    child.once('exit', resolve)
  })
  if (code !== 0) throw new CliError(`${manager} exited with ${code}`)
}

function isMtcuteMissing(error: unknown): boolean {
  return (error as { code?: string }).code === 'ERR_MODULE_NOT_FOUND' && String(error).includes('@mtcute/node')
}

async function loadMtcute(root: string): Promise<Mtcute> {
  try {
    return await import('@mtcute/node')
  } catch (error) {
    if (!isMtcuteMissing(error)) throw error
  }
  const missing = '@mtcute/node is not installed: inu publish needs it, add it to devDependencies'
  if (!process.stdin.isTTY) throw new CliError(missing)
  const answer = await prompt('@mtcute/node is not installed, inu publish needs it. install it now? [Y/n] ')
  if (answer !== '' && !/^y(?:es)?$/i.test(answer)) throw new CliError(missing)
  await installDevDependency(root, '@mtcute/node')
  try {
    return await import('@mtcute/node')
  } catch (error) {
    if (!isMtcuteMissing(error)) throw error
    throw new CliError('@mtcute/node is installed now, run inu publish again')
  }
}

/** where `@mtcute/create-bot` keeps the api credentials, so the two share them */
function getMtcuteConfigPath(): string {
  if (process.platform === 'darwin') return join(homedir(), 'Library', 'Application Support', 'mtcute-create.json')
  if (process.platform === 'win32') return join(process.env.APPDATA ?? homedir(), 'mtcute-create.json')
  return join(homedir(), '.local', 'share', 'mtcute-create.json')
}

async function getApiCredentials(): Promise<{ apiId: number, apiHash: string }> {
  const envId = Number(process.env.INU_API_ID)
  const envHash = process.env.INU_API_HASH
  if (envId && envHash) return { apiId: envId, apiHash: envHash }

  const file = getMtcuteConfigPath()
  const saved = await fs.readFile(file, 'utf8').then(it => JSON.parse(it) as { apiId: number, apiHash: string }, () => null)
  if (saved) return saved
  if (!process.stdin.isTTY) throw new CliError('set INU_API_ID and INU_API_HASH, from https://my.telegram.org')

  const apiId = Number(await prompt('api_id (from https://my.telegram.org): '))
  const apiHash = await prompt('api_hash: ')
  if (!Number.isInteger(apiId) || apiId <= 0 || apiHash === '') throw new CliError('invalid api_id or api_hash')
  await fs.mkdir(dirname(file), { recursive: true })
  await fs.writeFile(file, JSON.stringify({ apiId, apiHash }, null, 2))
  return { apiId, apiHash }
}

async function connect(mtcute: Mtcute): Promise<TelegramClient> {
  const credentials = await getApiCredentials()
  // a session string rather than mtcute's sqlite storage, whose native module package managers may not build
  const sessionFile = join(configDir, 'publish.session')
  const session = process.env.INU_SESSION ?? await fs.readFile(sessionFile, 'utf8').then(it => it.trim(), () => undefined)
  const tg = new mtcute.TelegramClient({
    ...credentials,
    storage: new mtcute.MemoryStorage(),
    // an update still being handled during `destroy()` re-arms a 30s peer write timer after storage closed,
    // keeping the process alive; nothing here needs updates
    disableUpdates: true,
  })
  const ask = (question: string) => () => {
    if (!process.stdin.isTTY) throw new CliError('not logged in: run inu publish in a terminal once, or set INU_SESSION')
    return tg.input(question)
  }
  try {
    const me = await tg.start({
      session,
      phone: ask('phone: '),
      code: ask('code: '),
      password: ask('2fa password: '),
    })
    if (process.env.INU_SESSION === undefined) {
      await fs.mkdir(configDir, { recursive: true, mode: 0o700 })
      await fs.writeFile(sessionFile, await tg.exportSession(), { mode: 0o600 })
    }
    step(`logged in as ${me.displayName}`)
    return tg
  } catch (error) {
    await tg.destroy()
    throw error
  }
}

/** The manifest of a published plugin, read the way `PluginManifestParser` does */
function parsePublishedManifest(source: string): Manifest | null {
  const directives = new Map<string, string>()
  let inBlock = false
  for (const rawLine of source.split('\n')) {
    const line = rawLine.trim()
    if (!line.startsWith('//')) {
      if (inBlock) continue
      if (directives.size > 0) break
      continue
    }
    const body = line.slice(2).trim()
    if (body === '==/InuPlugin==') break
    if (body === '==InuPlugin==') {
      inBlock = true
      continue
    }
    const match = inBlock ? /^@(\S+)(?:\s(.*))?$/.exec(body) : null
    const token = match?.[1].toLowerCase()
    if (token !== undefined && !directives.has(token)) directives.set(token, match?.[2]?.trim() ?? '')
  }
  const name = directives.get('name')
  if (!name) return null
  return { name, id: directives.get('id'), author: directives.get('author'), version: directives.get('version') }
}

/** Manifests of repo posts by document id, which never changes content; null for a file that is not a plugin */
async function readHeaderCache(): Promise<Map<string, Manifest | null>> {
  try {
    return new Map(Object.entries(JSON.parse(await fs.readFile(headerCacheFile, 'utf8')) as Record<string, Manifest | null>))
  } catch {
    return new Map()
  }
}

async function writeHeaderCache(headers: Map<string, Manifest | null>) {
  await fs.mkdir(dirname(headerCacheFile), { recursive: true })
  await fs.writeFile(headerCacheFile, JSON.stringify(Object.fromEntries(headers)))
}

/** The newest post of each of [ids] in [repo]; the app offers only the newest one as an update */
async function findPublished(
  mtcute: Mtcute,
  tg: TelegramClient,
  headers: Map<string, Manifest | null>,
  repo: string,
  ids: Set<string>,
): Promise<Map<string, Published>> {
  const found = new Map<string, Published>()
  for await (const message of tg.iterSearchMessages({ chatId: repo, filter: mtcute.SearchFilters.Document })) {
    const media = message.media
    if (media?.type !== 'document' || !media.fileName?.toLowerCase().endsWith('.inu.js')) continue
    const documentId = media.raw.id.toString()
    let manifest = headers.get(documentId)
    if (manifest === undefined) {
      manifest = parsePublishedManifest(new TextDecoder().decode(await tg.downloadAsBuffer(media, { limit: HEADER_MAX })))
      headers.set(documentId, manifest)
    }
    const id = manifest && resolveManifestId(manifest)
    if (!manifest || id === null || !ids.has(id) || found.has(id)) continue
    found.set(id, { version: manifest.version ?? null, link: message.link })
    if (found.size === ids.size) break
  }
  return found
}

function bumpVersion(version: string, bump: typeof BUMPS[number]): string {
  const parts = version.split('.')
  if (parts.length > 3 || !parts.every(it => /^\d+$/.test(it))) {
    throw new CliError(`cannot bump version '${version}': not of the form 1.2.3`)
  }
  const [major = 0, minor = 0, patch = 0] = parts.map(Number)
  if (bump === 'major') return `${major + 1}.0.0`
  if (bump === 'minor') return `${major}.${minor + 1}.0`
  return `${major}.${minor}.${patch + 1}`
}

function unwrapExpression(node: Expression | null | undefined): Expression | null {
  while (node && (node.type === 'TSSatisfiesExpression' || node.type === 'TSAsExpression' || node.type === 'ParenthesizedExpression')) {
    node = node.expression
  }
  return node ?? null
}

async function writeEntryVersion(root: string, plugin: ResolvedPluginConfig, version: string) {
  const source = await fs.readFile(plugin.entry, 'utf8')
  const declarator = findManifestDeclarator(parseFile(plugin.entry, source).program)
  const object = declarator?.type === 'VariableDeclarator' ? unwrapExpression(declarator.init) : null
  const property = object?.type === 'ObjectExpression'
    ? object.properties.find(it => it.type === 'Property' && !it.computed
      && ((it.key.type === 'Identifier' && it.key.name === 'version') || (it.key.type === 'Literal' && it.key.value === 'version')))
    : undefined
  const value = property?.type === 'Property' ? property.value : null
  if (value?.type !== 'Literal' || typeof value.value !== 'string') {
    throw new CliError(`${relative(root, plugin.entry)}: --bump needs the version in the entry's \`export const manifest\``)
  }
  const quote = source[value.start]
  await fs.writeFile(plugin.entry, `${source.slice(0, value.start)}${quote}${version}${quote}${source.slice(value.end)}`)
}

function createCaption(mtcute: Mtcute, manifest: Manifest, notes: string | undefined) {
  const { name, version = '', description } = manifest
  const summary = typeof description === 'string' ? description : description?.en ?? Object.values(description ?? {})[0]
  const blocks = [`**${mtcute.md.escape(name)}** ${mtcute.md.escape(version)}`, summary, notes?.trim()]
  return mtcute.md(blocks.filter(Boolean).join('\n\n'))
}

export const publishCmd = defineCommand({
  meta: { name: 'publish', description: 'build and post plugins to their repo channel, skipping versions already there' },
  args: {
    ...configArgs,
    names: {
      type: 'positional',
      required: false,
      description: 'plugins to publish',
    },
    message: {
      type: 'string',
      alias: 'm',
      description: 'release notes, telegram markdown',
    },
    bump: {
      type: 'string',
      description: `bump the entry's manifest version first: ${BUMPS.join(', ')}`,
    },
    force: {
      type: 'boolean',
      default: false,
      description: 'publish even when the repo has a newer version',
    },
    dryRun: {
      type: 'boolean',
      default: false,
      description: 'show what would be published without posting or bumping',
    },
  },
  run: async ({ args }) => {
    const bump = args.bump as typeof BUMPS[number] | undefined
    if (bump !== undefined && !BUMPS.includes(bump)) throw new CliError(`--bump must be one of ${BUMPS.join(', ')}`)

    const { config, plugins } = await loadProject(args)
    const configName = relative(config.root, config.configFile)
    const releases: Release[] = []
    for (const plugin of plugins) {
      const repo = plugin.repo
      if (repo === null) {
        if (args._.length > 0) throw new CliError(`${plugin.slug} has no repo: set \`repo\` in ${configName}`)
        continue
      }
      const id = resolveManifestId(plugin.manifest)
      if (id === null) throw new CliError(`${plugin.slug} has no id, so the app could never update it`)
      if (plugin.manifest.version === undefined) throw new CliError(`${plugin.slug} has no version`)
      let version = plugin.manifest.version
      if (bump !== undefined) {
        if (plugin.entryManifest.manifest?.version === undefined) {
          throw new CliError(`${relative(config.root, plugin.entry)}: --bump needs the version in the entry's \`export const manifest\``)
        }
        version = bumpVersion(version, bump)
        plugin.manifest = { ...plugin.manifest, version }
      }
      releases.push({ plugin, repo, id, version })
    }
    if (releases.length === 0) throw new CliError(`no plugin has a repo: set \`repo\` in ${configName}`)

    const mtcute = await loadMtcute(config.root)
    const outcomes = await Promise.all(releases.map(it => buildOnce(config, it.plugin)))
    for (const outcome of outcomes) await reportOutcome(config, outcome)
    if (outcomes.some(outcome => !outcome.ok)) throw new CliError('not published: a plugin did not build')

    const tg = await connect(mtcute)
    try {
      const published = new Map<string, Published>()
      const headers = await readHeaderCache()
      const cached = headers.size
      try {
        for (const repo of new Set(releases.map(it => it.repo))) {
          const ids = new Set(releases.filter(it => it.repo === repo).map(it => it.id))
          for (const [id, post] of await findPublished(mtcute, tg, headers, repo, ids)) published.set(`${repo}\n${id}`, post)
        }
      } finally {
        if (headers.size > cached) await writeHeaderCache(headers)
      }

      const versions = new Intl.Collator('en', { numeric: true })
      const pending: Release[] = []
      const downgrades: string[] = []
      for (const release of releases) {
        const name = color.bold(release.plugin.slug)
        const previous = published.get(`${release.repo}\n${release.id}`)
        if (previous?.version === release.version) {
          warn(`${name} ${release.version} is already published (${previous.link}), bump the version to publish changes`)
          continue
        }
        if (previous?.version != null && versions.compare(release.version, previous.version) < 0 && !args.force) {
          downgrades.push(`${release.plugin.slug} ${release.version} is older than the published ${previous.version} (${previous.link})`)
          continue
        }
        pending.push(release)
      }
      if (downgrades.length > 0) {
        throw new CliError(`nothing published, the app would offer these as updates:\n${downgrades.map(it => `  ${it}`).join('\n')}\npass --force to publish anyway`)
      }
      if (pending.length === 0) {
        step('nothing to publish')
        return
      }

      for (const { plugin, repo, version } of pending) {
        const name = color.bold(plugin.slug)
        if (args.dryRun) {
          step(`would publish ${name} ${version} to ${repo}`)
          continue
        }
        if (bump !== undefined) await writeEntryVersion(config.root, plugin, version)
        const message = await tg.sendMedia(repo, mtcute.InputMedia.document(`file:${plugin.outFile}`, {
          fileName: `${plugin.slug}.inu.js`,
          fileMime: 'application/javascript',
        }), { caption: createCaption(mtcute, plugin.manifest, args.message) })
        success(`${name} ${version} ${color.gray(message.link)}`)
      }
    } finally {
      await tg.destroy()
    }
  },
})
