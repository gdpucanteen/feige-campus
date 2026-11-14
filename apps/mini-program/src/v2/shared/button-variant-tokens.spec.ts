/**
 * 按钮变体令牌门禁：`.feige-button--soft/--plain/--ghost/--danger/--ghost-danger`
 * 只允许"重映射 --feige-btn-*"，不得再写 background/color/边框字面量。
 *
 * 原因：页面皮肤通过根节点覆盖 --feige-btn-* 生效；一旦变体里残留硬编码，
 * 后台改了 token 但按钮不动，就是"看起来可配、实际不可配"。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const SOURCE = readFileSync(join(process.cwd(), 'src', 'v2', 'shared', 'design-tokens.scss'), 'utf8')

const VARIANTS: Array<[string, string[]]> = [
  ['soft', ['--feige-btn-bg: var(--feige-btn-soft-bg)', '--feige-btn-text: var(--feige-btn-soft-text)']],
  ['plain', ['--feige-btn-bg: var(--feige-btn-plain-bg)', '--feige-btn-text: var(--feige-btn-plain-text)']],
  ['ghost', [
    '--feige-btn-bg: var(--feige-btn-ghost-bg)',
    '--feige-btn-text: var(--feige-btn-ghost-text)',
    '--feige-btn-border-color: var(--feige-btn-ghost-border-color)',
    '--feige-btn-border-width: var(--feige-btn-ghost-border-width)',
  ]],
  ['danger', [
    '--feige-btn-bg: var(--feige-btn-danger-bg)',
    '--feige-btn-text: var(--feige-btn-danger-text)',
    '--feige-btn-border-width: var(--feige-btn-danger-border-width)',
  ]],
  ['ghost-danger', [
    '--feige-btn-bg: var(--feige-btn-ghost-danger-bg)',
    '--feige-btn-text: var(--feige-btn-ghost-danger-text)',
    '--feige-btn-border-color: var(--feige-btn-ghost-danger-border-color)',
    '--feige-btn-border-width: var(--feige-btn-ghost-danger-border-width)',
  ]],
]

function blockOf(name: string): string {
  const match = SOURCE.match(new RegExp(`\\.feige-button--${name}\\s*\\{([^}]*)\\}`))
  expect(match, `缺少 .feige-button--${name} 规则`).not.toBeNull()
  return match![1]
}

describe('按钮变体令牌', () => {
  it.each(VARIANTS)('%s 变体只重映射 --feige-btn-*', (name, declarations) => {
    const block = blockOf(name)
    for (const declaration of declarations) expect(block).toContain(declaration)
    expect(block).not.toMatch(/(?:^|\n)\s*(?:background|color|border)\s*:/)
    expect(block).not.toMatch(/#[0-9a-fA-F]{3,6}/)
  })

  it('15 枚变体令牌都在 :root 有缺省值', () => {
    for (const token of [
      'soft-bg', 'soft-text', 'plain-bg', 'plain-text',
      'ghost-bg', 'ghost-text', 'ghost-border-color', 'ghost-border-width',
      'danger-bg', 'danger-text', 'danger-border-width',
      'ghost-danger-bg', 'ghost-danger-text', 'ghost-danger-border-color', 'ghost-danger-border-width',
    ]) {
      expect(SOURCE).toContain(`--feige-btn-${token}:`)
    }
  })
})
