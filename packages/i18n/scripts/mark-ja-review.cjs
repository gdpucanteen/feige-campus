/**
 * I18N-004: 给日语 locale 模块文件添加 @review 标记
 * 用法: node scripts/mark-ja-review.cjs
 */
const fs = require('fs')
const path = require('path')

const dir = path.join(__dirname, '..', 'src', 'locales', 'ja-JP')
if (!fs.existsSync(dir)) {
  console.error('ja-JP directory not found: ' + dir)
  process.exit(1)
}

const files = fs.readdirSync(dir).filter(f => f.endsWith('.json'))
let count = 0
for (const f of files) {
  const p = path.join(dir, f)
  const content = fs.readFileSync(p, 'utf8')
  const data = JSON.parse(content)
  const key = Object.keys(data)[0]
  if (data[key] && typeof data[key] === 'object') {
    data[key]['@review'] = 'needs-native-review'
    fs.writeFileSync(p, JSON.stringify(data, null, 2) + '\n')
    count++
  }
}
console.log('Added @review to ' + count + ' ja-JP files')
