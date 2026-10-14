/**
 * 注册表原文直渲门禁（§三十五 登记待办 1 的落地；P3-1 缺陷族的护栏）
 *
 * 缺陷族：page-editor-v3 曾直接把注册表原文摆给管理员看——页面树叶子行显示
 * `home-title` 而不是「文本」，面包屑、数据绑定候选、nodeLabel() 同病
 * （2026-10-14 §三十 修掉 4 处，全部改走 `componentNameOf()` 一族标签管线）。
 *
 * 判据（模板层，page-editor-v3 目录）：
 *   - **渲染位**（会把内容显示给管理员）：mustache 插值 `{{ … }}`、
 *     可见文本属性（:label/:title/:placeholder/:text/:content/:message/:tooltip/
 *     :empty-text/:confirm-text/:aria-label… 含 v-bind: 与 v-text 形式）；
 *   - **原文标识符**：`componentType`、`actionType`、`.displayName`
 *     （注册表携带的英文键/类型名/显示名，必须经标签管线落地中文本地化键）；
 *   - 渲染位出现原文标识符、且表达式里**没有任何标签管线** ⇒ 违规。
 *
 * 标签管线的豁免用**族模式**而非枚举名单：
 *   /\b\w*(?:Name|Label|Desc|Display|Category)\w*\s*\(/  +  pe( / t(
 * 覆盖 componentNameOf/actionNameOf/actionDescOf/actionFieldLabelOf/
 * dataSourceNameOf/templateNameOf/templateDescOf/styleLabelOf/historyLabelOf/
 * componentCategoryOf/registryLabel/nodeLabel… 以及未来同族新函数。
 * （枚举名单踩过的坑：首版漏了 actionDescOf/actionFieldLabelOf，
 *   把两处**已修好**的代码误报成违规——族模式按命名约定豁免，不再逐个人肉追加。）
 *
 * **`.description` 的收复**（2026-10-14 第二轮校准）：初版刻意不收它——映射后的描述符
 * 沿用同名属性 `field.description`，与注册表原文 `schema.description` 语法同形，不做数据流
 * 分析不可判，硬扫只会对正确代码报警（首跑 4 处违规里 2 处即此）。正解不是放弃覆盖，而是
 * **让语法可判**：把描述符字段改名为 `desc`（panel.ts 的 PropFieldDescriptor /
 * PropFieldItemPropertyDescriptor，index.vue 的 actionEditVisibleFields 同步；注册表原文
 * 经解构剥离、只以 desc 透出映射结果）。此后模板里的 `.description` 只可能是未映射原文，
 * 故重新纳入判据。改名护栏在 panel.spec.ts（`not.toHaveProperty('description')` +
 * 全部 desc 值断言：谁把字段改回 description，spec 先红）。
 *
 * 其它刻意不收的形状（判据保持简单，假阳性比漏报更贵）：
 *   - `:key` / `:data-*` / `@click` / `v-if` / `:model-value` 等非渲染位
 *     （key、事件参数、表单值不是给人看的文本）；
 *   - `row.id` 这类**业务 id**（设计上就展示，且不是注册表原文）；
 *   - 脚本层标签函数（nodeLabel 类）——其输出若进渲染位仍要过管线，
 *     但"函数体内返回原文"属数据流分析，本门禁不覆盖（已知缺口，靠评审兜）。
 *
 * 零容忍而非基线棘轮：当前语料 0 违规（校准过的分母），新出现的每一处都是真回归。
 *
 * 已知缺口：`:attr` 值跨行且中间夹引号、或表达式里混入无关管线调用时，
 * 前者漏扫、后者误豁免——都属罕见形状，靠评审兜。
 *
 * 用法：
 *   node scripts/check-registry-raw-render.mjs --list
 *   node scripts/check-registry-raw-render.mjs        # 退出码 0/1
 */

import { join, relative, resolve } from 'node:path'
import { readdirSync, statSync, readFileSync, existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname } from 'node:path'
import { blocks } from './check-hardcoded-ui-text.mjs'

const __dirname = dirname(fileURLToPath(import.meta.url))

/** 可见文本属性（Element Plus 命名惯例 + a11y）；`value`/`model-value` 之类非文本形态刻意不收 */
const VISIBLE_ATTRS = new Set([
  'label', 'title', 'placeholder', 'text', 'content', 'message', 'tooltip',
  'empty-text', 'no-data-text', 'loading-text', 'confirm-text', 'cancel-text',
  'ok-text', 'aria-label', 'alt', 'suffix', 'prefix',
])

/** 注册表原文标识符：出现即说明"英文键/类型名/显示名/描述被直接拿来渲染" */
const RAW_IDENTIFIERS = [
  { re: /\bcomponentType\b/, what: 'componentType' },
  { re: /\bactionType\b/, what: 'actionType' },
  { re: /\.displayName\b/, what: '.displayName' },
  { re: /\.description\b/, what: '.description' },
]

/**
 * 标签管线族：表达式里出现任一即视为"原文已落地"（含 i18n 调用，键参数不视为直渲）。
 * 族模式而非枚举——见文件头说明。
 */
const LABEL_PIPELINE_RE = /\b\w*(?:Name|Label|Desc|Display|Category)\w*\s*\(|\bpe\s*\(|\bt\s*\(/

function walkDir(dir) {
  const out = []
  for (const item of readdirSync(dir)) {
    const full = join(dir, item)
    const st = statSync(full)
    if (st.isDirectory()) out.push(...walkDir(full))
    else if (item.endsWith('.vue')) out.push(full)
  }
  return out
}

/** 在文本里找全部 `{{ … }}`，返回 [{ expr, line }]（line 为相对传入文本的行号，0 起；容忍跨行） */
function mustaches(text) {
  const out = []
  const re = /\{\{([\s\S]*?)\}\}/g
  let m
  while ((m = re.exec(text)) !== null) {
    const line = text.slice(0, m.index).split('\n').length - 1
    out.push({ expr: m[1], line })
  }
  return out
}

/** 找全部 `:attr="…"` / `v-bind:attr="…"` / `v-text="…"`，仅保留可见文本属性（容忍值跨行） */
function visibleAttrs(text) {
  const out = []
  const push = (attr, expr, index, where) => {
    if (!VISIBLE_ATTRS.has(attr)) return
    const line = text.slice(0, index).split('\n').length - 1
    out.push({ attr, where, expr, line })
  }
  const re = /(?:v-bind:|:)([a-zA-Z-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g
  let m
  while ((m = re.exec(text)) !== null) {
    push(m[1], m[2] ?? m[3] ?? '', m.index, `:${m[1]}`)
  }
  const reText = /v-text\s*=\s*(?:"([^"]*)"|'([^']*)')/g
  while ((m = reText.exec(text)) !== null) {
    push('text', m[1] ?? m[2] ?? '', m.index, 'v-text')
  }
  return out
}

/** 扫描单个 .vue 源码，返回违规数组 */
export function scanSource(content, file = '<memory>') {
  const violations = []
  for (const b of blocks(content, 'template')) {
    for (const { expr, line } of mustaches(b.text)) {
      for (const { re, what } of RAW_IDENTIFIERS) {
        if (re.test(expr) && !LABEL_PIPELINE_RE.test(expr)) {
          violations.push({ file, line: b.lineOffset + line + 1, where: '{{ }}', what, expr: expr.trim().slice(0, 80) })
        }
      }
    }
    for (const { where, expr, line } of visibleAttrs(b.text)) {
      for (const { re, what } of RAW_IDENTIFIERS) {
        if (re.test(expr) && !LABEL_PIPELINE_RE.test(expr)) {
          violations.push({ file, line: b.lineOffset + line + 1, where, what, expr: expr.trim().slice(0, 80) })
        }
      }
    }
  }
  return violations
}

export function scanFile(path) {
  let content = ''
  try { content = readFileSync(path, 'utf-8') } catch { /* 读不到按空处理 */ }
  return scanSource(content, path)
}

/** 目录级扫描（check:bugs 的 BUG-6 段复用；目录不存在返回空） */
export function scanTree(root) {
  if (!existsSync(root)) return []
  return walkDir(root).flatMap((f) => scanFile(f))
}

/* ---------------- CLI ---------------- */

function main() {
  const args = process.argv.slice(2)
  const root = join(__dirname, '..', 'apps', 'admin', 'src', 'v2', 'views', 'page-editor-v3')
  const files = walkDir(root)
  const violations = files.flatMap((f) => scanFile(f))

  if (args.includes('--list')) {
    for (const v of violations) {
      console.log(`${relative(join(__dirname, '..'), v.file)}:${v.line} ${v.where} 直渲 ${v.what}：${v.expr}`)
    }
    console.log(`TOTAL violations=${violations.length} files=${files.length}`)
    return 0
  }

  console.log(`注册表原文直渲门禁：${files.length} 个 .vue，${violations.length} 处违规`)
  if (violations.length) {
    console.error('\n❌ 直渲注册表原文（须改走 componentNameOf/actionNameOf/registryLabel 一族管线）:')
    for (const v of violations) {
      console.error(`  - ${relative(join(__dirname, '..'), v.file)}:${v.line} ${v.where} 直渲 ${v.what}：${v.expr}`)
    }
    return 1
  }
  console.log('  ✓ 无直渲（标签管线全覆盖）')
  return 0
}

const invokedDirectly = process.argv[1] !== undefined
  && resolve(process.argv[1]) === fileURLToPath(import.meta.url)
if (invokedDirectly) process.exit(main())
