/**
 * 检查各语言包是否有缺失的 key
 * 用法: node scripts/check-missing.mjs
 */
import { readFileSync, readdirSync } from 'fs'
import { join, dirname } from 'path'
import { fileURLToPath } from 'url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const localesDir = join(__dirname, '..', 'src', 'locales')

function flattenKeys(obj, prefix = '') {
  const keys = []
  for (const [key, value] of Object.entries(obj)) {
    const fullKey = prefix ? `${prefix}.${key}` : key
    if (typeof value === 'object' && value !== null && !Array.isArray(value)) {
      keys.push(...flattenKeys(value, fullKey))
    } else {
      keys.push(fullKey)
    }
  }
  return keys
}

const localeFiles = readdirSync(localesDir).filter(f => f.endsWith('.json'))

if (localeFiles.length === 0) {
  console.error('❌ 未找到语言包文件')
  process.exit(1)
}

// 加载所有语言包
const locales = {}
for (const file of localeFiles) {
  const content = JSON.parse(readFileSync(join(localesDir, file), 'utf-8'))
  locales[file] = flattenKeys(content)
}

// 以第一个语言包为基准，检查其他语言包是否有缺失的 key
const baseLocale = Object.keys(locales)[0]
const baseKeys = new Set(locales[baseLocale])

let hasMissing = false

for (const [file, keys] of Object.entries(locales)) {
  if (file === baseLocale) continue
  const keySet = new Set(keys)
  const missing = [...baseKeys].filter(k => !keySet.has(k))
  if (missing.length > 0) {
    console.error(`❌ ${file} 缺失 ${missing.length} 个 key:`)
    missing.forEach(k => console.error(`   - ${k}`))
    hasMissing = true
  }
}

if (!hasMissing) {
  console.log('✅ 所有语言包 key 一致，无缺失')
  process.exit(0)
} else {
  process.exit(1)
}
