/**
 * 无障碍字号缩放门禁（M3）：小程序 v2 的每一处 `font-size` 必须二选一：
 *   1. 使用 `calc(N rpx/px * var(--feige-font-scale, 1))` —— 跟随用户无障碍字号；
 *   2. 显式标注 `/* a11y:fixed: 原因 *\/` —— 图标/头像首字母/编辑器预览等不随字号缩放的固定元素。
 *
 * <p>为什么用测试而不是脚本门禁：这条判据必须在每次 `pnpm test` 里跑，且需要一个自证用例
 * 证明"裸字面量真的会红"；同时把例外写进源码行内，评审时能看见为什么它不缩放。
 * 例外必须带原因（冒号后有非空文本），空标注不算通过。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join } from 'node:path'

const ROOT = join(process.cwd(), 'src', 'v2')
const LITERAL = /font-size:\s*\d+(?:rpx|px)/
const SCALED = 'var(--feige-font-scale'
const EXEMPT = /a11y:fixed:\s*[^\s*/]/

export function fontScaleViolationsIn(source: string): string[] {
  return source
    .split('\n')
    .filter((line) => LITERAL.test(line) && !line.includes(SCALED) && !EXEMPT.test(line))
    .map((line) => line.trim())
}

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry)
    if (statSync(full).isDirectory()) {
      walk(full, out)
    } else if (full.endsWith('.vue')) {
      out.push(full)
    }
  }
  return out
}

describe('小程序无障碍字号缩放', () => {
  it('扫描器自证：裸字面量必红，缩放写法与带原因的固定标注各放过', () => {
    expect(fontScaleViolationsIn('.a { font-size: 28rpx; }')).toHaveLength(1)
    expect(fontScaleViolationsIn('.a { font-size: calc(28rpx * var(--feige-font-scale, 1)); }')).toHaveLength(0)
    expect(fontScaleViolationsIn('.a { font-size: 28rpx; } /* a11y:fixed: 图标 */')).toHaveLength(0)
    // 空原因不算豁免：否则"随手加个标注"就能绕过
    expect(fontScaleViolationsIn('.a { font-size: 28rpx; } /* a11y:fixed: */')).toHaveLength(1)
  })

  it('全部 v2 页面：font-size 要么随字号缩放，要么带原因的 a11y:fixed 标注', () => {
    const files = walk(ROOT)
    expect(files.length).toBeGreaterThan(80)
    const violations: string[] = []
    for (const file of files) {
      const source = readFileSync(file, 'utf8')
      for (const line of fontScaleViolationsIn(source)) {
        violations.push(`${file.replace(process.cwd(), '')}: ${line}`)
      }
    }
    expect(violations).toEqual([])
  })
})
