#!/usr/bin/env node
/**
 * S-07: PII 脱敏检查
 *
 * 扫描后端 Controller 和 Service 中的 API 响应，检查是否对敏感字段进行了脱敏处理。
 * 检查内容包括:
 *   - 手机号是否脱敏（中间4位替换为****）
 *   - 身份证号是否脱敏
 *   - 密码字段是否从响应中移除
 *   - 银行卡号是否脱敏
 *
 * P3-05 修复:
 *   - 增加 IMPORT_INDICATOR 识别，区分导入操作和导出操作，消除导入误报
 *   - 扩大搜索范围至 30 行上下文
 *
 * 用法:
 *   node scripts/check-pii-masking.mjs            # 检查模式（默认）
 *   node scripts/check-pii-masking.mjs --strict   # 阻断模式
 *   node scripts/check-pii-masking.mjs --report   # 报告模式
 */

import { readFileSync, readdirSync, existsSync, statSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const isStrict = process.argv.includes('--strict')

// ==================== PII 敏感字段定义 ====================

const PII_PATTERNS = [
  { name: '手机号', field: /phone|mobile|phoneNumber|mobileNumber/i, maskRegex: /\d{3}\*{4}\d{4}/ },
  { name: '身份证号', field: /idCard|idNumber|identityCard/i, maskRegex: /\d{4}\*{8,10}\d{4}/ },
  { name: '密码', field: /password|passwd|pwd/i, maskRegex: null }, // 密码不应出现在响应中
  { name: '银行卡号', field: /bankCard|cardNumber|bankAccount/i, maskRegex: /\d{4}\*{8,12}\d{4}/ },
]

// 导入操作特征（不应误报为 PII 泄露）
const IMPORT_INDICATORS = /import|@PostMapping.*import|上传.*excel|解析.*excel|CourseImport|course.*import/i

// 密码操作特征（migrate/change/reset/update/setNull，不是 PII 泄露）
const PASSWORD_OPERATION = /migrate|change|reset|update|setPassword\s*\(\s*null|setPwd\s*\(\s*null/i

// 导出操作特征（需要检查 PII 脱敏）
const EXPORT_INDICATORS = /export|导出|download|report|excel|csv/i

// Passwords are commonly validated or transformed inside a controller before
// being passed to a service. These statements do not expose the value in an
// HTTP response and should not be treated as response-field evidence.
const PASSWORD_INPUT_HANDLING = [
  /passwordEncoder\.(?:matches|encode)\s*\(/i,
  /\b(?:req|request|loginRequest)\.(?:get|set)Password\s*\(/i,
  /\bplainPassword\b.*(?:decrypt|encrypt|isEmpty|length)/i,
  /\b(?:password|plainPassword)\b.*(?:isEmpty|length\s*[<>]=?|hasText)/i,
  /(?:hasText|isEmpty|matches)\s*\([^\n)]*getPassword\s*\(\)/i,
  /\bString\s+plainPassword\b/i,
]

// ==================== 扫描逻辑 ====================

function scanJavaFiles(dir, results = []) {
  if (!existsSync(dir)) return results

  const entries = readdirSync(dir)
  for (const entry of entries) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)

    if (stat.isDirectory()) {
      scanJavaFiles(fullPath, results)
    } else if (entry.endsWith('.java')) {
      scanJavaFile(fullPath, results)
    }
  }

  return results
}


function scanJavaFile(filePath, results) {
  const content = readFileSync(filePath, 'utf-8')
  const lines = content.split('\n')

  // 检查是否是 Controller 或 Service
  const isController = /@RestController|@Controller/.test(content)
  const isService = /@Service/.test(content)

  if (!isController && !isService) return

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]

    // P3-05 修复: 跳过导入操作（不是导出，不应报 PII 泄露）
    if (IMPORT_INDICATORS.test(line)) continue

    // P3-05 修复: 跳过密码操作（migrate/change/reset/setPassword(null) 等不是 PII 泄露）
    if (PASSWORD_OPERATION.test(line)) continue

    // 检查是否有敏感字段
    for (const pii of PII_PATTERNS) {
      if (!pii.field.test(line)) continue

      // The password branch below checks response exposure. Request-side
      // validation/decryption is expected and must not be reported as a leak.
      const looksLikeResponseExposure = /\breturn\b|\b(?:response|result|vo|dto)\b.*(?:password|passwd|pwd)/i.test(line)
      if (
        pii.name === '密码' &&
        !looksLikeResponseExposure &&
        PASSWORD_INPUT_HANDLING.some((pattern) => pattern.test(line))
      ) {
        continue
      }

      // 获取上下文（前后各 15 行，共 30 行）
      const contextStart = Math.max(0, i - 15)
      const contextEnd = Math.min(lines.length, i + 15)
      const context = lines.slice(contextStart, contextEnd).join('\n')

      // 检查是否在导出/报告上下文中
      const isExportContext = EXPORT_INDICATORS.test(context)

      // 检查是否已脱敏
      if (pii.maskRegex) {
        // 需要脱敏的字段
        const hasMask = pii.maskRegex.test(context) || /mask|desensitiz|脱敏|encrypt|加密/i.test(context)
        if (!hasMask && isExportContext) {
          results.push({
            file: filePath,
            line: i + 1,
            severity: 'WARN',
            message: `导出操作中的 ${pii.name} 字段可能未脱敏: ${line.trim()}`,
          })
        }
      } else {
        // 密码字段不应出现在响应中
        if (isController && /return|response|result|CommonResult/i.test(context) && !/encrypt|hash|盐|salt/i.test(context)) {
          results.push({
            file: filePath,
            line: i + 1,
            severity: 'WARN',
            message: `Controller 响应中可能泄露 ${pii.name} 字段: ${line.trim()}`,
          })
        }
      }
    }
  }
}

// ==================== 主检查逻辑 ====================

function checkPiiMasking() {
  const results = []

  // 扫描后端 Controller
  const controllerDir = join(projectRoot, 'server/feige-web/src/main/java/com/feige/web/controller')
  scanJavaFiles(controllerDir, results)

  // 扫描后端 Service
  const serviceDir = join(projectRoot, 'server/feige-service/src/main/java/com/feige/service')
  scanJavaFiles(serviceDir, results)

  if (results.length === 0) {
    console.log('[S-07] ✅ PII 脱敏检查通过')
    return true
  }

  console.log(`[S-07] ❌ 发现 ${results.length} 个潜在 PII 脱敏问题:`)
  for (const r of results) {
    console.log(`  [${r.severity}] ${r.file}:${r.line}`)
    console.log(`    ${r.message}`)
  }

  if (isStrict) {
    console.log('[S-07] 阻断模式: 存在 PII 脱敏问题，退出码 1')
    return false
  }

  console.log('[S-07] 报告模式: 输出告警但不阻断')
  return true
}

const passed = checkPiiMasking()
if (!passed && isStrict) {
  process.exit(1)
}
