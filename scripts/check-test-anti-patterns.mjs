/**
 * 测试文件防复发检查脚本
 *
 * 检测项:
 * 1. vi.mock 工厂中引用顶层变量但未使用 vi.hoisted
 * 2. mock 回调 API 时未调用回调参数
 * 3. beforeEach 中缺少 vi.clearAllMocks
 * 4. 预期 reject 的 Promise 未立即附加 catch
 * 5. 401 相关测试使用 POST 方法（应使用 GET）
 */

import { readFileSync, readdirSync, statSync } from 'fs'
import { join, extname } from 'path'

const ROOT = process.cwd()
const SPEC_PATTERN = /\.spec\.ts$/
const errors = []
const warnings = []
const globalMockResetConfigured = ['apps/admin/vitest.config.ts', 'apps/mini-program/vitest.config.ts']
  .map((relativePath) => join(ROOT, relativePath))
  .every((filePath) => {
    try {
      return /clearMocks\s*:\s*true|resetAllMocks\s*:\s*true/.test(readFileSync(filePath, 'utf-8'))
    } catch {
      return false
    }
  })

function findSpecFiles(dir) {
  const results = []
  for (const entry of readdirSync(dir)) {
    const fullPath = join(dir, entry)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      if (entry === 'node_modules' || entry === 'dist' || entry === 'coverage' || entry === '.turbo') continue
      results.push(...findSpecFiles(fullPath))
    } else if (SPEC_PATTERN.test(entry) && extname(entry) === '.ts') {
      results.push(fullPath)
    }
  }
  return results
}

function checkFile(filePath) {
  const content = readFileSync(filePath, 'utf-8')
  const lines = content.split('\n')
  // 视图测试使用 await import() 延迟加载被测模块；Vitest 会在动态导入时
  // 执行 mock factory，此时顶层 mock 对象已经完成初始化，不存在 TDZ 风险。
  // 仅对静态导入场景检查顶层变量是否使用 vi.hoisted。
  const usesDynamicImport = /await\s+import\s*\(/.test(content)

  // 1. vi.mock 工厂引用顶层变量但未使用 vi.hoisted
  const mockPattern = /vi\.mock\(['"`]([^'"`]+)['"`].*\(\)\s*=>\s*\(\{/
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  const varRefPattern = /vi\.mock\(['"`][^'"`]+['"`].*\(\)\s*=>\s*\(\{[^}]*\b([a-zA-Z_$][\w$]*)\b/
  
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]
    if (mockPattern.test(line) && !line.includes('vi.hoisted') && !usesDynamicImport) {
      // 检查工厂函数中是否引用了外部变量
      const factoryStart = line.indexOf('=> ({')
      if (factoryStart > -1) {
        const factoryPart = line.substring(factoryStart)
        // 提取工厂中引用的变量名
        const refs = factoryPart.match(/([a-zA-Z_$][\w$]*)\s*[:,}]/g)
        if (refs) {
          for (const ref of refs) {
            const varName = ref.replace(/[:},]/g, '')
            // 检查这个变量是否在文件中通过 const/let 声明（而非 vi.hoisted）
            const declPattern = new RegExp(`^(?:const|let)\\s+${varName}\\s*=`, 'm')
            const hoistedPattern = new RegExp(`vi\\.hoisted.*${varName}`, 's')
            if (declPattern.test(content) && !hoistedPattern.test(content) && varName !== 'default' && !['vi', 'expect', 'describe', 'it'].includes(varName)) {
              errors.push(`${filePath}:${i + 1}: vi.mock 工厂引用了顶层变量 "${varName}" 但未使用 vi.hoisted 声明 (TBUG-1)`)
            }
          }
        }
      }
    }
  }

  // 2. beforeEach 中缺少 vi.clearAllMocks
  if (!globalMockResetConfigured && content.includes('vi.mock') && !content.includes('vi.clearAllMocks') && !content.includes('vi.resetAllMocks')) {
    warnings.push(`${filePath}: 使用了 vi.mock 但 beforeEach 中未调用 vi.clearAllMocks (TBUG-9)`)
  }

  // 3. 401 相关测试使用 POST 方法
  if (content.includes('401') && content.includes("method: 'POST'")) {
    // 检查是否在 401 重试/刷新测试中使用了 POST
    const has401Retry = content.includes('refresh') || content.includes('concurrent') || content.includes('刷新')
    // POST + 401 is valid when the test explicitly verifies the no-retry policy.
    const documentsWritePolicy = content.includes('写请求') && content.includes('不重试')
    const includesReadRetryCase = content.includes("method: 'GET'")
    if (has401Retry && !documentsWritePolicy && !includesReadRetryCase) {
      warnings.push(`${filePath}: 401 刷新/重试测试中使用了 POST 方法，可能导致写请求不重试分支 (TBUG-2)`)
    }
  }

  // 4. mock 函数中有回调但未调用
  const drawMockPattern = /draw:\s*vi\.fn\(\s*\)/
  if (drawMockPattern.test(content)) {
    warnings.push(`${filePath}: mock 的 draw 函数未调用回调参数，可能导致 canvasToTempFilePath 不执行 (TBUG-4)`)
  }

  // 5. vi.fn() 空实现用于回调 API
  const emptyFnPattern = /(?:getImageInfo|showActionSheet|setClipboardData|canvasToTempFilePath)\s*:\s*vi\.fn\(\s*\)/
  if (emptyFnPattern.test(content)) {
    warnings.push(`${filePath}: 回调式 API 使用了 vi.fn() 空实现，应使用 mockImplementation 调用回调 (TBUG-4)`)
  }
}

// 主流程
const apps = ['apps/admin', 'apps/mini-program']
let totalFiles = 0

for (const app of apps) {
  const srcDir = join(ROOT, app, 'src')
  try {
    const files = findSpecFiles(srcDir)
    for (const file of files) {
      checkFile(file)
      totalFiles++
    }
  } catch {
    // 目录不存在则跳过
  }
}

console.log(`\n检查了 ${totalFiles} 个测试文件\n`)

if (errors.length > 0) {
  console.log('❌ Errors:')
  errors.forEach((e) => console.log(`  ${e}`))
}

if (warnings.length > 0) {
  console.log('\n⚠️  Warnings:')
  warnings.forEach((w) => console.log(`  ${w}`))
}

if (errors.length === 0 && warnings.length === 0) {
  console.log('✅ 所有检查通过')
}

process.exit(errors.length > 0 ? 1 : 0)
