/**
 * 前端 Bug 防御脚本 — CI 门禁检查
 * 
 * 防御以下 5 类历史 Bug 的 recurrence：
 * 
 * BUG-1: PropsPanel 缺少 PropType 渲染分支
 *   → 检查 registry/*.ts 中所有 PropType 是否在 PropsPanel.vue 有对应渲染
 * 
 * BUG-2: XSS sanitize 配置不一致
 *   → 检查所有 v-html 是否使用 shared.ts 的 sanitizeHtml
 * 
 * BUG-3: CSS content 属性中误用 t() 函数
 *   → 检查 .vue 文件的 <style> 块中是否出现 t( 调用
 * 
 * BUG-4: 硬编码中文文本（未使用 t() 函数）
 *   → 检查 .vue 模板中是否有未包裹 t() 的中文文本
 * 
 * BUG-5: 缺少 Number() 类型转换
 *   → 检查 CSSProperties 计算属性中 data.xxx + 'px' 是否缺少 Number() 包装
 */

import { readFileSync, readdirSync, statSync, existsSync } from 'fs'
import { join, extname } from 'path'
import { fileURLToPath } from 'url'
import { dirname } from 'path'

const __filename = fileURLToPath(import.meta.url)
const __dirname = dirname(__filename)
const projectRoot = join(__dirname, '..')

let errors = []
let warnings = []

// ============ 工具函数 ============

function walkDir(dir, ext) {
  const results = []
  const items = readdirSync(dir)
  for (const item of items) {
    const fullPath = join(dir, item)
    const stat = statSync(fullPath)
    if (stat.isDirectory()) {
      results.push(...walkDir(fullPath, ext))
    } else if (extname(fullPath) === ext) {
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

// ============ BUG-1: PropsPanel 与 PropType 不一致检查 ============

function checkPropTypeCoverage() {
  console.log('\n🔍 BUG-1: 检查 PropsPanel 是否覆盖所有 PropType...')

  const registryDir = join(projectRoot, 'apps/admin/src/views/page-builder/registry')
  if (!existsSync(registryDir)) {
    // V2-only 收敛后 page-builder（连同 registry/PropsPanel）已删除，本检查随之空转
    console.log('  - ⚠️ BUG-1 本轮未覆盖任何文件：判据仍钉在已删除的 V1 路径'
      + '（apps/admin/src/views/page-builder/registry），迁到 v2/page-editor-v3 之前它不构成任何保护')
    return
  }
  const typesFile = readFile(join(registryDir, 'types.ts'))
  
  // 提取 PropType 联合类型中所有类型（跨行）
  const propTypeMatch = typesFile.match(/export type PropType\s*=\s*([\s\S]*?)(?:\n\n|\nexport|$)/)
  if (!propTypeMatch) {
    warnings.push('BUG-1: 无法从 types.ts 提取 PropType 类型定义')
    return
  }
  
  const propTypesRaw = propTypeMatch[1]
  const propTypes = [...propTypesRaw.matchAll(/'([^']+)'/g)].map(m => m[1])

  // 读取 PropsPanel.vue
  const propsPanel = readFile(join(projectRoot, 'apps/admin/src/views/page-builder/components/PropsPanel.vue'))
  
  for (const pt of propTypes) {
    // 检查 PropsPanel 是否有该类型的渲染分支
    // 支持多种匹配形式: prop.type === 'xxx' 或 type === 'xxx' 或 case 'xxx'
    const hasBranch = propsPanel.includes(`prop.type === '${pt}'`) ||
                      propsPanel.includes(`type === '${pt}'`) ||
                      propsPanel.includes(`case '${pt}'`)
    if (!hasBranch) {
      errors.push(`BUG-1: PropsPanel.vue 缺少 PropType '${pt}' 的渲染分支`)
    }
  }
  
  // 读取所有 registry/*.ts 中 propsConfig 内实际使用的 prop type
  // 只检查 ComponentPropConfig 的 type 字段，不检查 ComponentConfig.type（组件类型）
  const registryFiles = readdirSync(registryDir).filter(f => f.endsWith('.ts') && f !== 'types.ts' && f !== 'common-props.ts')
  for (const file of registryFiles) {
    const content = readFile(join(registryDir, file))
    // 提取 propsConfig 数组中的 type 字段
    // 匹配模式: 在 propsConfig 上下文中的 type: 'xxx'
    const propsConfigMatch = content.match(/propsConfig\s*:\s*\[\s*([\s\S]*?)\]/)
    if (!propsConfigMatch) continue
    const propsConfigContent = propsConfigMatch[1]
    // 在 propsConfig 内容中提取 type: 'xxx'
    const usedTypes = [...propsConfigContent.matchAll(/type:\s*'([^']+)'/g)].map(m => m[1])
    for (const ut of usedTypes) {
      if (!propTypes.includes(ut)) {
        errors.push(`BUG-1: ${file} 的 propsConfig 使用了未定义的 PropType '${ut}'（不在 types.ts 的 PropType 联合类型中）`)
      }
    }
  }
  
  console.log(`  ✓ 检查 ${propTypes.length} 个 PropType, ${registryFiles.length} 个 registry 文件`)
}

// ============ BUG-2: XSS sanitize 一致性检查 ============

function checkXssConsistency() {
  console.log('\n🔍 BUG-2: 检查 v-html XSS sanitize 一致性...')
  
  const vueFiles = walkDir(join(projectRoot, 'apps/admin/src'), '.vue')
  
  for (const file of vueFiles) {
    const content = readFile(file)
    if (!content.includes('v-html')) continue
    
    // 检查是否有直接使用 DOMPurify.sanitize（应该用 shared.ts 的 sanitizeHtml）
    if (content.includes('DOMPurify.sanitize') && !content.includes("from './renderers/shared'") && !content.includes('from "@/..*shared')) {
      // 排除 shared.ts 本身
      if (!file.includes('shared.ts')) {
        errors.push(`BUG-2: ${file} 直接使用 DOMPurify.sanitize，应统一使用 shared.ts 的 sanitizeHtml 函数`)
      }
    }
    
    // 检查 v-html 绑定的变量是否经过净化
    const vHtmlMatches = [...content.matchAll(/v-html="([^"]+)"/g)]
    for (const match of vHtmlMatches) {
      const expr = match[1].trim()
      // 如果直接绑定 data.xxx 而非 sanitized/computed，则有 XSS 风险
      if (expr.startsWith('data.') && !expr.includes('sanitize')) {
        errors.push(`BUG-2: ${file} 中 v-html="${expr}" 未经 DOMPurify 净化`)
      }
    }
  }
  
  console.log(`  ✓ 检查 ${vueFiles.length} 个 .vue 文件`)
}

// ============ BUG-3: CSS content 中误用 t() 函数 ============

function checkCssTFunction() {
  console.log('\n🔍 BUG-3: 检查 CSS 中是否误用 t() 函数...')
  
  const vueFiles = walkDir(join(projectRoot, 'apps/admin/src'), '.vue')
  
  for (const file of vueFiles) {
    const content = readFile(file)
    
    // 提取 <style> 块
    const styleMatch = content.match(/<style[^>]*>([\s\S]*?)<\/style>/)
    if (!styleMatch) continue
    
    const styleContent = styleMatch[1]
    
    // 检查是否有 t() 函数调用（精确匹配 t(' 或 t(" 避免匹配 linear-gradient 等）
    const tFunctionPattern = /\bt\s*\(\s*['"]/g
    if (tFunctionPattern.test(styleContent)) {
      errors.push(`BUG-3: ${file} 的 <style> 块中误用了 t() 函数（CSS 不在 Vue 模板上下文中，应使用 attr() 或 CSS 变量）`)
    }
  }
  
  console.log(`  ✓ 检查 ${vueFiles.length} 个 .vue 文件`)
}

// ============ BUG-4: 硬编码中文文本检查 ============

function checkHardcodedChinese() {
  console.log('\n🔍 BUG-4: 检查模板中硬编码中文文本...')

  const vueFiles = walkDir(join(projectRoot, 'apps/admin/src'), '.vue')
  const chineseRegex = /[\u4e00-\u9fff]{2,}/g  // 匹配 2 个及以上连续中文字符
  // 分段计数快照：打印本检查新增的提示数，而不是累计总数
  const before = warnings.length

  for (const file of vueFiles) {
    const content = readFile(file)

    // 提取 <template> 块
    const templateMatch = content.match(/<template>([\s\S]*?)<\/template>/)
    if (!templateMatch) continue

    const templateContent = templateMatch[1]

    // 按行检查
    const lines = templateContent.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i]

      // 跳过注释行
      if (line.trim().startsWith('<!--')) continue
      // 跳过包含 t('...') / t("...") / t(`...`) 的行（反引号模板串同样算已包 t()）
      if (line.includes("t('") || line.includes('t("') || line.includes('t(`')) continue
      // 跳过 JS 表达式中的中文（在 {{ }} 内被 t() 包裹的）
      
      const chineseMatches = [...line.matchAll(chineseRegex)]
      for (const match of chineseMatches) {
        const chineseText = match[0]
        // 跳过 HTML 属性值中的 URL
        if (line.includes('href=') || line.includes('src=')) continue
        // 跳过 emoji 描述
        if (line.includes('🎨') || line.includes('📢')) continue
        // 跳过 script 标签内容
        if (line.includes('<script')) continue
        
        warnings.push(`BUG-4: ${file}:${i + 1} 可能硬编码中文: "${chineseText}" — 建议使用 t() 函数`)
      }
    }
  }
  
  console.log(`  ✓ 检查 ${vueFiles.length} 个 .vue 文件, ${warnings.length - before} 个提示`)
}

// ============ BUG-5: 缺少 Number() 转换检查 ============

function checkNumberConversion() {
  console.log('\n🔍 BUG-5: 检查 CSSProperties 中缺少 Number() 转换...')

  const pbDir = join(projectRoot, 'apps/admin/src/views/page-builder')
  if (!existsSync(pbDir)) {
    // V2-only 收敛后 page-builder 已删除，本检查随之空转
    console.log('  - ⚠️ BUG-5 本轮未覆盖任何文件：判据仍钉在已删除的 V1 路径'
      + '（apps/admin/src/views/page-builder），迁到 v2 页面之前它不构成任何保护')
    return
  }
  const vueFiles = walkDir(pbDir, '.vue')
  // 分段计数快照（修复: 此前打印 warnings.length 累计值，把 BUG-4 的提示误记在 BUG-5 头上）
  const before = warnings.length

  for (const file of vueFiles) {
    const content = readFile(file)

    // 检查 data.xxx + 'px' 模式（缺少 Number() 包装）
    // 匹配: data.xxx || 0) + 'px' 或 data.xxx) + 'px' 但前面没有 Number(
    const pattern = /(?:Number\s*\(\s*)?data\.(\w+)(?:\s*\|\|\s*\d+)?\s*\)\s*\+\s*'px'/g
    const matches = [...content.matchAll(pattern)]

    for (const match of matches) {
      const fullMatch = match[0]
      // 检查是否已有 Number() 包装
      if (!fullMatch.startsWith('Number')) {
        warnings.push(`BUG-5: ${file} 中 "${fullMatch.trim()}" 可能缺少 Number() 转换（data.${match[1]} 可能是字符串类型）`)
      }
    }
  }

  console.log(`  ✓ 检查 ${vueFiles.length} 个 .vue 文件, ${warnings.length - before} 个提示`)
}

// ============ 执行检查 ============

console.log('═══════════════════════════════════════')
console.log('  前端 Bug 防御 CI 检查')
console.log('═══════════════════════════════════════')

checkPropTypeCoverage()
checkXssConsistency()
checkCssTFunction()
checkHardcodedChinese()
checkNumberConversion()

console.log('\n═══════════════════════════════════════')
console.log(`  结果: ${errors.length} 个错误, ${warnings.length} 个提示`)
console.log('═══════════════════════════════════════')

if (errors.length > 0) {
  console.error('\n❌ 发现错误:')
  errors.forEach(e => console.error(`  - ${e}`))
}

if (warnings.length > 0) {
  console.warn('\n⚠️  提示:')
  warnings.slice(0, 20).forEach(w => console.warn(`  - ${w}`))
  if (warnings.length > 20) {
    console.warn(`  ... 还有 ${warnings.length - 20} 个提示`)
  }
}

// 有错误时退出码 1，仅有提示时退出码 0
process.exit(errors.length > 0 ? 1 : 0)
