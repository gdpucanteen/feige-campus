// 解析 jacoco.xml 输出指定类按方法的缺失指令数
const fs = require('fs')
const xml = fs.readFileSync(process.argv[2], 'utf8')
const targets = process.argv.slice(3)
const chunks = xml.split('<class ')
for (const ch of chunks) {
  const m = ch.match(/^name="([^"]+)"[^>]*>/)
  if (!m) continue
  const name = m[1]
  if (!targets.some((t) => name === t || name.endsWith('/' + t) || name === 'com/feige/service/' + t)) continue
  if (!ch.includes('<method ')) continue
  console.log('=== ' + name + ' ===')
  const methodRx = /<method name="([^"]+)" desc="([^"]+)"[^>]*>(.*?)<\/method>/g
  let mm
  while ((mm = methodRx.exec(ch)) !== null) {
    const body = mm[3]
    const c = body.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/)
    if (!c) continue
    const miss = Number(c[1])
    const cov = Number(c[2])
    if (miss > 0) console.log(`  miss=${String(miss).padStart(4)} cov=${String(cov).padStart(5)}  ${mm[1]}${mm[2].slice(0, 60)}`)
  }
}
