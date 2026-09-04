/**
 * 测试质量审计脚本
 * 扫描所有测试文件识别以下反模式：
 * 1. 无断言测试 (NO_EXPECT)
 * 2. 恒真断言 (ALWAYS_TRUE)
 * 3. 空测试体 (EMPTY_TEST)
 * 4. mock 无验证 (MOCK_NO_VERIFY)
 * 5. 仅 mock 调用不验证参数
 */
import fs from 'fs'
import path from 'path'

function walk(dir) {
  let results = []
  for (const f of fs.readdirSync(dir)) {
    const full = path.join(dir, f)
    if (fs.statSync(full).isDirectory()) {
      results = results.concat(walk(full))
    } else if (f.endsWith('.spec.ts')) {
      results.push(full)
    }
  }
  return results
}

const mpFiles = walk('apps/mini-program/src')
const adminFiles = walk('apps/admin/src')
const allFiles = [...mpFiles, ...adminFiles]

let issues = []

for (const file of allFiles) {
  const content = fs.readFileSync(file, 'utf8')
  const rel = file.replace(/\\/g, '/').replace(/.*feige-campus\//, '')

  // 1. Always true assertions
  if (/expect\(true\)\.toBe\(true\)/.test(content)) {
    issues.push({ file: rel, type: 'ALWAYS_TRUE', detail: 'expect(true).toBe(true)' })
  }

  // 2. Check each it() block for expect()
  const lines = content.split('\n')
  let inTest = false
  let testStart = ''
  let hasExpect = false
  let testLineNum = 0
  let braceDepth = 0

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim()

    // Detect start of it() or test()
    if (!inTest && line.match(/^(it|test)\(/)) {
      inTest = true
      testStart = line
      testLineNum = i + 1
      hasExpect = false
      braceDepth = 0
    }

    if (inTest) {
      if (line.includes('expect(')) hasExpect = true
      // Count braces to detect end of test
      for (const ch of line) {
        if (ch === '{') braceDepth++
        if (ch === '}') braceDepth--
      }
      // Check if this line ends the test (closing }); at depth 0)
      if (braceDepth <= 0 && line === '});') {
        if (!hasExpect) {
          issues.push({
            file: rel,
            type: 'NO_EXPECT',
            detail: `${testStart} (line ${testLineNum})`
          })
        }
        inTest = false
      }
    }
  }

  // 3. mockResolvedValue(undefined) without toHaveBeenCalledWith
  if (content.includes('mockResolvedValue(undefined)')) {
    // Check if file has toHaveBeenCalledWith anywhere
    const hasCallVerification = content.includes('toHaveBeenCalledWith')
    if (!hasCallVerification) {
      issues.push({
        file: rel,
        type: 'MOCK_NO_VERIFY',
        detail: 'Uses mockResolvedValue(undefined) without any toHaveBeenCalledWith'
      })
    }
  }

  // 4. Tests that mock but only check truthy/falsy
  const truthyOnly = content.match(/expect\([^)]+\)\.toBeTruthy\(\)/g) || []
  const realAssertions = content.match(/expect\([^)]+\)\.toBe\(/g) || []
  const toEqualAssertions = content.match(/expect\([^)]+\)\.toEqual\(/g) || []
  const toHaveBeenCalled = content.match(/expect\([^)]+\)\.toHaveBeenCalled/g) || []

  // If file only uses toBeTruthy and no real assertions
  if (truthyOnly.length > 0 && realAssertions.length === 0 && toEqualAssertions.length === 0 && toHaveBeenCalled.length === 0) {
    issues.push({
      file: rel,
      type: 'WEAK_ASSERTIONS',
      detail: `${truthyOnly.length} toBeTruthy() calls, no specific value/call assertions`
    })
  }

  // 5. Check for stub-only tests (mock returns data but no assertion on the result)
  const mockReturnCount = (content.match(/mockResolvedValue/g) || []).length
  const expectCount = (content.match(/expect\(/g) || []).length
  if (mockReturnCount > 3 && expectCount < mockReturnCount / 2) {
    issues.push({
      file: rel,
      type: 'MOCK_HEAVY_LOW_ASSERT',
      detail: `${mockReturnCount} mock returns but only ${expectCount} expect() calls`
    })
  }
}

// Group by type
const byType = {}
for (const issue of issues) {
  if (!byType[issue.type]) byType[issue.type] = []
  byType[issue.type].push(issue)
}

for (const [type, items] of Object.entries(byType)) {
  console.log(`\n=== ${type} (${items.length}) ===`)
  for (const item of items.slice(0, 30)) {
    console.log(`  ${item.file}: ${item.detail}`)
  }
  if (items.length > 30) console.log(`  ... and ${items.length - 30} more`)
}

console.log(`\n\nTotal issues: ${issues.length}`)
console.log(`Files scanned: ${allFiles.length}`)
