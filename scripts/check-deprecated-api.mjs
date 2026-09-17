/**
 * CI 门禁: 检查已废弃的 API 使用 (BUG-C 防御)
 *
 * 防御以下已废弃的全局函数:
 *   - escape()      → 使用 TextEncoder / encodeURIComponent
 *   - unescape()    → 使用 TextDecoder / decodeURIComponent
 *   - document.write() → 安全风险，禁止使用
 *
 * 使用方法: node scripts/check-deprecated-api.mjs
 * 退出码: 0 = 通过, 1 = 发现违规
 */

import { readFileSync, readdirSync, statSync } from 'fs'
import { join, extname } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const TARGET_EXTENSIONS = new Set(['.ts', '.tsx', '.js', '.jsx', '.vue'])

// 废弃 API 检测规则
const DEPRECATED_PATTERNS = [
  {
    pattern: /(^|[^.])\bescape\s*\(/g,
    message: 'escape() 已废弃，请使用 encodeURIComponent() 或 TextEncoder 代替',
    bug: 'BUG-C',
  },
  {
    pattern: /(^|[^.])\bunescape\s*\(/g,
    message: 'unescape() 已废弃，请使用 decodeURIComponent() 或 TextDecoder 代替',
    bug: 'BUG-C',
  },
  {
    pattern: /document\s*\.\s*write\s*\(/g,
    message: 'document.write() 有 XSS 风险，禁止使用',
    bug: 'SEC-W',
  },
]

// 排除的目录
const EXCLUDE_DIRS = new Set([
  'node_modules', 'dist', '.git', 'coverage', '.nuxt', '.output',
  '.vite', '.turbo', 'target', 'build',
])

let hasErrors = false
let checkedFiles = 0
let violations = []

function scanDirectory(dir) {
  const entries = readdirSync(dir)
  for (const entry of entries) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      if (EXCLUDE_DIRS.has(entry)) continue
      scanDirectory(fullPath)
    } else if (TARGET_EXTENSIONS.has(extname(entry))) {
      scanFile(fullPath)
    }
  }
}

function isCommentLine(line) {
  const trimmed = line.trim()
  // 单行注释
  if (trimmed.startsWith('//')) return true
  // 块注释行 (/* ... */ 或 * ... 或 /* ... 或 ... */)
  if (trimmed.startsWith('*') || trimmed.startsWith('/*') || trimmed.endsWith('*/')) return true
  // HTML 注释
  if (trimmed.startsWith('<!--')) return true
  return false
}

function scanFile(filePath) {
  const content = readFileSync(filePath, 'utf-8')
  checkedFiles++
  const relPath = filePath.replace(projectRoot + '\\', '').replace(projectRoot + '/', '')

  for (const rule of DEPRECATED_PATTERNS) {
    const regex = new RegExp(rule.pattern.source, rule.pattern.flags)
    let match
    while ((match = regex.exec(content)) !== null) {
      const lineNum = content.slice(0, match.index).split('\n').length
      const line = content.split('\n')[lineNum - 1] || ''
      // 跳过注释行
      if (isCommentLine(line)) continue
      violations.push({
        file: relPath,
        line: lineNum,
        bug: rule.bug,
        message: rule.message,
        snippet: line.trim(),
      })
      hasErrors = true
    }
  }
}

// 扫描 apps/ 和 packages/ 目录
scanDirectory(join(projectRoot, 'apps'))
scanDirectory(join(projectRoot, 'packages'))

console.log(`\n📋 已废弃 API 检查 (${checkedFiles} 个文件)`)

if (hasErrors) {
  console.log(`\n❌ 发现 ${violations.length} 处违规:\n`)
  for (const v of violations) {
    console.log(`  ${v.bug} | ${v.file}:${v.line}`)
    console.log(`        ${v.message}`)
    console.log(`        > ${v.snippet}`)
    console.log()
  }
  console.log('请修复以上违规后重新提交。')
  process.exit(1)
} else {
  console.log('✅ 未发现已废弃 API 使用。')
  process.exit(0)
}
