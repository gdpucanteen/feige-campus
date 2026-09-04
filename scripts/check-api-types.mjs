/**
 * CI 门禁: 检查 API 调用缺少泛型参数 (BUG-H 防御)
 *
 * 防御场景: 项目自定义的 request<T>() 调用时省略泛型参数，导致返回 unknown，
 * 后续 .data 属性访问无类型安全保护。
 *
 * 规则:
 *   - 独立调用的 request() 必须有显式泛型参数 <...>（非 unknown）
 *   - 排除 Taro.request、route.request、response.request 等第三方 API
 *   - 排除测试文件 (*.spec.ts, *.test.ts, e2e/)
 *
 * 使用方法: node scripts/check-api-types.mjs
 * 退出码: 0 = 通过, 1 = 发现违规
 */

import { readFileSync, readdirSync, statSync } from 'fs'
import { join, extname, basename } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const TARGET_EXTENSIONS = new Set(['.ts', '.tsx', '.vue'])

// 匹配独立的 request( 调用（前面不是 . ，排除 xxx.request() ）
// 不带泛型: request(  （前面不是 . 且后面不是 <）
const REQUEST_NO_GENERIC = /(?<![.\w])\brequest\s*\((?!<)/g
// 带泛型但为 unknown: request<unknown>
const REQUEST_UNKNOWN_GENERIC = /(?<![.\w])\brequest\s*<\s*unknown\s*>/g

const EXCLUDE_DIRS = new Set([
  'node_modules', 'dist', '.git', 'coverage', '.nuxt', '.output',
  '.vite', '.turbo', 'target', 'build', 'e2e',
])

let hasErrors = false
let checkedFiles = 0
let violations = []

function isExcludedFile(filePath) {
  const base = basename(filePath)
  // 排除测试文件
  if (base.endsWith('.spec.ts') || base.endsWith('.test.ts')) return true
  if (base.endsWith('.spec.vue') || base.endsWith('.test.vue')) return true
  // 排除 CI 脚本本身
  if (base.endsWith('.mjs')) return true
  // 排除共享包自身的定义文件
  if (filePath.includes('packages') && (base === 'index.ts' || base === 'index.spec.ts')) return true
  return false
}

function isCommentLine(line) {
  const trimmed = line.trim()
  if (trimmed.startsWith('//')) return true
  if (trimmed.startsWith('*') || trimmed.startsWith('/*') || trimmed.endsWith('*/')) return true
  if (trimmed.startsWith('<!--')) return true
  return false
}

function scanDirectory(dir) {
  const entries = readdirSync(dir)
  for (const entry of entries) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      if (EXCLUDE_DIRS.has(entry)) continue
      scanDirectory(fullPath)
    } else if (TARGET_EXTENSIONS.has(extname(entry))) {
      if (isExcludedFile(fullPath)) continue
      scanFile(fullPath)
    }
  }
}

function scanFile(filePath) {
  const content = readFileSync(filePath, 'utf-8')
  checkedFiles++
  const relPath = filePath.replace(projectRoot + '\\', '').replace(projectRoot + '/', '')

  // 检查无泛型的 request() 调用
  let match
  const regex1 = new RegExp(REQUEST_NO_GENERIC.source, REQUEST_NO_GENERIC.flags)
  while ((match = regex1.exec(content)) !== null) {
    const lineNum = content.slice(0, match.index).split('\n').length
    const line = content.split('\n')[lineNum - 1] || ''
    if (isCommentLine(line)) continue
    // 跳过函数定义和类型声明
    if (line.includes('function request') || line.includes('async function request')) continue
    if (line.includes('export') && line.includes('request') && line.includes('):')) continue
    // 跳过 import 行
    if (line.trim().startsWith('import')) continue

    violations.push({
      file: relPath,
      line: lineNum,
      bug: 'BUG-H',
      message: 'request() 调用缺少泛型参数，返回类型为 unknown',
      snippet: line.trim(),
    })
    hasErrors = true
  }

  // 检查 request<unknown>() 调用
  const regex2 = new RegExp(REQUEST_UNKNOWN_GENERIC.source, REQUEST_UNKNOWN_GENERIC.flags)
  while ((match = regex2.exec(content)) !== null) {
    const lineNum = content.slice(0, match.index).split('\n').length
    const line = content.split('\n')[lineNum - 1] || ''
    if (isCommentLine(line)) continue

    violations.push({
      file: relPath,
      line: lineNum,
      bug: 'BUG-H',
      message: 'request<unknown>() 等同于未指定类型，请提供具体接口类型',
      snippet: line.trim(),
    })
    hasErrors = true
  }
}

// 扫描 apps/ 和 packages/ 目录
scanDirectory(join(projectRoot, 'apps'))
// packages/ 只扫描 src 下的非测试文件
scanDirectory(join(projectRoot, 'packages'))

console.log(`\n📋 API 泛型参数检查 (${checkedFiles} 个文件)`)

if (hasErrors) {
  // 按文件分组输出
  const grouped = {}
  for (const v of violations) {
    if (!grouped[v.file]) grouped[v.file] = []
    grouped[v.file].push(v)
  }

  console.log(`\n❌ 发现 ${violations.length} 处违规 (分布在 ${Object.keys(grouped).length} 个文件):\n`)
  for (const [file, items] of Object.entries(grouped)) {
    console.log(`  📄 ${file}`)
    for (const v of items) {
      console.log(`     L${v.line}: ${v.message}`)
      console.log(`     > ${v.snippet}`)
    }
    console.log()
  }
  console.log('请为所有 request() 调用添加具体的泛型类型参数。')
  console.log('示例: const data = await request<UserProfile>({ url: "/v1/user/profile" })')
  process.exit(1)
} else {
  console.log('✅ 所有 API 调用均包含泛型参数。')
  process.exit(0)
}
