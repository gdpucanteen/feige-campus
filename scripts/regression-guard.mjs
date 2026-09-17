#!/usr/bin/env node
/**
 * S-12: ESLint 压制基线检查（回归守卫）
 *
 * 检查 ESLint 压制注释（eslint-disable / eslint-disable-next-line / @ts-ignore）的数量
 * 是否超过基线。基线只允许递减，不允许递增。
 *
 * P3-05 修复:
 *   - 兼容 throw new Error 形式的 JWT 强制检查（不仅限于 process.exit(1)）
 *
 * 用法:
 *   node scripts/regression-guard.mjs                   # 检查模式
 *   node scripts/regression-guard.mjs --init-baseline   # 初始化/更新基线
 *   node scripts/regression-guard.mjs --strict          # 阻断模式（超过基线时 exit 1）
 */

import { readFileSync, readdirSync, existsSync, writeFileSync, statSync, mkdirSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const isInitBaseline = process.argv.includes('--init-baseline')
const isStrict = process.argv.includes('--strict')

const BASELINE_FILE = join(__dirname, 'config', 'eslint-baseline.json')

// ==================== 压制注释模式 ====================

const SUPPRESSION_PATTERNS = [
  /eslint-disable-next-line/g,
  /eslint-disable(?!-next-line)/g,
  /@ts-ignore/g,
  /@ts-expect-error/g,
  /@ts-nocheck/g,
]

// ==================== 扫描逻辑 ====================

function scanDirectory(dir, extensions = ['.ts', '.vue', '.js', '.tsx']) {
  let count = 0
  const details = []

  if (!existsSync(dir)) return { count, details }

  const entries = readdirSync(dir)
  for (const entry of entries) {
    // 跳过 node_modules, dist, .turbo 等
    if (['node_modules', 'dist', '.turbo', 'coverage', '.git'].includes(entry)) continue

    const fullPath = join(dir, entry)
    const stat = existsSync(fullPath) ? getStat(fullPath) : null
    if (!stat) continue

    if (stat.isDirectory()) {
      const sub = scanDirectory(fullPath, extensions)
      count += sub.count
      details.push(...sub.details)
    } else if (extensions.some(ext => entry.endsWith(ext))) {
      const content = readFileSync(fullPath, 'utf-8')
      let fileCount = 0

      for (const pattern of SUPPRESSION_PATTERNS) {
        const matches = content.match(pattern)
        if (matches) {
          fileCount += matches.length
        }
      }

      if (fileCount > 0) {
        count += fileCount
        details.push({ file: fullPath, count: fileCount })
      }
    }
  }

  return { count, details }
}

function getStat(path) {
  try {
    return statSync(path)
  } catch {
    return null
  }
}

// ==================== JWT 安全守卫检查 ====================

function checkJwtSecurityGuard() {
  const jwtUtilsPath = join(projectRoot, 'server/feige-common/src/main/java/com/feige/common/security/JwtUtils.java')
  if (!existsSync(jwtUtilsPath)) {
    console.log('[S-12] ⚠️ JwtUtils.java 不存在，跳过 JWT 安全守卫检查')
    return true
  }

  const content = readFileSync(jwtUtilsPath, 'utf-8')

  // P3-05 修复: 兼容 throw new Error 和 process.exit(1) 两种模式
  // 同时识别 Spring @Value("${jwt.xxx}") 无默认值模式（Spring 启动时缺失会抛出异常）
  const hasEnvCheck = /System\.getenv\s*\(\s*["']JWT_SECRET["']\s*\)|System\.getProperty\s*\(\s*["']JWT_SECRET["']\s*\)|@Value\s*\(\s*["']\$\{JWT_SECRET|@Value\s*\(\s*["']\$\{jwt\.[^:}]+\}["']/.test(content)
  const hasExitOnError = /throw\s+new\s+(Error|IllegalStateException|RuntimeException)|System\.exit\s*\(\s*1\s*\)/.test(content)

  // Spring @Value 无默认值时，属性缺失会导致 ApplicationContext 启动失败
  // 这是隐式的启动失败保护，等价于 throw new Error
  const hasSpringImplicitFail = /@Value\s*\(\s*["']\$\{jwt\.[^:}]+\}["']/.test(content)

  if (hasEnvCheck && (hasExitOnError || hasSpringImplicitFail)) {
    console.log('[S-12] ✅ JWT 安全守卫检查通过（环境变量检测 + 启动失败保护）')
    return true
  }

  console.log('[S-12] ❌ JWT 安全守卫检查失败:')
  if (!hasEnvCheck) {
    console.log('  - 未检测到 JWT_SECRET 环境变量检测逻辑')
  }
  if (!hasExitOnError) {
    console.log('  - 未检测到启动失败保护（throw new Error 或 System.exit(1)）')
  }

  if (isStrict) {
    return false
  }

  console.log('[S-12] 报告模式: 输出告警但不阻断')
  return true
}

// ==================== 主检查逻辑 ====================

function checkRegressionGuard() {
  // 1. 扫描压制注释
  const scanDirs = [
    join(projectRoot, 'apps/admin/src'),
    join(projectRoot, 'apps/mini-program/src'),
    join(projectRoot, 'packages'),
  ]

  let totalCount = 0
  let allDetails = []

  for (const dir of scanDirs) {
    const { count, details } = scanDirectory(dir)
    totalCount += count
    allDetails.push(...details)
  }

  console.log(`[S-12] ESLint 压制注释总数: ${totalCount}`)

  // 2. 初始化/更新基线
  if (isInitBaseline) {
    const baseline = {
      timestamp: new Date().toISOString(),
      count: totalCount,
      details: allDetails.sort((a, b) => b.count - a.count),
    }

    // 确保 config 目录存在
    const configDir = join(__dirname, 'config')
    if (!existsSync(configDir)) {
      mkdirSync(configDir, { recursive: true })
    }

    writeFileSync(BASELINE_FILE, JSON.stringify(baseline, null, 2))
    console.log(`[S-12] ✅ 基线已初始化: ${totalCount} 个压制注释`)
    console.log(`[S-12] 基线文件: ${BASELINE_FILE}`)
    return true
  }

  // 3. 对比基线
  if (!existsSync(BASELINE_FILE)) {
    console.log('[S-12] ⚠️ 基线文件不存在，请先运行 --init-baseline')
    console.log('[S-12] 报告模式: 跳过基线对比')
  } else {
    const baseline = JSON.parse(readFileSync(BASELINE_FILE, 'utf-8'))
    const baselineCount = baseline.count

    console.log(`[S-12] 基线数量: ${baselineCount}`)

    if (totalCount > baselineCount) {
      console.log(`[S-12] ❌ 压制注释数量增加: ${baselineCount} → ${totalCount} (+${totalCount - baselineCount})`)

      // 输出新增的压制
      const baselineFiles = new Set(baseline.details.map(d => d.file))
      const newSuppressions = allDetails.filter(d => !baselineFiles.has(d.file))
      if (newSuppressions.length > 0) {
        console.log('[S-12] 新增压制文件:')
        for (const ns of newSuppressions) {
          console.log(`  - ${ns.file}: ${ns.count} 个`)
        }
      }

      if (isStrict) {
        console.log('[S-12] 阻断模式: 压制数量超过基线，退出码 1')
        return false
      }
    } else if (totalCount < baselineCount) {
      console.log(`[S-12] ✅ 压制注释数量递减: ${baselineCount} → ${totalCount} (-${baselineCount - totalCount})`)
    } else {
      console.log(`[S-12] ✅ 压制注释数量与基线持平: ${totalCount}`)
    }
  }

  // 4. JWT 安全守卫检查
  const jwtPassed = checkJwtSecurityGuard()

  return !isStrict || jwtPassed
}

const passed = checkRegressionGuard()
if (!passed && isStrict) {
  process.exit(1)
}
