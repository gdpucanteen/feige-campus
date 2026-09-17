#!/usr/bin/env node
/**
 * 小程序 Bug 防御 CI 门禁脚本
 *
 * 防御 Role F 修复的 8 类根因 Bug 的 recurrence：
 *
 * RC-1: 赋值代替比较 (if (data.code = 200))
 * RC-2: 敏感信息明文存储/传输
 * RC-3: 硬编码密钥/URL/appId
 * RC-4: 废弃 API 残留 (wx.cloud.callFunction, cloud_shared)
 * RC-5: 金额校验不完整
 * RC-6: 数据源不一致 (直接读 Storage 而非 auth store)
 * RC-7: 随机数用于安全场景
 * RC-8: Git 冲突标记未解决
 *
 * 用法:
 *   node scripts/check-mini-program-bugs.mjs           # 检查模式（有 error 时 exit 1）
 *   node scripts/check-mini-program-bugs.mjs --report  # 仅报告模式（不阻断）
 */

import { readFileSync, readdirSync, statSync, existsSync } from 'fs'
import { join, extname, dirname } from 'path'
import { fileURLToPath } from 'url'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')
const mpSrc = join(projectRoot, 'apps/mini-program/src')

const isReportOnly = process.argv.includes('--report')

let errors = []
let warnings = []

// ============ 工具函数 ============

function walkDir(dir, extensions = ['.ts', '.vue', '.js']) {
  const results = []
  if (!existsSync(dir)) return results
  const items = readdirSync(dir)
  for (const item of items) {
    if (['node_modules', 'dist', '.turbo', 'coverage', '.git'].includes(item)) continue
    const fullPath = join(dir, item)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      results.push(...walkDir(fullPath, extensions))
    } else if (extensions.includes(extname(fullPath))) {
      results.push(fullPath)
    }
  }
  return results
}

function readFile(path) {
  try {
    return readFileSync(path, 'utf-8')
  } catch {
    return ''
  }
}

function relPath(path) {
  return path.replace(projectRoot + '/', '').replace(/\\/g, '/')
}

// ============ RC-1: 赋值代替比较检查 ============

function checkAssignmentInCondition() {
  console.log('\n🔍 RC-1: 检查条件表达式中赋值代替比较...')
  const files = walkDir(mpSrc)
  let checked = 0

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 跳过注释行
      if (line.trim().startsWith('//') || line.trim().startsWith('*')) continue

      // RC-1: 只检查 if 和 while 条件中的赋值（不检查 for 循环）
      // for 循环的三个部分（初始化; 条件; 增量）中，增量的赋值是合法的
      const condMatch = line.match(/\b(?:if|while)\s*\(/)
      if (!condMatch) continue

      // 提取条件部分 — 从 if/while 后的括号开始
      const condMatchStart = line.search(/\b(?:if|while)\s*\(/)
      if (condMatchStart === -1) continue
      const parenStart = line.indexOf('(', condMatchStart) + 1
      let depth = 1
      let condEnd = parenStart
      for (let j = parenStart; j < line.length; j++) {
        if (line[j] === '(') depth++
        else if (line[j] === ')') { depth--; if (depth === 0) { condEnd = j; break } }
      }
      const cond = line.substring(parenStart, condEnd)

      // 在条件中查找单 = 赋值（排除 ==, ===, =>, >=, <=, !=, +=, -=, *=, /=）
      // 匹配模式: 非比较运算符后跟 = 且后面不是 = 或 >
      const assignPattern = /(?<![=!<>+\-*/%])=(?![=>])/g
      if (assignPattern.test(cond)) {
        errors.push(`RC-1 [P0]: ${relPath(file)}:${i + 1} 条件中可能使用赋值代替比较: "${line.trim()}"`)
        assignPattern.lastIndex = 0
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-2A: 敏感字段存储检查 ============

function checkSensitiveFieldsInStore() {
  console.log('\n🔍 RC-2: 检查 store/storage 中敏感字段存储...')

  const files = walkDir(mpSrc)
  let checked = 0
  const sensitiveFields = ['password', 'openId', 'unionId', 'lastIp', 'idCardUrl', 'idCard']

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    // 跳过测试文件和 RSA 加密工具
    if (file.endsWith('.spec.ts') || file.endsWith('rsa.ts')) continue

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 检查 store state 或 setStorageSync 中是否存储敏感字段
      if (line.includes('setStorageSync') || line.includes('setStorage')) {
        for (const field of sensitiveFields) {
          if (line.toLowerCase().includes(field.toLowerCase()) && !line.includes('// ' + field)) {
            errors.push(`RC-2 [P1]: ${relPath(file)}:${i + 1} 可能存储敏感字段 "${field}": "${line.trim()}"`)
          }
        }
      }
      // 检查 interface/type 中是否定义了敏感字段
      if ((line.includes('interface ') || line.includes('type ')) && line.includes('password')) {
        // 允许在 RSA 加密相关接口中定义 passwordEncrypted 等字段
        if (!line.includes('Encrypted') && !line.includes('encrypted')) {
          errors.push(`RC-2 [P1]: ${relPath(file)}:${i + 1} 接口/类型中定义了敏感字段 "password": "${line.trim()}"`)
        }
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-2B: 直接从 Storage 读取 feige-auth 检查 ============

function checkDirectStorageAuthAccess() {
  console.log('\n🔍 RC-2: 检查直接从 Storage 读取认证数据...')

  const files = walkDir(mpSrc)
  let checked = 0
  // 仅允许这些文件直接读取 feige-auth
  const allowedFiles = [
    'stores/auth.ts',
    'stores/auth.spec.ts',
    'services/api/auth-di.ts',
    'pages/settings/index.vue', // 清缓存功能需要备份认证数据
  ]

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const relFile = relPath(file)
    if (allowedFiles.some(af => relFile.includes(af))) continue

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 检查直接读取 feige-auth
      if (line.includes("getStorageSync('feige-auth')") || line.includes('getStorageSync("feige-auth")')) {
        errors.push(`RC-2 [P1]: ${relFile}:${i + 1} 直接读取 Storage 'feige-auth'，应通过 useAuthStore() 或 getAuthProvider() 获取: "${line.trim()}"`)
      }
      // 检查直接读取 token 或 access_token
      if (line.includes("getStorageSync('token')") || line.includes('getStorageSync("token")') ||
          line.includes("getStorageSync('access_token')") || line.includes('getStorageSync("access_token")')) {
        errors.push(`RC-2 [P1]: ${relFile}:${i + 1} 直接读取 Storage 'token'，应通过 useAuthStore().accessToken 获取: "${line.trim()}"`)
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-2C: WebSocket URL 参数暴露检查 ============

function checkWebSocketUrlExposure() {
  console.log('\n🔍 RC-2: 检查 WebSocket URL 中参数暴露...')

  const files = walkDir(mpSrc)
  let checked = 0

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 检查 WebSocket URL 中是否包含 token 或 userId 参数
      if (line.includes('connectSocket') || line.includes('ws://') || line.includes('wss://')) {
        if (line.includes('token=') || line.includes('userId=')) {
          errors.push(`RC-2 [P1]: ${relPath(file)}:${i + 1} WebSocket URL 中可能暴露 token/userId: "${line.trim()}"`)
        }
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-3: 硬编码密钥/URL/appId 检查 ============

function checkHardcodedSecrets() {
  console.log('\n🔍 RC-3: 检查硬编码密钥/URL/appId...')

  const files = walkDir(mpSrc)
  let checked = 0

  // 硬编码 URL 模式
  const urlPatterns = [
    /https?:\/\/[a-z0-9-]+\.shmtu\.edu\.cn/i,
    /https?:\/\/jwxt\./i,
  ]

  // 硬编码 Token/Key 模式
  const tokenPatterns = [
    /sk-[a-zA-Z0-9]{20,}/, // OpenAI API key
    /Bearer\s+[a-zA-Z0-9._-]{20,}/, // Bearer token
    /appId\s*[:=]\s*['"]wx[a-z0-9]{16}['"]/i, // 微信 appId
    /app_?secret\s*[:=]\s*['"][a-f0-9]{32}['"]/i, // app secret
  ]

  // RSA 公钥模式
  const rsaKeyPatterns = [
    /MIIBIjANBgkqhkiG9w0B[A-Za-z0-9+/]{100,}/, // SPKI 格式 RSA 公钥
    /-----BEGIN\s+(PUBLIC|PRIVATE)\s+KEY-----/, // PEM 格式
  ]

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    // 跳过测试文件
    if (file.endsWith('.spec.ts')) continue

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 跳过注释行
      if (line.trim().startsWith('//') || line.trim().startsWith('*')) continue

      // RC-3A: 硬编码 URL
      for (const pattern of urlPatterns) {
        if (pattern.test(line)) {
          errors.push(`RC-3 [P1]: ${relPath(file)}:${i + 1} 硬编码 URL: "${line.trim()}"`)
        }
      }

      // RC-3B: 硬编码 Token/Key
      for (const pattern of tokenPatterns) {
        if (pattern.test(line)) {
          errors.push(`RC-3 [P0]: ${relPath(file)}:${i + 1} 硬编码 Token/Key/appId: "${line.trim()}"`)
        }
      }

      // RC-3C: 硬编码 RSA 公钥
      for (const pattern of rsaKeyPatterns) {
        if (pattern.test(line)) {
          errors.push(`RC-3 [P1]: ${relPath(file)}:${i + 1} 硬编码 RSA 密钥: "${line.trim().substring(0, 80)}..."`)
        }
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-4: 废弃 API 残留检查 ============

function checkDeprecatedApiResidue() {
  console.log('\n🔍 RC-4: 检查废弃 API 残留...')

  const files = walkDir(mpSrc)
  let checked = 0

  // 废弃 API 模式
  const deprecatedPatterns = [
    { pattern: /wx\.cloud\.callFunction/g, label: 'wx.cloud.callFunction' },
    { pattern: /wx\.cloud\b/g, label: 'wx.cloud' },
    { pattern: /cloud_shared/g, label: 'cloud_shared' },
    { pattern: /Taro\.callFunction/g, label: 'Taro.callFunction' },
  ]

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 跳过注释行
      if (line.trim().startsWith('//') || line.trim().startsWith('*')) continue

      for (const { pattern, label } of deprecatedPatterns) {
        if (pattern.test(line)) {
          errors.push(`RC-4 [P0]: ${relPath(file)}:${i + 1} 废弃 API "${label}" 残留: "${line.trim()}"`)
        }
        // reset regex lastIndex
        pattern.lastIndex = 0
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-5: 金额校验检查 ============

function checkAmountValidation() {
  console.log('\n🔍 RC-5: 检查金额校验完整性...')

  const files = walkDir(mpSrc)
  let checked = 0

  // 金额相关变量名模式
  const amountVarPatterns = [
    /\bamount\b/i,
    /\borderCost\b/i,
    /\bpayNum\b/i,
    /\bprice\b/i,
    /\bfee\b/i,
    /\bcost\b/i,
  ]

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    // 跳过测试文件和 API 定义文件
    if (file.endsWith('.spec.ts') || file.includes('services/api/')) continue

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 检查是否有金额变量参与比较但没有上限检查
      // 这是一个弱检查 — 只检查是否有 NaN 或 <= 0 检查
      // 如果有金额变量但没有 validateAmount 调用，则发出 warning
      const hasAmountVar = amountVarPatterns.some(p => p.test(line))
      if (!hasAmountVar) continue

      // 检查附近的代码是否有校验逻辑
      const context = lines.slice(Math.max(0, i - 3), Math.min(lines.length, i + 4)).join('\n')
      const hasValidation = context.includes('isNaN') || context.includes('validateAmount') ||
                           context.includes('<= 0') || context.includes('< 0') ||
                           context.includes('> 0') || context.includes('Number(')

      if (!hasValidation && (line.includes('await') || line.includes('paymentApi') || line.includes('create('))) {
        warnings.push(`RC-5 [P1]: ${relPath(file)}:${i + 1} 金额变量可能缺少完整校验（上限+小数位）: "${line.trim()}"`)
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-7: Math.random 用于安全场景检查 ============

function checkMathRandomForSecurity() {
  console.log('\n🔍 RC-7: 检查 Math.random 用于安全场景...')

  const files = walkDir(mpSrc)
  let checked = 0

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    // 跳过测试文件
    if (file.endsWith('.spec.ts')) continue

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      if (!line.includes('Math.random')) continue

      // 检查是否用于安全相关变量
      const context = lines.slice(Math.max(0, i - 2), Math.min(lines.length, i + 2)).join('\n')
      const securityContexts = ['nonce', 'nonceStr', 'invite', '邀请码', 'token', 'secret', 'key', 'sign']
      const isSecurityContext = securityContexts.some(ctx => context.toLowerCase().includes(ctx.toLowerCase()))

      if (isSecurityContext) {
        errors.push(`RC-7 [P1]: ${relPath(file)}:${i + 1} Math.random() 用于安全场景: "${line.trim()}"`)
      } else if (!context.includes('scrollTop') && !context.includes('jitter') && !context.includes('sort') && !context.includes('angle') && !context.includes('temp_')) {
        // 非动画/非UI 场景的 Math.random 发出 warning
        warnings.push(`RC-7 [P2]: ${relPath(file)}:${i + 1} Math.random() 使用，请确认非安全场景: "${line.trim()}"`)
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-8: Git 冲突标记检查 ============

function checkGitConflictMarkers() {
  console.log('\n🔍 RC-8: 检查 Git 冲突标记...')

  const files = walkDir(mpSrc)
  let checked = 0

  const conflictPatterns = [
    /^<{7}\s/g,   // <<<<<<<
    /^={7}\s/g,   // =======
    /^>{7}\s/g,   // >>>>>>>
  ]

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      for (const pattern of conflictPatterns) {
        if (pattern.test(line)) {
          errors.push(`RC-8 [P1]: ${relPath(file)}:${i + 1} Git 冲突标记未解决: "${line.trim()}"`)
          pattern.lastIndex = 0
        }
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ RC-6: .substr() 废弃方法检查 ============

function checkDeprecatedStringMethods() {
  console.log('\n🔍 RC-6: 检查废弃 String 方法...')

  const files = walkDir(mpSrc)
  let checked = 0

  for (const file of files) {
    const content = readFile(file)
    if (!content) continue
    checked++

    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]
      // 跳过注释行
      if (line.trim().startsWith('//') || line.trim().startsWith('*')) continue

      // 检查 .substr( 调用（应改用 .substring( 或 .slice(）
      if (/\.substr\(/.test(line)) {
        errors.push(`RC-6 [P2]: ${relPath(file)}:${i + 1} 使用了废弃的 .substr()，请改用 .substring() 或 .slice(): "${line.trim()}"`)
      }
    }
  }
  console.log(`  ✓ 检查 ${checked} 个文件`)
}

// ============ 执行检查 ============

console.log('═══════════════════════════════════════════')
console.log('  小程序 Bug 防御 CI 门禁检查')
console.log('  覆盖 8 类根因 (RC-1 ~ RC-8)')
console.log('═══════════════════════════════════════════')

checkAssignmentInCondition()
checkSensitiveFieldsInStore()
checkDirectStorageAuthAccess()
checkWebSocketUrlExposure()
checkHardcodedSecrets()
checkDeprecatedApiResidue()
checkAmountValidation()
checkMathRandomForSecurity()
checkGitConflictMarkers()
checkDeprecatedStringMethods()

console.log('\n═══════════════════════════════════════════')
console.log(`  结果: ${errors.length} 个错误, ${warnings.length} 个提示`)
console.log('═══════════════════════════════════════════')

if (errors.length > 0) {
  console.error('\n❌ 错误:')
  errors.forEach(e => console.error(`  - ${e}`))
}

if (warnings.length > 0) {
  console.warn('\n⚠️  提示:')
  warnings.slice(0, 20).forEach(w => console.warn(`  - ${w}`))
  if (warnings.length > 20) {
    console.warn(`  ... 还有 ${warnings.length - 20} 个提示`)
  }
}

// 有错误时退出码 1（除非 --report 模式），仅有提示时退出码 0
if (errors.length > 0 && !isReportOnly) {
  process.exit(1)
}
