/**
 * CI 门禁: 检查 @PublicApi 注解与 Security 配置一致性 (BUG-J 防御)
 *
 * 防御场景: 新增的公开接口忘记标注 @PublicApi 注解，
 * 或标注了 @PublicApi 但 Security 配置未放行，导致：
 *   1. 公开接口需要登录才能访问 (401)
 *   2. 私密接口被误标为 @PublicApi 导致绕过鉴权 (安全漏洞)
 *   3. SecurityConfig 中硬编码 permitAll 的路径没有对应 @PublicApi 注解 (审计盲区)
 *
 * 规则:
 *   1. 检查 @PublicApi 注解是否存在且被使用
 *   2. 检查 SecurityConfig 中的 permitAll 路径是否有对应 @PublicApi
 *   3. 反向检查: SecurityConfig 硬编码 permitAll 路径应在 Controller 中有 @PublicApi 对应
 *
 * 使用方法: node scripts/check-public-api.mjs
 * 退出码: 0 = 通过, 1 = 发现不一致
 */

import { readFileSync, readdirSync, statSync, existsSync } from 'fs'
import { join, basename } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')
const serverDir = join(projectRoot, 'server')

let hasError = false
let publicApiFound = false
let securityConfigFound = false

const publicApiMethods = []
const permitAllPaths = []

// 已知的非 Controller 公开路径（无法用 @PublicApi 标注，属于豁免清单）
const NON_CONTROLLER_PERMIT_ALL = new Set([
  '/doc.html',
  '/swagger-ui/**',
  '/v3/api-docs/**',
  '/webjars/**',
  '/favicon.ico',
  '/actuator/health',
  // /actuator/prometheus 豁免（V3-R5/R14 门禁误报项，R10-BUG-11 有意设计）:
  // Prometheus 抓取器无法携带业务 JWT，必须 permitAll（metrics/info 等其余端点仍需认证）。
  // 公网入口已被 nginx 双 server 的 `location ^~ /actuator { return 404; }` 拒绝，
  // 实际仅监控容器内网（feige-net）按服务名直连可达——非 Controller 路径，无法标 @PublicApi。
  // 详见 docs/operations/KNOWN-ISSUES-AND-OPS.md §9 与 SecurityConfig 同名注释。
  '/actuator/prometheus',
  '/api/internal/**',  // denyAll，不是 permitAll，但出现在 requestMatchers 中
])

function scanDirectory(dir, callback) {
  if (!existsSync(dir)) return
  const entries = readdirSync(dir)
  for (const entry of entries) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      scanDirectory(fullPath, callback)
    } else if (entry.endsWith('.java')) {
      callback(fullPath)
    }
  }
}

// 1. 查找 @PublicApi 注解使用
console.log('\n📋 @PublicApi 注解与 Security 配置一致性检查\n')

scanDirectory(serverDir, (filePath) => {
  const content = readFileSync(filePath, 'utf-8')
  const relPath = filePath.replace(projectRoot + '\\', '').replace(projectRoot + '/', '')

  // 检查是否是 PublicApi 注解定义
  if (basename(filePath) === 'PublicApi.java') {
    console.log(`  ✅ @PublicApi 注解已定义: ${relPath}`)
    publicApiFound = true
    return
  }

  // 查找 @PublicApi 使用
  if (!content.includes('@PublicApi')) return
  publicApiFound = true

  // 获取类级别 @RequestMapping
  const classMappingMatch = content.match(/@RequestMapping\s*\(\s*"([^"]*)"\s*\)/)
  const classPath = classMappingMatch ? classMappingMatch[1] : ''

  // 逐行扫描
  const lines = content.split('\n')
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].includes('@PublicApi')) {
      // 向下查找最近的映射注解（@PublicApi 可能在方法映射之前）
      let methodPath = ''
      let methodType = ''
      for (let j = i + 1; j < Math.min(i + 5, lines.length); j++) {
        const mapMatch = lines[j].match(/@(Get|Post|Put|Delete|Request)Mapping/)
        if (mapMatch) {
          methodType = mapMatch[1]
          const pathMatch = lines[j].match(/"([^"]*)"/)
          methodPath = pathMatch ? pathMatch[1] : ''
          break
        }
      }
      // 如果向下没找到，向上找
      if (!methodType) {
        for (let j = i - 1; j >= Math.max(0, i - 3); j--) {
          const mapMatch = lines[j].match(/@(Get|Post|Put|Delete|Request)Mapping/)
          if (mapMatch) {
            methodType = mapMatch[1]
            const pathMatch = lines[j].match(/"([^"]*)"/)
            methodPath = pathMatch ? pathMatch[1] : ''
            break
          }
        }
      }
      const fullPath = `${classPath}${methodPath}`
      if (fullPath) {
        publicApiMethods.push({
          path: fullPath,
          method: methodType,
          file: relPath,
          line: i + 1,
        })
      }
    }
  }
})

console.log('\n── @PublicApi 标注的方法 ──')
if (publicApiMethods.length === 0) {
  console.log('  ⚠ 未找到任何 @PublicApi 标注的方法')
} else {
  for (const m of publicApiMethods) {
    console.log(`  ✅ @PublicApi → ${m.method}Mapping ${m.path} (${m.file}:${m.line})`)
  }
}

// 2. 检查 SecurityConfig
console.log('\n── SecurityConfig permitAll() 路径 ──')

function findSecurityConfigs(dir) {
  const results = []
  if (!existsSync(dir)) return results
  const entries = readdirSync(dir)
  for (const entry of entries) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      results.push(...findSecurityConfigs(fullPath))
    } else if (entry.endsWith('.java') && (entry.includes('SecurityConfig') || entry.includes('WebSecurity'))) {
      results.push(fullPath)
    }
  }
  return results
}

const securityConfigs = findSecurityConfigs(serverDir)
if (securityConfigs.length === 0) {
  console.log('  ⚠ 未找到 SecurityConfig 文件')
  hasError = true
} else {
  securityConfigFound = true
  for (const file of securityConfigs) {
    const relPath = file.replace(projectRoot + '\\', '').replace(projectRoot + '/', '')
    console.log(`  📄 ${relPath}`)
    const content = readFileSync(file, 'utf-8')
    // 提取 permitAll 前的 requestMatchers 路径
    const lines = content.split('\n')
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].includes('permitAll')) {
        // 向上查找 requestMatchers（可能跨多行）
        for (let j = i; j >= Math.max(0, i - 10); j--) {
          const combined = lines.slice(j, i + 1).join(' ')
          // 匹配 requestMatchers("path1", "path2", ...) 中的所有路径
          const pathMatch = combined.match(/requestMatchers\s*\(([^)]*)\)/)
          if (pathMatch) {
            const paths = pathMatch[1].match(/"([^"]+)"/g)
            if (paths) {
              for (const p of paths) {
                const cleanPath = p.replace(/"/g, '')
                permitAllPaths.push(cleanPath)
                console.log(`     permitAll: ${cleanPath}`)
              }
            }
            break
          }
        }
      }
    }
  }
}

// 3. 交叉检查
console.log('\n── 交叉检查 ──')
if (!publicApiFound) {
  console.log('  ⚠ 未找到 @PublicApi 注解定义或使用')
  console.log('     请创建 @feige-common/security/PublicApi.java 注解')
  hasError = true
} else {
  console.log('  ✅ @PublicApi 注解已定义并被使用')
}

if (!securityConfigFound) {
  console.log('  ⚠ 未找到 SecurityConfig 文件')
  hasError = true
} else {
  console.log('  ✅ SecurityConfig 已配置')
}

// 4. 检查 @PublicApi 路径是否在 permitAll 中（正向检查）
if (publicApiMethods.length > 0 && permitAllPaths.length > 0) {
  console.log('\n── 正向检查: @PublicApi 路径是否在 permitAll 中放行 ──')
  let allMatched = true
  for (const m of publicApiMethods) {
    // 注意: 使用 PublicApiAuthorizationManager 的方案下，
    // @PublicApi 标注的方法不需要在 SecurityConfig 中显式 permitAll，
    // 因为 anyRequest().access(publicApiAuthorizationManager) 会运行时检查。
    // 但如果路径同时被硬编码 permitAll，应该保持一致性。
    const matched = permitAllPaths.some(p =>
      m.path.startsWith(p) || p === '/**' || p === m.path
    )
    if (!matched) {
      // 这不是错误，因为 PublicApiAuthorizationManager 会处理
      // 只是提示信息
      console.log(`  ℹ ${m.path} (${m.file}:${m.line}) 通过 PublicApiAuthorizationManager 运行时放行`)
    }
  }
  if (allMatched) {
    console.log('  ✅ 所有 @PublicApi 路径均可通过（注解驱动或 permitAll）')
  }
}

// 5. 反向检查: SecurityConfig 硬编码 permitAll 路径应有对应 @PublicApi 注解
// BUG-J核心防御: 确保 SecurityConfig 中每个 permitAll 的业务路径
// 在 Controller 中也有 @PublicApi 标注，保持双向一致
if (permitAllPaths.length > 0) {
  console.log('\n── 反向检查: SecurityConfig permitAll 路径是否有对应 @PublicApi ──')
  let allAnnotated = true
  for (const p of permitAllPaths) {
    // 跳过非 Controller 路径（文档、健康检查等）
    if (NON_CONTROLLER_PERMIT_ALL.has(p)) {
      console.log(`  ✅ ${p} — 非 Controller 路径（豁免）`)
      continue
    }
    // 通配符路径，检查前缀匹配
    const isAnnotated = publicApiMethods.some(m => {
      const cleanP = p.replace(/\*+$/, '')
      return m.path.startsWith(cleanP) || m.path === p ||
             p.startsWith(m.path.replace(/\*+$/, ''))
    })
    if (!isAnnotated) {
      console.log(`  ❌ ${p} — 在 SecurityConfig 中 permitAll 但未找到对应 @PublicApi 注解`)
      console.log('     请在对应的 Controller 方法上添加 @PublicApi 注解')
      allAnnotated = false
      hasError = true
    } else {
      console.log(`  ✅ ${p} — 有对应 @PublicApi 注解`)
    }
  }
  if (allAnnotated) {
    console.log('  ✅ 所有 permitAll 业务路径均有对应 @PublicApi 注解')
  }
}

console.log('')
if (hasError) {
  console.log('❌ @PublicApi 检查发现不一致，请修复后重新提交。')
  process.exit(1)
} else {
  console.log('✅ @PublicApi 注解检查通过。')
  process.exit(0)
}
