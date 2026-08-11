#!/usr/bin/env node
/**
 * S-08: HTML v-html 净化检查
 *
 * 扫描 Vue 组件中的 v-html 指令，检查是否使用了 DOMPurify 或其他净化库进行 XSS 防护。
 *
 * P3-05 修复:
 *   - 搜索范围从 15 行扩大至 30 行上下文
 *   - 识别 DOMPurify.sanitize / escapeHtml / 自定义净化函数
 *
 * 用法:
 *   node scripts/check-html-sanitizer.mjs            # 检查模式（默认）
 *   node scripts/check-html-sanitizer.mjs --strict   # 阻断模式
 *   node scripts/check-html-sanitizer.mjs --report   # 报告模式
 */

import { readFileSync, readdirSync, existsSync, statSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const isStrict = process.argv.includes('--strict')

// ==================== 净化库识别 ====================

const SANITIZER_PATTERNS = [
  /DOMPurify/i,
  /sanitize/i,
  /escapeHtml/i,
  /xss/i,
  /purify/i,
  /v-dompurify/i,
  /@vue-dompurify-html/i,
]

// ==================== 扫描逻辑 ====================

function scanVueFiles(dir, results = []) {
  if (!existsSync(dir)) return results

  const entries = readdirSync(dir)
  for (const entry of entries) {
    if (['node_modules', 'dist', '.turbo', 'coverage', '.git'].includes(entry)) continue

    const fullPath = join(dir, entry)
    let stat
    try {
      stat = statSync(fullPath)
    } catch {
      continue
    }

    if (stat.isDirectory()) {
      scanVueFiles(fullPath, results)
    } else if (entry.endsWith('.vue')) {
      scanVueFile(fullPath, results)
    }
  }

  return results
}

function scanVueFile(filePath, results) {
  const content = readFileSync(filePath, 'utf-8')
  const lines = content.split('\n')

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]

    // 检测 v-html 指令
    if (/v-html\s*=/.test(line)) {
      // P3-05 修复: 扩大上下文搜索范围至 30 行（前后各 15 行）
      const contextStart = Math.max(0, i - 15)
      const contextEnd = Math.min(lines.length, i + 15)
      const context = lines.slice(contextStart, contextEnd).join('\n')

      // 检查是否使用了净化库
      const hasSanitizer = SANITIZER_PATTERNS.some(pattern => pattern.test(context))

      // 检查是否在 eslint-disable 注释中（已知豁免）
      const hasEslintDisable = /eslint-disable.*v-html/.test(context)

      if (!hasSanitizer && !hasEslintDisable) {
        results.push({
          file: filePath,
          line: i + 1,
          severity: 'WARN',
          message: `v-html 使用但未检测到净化处理: ${line.trim()}`,
        })
      }
    }
  }
}

// ==================== 主检查逻辑 ====================

function checkHtmlSanitizer() {
  const results = []

  const scanDirs = [
    join(projectRoot, 'apps/admin/src'),
    join(projectRoot, 'apps/mini-program/src'),
  ]

  for (const dir of scanDirs) {
    scanVueFiles(dir, results)
  }

  if (results.length === 0) {
    console.log('[S-08] ✅ HTML v-html 净化检查通过')
    return true
  }

  console.log(`[S-08] ❌ 发现 ${results.length} 个未净化的 v-html 使用:`)
  for (const r of results) {
    console.log(`  [${r.severity}] ${r.file}:${r.line}`)
    console.log(`    ${r.message}`)
  }

  if (isStrict) {
    console.log('[S-08] 阻断模式: 存在未净化的 v-html，退出码 1')
    return false
  }

  console.log('[S-08] 报告模式: 输出告警但不阻断')
  return true
}

const passed = checkHtmlSanitizer()
if (!passed && isStrict) {
  process.exit(1)
}
