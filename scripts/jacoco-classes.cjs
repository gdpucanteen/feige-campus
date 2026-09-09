// 正确解析 jacoco.xml：每个 class 块的累计 INSTRUCTION counter（取块内最后一个 INSTRUCTION counter）
const fs = require('fs')
const xml = fs.readFileSync(process.argv[2], 'utf8')
const topN = process.argv[3] ? Number(process.argv[3]) : 40
const chunks = xml.split('<class ')
const rows = []
for (const ch of chunks) {
  const m = ch.match(/^name="([^"]+)"[^>]*>/)
  if (!m) continue
  const name = m[1]
  const counters = ch.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/g)
  if (!counters || counters.length === 0) continue
  const last = counters[counters.length - 1]
  const cm = last.match(/missed="(\d+)" covered="(\d+)"/)
  const missed = Number(cm[1])
  const covered = Number(cm[2])
  rows.push({ name, missed, covered })
}
rows.sort((a, b) => b.missed - a.missed)
let totalMiss = 0
let totalCov = 0
for (const r of rows) { totalMiss += r.missed; totalCov += r.covered }
console.log(`TOTAL miss=${totalMiss} cov=${totalCov} pct=${(100 * totalCov / (totalMiss + totalCov)).toFixed(2)}% classes=${rows.length}`)
for (const r of rows.slice(0, topN)) {
  console.log(`${String(r.missed).padStart(5)} ${String(r.covered).padStart(6)} ${(100 * r.covered / (r.missed + r.covered)).toFixed(2).padStart(6)}%  ${r.name}`)
}
