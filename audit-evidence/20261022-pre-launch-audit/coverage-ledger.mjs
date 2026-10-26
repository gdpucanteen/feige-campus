#!/usr/bin/env node
import fs from 'node:fs'
import path from 'node:path'

const ROOT = process.cwd()
const audit = JSON.parse(fs.readFileSync(path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/static-audit.json'), 'utf8'))
const report = fs.readFileSync(path.join(ROOT, 'audit-findings/上线前权威审查报告-2026-10-22.md'), 'utf8')

const re = /((?:server-v2|apps|packages|docker-v2|k8s-v2|\.github|scripts|docs)\/[A-Za-z0-9_./-]+\.(?:java|ts|vue|js|mjs|cjs|sql|ya?ml|ps1|sh|md|json))/g
const cited = new Set([...report.matchAll(re)].map((m) => m[1]))

function moduleOf(file) {
  if (file.startsWith('server-v2/feige-')) return file.split('/').slice(0, 2).join('/')
  if (file.startsWith('server-v2/')) return 'server-v2/other'
  if (file.startsWith('apps/mini-program')) return 'apps/mini-program'
  if (file.startsWith('apps/admin')) return 'apps/admin'
  if (file.startsWith('packages/')) return file.split('/').slice(0, 2).join('/')
  if (file.startsWith('docker-v2')) return 'docker-v2'
  if (file.startsWith('k8s-v2')) return 'k8s-v2'
  if (file.startsWith('.github')) return '.github'
  if (file.startsWith('scripts/v2')) return 'scripts/v2'
  if (file.startsWith('docs/operations')) return 'docs/operations'
  return 'other'
}

function kindOf(file) {
  if (file.includes('/src/main/')) return 'main'
  if (file.includes('/src/test/')) return 'test'
  if (/\.(ts|vue|js|mjs|cjs)$/.test(file)) return 'frontend/config'
  return 'config'
}

const rows = Object.entries(audit.fileLineCounts).map(([file, lines]) => {
  const h = audit.hitsByFile[file]
  return {
    file,
    module: moduleOf(file),
    kind: kindOf(file),
    lines,
    hits: h ? h.hits : 0,
    hitRules: h ? h.rules.join('|') : '',
    status: cited.has(file) ? 'cited-in-report' : 'rule-scan-only',
  }
})

const byModule = new Map()
for (const r of rows) {
  const m = byModule.get(r.module) || { files: 0, lines: 0, citedFiles: 0, citedLines: 0, hitFiles: 0 }
  m.files += 1
  m.lines += r.lines
  if (r.status === 'cited-in-report') { m.citedFiles += 1; m.citedLines += r.lines }
  if (r.hits > 0) m.hitFiles += 1
  byModule.set(r.module, m)
}

const total = rows.reduce((a, r) => {
  a.files += 1; a.lines += r.lines
  if (r.status === 'cited-in-report') { a.citedFiles += 1; a.citedLines += r.lines }
  if (r.hits > 0) a.hitFiles += 1
  return a
}, { files: 0, lines: 0, citedFiles: 0, citedLines: 0, hitFiles: 0 })

const csv = ['module,kind,file,lines,rule_hits,hit_rules,status']
for (const r of rows.sort((a, b) => a.module.localeCompare(b.module) || a.file.localeCompare(b.file))) {
  csv.push([r.module, r.kind, r.file, r.lines, r.hits, r.hitRules, r.status].map((v) => `"${String(v).replaceAll('"', '""')}"`).join(','))
}
fs.writeFileSync(path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/file-coverage-ledger.csv'), csv.join('\n') + '\n')

let md = '# File-level coverage ledger (audited HEAD 33e6eeeb)\n\n'
md += `- Total files: **${total.files}**; total lines: **${total.lines}**\n`
md += `- Cited in report (at least the cited call site was manually checked): **${total.citedFiles} files / ${total.citedLines} lines**\n`
md += `- Rule-scan only (every line tested by 35 rules, not human-read): **${total.files - total.citedFiles} files / ${total.lines - total.citedLines} lines**\n`
md += `- Files with at least one rule hit: **${total.hitFiles}**\n\n`
md += `> Status is not a quality claim. \`cited-in-report\` means the file is referenced by a finding; it does not mean every line was read. \`rule-scan-only\` means all lines were tested by the regex rule set in §6.3 but not manually reviewed.\n\n`
md += `| Module | Files | Lines | Cited files | Cited lines | Rule-hit files |\n|---|---:|---:|---:|---:|---:|\n`
for (const [m, v] of [...byModule.entries()].sort((a, b) => b[1].lines - a[1].lines)) {
  md += `| ${m} | ${v.files} | ${v.lines} | ${v.citedFiles} | ${v.citedLines} | ${v.hitFiles} |\n`
}
md += `\nFull per-file rows: \`file-coverage-ledger.csv\`.\n`
fs.writeFileSync(path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/file-coverage-summary.md'), md)
fs.writeFileSync(path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/file-coverage-summary.json'), JSON.stringify({ total, byModule: Object.fromEntries(byModule) }, null, 2))
console.log(JSON.stringify({ total, byModule: Object.fromEntries(byModule) }, null, 2))
