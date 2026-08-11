/**
 * I18N-002: 将大 JSON locale 文件按模块拆分为独立文件
 * 用法: node scripts/split-locales.cjs
 */
const fs = require('fs')
const path = require('path')

const localesDir = path.join(__dirname, '..', 'src', 'locales')
const locales = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP']

for (const loc of locales) {
  const filePath = path.join(localesDir, loc + '.json')
  if (!fs.existsSync(filePath)) {
    console.warn('Skip (not found): ' + filePath)
    continue
  }
  const data = JSON.parse(fs.readFileSync(filePath, 'utf8'))
  const dir = path.join(localesDir, loc)
  if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true })
  let count = 0
  for (const [key, val] of Object.entries(data)) {
    fs.writeFileSync(path.join(dir, key + '.json'), JSON.stringify({ [key]: val }, null, 2) + '\n')
    count++
  }
  console.log(loc + ': split ' + count + ' modules')
}
console.log('Done!')
