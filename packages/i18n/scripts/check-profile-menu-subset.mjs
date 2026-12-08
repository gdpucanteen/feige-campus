import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const locales = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']
const profileModule = 'profile-menu.json'
const sourceModule = 'admin.json'

function read(locale, module) {
  return JSON.parse(fs.readFileSync(path.join(root, 'src', 'locales', locale, module), 'utf8'))
}

function leaves(value, prefix = '', out = new Map()) {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    for (const [key, child] of Object.entries(value)) leaves(child, prefix ? `${prefix}.${key}` : key, out)
  } else {
    out.set(prefix, value)
  }
  return out
}

let referenceKeys = null
let reference = null
let checked = 0
for (const locale of locales) {
  const subset = read(locale, profileModule)
  const full = read(locale, sourceModule)
  const subsetLeaves = leaves(subset)
  const fullLeaves = leaves(full)

  if (reference) {
    const subsetKeys = [...subsetLeaves.keys()].sort()
    if (JSON.stringify(subsetKeys) !== JSON.stringify(reference)) {
      throw new Error(`${locale} ${profileModule} 的 key 集与 ${referenceKeys} 不一致`)
    }
  } else {
    reference = [...subsetLeaves.keys()].sort()
    referenceKeys = locale
  }

  for (const [key, value] of subsetLeaves) {
    if (!fullLeaves.has(key)) throw new Error(`${locale} ${sourceModule} 缺少 ${key}`)
    if (fullLeaves.get(key) !== value) {
      throw new Error(`${locale} ${profileModule} 的 ${key} 与 ${sourceModule} 不一致`)
    }
    checked += 1
  }
}

console.log(`PROFILE_MENU_I18N_OK locales=${locales.length} keys=${reference.length} checked=${checked}`)
