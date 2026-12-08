/**
 * WeChat Mini Program upload package budget gate.
 * Counts raw build artifact bytes by app.json package root (conservative, not gzip estimate).
 * Usage: node scripts/v2/check-mini-package-budget.mjs [--selftest]
 */
import { lstatSync, readFileSync, readdirSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..')
const OUTPUT = path.join(ROOT, 'apps/mini-program/dist-weapp')
const MAIN_LIMIT = 2 * 1024 * 1024
const SUBPACKAGE_TOTAL_LIMIT = 30 * 1024 * 1024

function normalizeRoot(value) {
  if (typeof value !== 'string' || !value.trim()) throw new Error('分包 root 必须是非空字符串')
  const normalized = value.replaceAll('\\', '/').replace(/^\/+|\/+$/g, '')
  if (normalized.split('/').some((part) => part === '..' || part === '.')) throw new Error(`非法分包 root: ${value}`)
  return normalized
}

function packageUsage(files, packageRoots) {
  const packages = new Map([['主包', 0], ...packageRoots.map((root) => [root, 0])])
  for (const file of files) {
    const owner = packageRoots.find((root) => file.path === root || file.path.startsWith(`${root}/`))
    packages.set(owner ?? '主包', packages.get(owner ?? '主包') + file.bytes)
  }
  const subpackageTotal = packageRoots.reduce((sum, root) => sum + packages.get(root), 0)
  return { packages, subpackageTotal }
}

function walk(directory, base = directory) {
  const result = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const absolute = path.join(directory, entry.name)
    if (entry.isSymbolicLink()) throw new Error(`构建产物包含符号链接，拒绝统计: ${absolute}`)
    if (entry.isDirectory()) result.push(...walk(absolute, base))
    else if (entry.isFile()) result.push({ path: path.relative(base, absolute).split(path.sep).join('/'), bytes: lstatSync(absolute).size })
  }
  return result
}

function evaluate(appConfig, files) {
  const roots = (appConfig.subPackages ?? appConfig.subpackages ?? []).map((item) => normalizeRoot(item.root))
  if (new Set(roots).size !== roots.length) throw new Error('app.json 存在重复分包 root')
  for (const [index, root] of roots.entries()) {
    if (roots.some((other, otherIndex) => otherIndex !== index && (root.startsWith(`${other}/`) || other.startsWith(`${root}/`)))) {
      throw new Error(`分包 root 不能相互嵌套: ${root}`)
    }
  }
  const usage = packageUsage(files, roots)
  const violations = []
  for (const [name, bytes] of usage.packages) {
    if (bytes > MAIN_LIMIT) violations.push(`${name}: ${bytes} bytes > ${MAIN_LIMIT} bytes (2 MiB)`)
  }
  if (usage.subpackageTotal > SUBPACKAGE_TOTAL_LIMIT) {
    violations.push(`全部分包: ${usage.subpackageTotal} bytes > ${SUBPACKAGE_TOTAL_LIMIT} bytes (30 MiB)`)
  }
  return { ...usage, violations }
}

if (process.argv.includes('--selftest')) {
  const fixture = { subPackages: [{ root: 'trade' }, { root: 'profile' }] }
  const files = [
    { path: 'app.js', bytes: 100 },
    { path: 'trade/page.js', bytes: MAIN_LIMIT },
    { path: 'profile/page.js', bytes: 200 },
  ]
  const exactLimit = evaluate(fixture, files)
  if (exactLimit.violations.length !== 0 || exactLimit.packages.get('主包') !== 100) {
    throw new Error(`合法边界夹具误判: ${JSON.stringify(exactLimit.violations)}`)
  }
  const overLimit = evaluate(fixture, [...files, { path: 'trade/extra.js', bytes: 1 }])
  if (!overLimit.violations.some((message) => message.includes('trade:'))) throw new Error('超出单分包限额未被拒绝')
  const overTotal = evaluate({ subPackages: [{ root: 'a' }, { root: 'b' }] }, [
    { path: 'a/a.bin', bytes: SUBPACKAGE_TOTAL_LIMIT / 2 + 1 },
    { path: 'b/b.bin', bytes: SUBPACKAGE_TOTAL_LIMIT / 2 },
  ])
  if (!overTotal.violations.some((message) => message.includes('全部分包'))) throw new Error('超出分包总量限额未被拒绝')
  console.log('[check-mini-package-budget] selftest passed: exact limit, per-package overflow, total overflow')
} else {
  const appJsonPath = path.join(OUTPUT, 'app.json')
  let config
  try {
    config = JSON.parse(readFileSync(appJsonPath, 'utf8'))
  } catch (cause) {
    console.error(`[check-mini-package-budget] 无法读取已构建的 app.json (${appJsonPath}): ${cause.message}`)
    process.exit(1)
  }
  try {
    const report = evaluate(config, walk(OUTPUT))
    for (const [name, bytes] of report.packages) console.log(`${name}: ${bytes.toLocaleString('en-US')} bytes (${(bytes / 1024).toFixed(1)} KiB)`)
    console.log(`全部分包: ${report.subpackageTotal.toLocaleString('en-US')} bytes / ${(SUBPACKAGE_TOTAL_LIMIT / 1024 / 1024).toFixed(0)} MiB`)
    if (report.violations.length) {
      for (const violation of report.violations) console.error(`[check-mini-package-budget] 超限: ${violation}`)
      process.exit(1)
    }
    console.log('[check-mini-package-budget] pass (raw artifact byte budget)')
  } catch (cause) {
    console.error(`[check-mini-package-budget] ${cause.message}`)
    process.exit(1)
  }
}
