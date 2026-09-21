/* PAGE_DIVIDE 量具体检：拿三份真页面里的实际写法逐条试，认出的格名/除数必须逐条对得上。 */
import { readFileSync } from 'node:fs'

const CANDIDATES = [
  ['旧', /formatBps\(\s*[^,()]*?\.(\w+)\s*,\s*(\d+)\s*\)/g],
  ['新', /formatBps\(\s*[^,]*?\.(\w+)\s*,\s*(\d+)\s*\)/g],
]
const FILES = [
  'apps/admin/src/v2/views/courses/index.vue',
  'apps/admin/src/v2/views/ratings/index.vue',
]
const EXPECTED = ['creditBps=100', 'scoreBps=1000', 'scoreBps=1000']
for (const [label, re] of CANDIDATES) {
  const found = []
  for (const file of FILES) {
    const source = readFileSync(file, 'utf8')
    for (const m of source.matchAll(new RegExp(re.source, 'g'))) found.push(`${m[1]}=${m[2]}`)
  }
  console.log(`${label}: ${found.length} 处 → ${found.join(', ')}`)
  if (label === '新') {
    const ok = found.length === EXPECTED.length && found.every((f, i) => f === EXPECTED[i])
    console.log(`  对账：期望 ${EXPECTED.join(', ')} ⇒ ${ok ? '逐条一致' : '仍然不符（这条判据不能上）'}`)
    if (!ok) process.exitCode = 1
  }
}
