/* global process, require, __dirname, Buffer */
/* eslint-disable no-console -- 一次性量具：改磁盘 → 跑门禁 → 还原，产物就是那两行读数
 */
/**
 * F 段覆盖度地板的量具（改前/改后各跑一次，用同一把刀）。
 * 刀：把 `ADMIN_PARAM_SUBSET_PAIRS` 那段循环体掏空 —— 清单长度不变、地板按旧的两条清单求和，
 * 于是"少比了子集那一条"在旧版里既不响门禁、也只塌一条样本。
 * 用法：node f-floor-probe.cjs                 （在当前门禁代码上跑这一刀）
 *      node f-floor-probe.cjs --old-floor    （先把地板退回"只算两条清单"，再跑同一刀）
 * 两者都打印 exit 码与 F 段读数；差别就是这次修的洞（存档 `f-floor-before-after.txt`）。
 */
const fs = require('fs')
const path = require('path')
const { spawnSync } = require('child_process')

const REPO = path.resolve(__dirname, '..', '..')
const TARGET = path.join(REPO, 'scripts', 'v2', 'check-contract-sync.mjs')
const FROM = '  for (const [path, recordName, enumName, extras] of ADMIN_PARAM_SUBSET_PAIRS) {'
const TO = '  for (const [path, recordName, enumName, extras] of []) {'
// 第二把刀：把地板退回"只算两条清单"的那一版，用来复现修之前的读数（同一份磁盘文件上先后各跑一次）。
const FLOOR_NEW = '  const coverageFloor = ADMIN_DOMAIN_PAIRS.length + ADMIN_PARAM_PAIRS.length + ADMIN_PARAM_SUBSET_PAIRS.length'
const FLOOR_OLD = '  const coverageFloor = ADMIN_DOMAIN_PAIRS.length + ADMIN_PARAM_PAIRS.length'
const original = fs.readFileSync(TARGET)

function restore() {
  fs.writeFileSync(TARGET, original)
  const now = fs.readFileSync(TARGET)
  if (Buffer.compare(now, original) !== 0) throw new Error('还原失败：字节不一致')
}

try {
  let src = original.toString('utf8')
  const wantOld = process.argv.includes('--old-floor')
  if (wantOld) {
    if (src.split(FLOOR_NEW).length - 1 !== 1) { console.error('探针失效：地板行命中不是 1 处，退不回旧版'); process.exit(2) }
    src = src.replace(FLOOR_NEW, FLOOR_OLD)
  }
  const hits = src.split(FROM).length - 1
  if (hits !== 1) { console.error(`探针失效：刀口命中 ${hits} 处（要求恰好 1）`); process.exit(2) }
  fs.writeFileSync(TARGET, src.replace(FROM, TO))
  const gate = spawnSync(process.execPath, [TARGET], { cwd: REPO, encoding: 'utf8' })
  const out = `${gate.stdout ?? ''}${gate.stderr ?? ''}`.replace(/\r/g, '')
  console.log(`刀：把 ADMIN_PARAM_SUBSET_PAIRS 的循环体掏空（清单长度不变 ⇒ 地板不会跟着缩）${wantOld ? ' + 地板退回旧版（只算两条清单）' : ''}`)
  console.log(`门禁 exit=${gate.status}`)
  const fLines = out.split('\n').filter((l) => /F 段|STATE_DOMAIN_COVERAGE|F 管理端/.test(l))
  for (const l of fLines) console.log(`  ${l}`)
  if (fLines.length === 0) console.log('  （输出里没有任何 F 段读数）')
} finally {
  restore()
  console.log(`[f-floor-probe] 已还原（字节一致）`)
}
