/**
 * 管理后台路由真实有效性检查
 *
 * 校验 apps/admin/src/router/index.ts 中声明的每一条路由：
 *   1. component 指向的视图文件真实存在（防止删文件/改路径导致断链）
 *   2. 路由 name 全局唯一（防止 named route / keep-alive 冲突）
 *   3. 每个带 i18nKey 的 meta 在 4 个语言包（zh-CN/zh-TW/en-US/ja-JP）中
 *      都存在非空翻译（防止侧边栏出现原始 key）
 *   4. 所有带子路由的父级至少有一个未被隐藏的子路由（防止空菜单组）
 *
 * 用法: 仓库根目录执行  node scripts/check-admin-routes.mjs
 * 退出码: 0 通过 / 1 存在断链或缺失
 */
import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const routerFile = path.join(root, 'apps', 'admin', 'src', 'router', 'index.ts')
const i18nDir = path.join(root, 'packages', 'i18n', 'src', 'locales')
const adminSrcDir = path.join(root, 'apps', 'admin', 'src')
const LOCALES = ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']

function fail(message) {
  console.error(`Admin route check failed: ${message}`)
  process.exitCode = 1
}

if (!fs.existsSync(routerFile)) {
  fail(`router file does not exist: ${routerFile}`)
  process.exit(process.exitCode || 1)
}

const src = fs.readFileSync(routerFile, 'utf8')

// ── 1. 组件文件存在性 ─────────────────────────────────────────────
const importTargets = [
  ...new Set(
    [...src.matchAll(/component:\s*\(\)\s*=>\s*import\('(@\/[^']+)'\)/g)].map(m => m[1]),
  ),
]

const missingFiles = importTargets
  .map((spec) => path.join(adminSrcDir, spec.replace(/^@\//, '')))
  .filter((abs) => !fs.existsSync(abs))

if (missingFiles.length > 0) {
  fail(`route components missing on disk:\n  ${missingFiles.join('\n  ')}`)
}

// ── 2. 路由 name 唯一性 ──────────────────────────────────────────
const names = [...src.matchAll(/\bname:\s*'([^']+)'/g)].map(m => m[1])
const duplicated = names.filter((n, i) => names.indexOf(n) !== i)
if (duplicated.length > 0) {
  fail(`duplicated route names: ${[...new Set(duplicated)].join(', ')}`)
}

// ── 3. i18nKey 在 4 语言包中存在且非空 ────────────────────────────
const i18nKeys = [...new Set([...src.matchAll(/i18nKey:\s*'([^']+)'/g)].map(m => m[1]))]
const lookup = (obj, dotPath) => dotPath.split('.').reduce(
  (o, k) => (o && o[k] !== undefined ? o[k] : undefined),
  obj,
)

const i18nProblems = []
for (const locale of LOCALES) {
  const file = path.join(i18nDir, `${locale}.json`)
  if (!fs.existsSync(file)) {
    fail(`locale file does not exist: ${file}`)
    continue
  }
  const data = JSON.parse(fs.readFileSync(file, 'utf8'))
  for (const key of i18nKeys) {
    const value = lookup(data, key)
    if (value === undefined || value === '' || value === key) {
      i18nProblems.push(`${locale}: ${key}`)
    }
  }
}
if (i18nProblems.length > 0) {
  fail(`i18nKey missing or empty in locale packs:\n  ${i18nProblems.join('\n  ')}`)
}

// ── 4. 空菜单组防护：父级路由不能所有子路由都被 hidden ────────────
// 逐块扫描 route 对象：以 "path:" 开头粗分块，检查 children 内 hidden 全灭的情况
const routeBlocks = src.split(/\n\s*\{\n/).filter(b => b.includes('children:'))
const emptyMenuGroups = []
for (const block of routeBlocks) {
  const childrenSection = block.slice(block.indexOf('children:'))
  const hasHidden = /hidden:\s*true/.test(childrenSection)
  const visibleChildren = (childrenSection.match(/\bpath:\s*'/g) || []).length
      - (childrenSection.match(/hidden:\s*true/g) || []).length
  if (hasHidden && visibleChildren <= 0) emptyMenuGroups.push(block.match(/path:\s*'([^']+)'/)?.[1] || '?')
}
if (emptyMenuGroups.length > 0) {
  fail(`route groups with all children hidden (empty menu group): ${emptyMenuGroups.join(', ')}`)
}

// ── 汇总 ─────────────────────────────────────────────────────────
if (process.exitCode !== 1) {
  console.log(`Admin route check passed ✓`)
  console.log(`  lazy view imports : ${importTargets.length}`)
  console.log(`  named routes      : ${names.length}`)
  console.log(`  i18n keys         : ${i18nKeys.length} (× ${LOCALES.length} locales)`)
}
