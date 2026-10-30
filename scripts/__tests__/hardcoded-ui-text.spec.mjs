/**
 * check-hardcoded-ui-text.mjs 回归测试（BUG-4 真实现的真阳性/假阳性固化）
 *
 * 仅开发期手动运行，不接 CI：
 *   node scripts/__tests__/hardcoded-ui-text.spec.mjs
 *
 * 覆盖：
 *   真阳性（必须报 ui）：ElMessage 单行 / ElMessageBox 多行 / 变量中转的 title·placeholder /
 *                       脚本层文案 map / 模板文本节点 / 模板 placeholder 属性 / 与 t() 同行的漏网中文
 *   假阳性（不得报 ui）：行注释 / 块注释 / 模板注释 / <style> 块 / console 调试文本 / 纯键名
 *   基线棘轮：净增必须被 findRegressions 抓到
 * 退出码: 0 = 全部符合预期, 1 = 存在漏报或误报
 */
import { readFileSync } from 'fs'
import { join, dirname } from 'path'
import { fileURLToPath } from 'url'
import { scanSource, findRegressions } from '../check-hardcoded-ui-text.mjs'

const __dirname = dirname(fileURLToPath(import.meta.url))
const fixture = join(__dirname, 'fixtures', 'hardcoded-ui-text', 'mixed.vue')
const source = readFileSync(fixture, 'utf-8')

const { ui, other } = scanSource(source, fixture)
const uiTexts = ui.map((h) => h.text)
const otherTexts = other.map((h) => h.text)

const failures = []
// 精确相等：'通过' 会被 '通过媒体' 的 includes 误偿（漏报被洗白），故 expectUi/Other 一律全等
function expectUi(needle) {
  if (!uiTexts.some((t) => t === needle)) failures.push(`漏报(应为 ui)：${needle}`)
}
function expectOther(needle) {
  if (!otherTexts.some((t) => t === needle)) failures.push(`漏报(应为 other)：${needle}`)
}
// 静默判据用包含语义：任何命中里出现即算泄漏
function expectSilent(needle) {
  if (uiTexts.some((t) => t.includes(needle))) failures.push(`误报(不应命中)：${needle}`)
  if (otherTexts.some((t) => t.includes(needle))) failures.push(`误报(不应命中)：${needle}`)
}

// ── 真阳性 ────────────────────────────────────────────────
expectUi('加载失败，请重试')                 // ElMessage 单行 sink
expectUi('确认删除该记录？此操作不可撤销。')   // ElMessageBox.confirm 多行 sink（首参）
expectUi('删除确认')                         // 多行 sink 的第二参（title）
expectUi('删除')                             // 多行 sink 的选项对象字段
expectUi('取消')
expectUi('通过媒体')                         // 经局部变量中转（三目）
expectUi('驳回媒体')
expectUi('例如：内容合规')                   // 经局部变量中转
expectUi('例如：含二维码')
expectUi('通过')                             // 脚本层文案 map 的值
expectUi('拒绝')
expectUi('表单校验未通过，请检查必填项')       // 赋值右值（formError.value = …）
expectUi('操作已完成')                         // return 右值
expectUi('网络异常，请稍后重试')               // UI 语义函数的实参（errorTextOf）
expectUi('同意')                               // 数组元素
expectUi('驳回')
expectUi('批准')                               // type 别名联合成员（首成员走赋值右值，其余走 |）
expectUi('退回')
expectUi('至少 4 个字')                        // 箭头函数体
expectUi('待审核')                             // case 标签
expectUi('发布单 ${id} 已受理${ok ? ` · 生效时刻 ${at}` : \' · 生效时刻待事件回填\'}') // 嵌套模板串外层
expectUi(' · 生效时刻 ${at}')                  // 嵌套模板串内层
expectUi(' · 生效时刻待事件回填')               // 嵌套表达式里的单引号字面量
expectUi('待审核列表')                       // 模板文本节点
expectUi('请输入理由')                       // 模板属性
expectUi('确定')                             // 按钮文本节点（与 t() 属性同行）
expectUi('旁挂中文')                         // 与 t() 同行的漏网中文（旧门禁整行跳过 ⇒ 漏）

// ── 假阳性 ────────────────────────────────────────────────
expectSilent('行注释里的中文')
expectSilent('带引号注释文字')                 // 行注释里的引号中文（slash<=0 缺陷的回归）
expectSilent('块注释里的中文')
expectSilent('第二行同样不应算命中')
expectSilent('模板注释里的中文')
expectSilent('中文装饰')                     // <style> 块整体不扫
expectSilent('admin.some.key')               // 纯键名无中文，本就不该命中
expectOther('调试用中文，不应算 ui')         // console 属非 UI sink ⇒ other，不是 ui
expectSilent('文档注释')                      // 文档注释被 blanking ⇒ 根本不命中

// ── 基线棘轮 ──────────────────────────────────────────────
const base = {
  perFile: { 'a.vue': { ui: 2, other: 1 } },
  total: { ui: 2, other: 1 },
}
const same = findRegressions({
  perFile: { 'a.vue': { ui: 2, other: 1 } },
  total: { ui: 2, other: 1 },
}, base)
if (same.length !== 0) failures.push(`棘轮误报：持平也应通过，得到 ${JSON.stringify(same)}`)

const grew = findRegressions({
  perFile: { 'a.vue': { ui: 3, other: 1 } },
  total: { ui: 3, other: 1 },
}, base)
if (grew.length === 0) failures.push('棘轮失效：ui 净增未被抓到')
else if (!grew.some((g) => g.includes('ui 2 → 3'))) failures.push(`棘轮文案不符：${grew.join(' | ')}`)

const newFile = findRegressions({
  perFile: { 'b.vue': { ui: 1, other: 0 } },
  total: { ui: 1, other: 0 },
}, { perFile: {}, total: { ui: 0, other: 0 } })
if (!newFile.some((g) => g.includes('新文件出现 ui 命中'))) failures.push('棘轮失效：新文件漏报未被抓到')

// 清零 ≠ 回潮：文件被 i18n 化干净后从 perFile 消失，只要仍在扫描集合里就不许报
const cleaned = findRegressions({
  perFile: {},
  total: { ui: 0, other: 0 },
}, { perFile: { 'a.vue': { ui: 2, other: 1 } }, total: { ui: 2, other: 1 } }, ['a.vue'])
if (cleaned.length !== 0) failures.push(`棘轮误报：清零收敛被当成回潮，得到 ${JSON.stringify(cleaned)}`)

// 真移出扫描范围才报（文件被删/迁走 ⇒ 债务静默消失）
const gone = findRegressions({
  perFile: {},
  total: { ui: 0, other: 0 },
}, { perFile: { 'a.vue': { ui: 2, other: 1 } }, total: { ui: 2, other: 1 } }, ['c.vue'])
if (!gone.some((g) => g.includes('已不在扫描范围'))) failures.push('棘轮失效：文件移出扫描范围未被抓到')

// ── 嵌套 slot 不截断（2026-10-30 修：旧正则停在第一个嵌套 </template>）──
const nested = `<template>
  <div class="page">
    <template #header>
      <span>{{ title }}</span>
    </template>
    <el-table-column label="行数" />
    <el-empty description="暂无导出记录" />
  </div>
</template>

<script setup lang="ts">
const message = '脚本层文案'
</script>`
const nestedScan = scanSource(nested, 'nested.vue')
const nestedUi = nestedScan.ui.map((h) => h.text)
if (!nestedUi.includes('行数')) failures.push('嵌套 slot 之后的模板属性文案必须被扫到（旧实现会截断）')
if (!nestedUi.includes('暂无导出记录')) failures.push('嵌套 slot 之后的模板文本必须被扫到')
if (!nestedUi.includes('脚本层文案')) failures.push('脚本块不受 template 嵌套影响')
const rowHit = nestedScan.ui.find((h) => h.text === '行数')
if (!rowHit || rowHit.line !== 6) failures.push(`嵌套块后的行号应仍为 6，实得 ${rowHit?.line}`)

// ── 显式豁免（bug4-ignore）──────────────────────────────────
const ignoredSource = `
<template>
  <div>
    <span>正常文案</span>
    <span>数据样例</span> <!-- bug4-ignore: JSON 载荷样例 -->
    <span>无理由不豁免</span> <!-- bug4-ignore: -->
  </div>
</template>
<script setup lang="ts">
const payload = '{"name":"脚本样例"}'
const kept = '没有豁免的文案'
</script>`
const ignoredScan = scanSource(ignoredSource, 'ignored.vue')
const ignoredUi = ignoredScan.ui.map((h) => h.text)
if (ignoredUi.includes('数据样例')) failures.push('带理由的 bug4-ignore 行必须被跳过')
if (!ignoredUi.includes('无理由不豁免')) failures.push('bug4-ignore 缺理由时不得豁免（否则等于永久白名单）')
if (!ignoredUi.includes('没有豁免的文案')) failures.push('豁免只作用于标了记的行，不得整文件生效')

// ── 结果 ──────────────────────────────────────────────────
console.log(`mixed.vue：ui=${ui.length} other=${other.length}`)
if (ui.length !== 27) failures.push(`ui 计数应为 27，实得 ${ui.length}（增删 fixture 时同步改这里）`)

if (failures.length) {
  console.error('\n❌ 不符合预期：')
  failures.forEach((f) => console.error('  - ' + f))
  process.exit(1)
}
console.log('✅ 真阳性/假阳性/棘轮全部符合预期')
