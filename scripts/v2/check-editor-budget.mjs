#!/usr/bin/env node
/**
 * 编辑器首屏 JS 预算门禁。
 *
 * 口径：`page-editor-v3` 路由 chunk + 它在 manifest 里的全部静态 import（共享 vendor 等），
 * 逐文件 gzip 后求和；不含按需动态 import、图片和 CSS。目标 ≤500KB gzip。
 *
 * 为什么不用“单文件 page-editor-v3-*.js”代替：编辑器自身 50KB 合格，但路由真正下载的
 * vendor 共享块不在这个文件里；只量单文件会把最大的那部分漏掉。
 *
 * 用法：
 *   node scripts/v2/check-editor-budget.mjs
 *   node scripts/v2/check-editor-budget.mjs --dist=apps/admin/dist-audit5
 *   node scripts/v2/check-editor-budget.mjs --budget-kb=500
 *   node scripts/v2/check-editor-budget.mjs --selftest
 */
import { gzipSync } from 'node:zlib'
import { randomBytes } from 'node:crypto'
import { readFileSync, existsSync, statSync, mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { resolve, dirname, join } from 'node:path'
import { tmpdir } from 'node:os'
import { fileURLToPath } from 'node:url'

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const args = process.argv.slice(2)
function arg(name, fallback) {
  const hit = args.find((item) => item.startsWith(`--${name}=`))
  return hit ? hit.slice(name.length + 3) : fallback
}

/**
 * 计算预算，不直接退出进程，便于 selftest 复用同一套口径。
 * @returns {{ files: Array<{file:string,gzipKb:number}>, totalKb:number }}
 */
export function computeEditorBudget(dist) {
  const manifestPath = resolve(dist, '.vite/manifest.json')
  if (!existsSync(manifestPath)) {
    throw new Error(`找不到 ${manifestPath}；先在 apps/admin 跑一次 vite build（需 build.manifest=true）`)
  }
  const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'))
  const editorKey = Object.keys(manifest).find((key) => key.includes('page-editor-v3/index.vue'))
  if (!editorKey) throw new Error('manifest 里找不到 page-editor-v3/index.vue 的 chunk')

  /** 收集路由 chunk 的静态依赖（imports 递归），dynamicImports 不计入首屏。 */
  function collect(key, seen = new Set()) {
    if (seen.has(key)) return seen
    seen.add(key)
    for (const imported of manifest[key]?.imports ?? []) collect(imported, seen)
    return seen
  }

  const entries = [...collect(editorKey)].flatMap((key) => {
    const file = manifest[key]?.file
    return file && file.endsWith('.js') ? [{ key, file }] : []
  })

  // Vite 的 CSS 由路由 JS 静态依赖携带（manifest[key].css）。只量 JS 会把 56KB 主 CSS
  // 与编辑器样式漏掉：性能报告里 LCP 前传输 445KB，而预算门禁只报 291KB，口径不一致。
  const cssEntries = [
    ...[...collect(editorKey)].flatMap((key) => (manifest[key]?.css ?? []).map((file) => ({ key, file }))),
    // 入口 HTML 的全局 CSS（Element Plus/后台壳）也在首屏阻塞渲染，必须计入。
    ...(manifest['index.html']?.css ?? []).map((file) => ({ key: 'index.html', file })),
  ]
  const seenCss = new Set()
  const cssRows = []
  let cssTotal = 0
  for (const { file } of cssEntries) {
    if (seenCss.has(file) || !file.endsWith('.css')) continue
    seenCss.add(file)
    const path = resolve(dist, file)
    if (!existsSync(path)) throw new Error(`manifest 指向的 CSS 产物不存在：${file}`)
    const gzip = gzipSync(readFileSync(path)).length
    cssTotal += gzip
    cssRows.push({ file, gzipKb: gzip / 1024 })
  }

  const rows = []
  let total = 0
  for (const { file } of entries.sort((a, b) => a.file.localeCompare(b.file))) {
    const path = resolve(dist, file)
    if (!existsSync(path)) throw new Error(`manifest 指向的产物不存在：${file}`)
    const gzip = gzipSync(readFileSync(path)).length
    total += gzip
    rows.push({ file, gzipKb: gzip / 1024 })
  }
  if (rows.length === 0) throw new Error('编辑器路由没有可计量的 JS 产物')
  return {
    files: rows,
    totalKb: (total + cssTotal) / 1024,
    jsKb: total / 1024,
    cssKb: cssTotal / 1024,
    cssFiles: cssRows,
  }
}

function runSelftest() {
  const dir = mkdtempSync(join(tmpdir(), 'editor-budget-'))
  try {
    mkdirSync(resolve(dir, '.vite'))
    mkdirSync(resolve(dir, 'assets'))
    // 真随机内容接近不可压缩，确保“超预算”分支真的能触发
    writeFileSync(resolve(dir, 'assets/editor.js'), randomBytes(6 * 1024))
    writeFileSync(resolve(dir, 'assets/vendor.js'), randomBytes(6 * 1024))
    writeFileSync(
      resolve(dir, '.vite/manifest.json'),
      JSON.stringify({
        'src/views/page-editor-v3/index.vue': { file: 'assets/editor.js', imports: ['vendor'] },
        vendor: { file: 'assets/vendor.js' },
      }),
    )
    const result = computeEditorBudget(dir)
    const passBudget = 500
    const failBudget = 1
    if (result.totalKb > passBudget) throw new Error(`selftest 小样本不该超 ${passBudget}KB 预算：${result.totalKb}KB`)
    if (result.files.length !== 2) throw new Error(`selftest 静态依赖没被递归计入：${result.files.length}`)
    if (result.totalKb <= failBudget) throw new Error(`selftest 无法构造超预算样本：${result.totalKb}KB`)
    console.log(`[editor-budget] selftest OK：静态依赖递归计入，样本 ${result.totalKb.toFixed(1)}KB 在 ${failBudget}KB 下会失败`)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
}

if (args.includes('--selftest')) {
  try {
    runSelftest()
  } catch (error) {
    console.error(`[editor-budget] selftest FAIL：${error.message}`)
    process.exit(1)
  }
  process.exit(0)
}

const dist = resolve(REPO, arg('dist', 'apps/admin/dist'))
const budgetKb = Number(arg('budget-kb', '500'))
if (!Number.isFinite(budgetKb) || budgetKb <= 0) {
  console.error('budget-kb 必须是正数')
  process.exit(1)
}

try {
  const result = computeEditorBudget(dist)
  console.log(`[editor-budget] dist=${dist}`)
  console.log(
    `[editor-budget] 路由 JS ${result.jsKb.toFixed(1)}KB + CSS ${result.cssKb.toFixed(1)}KB = gzip 合计 ${result.totalKb.toFixed(1)}KB（预算 ${budgetKb}KB）`,
  )
  for (const row of result.files) console.log(`  ${row.gzipKb.toFixed(1).padStart(7)}KB  JS  ${row.file}`)
  for (const row of result.cssFiles) console.log(`  ${row.gzipKb.toFixed(1).padStart(7)}KB  CSS ${row.file}`)
  if (result.totalKb > budgetKb) {
    console.error(`[editor-budget] 超预算：${result.totalKb.toFixed(1)}KB > ${budgetKb}KB`)
    process.exit(1)
  }
  console.log('[editor-budget] OK')
} catch (error) {
  console.error(`[editor-budget] FAIL：${error.message}`)
  process.exit(1)
}
