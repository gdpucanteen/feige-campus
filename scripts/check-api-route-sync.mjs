#!/usr/bin/env node
/**
 * S-01: API 路由前后端对账检查
 *
 * 扫描前端 API 模块定义中的 URL 端点，与后端 Controller 的 @RequestMapping 映射进行对账。
 * 发现前端调用了后端不存在的端点时输出告警或阻断。
 *
 * 用法:
 *   node scripts/check-api-route-sync.mjs            # 检查模式（默认）
 *   node scripts/check-api-route-sync.mjs --strict   # 阻断模式（有断链时 exit 1）
 *   node scripts/check-api-route-sync.mjs --report   # 报告模式（仅输出）
 *
 * P3-05 修复:
 *   - fuzzyMatch 增加非参数段的排序对比，避免 /pages/{param}/versions 误匹配 /pages/version/{param}
 *   - 增加字面量多重集校验
 */

import { readFileSync, readdirSync, existsSync, statSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

const isStrict = process.argv.includes('--strict')

// ==================== 前端 API 端点提取 ====================

function extractFrontendEndpoints() {
  const modulesPath = join(projectRoot, 'apps/admin/src/api/modules.ts')
  if (!existsSync(modulesPath)) return []

  const content = readFileSync(modulesPath, 'utf-8')
  const endpoints = []

  // 按行扫描，提取 URL 和最近的 method
  const lines = content.split('\n')
  let currentApiBlock = null

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]

    // 检测 API 模块定义
    const apiBlockMatch = line.match(/export\s+const\s+(\w+Api)\s*=/)
    if (apiBlockMatch) {
      currentApiBlock = apiBlockMatch[1]
    }

    // 提取 URL
    const urlMatch = line.match(/url:\s*['"`](\/v1\/[^'"`]+)['"`]/)
    if (urlMatch && currentApiBlock) {
      let url = urlMatch[1]
      // 将模板字符串中的 ${...} 替换为 {param}
      url = url.replace(/\$\{[^}]+\}/g, '{param}')

      // 查找 method：优先同一行，其次向前查找直到遇到 url: 或函数定义
      let method = 'GET' // 默认 GET
      // 先检查同一行
      const sameLineMethod = line.match(/method:\s*['"`](GET|POST|PUT|DELETE|PATCH)['"`]/)
      if (sameLineMethod) {
        method = sameLineMethod[1]
      } else {
        // 向后查找，但遇到另一个 url: 或 ) 就停止（避免误读到下一个 API 调用的 method）
        for (let j = i + 1; j < Math.min(i + 5, lines.length); j++) {
          if (/url:\s*['"`]/.test(lines[j])) break // 遇到下一个 url，停止
          const methodMatch = lines[j].match(/method:\s*['"`](GET|POST|PUT|DELETE|PATCH)['"`]/)
          if (methodMatch) {
            method = methodMatch[1]
            break
          }
        }
      }

      endpoints.push({ url, method, api: currentApiBlock, line: i + 1 })
    }
  }

  return endpoints
}

/**
 * 小程序端点提取（S-01 扩展: Taro 与后台对账）
 *
 * 扫描 apps/mini-program/src/services/api 下所有非 spec 的 .ts 文件，
 * 复用与 admin 相同的 url/method 行级提取规则（小程序端 method 与 url 同行书写为主）。
 */
function extractMiniProgramEndpoints() {
  const apiDir = join(projectRoot, 'apps/mini-program/src/services/api')
  if (!existsSync(apiDir)) return []

  const endpoints = []

  function walk(dir) {
    for (const f of readdirSync(dir)) {
      const filePath = join(dir, f)
      if (statSync(filePath).isDirectory()) {
        walk(filePath)
        continue
      }
      if (!f.endsWith('.ts') || f.endsWith('.spec.ts')) continue
      const content = readFileSync(filePath, 'utf-8')
      const lines = content.split('\n')

      for (let i = 0; i < lines.length; i++) {
        const line = lines[i]
        const urlMatch = line.match(/url:\s*['"`](\/v1\/[^'"`]+)['"`]/)
        if (!urlMatch) continue
        const url = urlMatch[1].replace(/\$\{[^}]+\}/g, '{param}')

        let method = 'GET'
        const sameLineMethod = line.match(/method:\s*['"`](GET|POST|PUT|DELETE|PATCH)['"`]/)
        if (sameLineMethod) {
          method = sameLineMethod[1]
        } else {
          for (let j = i + 1; j < Math.min(i + 5, lines.length); j++) {
            if (/url:\s*['"`]/.test(lines[j])) break
            const methodMatch = lines[j].match(/method:\s*['"`](GET|POST|PUT|DELETE|PATCH)['"`]/)
            if (methodMatch) {
              method = methodMatch[1]
              break
            }
          }
        }

        endpoints.push({ url, method, api: `mp:${f}`, line: i + 1 })
      }
    }
  }
  walk(apiDir)

  return endpoints
}

// ==================== 后端 Controller 端点提取 ====================

function extractBackendEndpoints() {
  const controllerDirs = [
    join(projectRoot, 'server/feige-web/src/main/java/com/feige/web/controller'),
    join(projectRoot, 'server/feige-web/src/main/java/com/feige/web/controller/admin'),
  ]

  const endpoints = []

  for (const dir of controllerDirs) {
    if (!existsSync(dir)) continue
    const files = readdirSync(dir).filter(f => f.endsWith('.java'))

    for (const file of files) {
      const filePath = join(dir, file)
      const content = readFileSync(filePath, 'utf-8')

      // 提取类级 @RequestMapping
      let basePath = ''
      const classMapping = content.match(/@RequestMapping\s*\(\s*["']([^"']+)["']\s*\)/)
      if (classMapping) {
        basePath = classMapping[1]
      }

      // 提取方法级映射
      const methodMappings = [
        { annotation: '@GetMapping', method: 'GET' },
        { annotation: '@PostMapping', method: 'POST' },
        { annotation: '@PutMapping', method: 'PUT' },
        { annotation: '@DeleteMapping', method: 'DELETE' },
        { annotation: '@PatchMapping', method: 'PATCH' },
      ]

      for (const { annotation, method } of methodMappings) {
        const regex = new RegExp(`${annotation}\\s*\\(\\s*["']([^"']+)["']\\s*\\)`, 'g')
        let match
        while ((match = regex.exec(content)) !== null) {
          let path = match[1]
          // 拼接完整路径
          let fullPath = basePath + path
          // 将 {variable} 统一为 {param}
          fullPath = fullPath.replace(/\{[^}]+\}/g, '{param}')
          // 规范化：确保以 /v1/ 开头
          if (!fullPath.startsWith('/v1/') && fullPath.includes('/v1/')) {
            fullPath = '/' + fullPath.split('/v1/')[1]
            fullPath = '/v1/' + fullPath
          }
          endpoints.push({ url: fullPath, method, controller: file.replace('.java', '') })
        }
      }

      // 也处理没有方法级路径的映射（使用类级路径）
      // 匹配 @GetMapping() 和裸 @GetMapping（无括号）
      for (const { annotation, method } of methodMappings) {
        // 匹配 @GetMapping() 带空括号
        const regexWithParens = new RegExp(`${annotation}\\s*\\(\\s*\\)`, 'g')
        let match
        while ((match = regexWithParens.exec(content)) !== null) {
          if (basePath) {
            let fullPath = basePath.replace(/\{[^}]+\}/g, '{param}')
            endpoints.push({ url: fullPath, method, controller: file.replace('.java', '') })
          }
        }
        // 匹配裸 @GetMapping（无括号，直接跟换行或空格）
        const regexBare = new RegExp(`${annotation}(?!\\w)(?!\\s*\\(\\s*["'])`, 'g')
        while ((match = regexBare.exec(content)) !== null) {
          // 检查这个位置是否已经被前面的正则匹配过（避免重复）
          const matchedText = content.substring(match.index, match.index + annotation.length + 5)
          if (!/\(\s*["']/.test(matchedText) && !/\(\s*\)/.test(matchedText)) {
            if (basePath) {
              let fullPath = basePath.replace(/\{[^}]+\}/g, '{param}')
              // 避免重复添加
              const exists = endpoints.some(e => e.url === fullPath && e.method === method && e.controller === file.replace('.java', ''))
              if (!exists) {
                endpoints.push({ url: fullPath, method, controller: file.replace('.java', '') })
              }
            }
          }
        }
      }
    }
  }

  return endpoints
}

// ==================== 路径匹配逻辑 ====================

/**
 * 将路径拆分为段数组
 * /v1/content/{param}/like -> ['v1', 'content', '{param}', 'like']
 */
function toSegments(path) {
  return path.split('/').filter(s => s.length > 0)
}

/**
 * 比较两个路径是否匹配（考虑参数段）
 * P3-05 修复: 增加非参数段的排序对比，避免误匹配
 */
function pathMatches(frontendPath, backendPath) {
  const fSeg = toSegments(frontendPath)
  const bSeg = toSegments(backendPath)

  if (fSeg.length !== bSeg.length) return false

  // 提取非参数段进行对比
  const fLiteral = []
  const bLiteral = []

  for (let i = 0; i < fSeg.length; i++) {
    const f = fSeg[i]
    const b = bSeg[i]

    if (f === '{param}' && b === '{param}') {
      // 都是参数段，匹配
      continue
    } else if (b === '{param}') {
      // 后端是参数段，前端是字面量值 → 匹配（前端调用时传入具体值）
      continue
    } else if (f === '{param}') {
      // 前端是参数段，后端是字面量 → 不匹配（路径结构不同）
      return false
    } else {
      // 都是字面量
      if (f !== b) return false
      fLiteral.push(f)
      bLiteral.push(b)
    }
  }

  // 字面量多重集校验：排序后必须完全一致
  fLiteral.sort()
  bLiteral.sort()

  return fLiteral.join('/') === bLiteral.join('/')
}

// ==================== 主检查逻辑 ====================

function checkApiRouteSync() {
  const adminEndpoints = extractFrontendEndpoints()
  const miniProgramEndpoints = extractMiniProgramEndpoints()
  const backendEndpoints = extractBackendEndpoints()

  console.log(`[S-01] 后台 API 端点: ${adminEndpoints.length} 个`)
  console.log(`[S-01] 小程序 API 端点: ${miniProgramEndpoints.length} 个`)
  console.log(`[S-01] 后端 Controller 端点: ${backendEndpoints.length} 个`)

  const frontendEndpoints = [
    ...adminEndpoints.map(e => ({ ...e, source: 'admin' })),
    ...miniProgramEndpoints.map(e => ({ ...e, source: 'mini-program' })),
  ]

  const brokenChains = []

  for (const fe of frontendEndpoints) {
    const matched = backendEndpoints.some(be =>
      pathMatches(fe.url, be.url) && be.method === fe.method
    )

    if (!matched) {
      brokenChains.push(fe)
    }
  }

  if (brokenChains.length === 0) {
    console.log('[S-01] ✅ API 路由对账通过，无断链（后台 + 小程序）')
    return true
  }

  console.log(`[S-01] ❌ 发现 ${brokenChains.length} 个断链:`)
  for (const bc of brokenChains) {
    console.log(`  - [${bc.source}] ${bc.method} ${bc.url} (来自 ${bc.api}, 行 ${bc.line})`)
  }

  if (isStrict) {
    console.log('[S-01] 阻断模式: 存在断链，退出码 1')
    return false
  }

  console.log('[S-01] 报告模式: 输出告警但不阻断')
  return true
}

const passed = checkApiRouteSync()
if (!passed && isStrict) {
  process.exit(1)
}
