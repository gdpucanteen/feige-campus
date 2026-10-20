#!/usr/bin/env node
/**
 * I18N-0xx: 占位符（插值参数）一致性门禁。
 *
 * 背景：`check-missing.mjs` 校验「键是否齐全」，`check-translation-placeholders.mjs`
 * 校验「值是否真的是译文」，但二者都不看**值里的插值参数**。
 * 结果是这类真实缺陷可以全绿通过：
 *   - zh-CN `已绑定 {event} → {actionId}` / en-US `Bound {events} → {actionId}`
 *     → 英文界面把 `{events}` 原样渲染（vue-i18n 找不到该参数）或报 Missing required param；
 *   - 某语言的译文漏写一个参数（如只留 `{id}` 丢了 `{n}`）→ 该语言下信息缺失。
 *
 * 判据：以 **zh-CN 为基准**，同一键在其余语言中的**命名参数集合必须完全相同**
 * （顺序无关；参数名大小写敏感——`{Id}` ≠ `{id}`）。
 * 同时把「译文多出参数」也判为缺陷（多半是改了参数名却没改全）。
 *
 * 退出码非 0 即有参数不一致。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const localesDir = path.join(__dirname, '..', 'src', 'locales')

/** 基准语言：其余语言都以它的参数集合为准。 */
const BASE = 'zh-CN'
const TARGETS = ['en-US', 'ja-JP', 'zh-TW']
const MODULES = [
  'common', 'content', 'user', 'errand', 'trade', 'social',
  'payment', 'course', 'ai', 'validation', 'admin', 'mini',
]

/**
 * 抽出值里的命名插值参数。
 * 只认 `{字母数字下划线}`（vue-i18n 的具名/数字插值）；
 * 字面量转义 `{'{'}`、链接消息 `@:key` 天然不匹配，不会被误收。
 */
const PARAM_RE = /\{([a-zA-Z0-9_]+)\}/g
function paramsOf(value) {
  if (typeof value !== 'string') return null
  const found = new Set()
  for (const m of value.matchAll(PARAM_RE)) found.add(m[1])
  return found
}

function flatten(obj, prefix = '', out = {}) {
  for (const key of Object.keys(obj)) {
    const value = obj[key]
    const full = prefix ? `${prefix}.${key}` : key
    if (value && typeof value === 'object' && !Array.isArray(value)) flatten(value, full, out)
    else out[full] = value
  }
  return out
}

function loadModule(lang, mod) {
  const file = path.join(localesDir, lang, `${mod}.json`)
  if (!fs.existsSync(file)) return null
  return flatten(JSON.parse(fs.readFileSync(file, 'utf8')))
}

const sorted = (set) => [...set].sort()
const fmt = (set) => (set.size === 0 ? '(无)' : sorted(set).map((p) => `{${p}}`).join(' '))

let violations = 0
let compared = 0
let withParams = 0
for (const mod of MODULES) {
  const base = loadModule(BASE, mod)
  if (!base) continue
  for (const lang of TARGETS) {
    const target = loadModule(lang, mod)
    if (!target) continue
    for (const key of Object.keys(base)) {
      const baseParams = paramsOf(base[key])
      const tv = target[key]
      if (baseParams === null || typeof tv !== 'string') continue
      compared += 1
      const targetParams = paramsOf(tv)
      // 任一侧带参就要比对：基准无参而译文有参同样是缺陷（参数会原样渲染）。
      if (baseParams.size > 0 || targetParams.size > 0) withParams += 1
      if (sorted(baseParams).join(',') === sorted(targetParams).join(',')) continue
      const missing = sorted(baseParams).filter((p) => !targetParams.has(p))
      const extra = sorted(targetParams).filter((p) => !baseParams.has(p))
      const detail = [
        missing.length ? `缺少 ${missing.map((p) => `{${p}}`).join(' ')}` : '',
        extra.length ? `多出 ${extra.map((p) => `{${p}}`).join(' ')}` : '',
      ]
        .filter(Boolean)
        .join('；')
      console.error(
        `  [${lang}/${mod}] ${key}: 参数不一致（${detail}）` +
          ` — ${BASE}: ${fmt(baseParams)} / ${lang}: ${fmt(targetParams)}`,
      )
      violations += 1
    }
  }
}

if (violations > 0) {
  console.error(`\n❌ 检测到 ${violations} 处插值参数不一致（基准 ${BASE}）。`)
  process.exit(1)
}
console.log(
  `✅ 插值参数一致（基准 ${BASE}：比对 ${compared} 个字符串键 × ${TARGETS.length} 语言，` +
    `其中 ${withParams} 个带参数，无差异）`,
)
