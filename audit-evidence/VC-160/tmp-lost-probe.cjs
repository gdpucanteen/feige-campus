/* global process, require */
/* eslint-disable no-console */
// 一次性诊断：夹具 + 摘掉 @*Mapping ⇒ 门禁到底打了哪几行 ✗。
// 为什么要单独跑：--selftest 的打印只给"期望列表"，看不到实响的规则；
// 而 M1 的锚点（status: 'LOST'）在磁盘上命中 0 处，说明 LOST 那格的形状已经变了。
const fs = require('fs')
const os = require('os')
const path = require('path')
const { spawnSync } = require('child_process')

const REPO = 'C:/Users/Admin/AppData/Local/fg-L7-campus'
const SUB = process.argv[2] || 'strip'
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'fg-lost-probe-'))
const REL = ['packages/api-contract/openapi.yaml', 'packages/api-contract/package.json',
  'apps/admin/src/v2', 'apps/mini-program/src/v2', 'server-v2/feige-web/src/main/java',
  'scripts/v2/check-contract-sync.mjs']
for (const rel of REL) {
  const to = path.join(root, rel)
  fs.mkdirSync(path.dirname(to), { recursive: true })
  fs.cpSync(path.join(REPO, rel), to, { recursive: true })
}
const nm = path.join(root, 'packages/api-contract/node_modules')
fs.mkdirSync(path.dirname(nm), { recursive: true })
fs.symlinkSync(fs.realpathSync(path.join(REPO, 'packages/api-contract/node_modules')), nm, 'junction')

if (SUB === 'strip') {
  const walk = (dir) => fs.readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
    (e.isDirectory() ? walk(path.join(dir, e.name)) : (e.name.endsWith('.java') ? [path.join(dir, e.name)] : [])))
  let touched = 0
  for (const f of walk(path.join(root, 'server-v2/feige-web/src/main/java'))) {
    const src = fs.readFileSync(f, 'utf8')
    const next = src.replace(/@(Get|Post|Put|Patch|Delete|Request)Mapping\b(\([^)]*\))?/g, '')
    if (next !== src) { fs.writeFileSync(f, next); touched += 1 }
  }
  console.log(`摘除带注解的文件：${touched}`)
}
const res = spawnSync(process.execPath, ['scripts/v2/check-contract-sync.mjs'], { cwd: root, encoding: 'utf8' })
const out = `${res.stdout ?? ''}\n${res.stderr ?? ''}`.replace(/\r\n/g, '\n')
console.log(`exit=${res.status}`)
for (const line of out.split('\n')) if (line.includes('✗') || line.startsWith('[check-contract-sync] B ') || line.includes('通过')) console.log(line)
fs.rmSync(root, { recursive: true, force: true })
