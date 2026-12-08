#!/usr/bin/env node
/**
 * I18N-0xx: 注册表派生标签的一致性门禁。
 *
 * 背景：组件 / 动作 / 数据源 / 模板 / 样式规格的 `displayName`、`label`、`description`
 * 由 `packages/api-contract/src/lowcode/*` 携带，是**契约里的中文**（发布校验、运行时降级
 * 文案共用同一出处，不应按语言分叉）。编辑器要按当前语言渲染这些名字，就得有一份 i18n
 * 映射；而映射一旦与注册表分叉，就会出现两类真实缺陷：
 *   1. 注册表新增组件/动作/样式键 → i18n 无对应键 → 界面把 `componentNames.xxx` 裸键渲染出去；
 *   2. 注册表改了中文名 → i18n 仍是旧名 → 同一实体的两种译名并存（编辑器面板 vs 校验提示）。
 *
 * 判据（双向钉住）：
 *   (a) 注册表里的每条标签，在**四语言** admin.json 的 `admin.v2.pageEditor.<键>` 都必须存在；
 *   (b) zh-CN 的值必须与注册表中文**逐字相同**——zh-CN 是源语言，改中文只能改注册表一处，
 *       随后本门禁会要求同步 i18n；反过来改 i18n 而不改注册表也会当场判红。
 *   en/ja/tw 的值由 `check-translation-placeholders.mjs` 负责"是否真译"（本门禁只管键与基准值）。
 *
 * 说明：本门禁用正则读取 `.ts` 源码（不引入编译器依赖）。注册表对象的书写形状
 * （`componentType: 'x', … displayName: 'y'` 等字段名）即解析依据，形状大改时需同步本文件。
 * 每个解析点都带「分母自检」——抽不到条目即报错，避免规则悄悄失效后全绿。
 *
 * 退出码非 0 即有不一致。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const localesDir = path.join(__dirname, '..', 'src', 'locales')
const lowcodeDir = path.join(__dirname, '..', '..', 'api-contract', 'src', 'lowcode')
/** panel.ts 的类目兜底表即 zh-CN 的出处（注册表侧没有类目清单）。 */
const panelFile = path.join(
  __dirname, '..', '..', '..', 'apps', 'admin', 'src', 'v2', 'views', 'page-editor-v3', 'panel.ts',
)
const LANGS = ['zh-CN', 'en-US', 'ja-JP', 'zh-TW']

const read = (file) => fs.readFileSync(file, 'utf8')

/**
 * 按「起始标记」切块：每块的起点是一个 `marker` 出现处，终点是下一个 `marker`（或文末）。
 * 这样 `key` 与 `displayName` 跨行书写也不会把相邻对象串起来。
 */
function blocks(src, marker) {
  const out = []
  const re = new RegExp(marker, 'g')
  const starts = []
  let m
  while ((m = re.exec(src)) !== null) {
    starts.push({ index: m.index, captured: m[1] })
    if (m[0].length === 0) re.lastIndex += 1
  }
  for (let i = 0; i < starts.length; i += 1) {
    const from = starts[i].index
    const to = i + 1 < starts.length ? starts[i + 1].index : src.length
    out.push({ id: starts[i].captured, text: src.slice(from, to) })
  }
  return out
}

const field = (text, name) => {
  const m = text.match(new RegExp(`${name}: '([^']*)'`))
  return m ? m[1] : undefined
}

/** 期望映射：i18n 键（相对 admin.v2.pageEditor）→ zh-CN 基准值。 */
const expected = new Map()
const set = (key, value) => {
  if (value === undefined) return
  expected.set(key, value)
}

const stats = {}
function check(what, ok, detail) {
  stats[what] = { ok, detail }
}

// ---------- 1. 组件：componentNames.<componentType> ----------
{
  const src = read(path.join(lowcodeDir, 'component-registry.ts'))
  const items = blocks(src, "componentType: '([^']+)'")
  for (const item of items) set(`componentNames.${item.id}`, field(item.text, 'displayName'))
  // 2026-11-11 钱包账本/反馈会话/邀请阶梯/帮助 FAQ/跑腿订单卡片/二手订单卡片/骑手入驻卡片入册（52 → 59）。
  // 2026-11-28 低代码「循环容器」repeat-container 入册（59 → 60）；计数是"解析器真的读到注册表"的钉子，
  //            注册表加组件必须同步这里，否则少读一条也会静默通过。
  check('组件 displayName', items.length === 60, `抽到 ${items.length} 条（期望 60）`)
}

// ---------- 2. 动作：actionNames.<type> / actionDescs.<type> / actionFieldLabels.<type>.<key> ----------
{
  const src = read(path.join(lowcodeDir, 'action-registry.ts'))
  const items = blocks(src, "actionType: '([^']+)'")
  for (const item of items) {
    set(`actionNames.${item.id}`, field(item.text, 'displayName'))
    set(`actionDescs.${item.id}`, field(item.text, 'description'))
    const fieldRe = /\{\s*key: '([^']+)',\s*label: '([^']+)'/g
    let fm
    while ((fm = fieldRe.exec(item.text)) !== null) {
      set(`actionFieldLabels.${item.id}.${fm[1]}`, fm[2])
    }
  }
  // 2026-11-10 设置写回动作 settings-save 入册（10 → 11）：页面内开关/单选/输入可经登记操作写回服务端。
  check('动作 displayName/description/字段 label', items.length === 11, `抽到 ${items.length} 个动作（期望 11）`)
}

// ---------- 3. 数据源：dataSources.<sourceId> ----------
{
  const src = read(path.join(lowcodeDir, 'data-source-registry.ts'))
  const items = blocks(src, "sourceId: '([^']+)'")
  for (const item of items) set(`dataSources.${item.id}`, field(item.text, 'displayName'))
  // 2026-11-10 新增 ds-profile-privacy（设置页读当前隐私值）；2026-11-11 钱包/邀请/反馈/
  // 跑腿订单/二手订单/骑手三源入册：20 → 30；2026-11-12 提现能力开关入册：30 → 31。
  check('数据源 displayName', items.length === 31, `抽到 ${items.length} 条（期望 31）`)
}

// ---------- 4. 模板：templateNames.<key> / templateDescs.<key> ----------
{
  const src = read(path.join(lowcodeDir, 'templates.ts'))
  const items = blocks(src, "templateKey: '([^']+)'")
  let counted = 0
  for (const item of items) {
    const name = field(item.text, 'displayName')
    const desc = field(item.text, 'description')
    // 只有清单条目（LOWCODE_TEMPLATES）同时带 displayName + description；
    // 模板内容对象里的 templateKey 没有这两个字段，天然被跳过。
    if (name === undefined || desc === undefined) continue
    set(`templateNames.${item.id}`, name)
    set(`templateDescs.${item.id}`, desc)
    counted += 1
  }
  // 2026-11-10 七页补顶部运营位壳：28 → 35（23 整页 + 12 壳）；
  // 2026-11-11 钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻七套整页模板入册：28 → 42（30 整页 + 12 壳）；
  // 2026-12-01 跑腿骑手邀约页顶部提示壳入册：42 → 43。
  check('模板 displayName/description', counted === 43, `抽到 ${counted} 条（期望 43）`)
}

// ---------- 5. 样式：styleLabels.<key> / styleHints.<key>（有 hint 的才要 hint 键） ----------
{
  const src = read(path.join(lowcodeDir, 'style-spec.ts'))
  const lines = src.split('\n').filter((line) => /kind: '/.test(line) && /label: '/.test(line))
  for (const line of lines) {
    const key = field(line, 'key')
    if (key === undefined) continue
    set(`styleLabels.${key}`, field(line, 'label'))
    set(`styleHints.${key}`, field(line, 'hint'))
  }
  // 2026-11-09 逐边边框：borderStyle + 四向 width/color 共 9 条新增（32 → 41）。
  check('样式 label/hint', lines.length === 41, `抽到 ${lines.length} 条（期望 41）`)
}

// ---------- 6. 类目：componentCategories.<category>（出处为 panel.ts 兜底表） ----------
{
  const src = read(panelFile)
  const body = src.match(/const CATEGORY_LABELS: Record<string, string> = \{([\s\S]*?)\n\}/)
  let counted = 0
  if (body) {
    const re = /(\w+): '([^']+)'/g
    let m
    while ((m = re.exec(body[1])) !== null) {
      set(`componentCategories.${m[1]}`, m[2])
      counted += 1
    }
  }
  check('组件类目 label', counted === 4, `抽到 ${counted} 条（期望 4）`)
}

// ---------- 7. 主题：themeNames.<ref> / themeDescs.<ref>（出处为 theme-registry.ts） ----------
{
  const src = read(path.join(lowcodeDir, 'theme-registry.ts'))
  // 只匹配主题定义对象里的 `ref: '…'`；DEFAULT_THEME_REF / def.ref 等不带 `ref: ` 前缀，天然被跳过。
  // 「跟随小程序皮肤」的 ref 走常量（INHERIT_THEME_REF），这里先把它摊成字面量再切块，
  // 免得"常量引用"被当成解析失败、分母自检静默放过。
  const flattened = src.replaceAll('ref: INHERIT_THEME_REF', "ref: 'theme-inherit-skin'")
  const items = blocks(flattened, "ref: '([^']+)'")
  for (const item of items) {
    set(`themeNames.${item.id}`, field(item.text, 'displayName'))
    set(`themeDescs.${item.id}`, field(item.text, 'description'))
  }
  // 2026-12-01 「跟随小程序皮肤」(theme-inherit-skin) 入册：7 → 8（七套配色 + 一套继承皮肤）。
  check('主题 displayName/description', items.length === 8, `抽到 ${items.length} 条（期望 8）`)
}

// ---------- 分母自检：任何一类抽不到条目都说明解析规则失效 ----------
let violations = 0
for (const [what, { ok, detail }] of Object.entries(stats)) {
  if (!ok) {
    console.error(`  [解析] ${what}: ${detail}`)
    violations += 1
  }
}

// ---------- 读取四语言并逐键比对 ----------
const locales = {}
for (const lang of LANGS) {
  const file = path.join(localesDir, lang, 'admin.json')
  const doc = JSON.parse(read(file))
  locales[lang] = doc?.admin?.v2?.pageEditor ?? {}
}

const lookup = (tree, key) => {
  let cursor = tree
  for (const part of key.split('.')) {
    if (!cursor || typeof cursor !== 'object' || !(part in cursor)) return undefined
    cursor = cursor[part]
  }
  return typeof cursor === 'string' ? cursor : undefined
}

const BASE = 'zh-CN'
for (const [key, base] of expected) {
  const zh = lookup(locales[BASE], key)
  if (zh === undefined) {
    console.error(`  [${BASE}] ${key}: 缺键（注册表有「${base}」）`)
    violations += 1
  } else if (zh !== base) {
    console.error(`  [${BASE}] ${key}: 与注册表不一致 → i18n「${zh}」≠ 注册表「${base}」`)
    violations += 1
  }
  for (const lang of LANGS) {
    if (lang === BASE) continue
    if (lookup(locales[lang], key) === undefined) {
      console.error(`  [${lang}] ${key}: 缺键`)
      violations += 1
    }
  }
}

if (violations > 0) {
  console.error(`\n❌ 注册表派生标签与 i18n 不一致，共 ${violations} 处。`)
  console.error('   规格新增/改名后，请同步 src/locales/*/admin.json 的 admin.v2.pageEditor.* 键。')
  process.exit(1)
}
console.log(
  `✅ 注册表派生标签一致（zh-CN 逐字对齐注册表：${expected.size} 键 × ${LANGS.length} 语言）`,
)
