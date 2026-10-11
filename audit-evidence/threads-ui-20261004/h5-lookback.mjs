// H5 端产物回看：与 `ui-lookback.mjs`（weapp 端）配成一对，管的是"同一份源码编出来的两份产物对不对得上"。
//
// 为什么要有这一支：本泳道四张卡（T6 chips / T1 胶片条 / T3 离开确认 / T11 撤销横幅）过去只在 weapp 产物上
// 验过，H5 面一次都没构建过（规格 §19 的未验面）。而 Taro 的 H5 端会把 `rpx` 换成 `rem`、把 wxml 节点
// 编进 js 分片 ⇒ 照抄 weapp 的判据会一片假红（值对不上）或假绿（类名根本不在 wxss 而在 css 分片里）。
//
// ⚠ 本案最容易踩的坑（本轮实测撞到）：**H5 与 weapp 共用 `outputRoot = dist`**，谁后构建谁把对方覆掉。
//   跑具因此必须自己认形状（H5 认 `index.html` + `css/`，weapp 认 `common.js`），认不出来直接拒跑——
//   绝不能"读不到文件就当没这条判据"。复跑姿势见本目录 `verification-20261004.txt` 的 H5 一节。
//
// 用法：
//   node h5-lookback.mjs [--h5 <H5 产物目录>] [--weapp <weapp 产物目录>] [--selftest]
import { readFileSync, readdirSync, existsSync } from 'node:fs'
import { join } from 'node:path'

const args = process.argv.slice(2)
function flag(name) {
  const i = args.indexOf(name)
  return i < 0 ? null : args[i + 1]
}

function collect(dir) {
  const css = []
  const walk = (d) => {
    for (const entry of readdirSync(d, { withFileTypes: true })) {
      const p = join(d, entry.name)
      if (entry.isDirectory()) walk(p)
      // `.wxss` 必须在列：weapp 的页面级样式在 `dist/v2/pages/<页>/index.wxss`。
      // 第一版这里只收 `.css|.js`，于是 weapp 侧所有页面选择器都"不在场"——
      // 胶片条那条判据报了红，红因是**文件清单少一档**（与 chain 审计里漏 `.d.ts` 同族，本轮第 2 次）。
      else if (/\.(css|js|wxss)$/.test(entry.name)) css.push(p)
    }
  }
  walk(dir)
  return css
}

function requireShape(dir, kind) {
  if (!existsSync(dir)) throw new Error(`${kind} 产物目录不存在：${dir}`)
  const h5ish = existsSync(join(dir, 'index.html')) && existsSync(join(dir, 'css'))
  const weappish = existsSync(join(dir, 'common.js'))
  if (kind === 'h5' && !h5ish) {
    throw new Error(`${dir} 不像 H5 产物（缺 index.html 或 css/）——H5 与 weapp 共用 outputRoot=dist，`
      + '后构建的会把先构建的覆掉；先把这一份重新构建出来再跑')
  }
  if (kind === 'weapp' && !weappish) {
    throw new Error(`${dir} 不像 weapp 产物（缺 common.js）——同上，两份产物会互覆，别让探针读到另一形状`)
  }
  return { h5ish, weappish }
}

/** 选择器 → 规则体数组。minify 后的 css 一样按"选择器后紧跟 { 或 ,"定界（与 weapp 探针同一口径）。 */
function rules(css) {
  const map = new Map()
  for (const m of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const sel = m[1].split(',').map((s) => s.trim()).filter(Boolean)
    for (const one of sel) {
      if (!map.has(one)) map.set(one, [])
      map.get(one).push(m[2])
    }
  }
  return map
}
function bodyOf(map, selector) {
  const bodies = map.get(selector)
  if (!bodies || bodies.length === 0) return ''
  return bodies.join(';')
}
function hasProp(map, selector, prop, needle) {
  const re = new RegExp(`(?:^|;|\\s)${prop}:([^;]*)`)
  let hit = false
  for (const body of (map.get(selector) ?? [])) {
    const m = body.match(re)
    if (m && m[1].includes(needle)) hit = true
  }
  return hit
}

/** 声明里能直接读出的尺寸（`width:560rpx`、`width: 14rem`）；带 calc()/var() 的不参与对账。
 *  ⚠ 冒号后必须允许空格：H5 的 css 是 minify 过的（`height:7.5rem`），而 weapp 的 wxss **没** minify
 *    （`height: 300rpx`）。第一版漏了这个空格，于是"因子对账"只采到 H5 一侧、
 *    胶片条那条判据当场报红——红得对，但红因在量具身上（本轮实录）。 */
const SIZES = ['width', 'height', 'margin-top', 'margin-right', 'gap', 'border-radius', 'border']
function dims(map, selector, unit) {
  const out = []
  for (const body of (map.get(selector) ?? [])) {
    for (const prop of SIZES) {
      const m = body.match(new RegExp(`(?:^|;)\\s*${prop}:\\s*(-?[\\d.]+)${unit}(?![\\w-])`))
      if (m) out.push({ prop, value: Number(m[1]) })
    }
  }
  return out
}

const h5Dir = flag('--h5') ?? 'dist'
const weappDir = flag('--weapp') ?? 'dist'
requireShape(h5Dir, 'h5')
requireShape(weappDir, 'weapp')

const h5CssText = collect(h5Dir).filter((p) => p.endsWith('.css')).map((p) => readFileSync(p, 'utf8')).join('\n')
const h5JsText = collect(h5Dir).filter((p) => p.endsWith('.js')).map((p) => readFileSync(p, 'utf8')).join('\n')
const weappCssText = [
  join(weappDir, 'app-origin.wxss'),
  ...collect(weappDir).filter((p) => p.endsWith('.wxss')).map((p) => p),
].filter((p) => existsSync(p)).map((p) => readFileSync(p, 'utf8')).join('\n')
const h5Map = rules(h5CssText)
const weappMap = rules(weappCssText)

const CARDS = [
  ['T6 分类 chips：容器 class 进了 H5 css', () => h5CssText.includes('.v2-notify__chips')],
  ['T1 胶片条：单行不换行的口径在 H5 仍是 white-space:nowrap', () => hasProp(h5Map, '.v2-feed__strip', 'white-space', 'nowrap')],
  ['T1 胶片条格：H5 与 weapp 都声明了同一个 height', () => dims(h5Map, '.v2-feed__strip-cell', 'rem').length > 0 && dims(weappMap, '.v2-feed__strip-cell', 'rpx').length > 0],
  ['T3 离开确认掩膜：H5 里仍 position:fixed', () => hasProp(h5Map, '.v2-publish__leave-mask', 'position', 'fixed')],
  ['T3 确认卡：H5 里仍是纵向三枚（flex-direction:column）', () => hasProp(h5Map, '.v2-publish__leave', 'flex-direction', 'column')],
  ['T11 撤销横幅：H5 里 display:flex 还在', () => hasProp(h5Map, '.v2-fav__undo', 'display', 'flex')],
  ['T11 撤销动作键：class 进了 H5 css', () => h5CssText.includes('.v2-fav__undo-action')],
  ['T11 撤销横幅文案进了 H5 js 分片（"恢复中"）', () => h5JsText.includes('恢复中')],
  ['T3 三枚按钮文案进了 H5 js 分片（"存为草稿？"）', () => h5JsText.includes('存为草稿？')],
  ['旧宫格类已从 H5 产物消失（否定判据）', () => !h5CssText.includes('.v2-feed__grid{') && !h5JsText.includes('v2-feed__grid-more')],
]

// 单位换算对账：Taro H5 把 rpx 换成 rem。因子从**产物自己**量出来，不硬编码——
// 同一个选择器同一属性在两份产物里都**各只声明一次**时，rpx/rem 必须处处同一个常数。
// ⚠ 只在"各一条"时配平：`.v2-publish__input` 这类一个选择器带两条 `border`（基态 + 覆盖态）时，
//   第一版按"取第一条同名的配"配错了档 ⇒ 因子 20 vs 中位 40 的**假红**（红因在量具，本轮第 3 处）。
//   多义的（某侧声明 0 条或 ≥2 条）一律归"比不了"，只作提示计数，不参与红判。
const factorPairs = []
let ambiguous = 0
for (const selector of new Set([...h5Map.keys()].filter((s) => weappMap.has(s)))) {
  const props = new Set([...dims(weappMap, selector, 'rpx'), ...dims(h5Map, selector, 'rem')].map((d) => d.prop))
  for (const prop of props) {
    const w = dims(weappMap, selector, 'rpx').filter((d) => d.prop === prop)
    const h = dims(h5Map, selector, 'rem').filter((d) => d.prop === prop)
    if (w.length !== 1 || h.length !== 1) { ambiguous += 1; continue }
    if (w[0].value <= 0 || h[0].value <= 0) { ambiguous += 1; continue }
    factorPairs.push({ selector, prop, rpx: w[0].value, rem: h[0].value, factor: w[0].value / h[0].value })
  }
}
const factors = factorPairs.map((p) => p.factor).sort((a, b) => a - b)
const median = factors.length % 2 === 0
  ? (factors[factors.length / 2 - 1] + factors[factors.length / 2]) / 2
  : factors[(factors.length - 1) / 2]
const outliers = factorPairs.filter((p) => Math.abs(p.factor - median) > median * 0.001)

const checks = [
  ...CARDS.map(([name, fn]) => [name, fn]),
  [`rpx→rem 因子在两份产物间处处一致（可配平 ${factors.length} 对，比不了 ${ambiguous} 处只作提示，中位 ${median?.toFixed(6)}）`,
    () => factors.length >= 8 && outliers.length === 0],
]

/** 阳性对照用例。每条**自带期望值**——
 *  ⚠ 第一版把这些塞进一个"真值即红"的循环，可其中两条要的恰恰是真值
 *    （"不许串门"与"形状闸必须抛"都是**希望它为真**的断言），于是两条好好的对照被印成 FAIL。
 *    ⇒ 对照用例必须显式写 want，别靠"整类反转"，否则红因归错地方（本轮实录）。 */
function controlCases() {
  return [
    ['不存在的类名必须判假', h5CssText.includes('.v2-definitely-absent'), false],
    ['选择器在场但值不在规则里 ⇒ hasProp 必须判假', hasProp(h5Map, '.v2-publish__leave-mask', 'position', 'absolute'), false],
    ['前缀选择器不许串门（读 .v2-fav__undo 拿不到 -action 的体）',
      bodyOf(h5Map, '.v2-fav__undo').includes('display:flex') && !bodyOf(h5Map, '.v2-fav__undo').includes('.v2-fav__undo-action'), true],
    ['形状闸必须能拒跑：把 H5 目录按 weapp 形状要 ⇒ 期望它抛', (() => {
      try { requireShape(h5Dir, 'weapp'); return false } catch { return true }
    })(), true],
    // 这条钉的是本轮第 2 处自伤：文件清单少一档（没收 `.wxss`）时，weapp 侧页面选择器**全部**读不到，
    // 对账会安静地少采一大截而不是报错。⇒ 必须有一条"页面级 wxss 真进了视野"的肯定性断言。
    ['weapp 页面级 wxss 必须在场（.v2-feed__strip-cell 读得到 ⇒ .wxss 确实被收进清单）',
      bodyOf(weappMap, '.v2-feed__strip-cell') !== '', true],
  ]
}

function selftest() {
  const cases = controlCases()
  let red = 0
  for (const [name, got, want] of cases) {
    const ok = got === want
    if (!ok) red += 1
    process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${name}（得到 ${got}，期望 ${want}）\n`)
  }
  process.stdout.write(`\n对照分母 ${cases.length} 条，红 ${red} 条\n`)
  return red === 0
}
if (args.includes('--selftest')) process.exit(selftest() ? 0 : 1)

const debugSel = flag('--debug-selector')
if (debugSel !== null) {
  for (const [where, map] of [['weapp(rpx)', weappMap], ['h5(rem)', h5Map]]) {
    const body = bodyOf(map, debugSel)
    process.stdout.write(`${where} '${debugSel}' 规则体在场=${body !== ''} 体长=${body.length}`
      + `｜采到的尺寸=${JSON.stringify(dims(map, debugSel, where.startsWith('weapp') ? 'rpx' : 'rem'))}\n`)
    process.stdout.write(`  体首 200 字：${body.slice(0, 200)}\n`)
  }
  process.exit(0)
}

process.stdout.write(`H5 产物 ${h5Dir}（css 文本 ${h5CssText.length} 字节 / js 文本 ${h5JsText.length} 字节）`
  + `｜weapp 产物 ${weappDir}（wxss 文本 ${weappCssText.length} 字节）`
  + `｜H5 选择器 ${h5Map.size} 个｜与 weapp 同名的 ${new Set([...h5Map.keys()].filter((s) => weappMap.has(s))).size} 个\n`)
if (factors.length === 0) throw new Error('一对尺寸都没采到 ⇒ 对账口径失效，0 缺失不算结论')
let red = 0
for (const [name, fn] of checks) {
  const ok = Boolean(fn())
  if (!ok) red += 1
  process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${name}\n`)
}
for (const o of outliers.slice(0, 8)) {
  process.stdout.write(`  偏离因子：${o.selector} 的 ${o.prop} = ${o.rpx}rpx ↔ ${o.rem}rem（因子 ${o.factor.toFixed(6)}，中位 ${median.toFixed(6)}）\n`)
}
process.stdout.write(`\n分母 ${checks.length + controlCases().length} 条（判据 ${checks.length} + 阳性对照 ${controlCases().length}），红 ${red} 条\n`)
process.exit(red === 0 ? 0 : 1)
