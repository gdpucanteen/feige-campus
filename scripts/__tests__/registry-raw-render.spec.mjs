/**
 * check-registry-raw-render.mjs 回归测试（注册表原文直渲门禁的真阳性/假阳性固化）
 *
 * 仅开发期手动运行，不接 CI：
 *   node scripts/__tests__/registry-raw-render.spec.mjs
 *
 * 覆盖：
 *   真阳性（必须报）：mustache/可见文本属性/v-text 里的 componentType·actionType·
 *                     .displayName·.description（原文），跨行 mustache、跨行属性值
 *   假阳性（不得报）：标签管线族（componentNameOf/actionDescOf/actionFieldLabelOf/
 *                     dataSourceNameOf/t(/pe(）、映射后描述符的 desc 字段、非渲染位
 *                     （:key、:value、:data-test、v-if、@click、:model-value）、脚本层
 *   变异锁定的设计决策：`.description` 曾因"映射前后语法同形"被整类不收，2026-10-14
 *   把描述符字段改名为 desc 后恢复可判——若有人把字段改回 description 或从判据里删掉
 *   `.description`，本 spec 都会转红
 * 退出码: 0 = 全部符合预期, 1 = 存在漏报或误报
 */
import { readFileSync } from 'fs'
import { join, dirname } from 'path'
import { fileURLToPath } from 'url'
import { scanSource } from '../check-registry-raw-render.mjs'

const __dirname = dirname(fileURLToPath(import.meta.url))
const fixture = join(__dirname, 'fixtures', 'registry-raw-render', 'mixed.vue')
const source = readFileSync(fixture, 'utf-8')

const violations = scanSource(source, fixture).sort((a, b) => a.line - b.line)
const hits = violations.map((v) => `${v.line}:${v.where}:${v.what}`)

const failures = []
// 精确相等（includes 会被 'actionType' 误偿 'actionTypeName' 之类，漏报被洗白）
function expectHit(needle) {
  if (!hits.includes(needle)) failures.push(`漏报(应命中)：${needle}`)
}
function expectSilent(needle) {
  if (hits.some((h) => h.includes(needle))) failures.push(`误报(不应命中)：${needle}`)
}

// ── 真阳性（11 处，行号与 fixture 一一对应） ─────────────────
expectHit('4:{{ }}:componentType')      // mustache 直渲英文键
expectHit('5:{{ }}:actionType')         // mustache 直渲动作类型键
expectHit('6::title:actionType')        // 可见文本属性直渲
expectHit('7::label:actionType')        // 成员读取直渲
expectHit('8:{{ }}:.displayName')       // mustache 直渲注册表显示名
expectHit('9::placeholder:.displayName')// 属性直渲显示名
expectHit('10:v-text:componentType')    // v-text 同为可见文本渲染位
expectHit('11:{{ }}:.description')      // 原文描述直渲（改名后模板里只可能是原文）
expectHit('12::title:.description')     // 属性直渲原文描述
expectHit('13:{{ }}:componentType')     // 跨行 mustache（单行正则会漏）
expectHit('17::title:actionType')       // 跨行属性值（单行正则会漏）

// ── 假阳性（安全形状，一行都不许命中） ──────────────────────
expectSilent('componentNameOf')         // 管线族：Name
expectSilent('actionDescOf')            // 管线族：Desc（首跑 4 处违规里的真 FP）
expectSilent('actionFieldLabelOf')      // 管线族：Label（同上）
expectSilent('dataSourceNameOf')        // 管线族 + 模板字面量（真实语料 :832 的形状）
expectSilent('t(\'some.key\'')          // i18n 调用
expectSilent('pe(\'common.ok\'')        // i18n 调用
// 映射后描述符的读法（field.desc / itemProp.desc）必须零命中——精确相等，
// 不用 includes（'.description' 里也含 '.desc' 子串，会误偿）
for (const safeExpr of ['field.desc', 'itemProp.desc ?? undefined']) {
  if (violations.some((v) => v.expr.trim() === safeExpr)) {
    failures.push(`误报：映射后描述符读法被当成原文：${safeExpr}`)
  }
}
expectSilent(':key')                    // 非渲染位
expectSilent(':value')
expectSilent(':data-test')
expectSilent('v-if')
expectSilent('@click')
expectSilent(':model-value')
expectSilent('manifest')                // 脚本层不在范围（门禁只扫模板块）
// 脚本层（fixture 第 36 行起）一行都不许命中——含里面长得像渲染位的字符串
if (violations.some((v) => v.line >= 36)) {
  failures.push(`误报：脚本层被扫了（${violations.filter((v) => v.line >= 36).map((v) => v.line).join(',')}）`)
}

// ── 计数锁定：增删 fixture 形状时同步改这里 ─────────────────
if (violations.length !== 11) {
  failures.push(`违规计数应为 11，实得 ${violations.length}（fixture 增删形状时同步改这里；`
    + `若为 9 说明 .description 被从判据里删掉了——那正是改名要收复的覆盖）`)
}

// ── 边界：空源码 / 无模板块不得炸也不得报 ──────────────────
if (scanSource('', 'empty').length !== 0) failures.push('空源码应返回 0 违规')
if (scanSource('<script>export default {}</script>', 'script-only').length !== 0) {
  failures.push('无模板块的源码应返回 0 违规')
}

// ── 结果 ──────────────────────────────────────────────────
console.log(`mixed.vue：violations=${violations.length}`)
if (failures.length) {
  console.error('\n❌ 不符合预期：')
  failures.forEach((f) => console.error('  - ' + f))
  process.exit(1)
}
console.log('✅ 真阳性/假阳性/边界全部符合预期')
