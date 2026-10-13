#!/usr/bin/env node
/**
 * I18N-0xx: 源码引用的 i18n 键必须真实存在。
 *
 * 背景：其它门禁都是**从语言包出发**检查（键齐不齐、有没有真译、参数一不一致、
 * 注册表对不对齐），没有一道是**从源码出发**的——于是"源码引用了一个不存在的键"
 * 这类缺陷可以全绿通过：
 *   - `pe('history.removeNode')`（真实键是 `historySteps.remove`）→ 键不存在时
 *     vue-i18n 返回**完整键路径**，`te()` 判定为假则回退到中文原文。
 *     结果：en/ja/tw 界面静默显示中文，且与"真的没翻"在现象上无法区分；
 *   - 更糟的是没有任何东西报错，只有用户看到错语言或裸键。
 *
 * 判据：扫描 `apps/admin/src`（不含 *.spec.ts）源码里的**键引用**，
 * 逐一断言四语言 `admin.json` 里存在该键。分两类扫描域：
 *
 *   1. 全域（apps/admin/src）：`t('…')` 与 `t(\`…${…)`
 *      —— 一律写**完整键路径**（`t('admin.v2.xxx.yyy')`），自描述、无歧义；
 *      动态形式只校验**静态前缀**的命名空间是否成立（`mode_${mode}` → 要求
 *      `admin.v2.accessPolicy` 下确有 `mode_*` 键），抓命名空间写错，不妄猜后缀。
 *
 *   2. 仅编辑器目录（v2/views/page-editor-v3）：`pe('…')` / `code: '…')` / `stepLabel('…')`
 *      —— 它们是**相对键**（省略 `admin.v2.pageEditor` 前缀），必须结合该模块的
 *      `pe()` 定义才能解析，故按目录限定。
 *      注意：`code:` 在编辑器外是**服务端错误码**（OPTIMISTIC_LOCK_CONFLICT 等），
 *      不是 i18n 键——这正是不能全域扫它的原因。
 *
 * 每个扫描项都带**分母自检**（命中数下限）：扫描规则或目录路径失效时立刻报错，
 * 而不是悄悄空转全绿。
 *
 * 退出码非 0 即有源码引用了不存在的键。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const localesDir = path.join(__dirname, '..', 'src', 'locales')
const adminSrc = path.join(__dirname, '..', '..', '..', 'apps', 'admin', 'src')
const EDITOR_DIR = path.join(adminSrc, 'v2', 'views', 'page-editor-v3')
const LANGS = ['zh-CN', 'en-US', 'ja-JP', 'zh-TW']
/** 编辑器 `pe()` 省略的前缀；`code:` / `stepLabel()` 的结果码同属该命名空间。 */
const PAGE_EDITOR_PREFIX = 'admin.v2.pageEditor'

/** [写法名, 正则, 扫描域, 命中数下限]；resolve 把捕获值翻成校验目标。 */
const PATTERNS = [
  { name: "t('…')", re: /\bt\('([a-zA-Z0-9_.]+)'/g, scope: 'all', min: 400, resolve: (k) => ({ full: k }) },
  { name: 't(`…${…)', re: /\bt\(`([\w.]+)\$\{/g, scope: 'all', min: 1, resolve: (k) => ({ dynamic: k }) },
  { name: "pe('…')", re: /\bpe\('([a-zA-Z0-9_.]+)'/g, scope: 'editor', min: 150, resolve: (k) => ({ full: `${PAGE_EDITOR_PREFIX}.${k}` }) },
  { name: 'code: …', re: /\bcode: '([a-zA-Z0-9_.]+)'/g, scope: 'editor', min: 50, resolve: (k) => ({ full: `${PAGE_EDITOR_PREFIX}.${k}` }) },
  { name: "stepLabel('…')", re: /\bstepLabel\('([a-zA-Z0-9_.]+)'/g, scope: 'editor', min: 5, resolve: (k) => ({ full: `${PAGE_EDITOR_PREFIX}.${k}` }) },
]

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walk(full, out)
    else if (/\.(vue|ts)$/.test(entry.name) && !/\.spec\.ts$/.test(entry.name)) out.push(full)
  }
  return out
}

const locales = {}
for (const lang of LANGS) {
  // 整棵树（顶层键即模块名 `admin`）：`t('…')` 写的是完整路径，从根查才不会多加一层
  locales[lang] = JSON.parse(fs.readFileSync(path.join(localesDir, lang, 'admin.json'), 'utf8'))
}
const lookup = (tree, key) => {
  let cursor = tree
  for (const part of key.split('.')) {
    if (!cursor || typeof cursor !== 'object' || !(part in cursor)) return undefined
    cursor = cursor[part]
  }
  return cursor
}

const refs = new Set()
const counts = {}
let violations = 0
const report = (message) => {
  console.error(`  ${message}`)
  violations += 1
}

for (const { name, re, scope, min, resolve } of PATTERNS) {
  const files = scope === 'all' ? walk(adminSrc) : walk(EDITOR_DIR)
  let hits = 0
  for (const file of files) {
    const src = fs.readFileSync(file, 'utf8')
    const rel = path.relative(adminSrc, file)
    let m
    re.lastIndex = 0
    while ((m = re.exec(src)) !== null) {
      hits += 1
      const target = resolve(m[1])
      const shown = target.full ?? target.dynamic
      refs.add(shown)
      if (target.full) {
        for (const lang of LANGS) {
          if (typeof lookup(locales[lang], target.full) !== 'string') {
            report(`[${lang}] ${target.full}: 源码引用了不存在的键（${rel}）`)
          }
        }
      } else {
        // 动态键：只校验静态前缀的命名空间。`mode_${x}` → 前缀 `…accessPolicy.mode_`
        const ns = target.dynamic.replace(/\.+$/, '')
        const seg = ns.split('.').pop()
        const parentPath = ns.split('.').slice(0, -1).join('.')
        for (const lang of LANGS) {
          const parent = lookup(locales[lang], parentPath)
          if (!parent || typeof parent !== 'object') {
            report(`[${lang}] ${parentPath}: 动态键的命名空间不存在（${rel} → \`${target.dynamic}\`）`)
          } else if (seg && !Object.keys(parent).some((child) => child.startsWith(seg))) {
            report(`[${lang}] ${parentPath}: 没有以「${seg}」开头的键（${rel} → \`${target.dynamic}\`）`)
          }
        }
      }
    }
  }
  counts[name] = hits
  if (hits < min) {
    report(`[解析] ${name}: 只抽到 ${hits} 处（期望 ≥ ${min}）——扫描规则或目录路径已失效`)
  }
}

if (violations > 0) {
  console.error(`\n❌ 源码引用了 ${violations} 处不存在的 i18n 键/命名空间。`)
  console.error('   改键名时请同步 src/locales/*/admin.json；只改一侧，本闸会当场判红。')
  process.exit(1)
}
const breakdown = Object.entries(counts).map(([n, c]) => `${n} ${c}`).join(' / ')
console.log(
  `✅ 源码引用的 i18n 键全部存在（${refs.size} 个唯一键/前缀 × ${LANGS.length} 语言；命中：${breakdown}）`,
)
