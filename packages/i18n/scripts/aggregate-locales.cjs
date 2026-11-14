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

/**
 * 落盘聚合文件。
 *
 * 这一步曾经让 `pnpm test`（turbo）偶发红：i18n 的 test 会重写 src/locales/*.json，
 * 同一时刻 admin/mini 的 vitest 正在读这些 JSON（workspace 里指向 src），Windows 上
 * 读共享冲突就抛 `UNKNOWN: unknown error, open '...zh-CN.json'`，与内容无关。
 * 处置：① 内容没变就不写（绝大多数情况）；② 真要写时带重试与临时文件替换。
 */
function writeAggregated(outFile, content) {
  if (fs.existsSync(outFile) && fs.readFileSync(outFile, 'utf8') === content) {
    return false
  }
  const tmpFile = `${outFile}.tmp-${process.pid}`
  fs.writeFileSync(tmpFile, content)
  for (let attempt = 0; attempt < 6; attempt += 1) {
    try {
      fs.renameSync(tmpFile, outFile)
      return true
    } catch (err) {
      if (attempt === 5) {
        fs.rmSync(tmpFile, { force: true })
        throw err
      }
      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 150)
    }
  }
  return true
}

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
  const wrote = writeAggregated(outFile, JSON.stringify(aggregated, null, 2) + '\n')
  console.log(`${lang}: aggregated ${modules.length} modules -> ${outFile}${wrote ? '' : '（内容未变，跳过写入）'}`)
}

console.log('Done!')
