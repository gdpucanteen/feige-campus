/**
 * 小程序长尾页面 token 迁移 codemod（一次性工具）
 *
 * 策略（保守优先，宁漏勿错）：
 *  1. 仅处理 <style> 块；跳过暗色上下文行（@media prefers-color-scheme /
 *     .theme-dark / .theme-light 块内不动 — 保留文件自带的暗色覆盖原样生效）
 *  2. 中性色按「属性」映射，避免语义错位：
 *     - color: #1a1a1a/#333 → --text-primary; #666 → --text-secondary;
 *       #999 → --text-tertiary; #ccc → --text-disabled
 *     - background(-color): #f5f5f5 → --bg-primary; #fafafa → --bg-primary
 *  3. 色相色（主色/状态色/价格/星星）任意属性直接映射（无歧义）
 *  4. #fff/#000/rgba()/渐变一律不动（on-accent 白字等语境相关）
 */
const fs = require('fs')
const path = require('path')

const SRC = path.resolve(__dirname, '../src')

// 色相 → token（任意属性安全）
const HUE_MAP = [
  [/#4[fF]46[eE]5\b/g, 'var(--accent)'],
  [/#6366[fF]1\b/g, 'var(--accent-light)'],
  [/#4338[cC][aA]\b/g, 'var(--accent-dark)'],
  [/#818[cC][fF]8\b/g, 'var(--accent-light)'],
  [/#7[cC]3[aA][eE][dD]\b/g, 'var(--secondary)'],
  [/#9333[eE][aA]\b/g, 'var(--secondary-light)'],
  [/#10[bB]981\b/g, 'var(--success)'],
  [/#34[dD]399\b/g, 'var(--success-light)'],
  [/#059669\b/g, 'var(--success)'],
  [/#f59[eE]0[bB]\b/g, 'var(--warning)'],
  [/#fbb[fF]24\b/g, 'var(--warning-light)'],
  [/#d97706\b/g, 'var(--warning)'],
  [/#ef4444\b/gi, 'var(--danger)'],
  [/#dc2626\b/g, 'var(--danger)'],
  [/#f87171\b/gi, 'var(--danger-light)'],
  [/#3[bB]82[fF]6\b/g, 'var(--info)'],
  [/#60[aA]5[fF][aA]\b/g, 'var(--info-light)'],
  [/#ff4400\b/gi, 'var(--price)'],
  [/#ff4d4f\b/gi, 'var(--danger)'],
  [/#ff9500\b/gi, 'var(--star)'],
  // ── 二轮: 语义近似色归并（ant 色板/tailwind 色板 → 设计 token）──
  [/#52[cC]41[aA]\b/g, 'var(--success)'],
  [/#2[eE]7[dD]32\b/g, 'var(--success)'],
  [/#4[cC][aA][fF]50\b/g, 'var(--success)'],
  [/#ff6[bB]35\b/gi, 'var(--price)'],
  [/#f[aA]8[cC]16\b/g, 'var(--warning)'],
  [/#1890[fF]{2}\b/gi, 'var(--info)'],
  [/#007[aA][fF]{2}\b/gi, 'var(--info)'],
  [/#ff6[bB]6[bB]\b/gi, 'var(--danger)'],
  [/#c62828\b/gi, 'var(--danger)'],
  [/#b[fF][bB][fF][bB][fF]\b/gi, 'var(--price-stroke)'],
]

// 软色底 → 半透明 rgba（暗色下自然变暗，一步到位的暗色自适应）
const TINT_MAP = [
  [/#fff1f0\b/gi, 'rgba(239, 68, 68, 0.08)'],
  [/#fff0f0\b/gi, 'rgba(239, 68, 68, 0.08)'],
  [/#ffebee\b/gi, 'rgba(239, 68, 68, 0.08)'],
  [/#fee2e2\b/gi, 'rgba(239, 68, 68, 0.10)'],
  [/#f6ffed\b/gi, 'rgba(16, 185, 129, 0.10)'],
  [/#e8f5e9\b/gi, 'rgba(16, 185, 129, 0.10)'],
  [/#f0[fF][dD][fF]4\b/gi, 'rgba(16, 185, 129, 0.10)'],
  [/#d1[fA][eE]5\b/gi, 'rgba(16, 185, 129, 0.14)'],
  [/#f3[fB][fB]f0\b/gi, 'rgba(16, 185, 129, 0.10)'],
  [/#fff7[eE]6\b/gi, 'rgba(245, 158, 11, 0.10)'],
  [/#fff3[eE]0\b/gi, 'rgba(245, 158, 11, 0.10)'],
  [/#fff[bB][eE]6\b/gi, 'rgba(245, 158, 11, 0.10)'],
  [/#fff1[cC][cC]\b/gi, 'rgba(245, 158, 11, 0.12)'],
  [/#f3[fF]4ff\b/gi, 'rgba(79, 70, 229, 0.08)'],
  [/#e[eE][fF]2ff\b/gi, 'rgba(79, 70, 229, 0.08)'],
  [/#e0e4ff\b/gi, 'rgba(79, 70, 229, 0.10)'],
  [/#f8f9ff\b/gi, 'rgba(79, 70, 229, 0.06)'],
  [/#f5f3ff\b/gi, 'rgba(124, 58, 237, 0.08)'],
  [/#faf5ff\b/gi, 'rgba(124, 58, 237, 0.08)'],
  [/#e6f7ff\b/gi, 'rgba(59, 130, 246, 0.10)'],
  [/#e[eE][fF]6ff\b/gi, 'rgba(59, 130, 246, 0.08)'],
  [/#f8[fB][bB]ff\b/gi, 'rgba(59, 130, 246, 0.06)'],
  [/#d[bB][eE][aA][fF][eE]\b/gi, 'rgba(59, 130, 246, 0.12)'],
  [/#f[cC][eE]7f3\b/gi, 'rgba(236, 72, 153, 0.08)'],
  [/#fff0f6\b/gi, 'rgba(236, 72, 153, 0.08)'],
]

// 中性色 → token（属性感知）
const PROPERTY_MAP = [
  [/(color\s*:\s*)#1a1a1a\b/gi, '$1var(--text-primary)'],
  [/(color\s*:\s*)#333(333)?\b/gi, '$1var(--text-primary)'],
  [/(color\s*:\s*)#111827\b/gi, '$1var(--text-primary)'],
  [/(color\s*:\s*)#1[fF]2937\b/gi, '$1var(--text-primary)'],
  [/(color\s*:\s*)#666(666)?\b/gi, '$1var(--text-secondary)'],
  [/(color\s*:\s*)#6[bB]7280\b/gi, '$1var(--text-secondary)'],
  [/(color\s*:\s*)#4[bB]5563\b/gi, '$1var(--text-secondary)'],
  [/(color\s*:\s*)#5[fF]6[bB]7[aA]\b/gi, '$1var(--text-secondary)'],
  [/(color\s*:\s*)#757575\b/gi, '$1var(--text-secondary)'],
  [/(color\s*:\s*)#999(999)?\b/gi, '$1var(--text-tertiary)'],
  [/(color\s*:\s*)#9[cC][aA]3[aA][fF]\b/gi, '$1var(--text-tertiary)'],
  [/(color\s*:\s*)#ccc(ccc)?\b/gi, '$1var(--text-disabled)'],
  [/(background(?:-color)?\s*:\s*)#f5f5f5\b/gi, '$1var(--bg-primary)'],
  [/(background(?:-color)?\s*:\s*)#fafafa\b/gi, '$1var(--bg-primary)'],
  [/(background(?:-color)?\s*:\s*)#f9f9f9\b/gi, '$1var(--bg-primary)'],
  [/(background(?:-color)?\s*:\s*)#f3[fF]4f6\b/gi, '$1var(--bg-hover)'],
  [/(background(?:-color)?\s*:\s*)#f2f2f2\b/gi, '$1var(--bg-hover)'],
  [/(background(?:-color)?\s*:\s*)#f8f8f8\b/gi, '$1var(--bg-hover)'],
  // 边框/分割线中性色（任意属性）
  [/#f0f0f0\b/gi, 'var(--border-light)'],
  [/#e5e5e5\b/gi, 'var(--border-color)'],
  [/#e0e0e0\b/gi, 'var(--border-color)'],
  [/#d9d9d9\b/gi, 'var(--border-color)'],
  [/#d0d0d0\b/gi, 'var(--border-dark)'],
]

const files = []
;(function walk(d) {
  for (const f of fs.readdirSync(d)) {
    const p = path.join(d, f)
    if (fs.statSync(p).isDirectory()) walk(p)
    else if (/\.vue$/.test(f) && !f.includes('.spec.')) files.push(p)
  }
})(SRC)

let changedFiles = 0
let totalReplacements = 0
const perFile = []

for (const file of files) {
  const src = fs.readFileSync(file, 'utf8')
  let out = src
  let count = 0

  // 逐 <style> 块处理
  out = out.replace(/<style[^>]*>([\s\S]*?)<\/style>/g, (m, styleBody) => {
    let body = styleBody
    // 行级处理，跳过暗色上下文
    const lines = body.split('\n')
    let darkDepth = 0
    let inDark = false
    const mapped = lines.map(line => {
      const opens = (line.match(/\{/g) || []).length
      const closes = (line.match(/\}/g) || []).length
      if (/\.theme-dark|\.theme-light/.test(line)) inDark = true
      if (/@media/.test(line) && /prefers-color-scheme\s*:\s*dark/.test(line)) inDark = true

      let newLine = line
      if (!inDark) {
        for (const [re, to] of PROPERTY_MAP) {
          newLine = newLine.replace(re, to)
        }
        for (const [re, to] of HUE_MAP) {
          newLine = newLine.replace(re, to)
        }
        for (const [re, to] of TINT_MAP) {
          newLine = newLine.replace(re, to)
        }
        // FAB 光晕
        newLine = newLine.replace(
          /box-shadow:\s*0 8rpx 24rpx rgba\(79,\s*70,\s*229,\s*0\.4\)/g,
          'box-shadow: var(--shadow-fab)')
      }
      darkDepth += opens - closes
      if (inDark && darkDepth <= 0 && closes > 0) inDark = false
      if (newLine !== line) count++
      return newLine
    })
    return m.replace(styleBody, mapped.join('\n'))
  })

  if (out !== src) {
    fs.writeFileSync(file, out)
    changedFiles++
    totalReplacements += count
    perFile.push(`${path.relative(SRC, file)} (${count})`)
  }
}

console.log(`changed files: ${changedFiles}, replaced lines: ${totalReplacements}`)
perFile.forEach(f => console.log('  ' + f))
