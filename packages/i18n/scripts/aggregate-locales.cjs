/**
 * I18N-002: 将按模块拆分的 JSON 文件聚合回顶层 locale 文件
 * 用法: node scripts/aggregate-locales.cjs
 * 
 * 此脚本将 locales/{lang}/{module}.json 聚合为 locales/{lang}.json
 * 确保顶层文件与模块文件保持同步
 */
const fs = require('fs')
const path = require('path')

const localesDir = path.join(__dirname, '..', 'src', 'locales')
const langs = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']
const modules = ['common', 'content', 'user', 'errand', 'trade', 'social', 'payment', 'course', 'ai', 'validation', 'admin', 'mini']

for (const lang of langs) {
  const langDir = path.join(localesDir, lang)
  if (!fs.existsSync(langDir)) {
    console.warn(`Skip (directory not found): ${lang}`)
    continue
  }

  const aggregated = {}
  for (const mod of modules) {
    const modFile = path.join(langDir, `${mod}.json`)
    if (!fs.existsSync(modFile)) {
      console.warn(`  Skip (module not found): ${lang}/${mod}.json`)
      continue
    }
    const data = JSON.parse(fs.readFileSync(modFile, 'utf8'))
    // 取第一个 key（模块名）下的内容
    const rootKey = Object.keys(data)[0]
    if (rootKey) {
      aggregated[rootKey] = data[rootKey]
    }
  }

  // 保留 _flat 占位符
  aggregated._flat = {}

  const outFile = path.join(localesDir, `${lang}.json`)
  fs.writeFileSync(outFile, JSON.stringify(aggregated, null, 2) + '\n')
  console.log(`${lang}: aggregated ${modules.length} modules -> ${outFile}`)
}

console.log('Done!')
