#!/usr/bin/env node
/**
 * I18N-0xx: 编辑器引用的 i18n 键必须真实存在。
 *
 * 背景：前几道门禁都是**从语言包出发**检查（键齐不齐、有没有真译、参数一不一致），
 * 没有一道是**从源码出发**的——于是"源码里写了个不存在的键"这类缺陷可以全绿通过：
 *   - `pe('history.removeNode')`（真实键是 `historySteps.remove`）→ 键不存在时
 *     vue-i18n 返回**完整键路径**，`te()` 判定为假则回退到核心层给的中文原文。
 *     结果：en/ja/tw 界面静默显示中文，且与"真的没翻"在现象上无法区分。
 *   - 更糟的是没有任何东西报错，只有用户看到错语言。
 *
 * 判据：扫描编辑器目录（`apps/admin/src/v2/views/page-editor-v3`）源码里出现的
 * **静态键引用**——`pe('<key>'`、`code: '<key>'`（核心层结果码，与 pe 同一命名空间）、
 * `stepLabel('<key>'`（历史步骤标签）——逐一断言 `admin.v2.pageEditor.<key>`
 * 在**四语言**里都存在。动态拼键（`registryLabel(\`componentNames.${type}\`)`）不在本闸范围，
 * 由 `check-registry-labels.mjs` 从注册表侧反向钉住。
 *
 * 退出码非 0 即有源码引用了不存在的键。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const localesDir = path.join(__dirname, '..', 'src', 'locales')
const editorDir = path.join(
  __dirname, '..', '..', '..', 'apps', 'admin', 'src', 'v2', 'views', 'page-editor-v3',
)
const LANGS = ['zh-CN', 'en-US', 'ja-JP', 'zh-TW']
/** 命名空间前缀：`pe()` 已省略它，结果码与步骤标签键同样是相对它的。 */
const PREFIX = 'admin.v2.pageEditor'

/** 源码里"键引用"的三种写法。分母自检用它们各自的命中数。 */
const PATTERNS = [
  { name: "pe('…')", re: /\bpe\('([a-zA-Z0-9_.]+)'/g },
  { name: 'code: …', re: /\bcode: '([a-zA-Z0-9_.]+)'/g },
  { name: "stepLabel('…')", re: /\bstepLabel\('([a-zA-Z0-9_.]+)'/g },
]

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walk(full, out)
    else if (/\.(vue|ts)$/.test(entry.name) && !/\.spec\.ts$/.test(entry.name)) out.push(full)
  }
  return out
}

const files = walk(editorDir)
const refs = new Map() // key -> Set(来源文件)
const counts = {}
for (const file of files) {
  const src = fs.readFileSync(file, 'utf8')
  for (const { name, re } of PATTERNS) {
    let m
    re.lastIndex = 0
    while ((m = re.exec(src)) !== null) {
      counts[name] = (counts[name] ?? 0) + 1
      if (!refs.has(m[1])) refs.set(m[1], new Set())
      refs.get(m[1]).add(path.relative(editorDir, file))
    }
  }
}

let violations = 0
// 分母自检：任一写法颗粒度归零，多半是正则或目录路径失效——别让它静悄悄全绿
const MIN = { "pe('…')": 150, 'code: …': 50, "stepLabel('…')": 5 }
for (const [name, min] of Object.entries(MIN)) {
  const got = counts[name] ?? 0
  if (got < min) {
    console.error(`  [解析] ${name}: 只抽到 ${got} 处（期望 ≥ ${min}）——扫描规则或目录路径已失效`)
    violations += 1
  }
}

const locales = {}
for (const lang of LANGS) {
  const doc = JSON.parse(fs.readFileSync(path.join(localesDir, lang, 'admin.json'), 'utf8'))
  locales[lang] = doc?.admin?.v2?.pageEditor ?? {}
}
const exists = (tree, key) => {
  let cursor = tree
  for (const part of key.split('.')) {
    if (!cursor || typeof cursor !== 'object' || !(part in cursor)) return false
    cursor = cursor[part]
  }
  return typeof cursor === 'string'
}

for (const key of [...refs.keys()].sort()) {
  for (const lang of LANGS) {
    if (!exists(locales[lang], key)) {
      const where = [...refs.get(key)].join('、')
      console.error(`  [${lang}] ${PREFIX}.${key}: 源码引用了不存在的键（${where}）`)
      violations += 1
    }
  }
}

if (violations > 0) {
  console.error(`\n❌ 编辑器引用了 ${violations} 处不存在的 i18n 键。`)
  console.error('   改键名时请同步 src/locales/*/admin.json；只改一侧，本闸会当场判红。')
  process.exit(1)
}
const breakdown = Object.entries(counts).map(([n, c]) => `${n} ${c}`).join(' / ')
console.log(
  `✅ 编辑器引用的 i18n 键全部存在（${refs.size} 个唯一键 × ${LANGS.length} 语言；命中：${breakdown}）`,
)
