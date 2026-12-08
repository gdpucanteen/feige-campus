#!/usr/bin/env node
/**
 * 低代码样式消费矩阵（Phase 0）。
 *
 * 读三份事实源，不靠手工维护表：
 * 1. `component-registry.ts`：每个组件声明的 styleSchema（FULL_STYLE / BASIC_STYLE / styleAllowing(...)）
 * 2. `LowcodeNode.vue`：每个组件分支块里真正读取的 styleStrProp/styleNumProp
 * 3. `style-surface.ts` 的内层卡面清单（背景/边框是否被组件自带表面盖住）
 *
 * 输出每组件 × 每键的三态：
 * - direct：组件分支显式读取，作用到组件本体
 * - outer：只由 LowcodeNode 外层统一套用（布局、外框、可继承文本样式）
 * - covered：外层设置会被组件自带的卡面/按钮本体盖住，属于"能设但看不见"
 *
 * `--check` 模式下 covered > 0 直接失败，用于 Phase 2 前的门禁。
 * 用法：node scripts/v2/audit-lowcode-style-consumption.mjs [--check] [--json]
 */
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const registryPath = join(root, 'packages/api-contract/src/lowcode/component-registry.ts')
const nodePath = join(root, 'apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue')
const surfacePath = join(root, 'apps/mini-program/src/v2/lowcode/render/style-surface.ts')
const outPath = join(root, 'audit-findings/2026-11-28-lowcode-style-matrix.json')
const checkMode = process.argv.includes('--check')
const jsonMode = process.argv.includes('--json')

const STYLE_KEYS = [
  'width', 'height', 'left', 'top', 'padding', 'margin', 'backgroundColor', 'color', 'borderColor',
  'fontSize', 'fontWeight', 'textAlign', 'borderRadius', 'borderWidth', 'boxShadow', 'opacity', 'overflow',
  'marginTop', 'marginRight', 'marginBottom', 'marginLeft',
  'paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft',
  'borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomLeftRadius', 'borderBottomRightRadius',
  'lineHeight', 'letterSpacing', 'fontFamily', 'borderStyle',
  'borderTopWidth', 'borderRightWidth', 'borderBottomWidth', 'borderLeftWidth',
  'borderTopColor', 'borderRightColor', 'borderBottomColor', 'borderLeftColor',
]

const VISUAL_KEYS = new Set([
  'backgroundColor', 'borderColor', 'borderWidth', 'borderRadius', 'boxShadow',
  'borderStyle', 'borderTopWidth', 'borderRightWidth', 'borderBottomWidth', 'borderLeftWidth',
  'borderTopColor', 'borderRightColor', 'borderBottomColor', 'borderLeftColor',
  'borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomLeftRadius', 'borderBottomRightRadius',
])

const text = (path) => readFileSync(path, 'utf8')

/** 内层卡面清单。文件不存在时退化为硬编码，并让脚本显式报错，避免静默漏检。 */
function innerSurfaceTypes() {
  try {
    const source = text(surfacePath)
    const match = source.match(/INNER_CARD_SURFACE_COMPONENT_TYPES\s*=\s*new Set\(\[([\s\S]*?)\]\)/)
    if (!match) throw new Error('style-surface.ts 里找不到 INNER_CARD_SURFACE_COMPONENT_TYPES')
    return new Set([...match[1].matchAll(/'([^']+)'/g)].map((m) => m[1]))
  } catch (error) {
    console.error(`[style-matrix] 读取内层卡面清单失败：${error.message}`)
    process.exit(2)
  }
}

/** 从注册表里切出每个组件块，解析 styleSchema。 */
function registryEntries(source) {
  const entries = []
  const blockRe = /^ {2}\{\r?\n {4}componentType: '([^']+)'[\s\S]*?^ {2}\},$/gm
  for (const match of source.matchAll(blockRe)) {
    const componentType = match[1]
    const block = match[0]
    const styleMatch = block.match(/styleSchema:\s*(BASIC_STYLE|FULL_STYLE|styleAllowing\(([^)]*)\))/)
    if (!styleMatch) continue
    const keys = styleMatch[1] === 'styleAllowing'
      ? [...styleMatch[2].matchAll(/'([^']+)'/g)].map((m) => m[1])
      : STYLE_KEYS
    entries.push({ componentType, keys })
  }
  return entries
}

/** 内层卡面额外吃的外层样式键（与 style-surface.ts 同步；解析失败直接退出）。 */
function innerExtraKeys() {
  const source = text(surfacePath)
  const match = source.match(/INNER_CARD_EXTRA_STYLE_KEYS\s*=\s*\[([\s\S]*?)\]\s*as const/)
  if (!match) throw new Error('style-surface.ts 里找不到 INNER_CARD_EXTRA_STYLE_KEYS')
  const cssKeys = [...match[1].matchAll(/'([^']+)'/g)].map((m) => m[1])
  // styleSchema 用 camelCase；normalize 后的内联样式用 kebab-case。两边都收。
  const schemaKeys = cssKeys.map((key) => key.replace(/-([a-z])/g, (_, c) => c.toUpperCase()))
  return { cssKeys: new Set(cssKeys), schemaKeys: new Set(schemaKeys) }
}

/** 从 LowcodeNode 模板里切出组件分支，收集显式读取的样式键。 */
function nodeBranches(source) {
  const branches = new Map()
  const startRe = /v-(?:if|else-if)="type === '([^']+)'"/g
  const starts = [...source.matchAll(startRe)]
  for (let index = 0; index < starts.length; index++) {
    const type = starts[index][1]
    const from = starts[index].index
    const to = index + 1 < starts.length ? starts[index + 1].index : source.length
    const block = source.slice(from, to)
    const keys = new Set([...block.matchAll(/style(?:Str|Num)Prop\('([^']+)'\)/g)].map((m) => m[1]))
    branches.set(type, { keys, hasSurfaceSink: /:surface-style="innerSurfaceStyle"/.test(block) })
  }
  return branches
}

const surfaceTypes = innerSurfaceTypes()
const extraKeys = innerExtraKeys()
const entries = registryEntries(text(registryPath))
const branches = nodeBranches(text(nodePath))

if (entries.length === 0) {
  console.error('[style-matrix] 注册表解析为 0 个组件，正则已失效')
  process.exit(2)
}

const matrix = []
const summary = { components: entries.length, declarations: 0, direct: 0, outer: 0, covered: 0, unmapped: 0 }

for (const entry of entries) {
  const directKeys = branches.get(entry.componentType)
  if (!directKeys) summary.unmapped += 1
  const rows = []
  for (const key of entry.keys) {
    const state = directKeys?.keys.has(key) || (directKeys?.hasSurfaceSink && extraKeys.schemaKeys.has(key)) ? 'direct'
      : surfaceTypes.has(entry.componentType) && VISUAL_KEYS.has(key) ? 'covered'
        : 'outer'
    summary.declarations += 1
    summary[state] += 1
    rows.push({ key, state })
  }
  matrix.push({ componentType: entry.componentType, surface: surfaceTypes.has(entry.componentType) ? 'inner-card' : 'outer', rows })
}

const covered = matrix.flatMap((entry) => entry.rows
  .filter((row) => row.state === 'covered')
  .map((row) => `${entry.componentType}.${row.key}`))

mkdirSync(dirname(outPath), { recursive: true })
writeFileSync(outPath, JSON.stringify({
  generatedAt: new Date().toISOString(),
  source: { registryPath, nodePath, surfacePath },
  summary,
  covered,
  matrix,
}, null, 2), 'utf8')

if (jsonMode) {
  console.log(JSON.stringify({ summary, covered }, null, 2))
} else {
  console.log(`[style-matrix] 组件=${summary.components} 声明=${summary.declarations} direct=${summary.direct} outer=${summary.outer} covered=${summary.covered} unmapped=${summary.unmapped}`)
  console.log(`[style-matrix] 矩阵：${outPath}`)
  if (covered.length > 0) {
    console.log(`[style-matrix] 被自带表面盖住的键（${covered.length}）：`)
    for (const item of covered) console.log(`  - ${item}`)
  }
}

if (checkMode && covered.length > 0) {
  console.error('[style-matrix] 失败：存在被自带表面盖住的样式键，先补路由或从 styleSchema 收窄')
  process.exit(1)
}
