const fs = require('fs')
const xml = fs.readFileSync(process.argv[2], 'utf8')
const want = process.argv[3]
const re = new RegExp('<class name="(' + want.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '[^"]*)"[^>]*>(.*?)</class>', 'gs')
let m
while ((m = re.exec(xml)) !== null) {
  const c = m[2].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/)
  if (!c) continue
  const miss = +c[1]
  if (miss === 0) continue
  console.log('=== ' + m[1] + ' miss=' + miss + ' ===')
  const methodRx = /<method name="([^"]+)" desc="([^"]+)"[^>]*>(.*?)<\/method>/g
  let mm
  while ((mm = methodRx.exec(m[2])) !== null) {
    const body = mm[3]
    const cm = body.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/)
    if (!cm || +cm[1] === 0) continue
    console.log(`  miss=${String(cm[1]).padStart(4)} cov=${String(cm[2]).padStart(5)}  ${mm[1]}${mm[2].slice(0, 55)}`)
  }
}
