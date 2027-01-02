import type { IconifyJSON } from '@iconify-json/tabler'
import type { SvgToDrawableOptions } from './svg-to-vector.js'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { icons as tablerIcons } from '@iconify-json/tabler'

export const upstreamUrl = 'https://github.com/TelegramMessenger/Telegram-Android'
export const rootDir = resolve(dirname(fileURLToPath(import.meta.url)), '..')
export const worktreeDir = join(rootDir, 'worktree')
export const patchesDir = join(rootDir, 'patches')
export const seriesFile = join(rootDir, 'series')
export const upstreamCommitFile = join(rootDir, 'upstream-commit')
export const assetsDir = join(rootDir, 'src/res/assets')

// nested submodules we never build, skipped by the recursive update. lsplant's test deps are
// private repos behind ssh urls
export const skippedSubmodules = [
  'test/src/main/jni/external/lsparself',
  'test/src/main/jni/external/lsprism',
]

export interface SubmodulePatch {
  submodule: string
  patch: string
}

// changes carried against a submodule's pinned commit, applied to its working tree after
// `git submodule update --init`. the pin stays upstream's, so nothing here needs a fork.
export const submodulePatches: SubmodulePatch[] = [
  {
    submodule: 'TMessagesProj_App/jni/lsplant',
    patch: join(rootDir, 'patches-native/lsplant-c-abi.patch'),
  },
  {
    submodule: 'TMessagesProj_App/jni/lsplant',
    patch: join(rootDir, 'patches-native/lsplant-unhook-backup-id.patch'),
  },
  {
    submodule: 'TMessagesProj_App/jni/lsplant',
    patch: join(rootDir, 'patches-native/lsplant-hook-backup-race.patch'),
  },
  {
    submodule: 'TMessagesProj/jni/wallet-engine',
    patch: join(rootDir, 'patches-native/wallet-engine-private-key.patch'),
  },
  {
    submodule: 'TMessagesProj_Modules/media',
    patch: join(rootDir, 'patches-native/media-auto-quality.patch'),
  },
  {
    submodule: 'TMessagesProj_Modules/media',
    patch: join(rootDir, 'patches-native/media-format-document-id.patch'),
  },
  {
    submodule: 'TMessagesProj_Modules/media',
    patch: join(rootDir, 'patches-native/media-skip-effect-ndk.patch'),
  },
  {
    submodule: 'TMessagesProj/jni/tgcalls',
    patch: join(rootDir, 'patches-native/tgcalls-jni-ref-leaks.patch'),
  },
  {
    submodule: 'TMessagesProj/jni/mtproto-engine',
    patch: join(rootDir, 'patches-native/mtproto-engine-replace-request.patch'),
  },
  {
    submodule: 'TMessagesProj/jni/mtproto-engine',
    patch: join(rootDir, 'patches-native/mtproto-engine-boottime.patch'),
  },
]

export interface VendoredCrate {
  name: string
  version: string
  sha256: string
  patch: string
}

export const nativeVendorDir = join(rootDir, 'src/native/vendor')

// crates.io crates carried with patches: unpacked into nativeVendorDir and wired in through
// [patch.crates-io] in src/native/Cargo.toml
export const vendoredCrates: VendoredCrate[] = [
  {
    name: 'rquickjs-sys',
    version: '0.14.0',
    sha256: 'cee271d0eeba64f0915b846cb7ae02e16faf3dfdffdca91731101d9d30fe3423',
    patch: join(rootDir, 'patches-native/rquickjs-sys-security.patch'),
  },
]

export const debugAppId = 'desu.inugram.beta'

export interface ForkSyncFile {
  source: string
  target: string
  directory?: boolean
  replace?: boolean
  pluginsOnly?: boolean
}

export const forkSyncFiles: ForkSyncFile[] = [
  // code
  {
    source: 'src/fork',
    target: 'TMessagesProj/src/inu/kotlin/desu/inugram',
    directory: true,
  },
  {
    source: 'src/fork-app',
    target: 'TMessagesProj_App/src/main/kotlin/desu/inugram',
    directory: true,
  },
  // the plugin bridge's own suite, against the real stock classes.
  // `pnpm run gradle :TMessagesProj:connectedDebugAndroidTest`
  {
    source: 'src/test/kotlin',
    pluginsOnly: true,
    target: 'TMessagesProj/src/androidTest/kotlin/desu/inugram',
    directory: true,
  },
  // the js oracles, for the suites that run one rather than restating what it asserts. Test assets
  // only - the app itself ships none of them, so a debug build starts with no plugins installed
  {
    source: 'src/test/plugins/*',
    pluginsOnly: true,
    target: 'TMessagesProj/src/androidTest/assets/inu_plugins',
  },
  // src/test/kotlin is synced into a kotlin source root, so what the suite needs as a *file* is
  // kept beside it rather than in it
  {
    source: 'src/test/assets/*.{dex,gif,json}',
    pluginsOnly: true,
    target: 'TMessagesProj/src/androidTest/assets/inu',
  },
  {
    source: 'src/core',
    target: 'InuCore',
    directory: true,
  },
  // native: rust plugin engine (rquickjs/quickjs-ng + jni bridge), built into libinu_native.so
  // by a cargo-ndk Exec task wired in TMessagesProj_App/build.gradle
  {
    source: 'src/native',
    pluginsOnly: true,
    target: 'TMessagesProj_App/native',
    directory: true,
  },
  // ART baseline profile. A plugin action runs the bridge's read path a few hundred times and
  // stops, under the JIT's threshold, so without this every crossing a user pays for runs
  // interpreted (measured at 5-8x the compiled cost). Release builds AOT-compile the listed
  // classes at install, through profileinstaller; the debuggable variant ignores it
  {
    source: 'src/profile/baseline-prof.txt',
    pluginsOnly: true,
    target: 'TMessagesProj_App/src/main',
  },
  {
    source: 'src/vendor/google_material',
    target: 'TMessagesProj/src/main/java/google_material',
    directory: true,
  },
  // assets
  {
    source: 'src/res/animator/*.xml',
    target: 'TMessagesProj/src/main/res/animator',
  },
  {
    source: 'src/res/values-v31/*_inu_splash.xml',
    target: 'TMessagesProj/src/main/res/values-v31',
  },
  {
    source: 'src/res/values-night-v31/colors_inu_splash.xml',
    target: 'TMessagesProj/src/main/res/values-night-v31',
  },
  {
    source: 'src/res/values-v34/colors_inu_splash.xml',
    target: 'TMessagesProj/src/main/res/values-v34',
  },
  {
    source: 'src/res/values/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values',
  },
  {
    source: 'src/res/values/ids_inu.xml',
    target: 'TMessagesProj/src/main/res/values',
  },
  {
    source: 'src/res/values-ru/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-ru',
  },
  {
    source: 'src/res/values-ja/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-ja',
  },
  {
    source: 'src/res/values-zh-rCN/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-zh-rCN',
  },
  {
    source: 'src/res/values-zh-rTW/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-zh-rTW',
  },
  {
    source: 'src/res/values-tr/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-tr',
  },
  {
    source: 'src/res/values-uk/strings_inu.xml',
    target: 'TMessagesProj/src/main/res/values-uk',
  },
  {
    source: 'src/res/drawable/icplaceholder.jpg',
    target: 'TMessagesProj/src/main/res/drawable',
    replace: true,
  },
  {
    source: 'src/res/drawable/sticker.webp',
    target: 'TMessagesProj/src/main/res/drawable',
  },
  {
    source: 'src/res/drawable-xxhdpi/*',
    target: 'TMessagesProj/src/main/res/drawable-xxhdpi',
  },
  {
    source: 'src/res/drawable/solar/*',
    target: 'TMessagesProj/src/main/res/drawable',
  },
  {
    source: 'src/res/assets/icon_packs',
    target: 'TMessagesProj/src/main/assets/icon_packs',
    directory: true,
  },
  {
    source: 'src/res/drawable/*.xml',
    target: 'TMessagesProj/src/main/res/drawable',
  },
  {
    source: 'src/res/assets/cast/default.png',
    target: 'TMessagesProj/src/main/assets/cast',
  },
  {
    source: 'src/res/assets/*',
    target: 'TMessagesProj/src/main/assets',
  },
  {
    source: 'src/res/raw/*',
    target: 'TMessagesProj/src/main/res/raw',
  },
  // launcher icons, produced by `pnpm run generate-icons`
  {
    source: 'src/res/launcher/generated/drawable/*',
    target: 'TMessagesProj/src/main/res/drawable',
  },
  {
    source: 'src/res/launcher/generated/mipmap-debug/*',
    target: 'TMessagesProj_App/src/debug/res/mipmap-anydpi-v26',
  },
]

export const ICON_SELECTION: { pack: IconifyJSON, icons: string[], options?: SvgToDrawableOptions }[] = [
  {
    pack: tablerIcons,
    options: { overrideStrokeWidth: 1.67, paddingInset: 1 }, // to match Telegram
    icons: [
      'copy',
      'clipboard',
      'scissors',
      'bold',
      'underline',
      'italic',
      'strikethrough',
      'background',
      'quote',
      'code',
      'link',
      'select-all',
      'clear-formatting',
      'filter',
      'cloud',
      'file-diff',
      'text-wrap',
      'text-wrap-disabled',
      'alert-triangle-filled',
      'corner-down-left',
    ],
  },
]
