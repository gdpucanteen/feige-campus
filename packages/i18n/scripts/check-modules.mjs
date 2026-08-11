/**
 * 检查各语言模块文件的 key 一致性
 * 用法: node scripts/check-modules.mjs
 */
import { readFileSync, readdirSync, existsSync } from 'fs'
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

const langs = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']
const modules = ['common', 'content', 'user', 'errand', 'trade', 'social', 'payment', 'course', 'ai', 'validation', 'admin']

let hasMissing = false

// 以 zh-CN 为基准，检查其他语言是否缺失 key
for (const mod of modules) {
  const refFile = join(localesDir, 'zh-CN', `${mod}.json`)
  if (!existsSync(refFile)) {
    console.error(`❌ 基准文件不存在: zh-CN/${mod}.json`)
    hasMissing = true
    continue
  }
  const refContent = JSON.parse(readFileSync(refFile, 'utf-8'))
  const refKeys = new Set(flattenKeys(refContent))

  for (const lang of langs) {
    if (lang === 'zh-CN') continue
    const file = join(localesDir, lang, `${mod}.json`)
    if (!existsSync(file)) {
      console.error(`❌ ${lang}/${mod}.json 文件不存在`)
      hasMissing = true
      continue
    }
    const content = JSON.parse(readFileSync(file, 'utf-8'))
    const keys = new Set(flattenKeys(content))
    const missing = [...refKeys].filter(k => !keys.has(k))
    if (missing.length > 0) {
      console.error(`❌ ${lang}/${mod}.json 缺失 ${missing.length} 个 key:`)
      missing.forEach(k => console.error(`   - ${k}`))
      hasMissing = true
    }
  }
}

// 检查 ja-JP 各模块是否有 @review 标记
for (const mod of modules) {
  const file = join(localesDir, 'ja-JP', `${mod}.json`)
  if (!existsSync(file)) continue
  const content = JSON.parse(readFileSync(file, 'utf-8'))
  const rootKey = Object.keys(content)[0]
  if (rootKey && content[rootKey] && typeof content[rootKey] === 'object') {
    if (!('@review' in content[rootKey])) {
      console.warn(`⚠️ ja-JP/${mod}.json 缺少 @review 标记`)
    }
  }
}

if (!hasMissing) {
  console.log('✅ 所有语言模块文件 key 一致，无缺失')
  process.exit(0)
} else {
  process.exit(1)
}
