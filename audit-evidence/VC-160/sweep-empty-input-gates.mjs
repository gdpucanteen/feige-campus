// 同族清扫（§8.1 P-3 · campus 侧）：node 门禁在"输入为空"时能不能失败？
// 判据：把每个门禁的扫描根整体拿掉（等价于目录搬家/检出残缺），看它是判失败还是判通过。
// 只测量、不修：命中项立卡进 D-2（§8.3 "不在清扫提交里顺手修"）。

// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { cpSync, existsSync, mkdirSync, mkdtempSync, rmSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'
import { tmpdir } from 'node:os'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')

/** 每个门禁：跑一次需要哪些文件（拷进空目录 ⇒ 扫描根天然缺失）。 */
const GATES = [
  {
    id: 'G1',
    script: join('scripts', 'v2', 'assert-v2-only.mjs'),
    owner: 'L8',
    note: 'V2 交付面纯净度；发布判据写作"hits=0"',
  },
  {
    id: 'G2',
    script: join('scripts', 'v2', 'check-schema-catalog.mjs'),
    owner: 'L8',
    note: 'Schema Catalog 与租户分类',
  },
  {
    id: 'G3',
    script: join('scripts', 'check-migration-consistency.mjs'),
    owner: 'L8',
    note: '迁移版本连续性（V1 server/ 面）',
  },
  {
    id: 'G4',
    script: join('scripts', 'v2', 'check-contract-sync.mjs'),
    owner: 'L7',
    note: '本卡已修：空输入现在判 LOST/SHAPE_SCAN_LOST',
  },
]

/** 真实树基线里"到底扫了多少"的读数，用于与空输入态比对是否同形。 */
function denominatorOf(out) {
  const m = /files_scanned=(\d+)|迁移|扫描 (\d+)|(\d+) 个文件|(\d+) 张表/.exec(out)
  return m ? (m[1] ?? m[3] ?? m[4] ?? m[2]) : null
}

const rows = []
const sandbox = mkdtempSync(join(tmpdir(), 'fg-p3-sweep-'))
try {
  for (const gate of GATES) {
    const abs = join(REPO, gate.script)
    if (!existsSync(abs)) {
      rows.push({ ...gate, skipped: '脚本不存在' })
      continue
    }
    const real = spawnSync(process.execPath, [gate.script], { cwd: REPO, encoding: 'utf8' })
    const realOut = `${real.stdout ?? ''}${real.stderr ?? ''}`.replace(/\r\n/g, '\n')

    // 空输入态：只拷门禁自己到一个空目录 ⇒ 它的扫描根全部不存在
    const dir = join(sandbox, gate.id)
    mkdirSync(dirname(join(dir, gate.script)), { recursive: true })
    cpSync(abs, join(dir, gate.script))
    const empty = spawnSync(process.execPath, [gate.script], { cwd: dir, encoding: 'utf8' })
    const emptyOut = `${empty.stdout ?? ''}${empty.stderr ?? ''}`.replace(/\r\n/g, '\n')

    const blindGreen = empty.status === 0
    rows.push({
      id: gate.id,
      脚本: relative(REPO, abs).split('\\').join('/'),
      归属: gate.owner,
      真树: { exit: real.status, 分母读数: denominatorOf(realOut) },
      空输入: { exit: empty.status, 分母读数: denominatorOf(emptyOut) },
      判据: blindGreen ? '🔴 假绿：输入为空仍 exit 0' : '✔ 会失败（缺输入即非零退出/抛错）',
      空输入末行: emptyOut.trim().split('\n').slice(-1)[0]?.slice(0, 120),
      真树末行: realOut.trim().split('\n').slice(-1)[0]?.slice(0, 120),
    })
  }
} finally {
  rmSync(sandbox, { recursive: true, force: true })
}

console.log(`[P-3 清扫] 时间戳 ${new Date().toISOString()}｜Node ${process.version}｜树 ${REPO}`)
console.log(`[P-3 清扫] 分母：campus 的 4 个 node 门禁（scripts/v2/* + scripts/check-migration-consistency）`)
for (const row of rows) console.log(JSON.stringify(row))
const hits = rows.filter((r) => String(r.判据 ?? '').startsWith('🔴'))
console.log(`[P-3 清扫] 命中 ${hits.length} / ${rows.length}：${hits.map((h) => h.脚本).join(', ') || '（无）'}`)
