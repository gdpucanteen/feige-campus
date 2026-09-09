/**
 * check-primitive-null.mjs fixture 回归测试（V4-R3 T1.3：真阳性/假阴性固化到仓库内）
 *
 * 仅开发期手动运行，不在 security-gate.sh 门禁链路中（门禁规则 5 只对 server/ 跑生产扫描；
 * fixture 为合成代码，与 server/ 无关，不应阻塞 CI）:
 *   node scripts/__tests__/check-primitive-null.spec.mjs
 *
 * 覆盖场景：
 *   真阳性（必须报）: 方法参数接收者、增强 for 声明接收者（声明前瞻含 ':'，V4-R3-G3 修复点）
 *   假阴性（不得报）: 包装类型判空、同文件嵌套 DTO（盲区跳过）、继承字段（盲区跳过）
 * 退出码: 0 = 全部符合预期, 1 = 存在漏报或误报
 */
import { join, dirname } from 'path'
import { fileURLToPath } from 'url'
import { scanTree } from '../check-primitive-null.mjs'

const __dirname = dirname(fileURLToPath(import.meta.url))
const fixtureDir = join(__dirname, 'fixtures', 'primitive-null')

const violations = scanTree(fixtureDir)
const texts = violations.join('\n')

/** [违规消息必须包含的片段, 说明] */
const mustReport = [
  ['FixtureItem.stock', '真阳性: 基本类型 int 字段判空（方法参数接收者）'],
  ['FixtureItem.expiresAt', '真阳性: 基本类型 long 字段判空（增强 for 声明接收者，前瞻含 ":"）'],
]
/** [违规消息不得包含的片段, 说明] */
const mustNotReport = [
  ['viewCount', '假阴性: 包装类型 Integer 判空属正常防御'],
  ['score', '假阴性: 同文件嵌套 DTO 不在 classIndex，盲区跳过'],
  ['getMessage', '假阴性: 继承字段不在类文件本体，盲区跳过'],
]

let failed = false
console.log('== check-primitive-null fixture 回归 ==')
console.log(`fixture 目录: ${fixtureDir}`)
console.log(`实际违规 ${violations.length} 条:`)
violations.forEach((v) => console.log(`  - ${v}`))

for (const [needle, why] of mustReport) {
  if (texts.includes(needle)) {
    console.log(`✅ 命中 ${needle} —— ${why}`)
  } else {
    console.error(`❌ 漏报 ${needle} —— ${why}`)
    failed = true
  }
}
for (const [needle, why] of mustNotReport) {
  if (texts.includes(needle)) {
    console.error(`❌ 误报 ${needle} —— ${why}`)
    failed = true
  } else {
    console.log(`✅ 未误报 ${needle} —— ${why}`)
  }
}
if (violations.length !== mustReport.length) {
  console.error(`❌ 违规总数 ${violations.length} ≠ 预期 ${mustReport.length}（存在未归类违规）`)
  failed = true
}

console.log(failed ? '\n❌ fixture 回归失败' : '\n✅ fixture 回归全部通过')
process.exit(failed ? 1 : 0)
