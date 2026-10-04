// `h5-lookback.mjs` 的"有牙"验证：在**仓库外**的 H5 产物快照上下刀，证明每条判据现场真能红、
// 红因点名到该红的那一条，然后按内容 sha 对账还原。
//
// 为什么下刀只打在 /tmp 的副本上：产物本身可重建，动它不留痕；而探针读的就是这一份，
// 所以这一份最能代表"判据有没有牙"。仓库里的源文件一个字节都不碰。
//
// 前置（H5 与 weapp 共用 `outputRoot = dist`，谁后构建谁覆掉 ⇒ 必须先各留一份）：
//   cd apps/mini-program
//   npx taro build --type h5    && cp -r dist /tmp/feige-h5-pristine && cp -r dist /tmp/feige-h5-dist
//   npx taro build --type weapp                                           # 还原成 weapp 形状给 ui-lookback
//   node ../../audit-evidence/threads-ui-20261004/h5-lookback-mutate.mjs \
//     --live /tmp/feige-h5-dist --pristine /tmp/feige-h5-pristine
import { execFileSync } from 'node:child_process'
import { readFileSync, writeFileSync, readdirSync, copyFileSync, mkdirSync, rmSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { join } from 'node:path'

const argv = process.argv.slice(2)
function opt(name, fallback) {
  const i = argv.indexOf(name)
  return i < 0 ? fallback : argv[i + 1]
}
const LIVE = opt('--live', 'C:/Users/Admin/AppData/Local/Temp/feige-h5-dist')
const PRISTINE = opt('--pristine', 'C:/Users/Admin/AppData/Local/Temp/feige-h5-pristine')
const HERE = opt('--probe-dir', 'C:/Users/Admin/Desktop/feige-campus-threads-ui/audit-evidence/threads-ui-20261004')
const CWD = opt('--mini-app', 'C:/Users/Admin/Desktop/feige-campus-threads-ui/apps/mini-program')
const PROBE = join(HERE, 'h5-lookback.mjs')

function walk(dir) {
  const out = []
  for (const e of readdirSync(dir, { withFileTypes: true })) {
    const p = join(dir, e.name)
    if (e.isDirectory()) out.push(...walk(p))
    else out.push(p)
  }
  return out
}
/** 内容指纹（**不是**尺寸指纹：同字节数的改写会躲过尺寸对账，本轮一度就是这么写的，后按 diff -r 实测升级）。 */
function fingerprint(dir) {
  return walk(dir).sort().map((f) => `${f.slice(dir.length + 1)}:${createHash('sha256').update(readFileSync(f)).digest('hex').slice(0, 16)}`).join('|')
}
function runProbe() {
  try {
    return { code: 0, out: execFileSync('node', [PROBE, '--h5', LIVE, '--weapp', 'dist'], { cwd: CWD, encoding: 'utf8' }) }
  } catch (err) {
    return { code: err.status ?? -1, out: `${err.stdout ?? ''}${err.stderr ?? ''}` }
  }
}
const fails = (t) => t.split('\n').filter((l) => l.startsWith('FAIL'))
function restore() {
  for (const f of walk(LIVE)) rmSync(f)
  for (const f of walk(PRISTINE)) {
    const dst = join(LIVE, f.slice(PRISTINE.length + 1))
    mkdirSync(join(dst, '..'), { recursive: true })
    copyFileSync(f, dst)
  }
}
function findFile(needle, ext) {
  for (const f of walk(LIVE)) {
    if (f.endsWith(ext) && readFileSync(f, 'utf8').includes(needle)) return f
  }
  return null
}

const base = runProbe()
if (base.code !== 0 || fails(base.out).length !== 0) {
  throw new Error(`基线（未下刀）就不干净：退出码 ${base.code}、FAIL ${fails(base.out).length} 条 ⇒ 先修基线再谈变异`)
}
const before = fingerprint(LIVE)
process.stdout.write(`基线：退出码 0、FAIL 0 条；${walk(LIVE).length} 个文件的内容指纹已取\n`)

const cuts = [
  ['T3 掩膜 position:fixed → relative', '.v2-publish__leave-mask', 'css',
    (t) => t.replace('.v2-publish__leave-mask{align-items:center;background:#00000073;display:flex;inset:0;justify-content:center;position:fixed',
      '.v2-publish__leave-mask{align-items:center;background:#00000073;display:flex;inset:0;justify-content:center;position:relative'),
    'T3 离开确认掩膜'],
  ['胶片条格 height 7.5rem → 8rem（因子必须偏离并点名选择器）', 'height:7.5rem', 'css',
    (t) => t.replace('.v2-feed__strip-cell{background:var(--feige-surface-muted);display:inline-block;height:7.5rem',
      '.v2-feed__strip-cell{background:var(--feige-surface-muted);display:inline-block;height:8rem'),
    'rpx→rem 因子'],
  ['抹掉撤销横幅的「恢复中」文案', '恢复中', 'js',
    (t) => t.split('恢复中').join('恢复X'), 'T11 撤销横幅文案'],
]

let bad = 0
for (const [label, needle, ext, mutate, expectName] of cuts) {
  const target = findFile(needle, ext)
  if (target === null) { process.stdout.write(`FAIL ${label} ⇒ 找不到含 '${needle}' 的分片，这发刀没有靶\n`); bad += 1; continue }
  const original = readFileSync(target, 'utf8')
  const mutated = mutate(original)
  if (mutated === original) { process.stdout.write(`FAIL ${label} ⇒ 替换没生效（锚点没命中），不许记成"判据不敏感"\n`); bad += 1; continue }
  writeFileSync(target, mutated)
  const r = runProbe()
  const list = fails(r.out)
  const named = list.filter((l) => l.includes(expectName))
  const ok = r.code === 1 && list.length === 1 && named.length === 1
  process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${label}｜退出码 ${r.code}｜FAIL ${list.length} 条｜点名「${expectName}」${named.length} 条`
    + `${ok ? '\n' : `（要 1 条且点名）实际红因：${list.map((l) => l.slice(0, 64)).join(' / ') || '无'}\n`}`)
  if (!ok) bad += 1
  restore()
  if (fingerprint(LIVE) !== before) { process.stdout.write('FAIL 还原指纹不一致，后续读数作废\n'); bad += 1; break }
}
const recheck = runProbe()
const recheckOk = recheck.code === 0 && fails(recheck.out).length === 0
process.stdout.write(`${recheckOk ? 'PASS' : 'FAIL'} 还原后复跑：退出码 ${recheck.code}、FAIL ${fails(recheck.out).length} 条\n`)
process.stdout.write(`\n分母 ${cuts.length} 发刀 + 2 条（基线闸、还原复跑），问题 ${bad + (recheckOk ? 0 : 1)} 处\n`)
process.exit(bad === 0 && recheckOk ? 0 : 1)
