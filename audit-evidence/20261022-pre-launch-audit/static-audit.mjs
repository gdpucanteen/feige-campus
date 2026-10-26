#!/usr/bin/env node
/**
 * Pre-launch exhaustive static scan.
 * Every line of every in-scope file is tested against the rule set below.
 * This is NOT a substitute for human line-by-line review of high-risk files;
 * it is the deterministic denominator + first-pass detector.
 */
import fs from 'node:fs'
import path from 'node:path'

const ROOT = process.cwd()
const OUT_JSON = path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/static-audit.json')
const OUT_MD = path.join(ROOT, 'audit-evidence/20261022-pre-launch-audit/static-audit.md')

const roots = [
  'server-v2',
  'apps/mini-program/src',
  'apps/admin/src',
  'packages',
  'docker-v2',
  'k8s-v2',
  '.github/workflows',
  'scripts/v2',
  'docs/operations',
]
const exts = new Set(['.java', '.ts', '.vue', '.js', '.mjs', '.cjs', '.yml', '.yaml', '.json', '.properties', '.sql', '.sh', '.ps1'])
const skipDirs = new Set(['node_modules', 'target', 'dist', 'dist-weapp', 'coverage', '.git', '.turbo', 'build', 'out'])

const rules = [
  { id: 'java-todo', sev: 'P3', scope: 'java-main', re: /\b(TODO|FIXME|XXX|HACK)\b/ },
  { id: 'java-catch-all', sev: 'P2', scope: 'java-main', re: /catch\s*\(\s*(Exception|Throwable)\s/ },
  { id: 'java-print', sev: 'P3', scope: 'java-main', re: /System\.out|printStackTrace/ },
  { id: 'java-sleep', sev: 'P2', scope: 'java-main', re: /Thread\.sleep/ },
  { id: 'java-transactional', sev: 'P2', scope: 'java-main', re: /@Transactional/ },
  { id: 'java-raw-sql-concat', sev: 'P1', scope: 'java-main', re: /(execute|fetch|fetchOne|fetchInto|queryForList|queryForObject|createStatement)\s*\(\s*"[^"]*"\s*\+/ },
  { id: 'java-tenant-from-request', sev: 'P1', scope: 'java-main', re: /@RequestParam[^)]*(schoolId|tenantId)|@RequestHeader[^)]*(schoolId|tenantId)|\.(schoolId|tenantId)\s*\(/ },
  { id: 'java-permit-all', sev: 'P2', scope: 'java-main', re: /permitAll\s*\(\s*\)/ },
  { id: 'java-http-url', sev: 'P2', scope: 'java-main', re: /"http:\/\// },
  { id: 'java-process-exec', sev: 'P1', scope: 'java-main', re: /Runtime\.getRuntime\(\)\.exec|new\s+ProcessBuilder/ },
  { id: 'java-scheduled', sev: 'P2', scope: 'java-main', re: /@Scheduled/ },
  { id: 'java-async', sev: 'P2', scope: 'java-main', re: /@Async/ },
  { id: 'java-synchronized', sev: 'P2', scope: 'java-main', re: /synchronized\s*\(/ },
  { id: 'java-disabled', sev: 'P1', scope: 'java-test', re: /@Disabled|assumeTrue|Assumptions\./ },
  { id: 'java-bigdecimal', sev: 'P1', scope: 'java-money', re: /\bBigDecimal\b|\bdouble\b|\bfloat\b/ },
  { id: 'java-secret-literal', sev: 'P1', scope: 'java-main', re: /(password|secret|token|privateKey|apiKey)\s*=\s*"[^"]{8,}"/i },
  { id: 'java-uri-match', sev: 'P2', scope: 'java-main', re: /getRequestURI\s*\(/ },
  { id: 'java-thread-pool', sev: 'P2', scope: 'java-main', re: /Executors\.|new\s+Thread\s*\(/ },
  { id: 'front-vhtml', sev: 'P1', scope: 'frontend', re: /v-html|innerHTML|dangerouslySetInnerHTML/ },
  { id: 'front-eval', sev: 'P1', scope: 'frontend', re: /\beval\s*\(|new\s+Function\s*\(/ },
  { id: 'front-localstorage', sev: 'P2', scope: 'frontend', re: /localStorage/ },
  { id: 'front-console', sev: 'P3', scope: 'frontend', re: /console\.(log|debug|info)\s*\(/ },
  { id: 'front-todo', sev: 'P3', scope: 'frontend', re: /\b(TODO|FIXME|XXX|HACK)\b/ },
  { id: 'front-ts-escape', sev: 'P2', scope: 'frontend', re: /@ts-ignore|@ts-expect-error|\bas any\b/ },
  { id: 'front-timer', sev: 'P3', scope: 'frontend', re: /setInterval\s*\(|setTimeout\s*\(/ },
  { id: 'front-http-url', sev: 'P2', scope: 'frontend', re: /"http:\/\// },
  { id: 'config-placeholder', sev: 'P1', scope: 'config', re: /CHANGE_ME|REPLACE_ME|touristappid/ },
  { id: 'config-privileged', sev: 'P1', scope: 'config', re: /privileged:\s*true|allowPrivilegeEscalation:\s*true/ },
  { id: 'config-latest', sev: 'P2', scope: 'config', re: /:latest\b/ },
  { id: 'config-all-interfaces', sev: 'P2', scope: 'config', re: /0\.0\.0\.0/ },
  { id: 'config-host-port', sev: 'P2', scope: 'config', re: /^\s*-\s*"[0-9]+:[0-9]+"\s*$/ },
  { id: 'test-sleep', sev: 'P2', scope: 'java-test', re: /Thread\.sleep/ },
  { id: 'test-disabled', sev: 'P1', scope: 'java-test', re: /@Disabled|\.skip\(|xit\(|xdescribe\(/ },
  { id: 'test-synchronized', sev: 'P2', scope: 'java-test', re: /synchronized\s*\(/ },
  { id: 'test-mock-heavy', sev: 'P3', scope: 'java-test', re: /Mockito\.mock|mock\(/ },
]

function walk(dir, acc = []) {
  let entries
  try { entries = fs.readdirSync(dir, { withFileTypes: true }) } catch { return acc }
  for (const e of entries) {
    if (skipDirs.has(e.name)) continue
    const full = path.join(dir, e.name)
    if (e.isDirectory()) walk(full, acc)
    else if (exts.has(path.extname(e.name))) acc.push(full)
  }
  return acc
}

function scopeOf(file) {
  const rel = path.relative(ROOT, file).split(path.sep).join('/')
  if (rel.startsWith('server-v2/')) {
    if (rel.includes('/src/test/')) return 'java-test'
    if (rel.includes('/src/main/')) {
      if (rel.startsWith('server-v2/feige-money/') || rel.startsWith('server-v2/feige-commerce/') || rel.startsWith('server-v2/feige-kernel/')) return 'java-money'
      return 'java-main'
    }
    return 'config'
  }
  if (rel.startsWith('apps/') || rel.startsWith('packages/')) {
    if (rel.includes('/src/')) return 'frontend'
    return 'config'
  }
  if (rel.startsWith('docker-v2/') || rel.startsWith('k8s-v2/') || rel.startsWith('.github/') || rel.startsWith('scripts/')) return 'config'
  return 'config'
}

const files = []
for (const r of roots) files.push(...walk(path.join(ROOT, r)))
const unique = [...new Set(files)]

const counts = new Map()
const samples = new Map()
const hitsByFile = new Map()
let totalLines = 0
const fileLines = new Map()

for (const file of unique) {
  let text
  try { text = fs.readFileSync(file, 'utf8') } catch { continue }
  const lines = text.split(/\r?\n/)
  totalLines += lines.length
  const rel = path.relative(ROOT, file).split(path.sep).join('/')
  fileLines.set(rel, lines.length)
  const scope = scopeOf(file)
  lines.forEach((line, idx) => {
    for (const rule of rules) {
      if (rule.scope !== scope && !(rule.scope === 'java-main' && scope === 'java-money')) continue
      if (!rule.re.test(line)) continue
      const key = rule.id
      counts.set(key, (counts.get(key) || 0) + 1)
      const perFile = hitsByFile.get(rel) || { hits: 0, rules: new Set() }
      perFile.hits += 1
      perFile.rules.add(key)
      hitsByFile.set(rel, perFile)
      const list = samples.get(key) || []
      if (list.length < 30) {
        list.push({
          file: rel,
          line: idx + 1,
          text: line.trim().slice(0, 220),
        })
      }
      samples.set(key, list)
    }
  })
}

const result = {
  generatedAt: new Date().toISOString(),
  filesScanned: unique.length,
  linesScanned: totalLines,
  rules: Object.fromEntries(rules.map((r) => [r.id, { severity: r.sev, count: counts.get(r.id) || 0, samples: samples.get(r.id) || [] }])),
  fileLineCounts: Object.fromEntries([...fileLines.entries()].sort()),
  hitsByFile: Object.fromEntries([...hitsByFile.entries()].sort().map(([f, v]) => [f, { hits: v.hits, rules: [...v.rules].sort() }])),
}

fs.mkdirSync(path.dirname(OUT_JSON), { recursive: true })
fs.writeFileSync(OUT_JSON, JSON.stringify(result, null, 2))

let md = `# Exhaustive static scan (2026-10-22)\n\n`
md += `- Files scanned: **${unique.length}**\n- Lines tested against rule set: **${totalLines}**\n`
md += `- Note: every line of every in-scope file is tested by the regex rules; this is a mechanical first pass, not human line-by-line review.\n\n`
md += `| Rule | Severity | Hits |\n|---|---:|---:|\n`
for (const r of rules) md += `| ${r.id} | ${r.sev} | ${counts.get(r.id) || 0} |\n`
md += `\n## Samples\n\n`
for (const r of rules) {
  const list = samples.get(r.id) || []
  if (!list.length) continue
  md += `### ${r.id} (${r.sev}) — ${counts.get(r.id)} hits\n\n`
  for (const s of list) md += `- \`${s.file}:${s.line}\` ${s.text}\n`
  md += `\n`
}
fs.writeFileSync(OUT_MD, md)
console.log(JSON.stringify({ filesScanned: unique.length, linesScanned: totalLines, rules: Object.fromEntries(rules.map((r) => [r.id, counts.get(r.id) || 0])) }, null, 2))
