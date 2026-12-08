/**
 * token:xxx 解析：有主题走主题表，无主题（跟随小程序皮肤）回落全局 CSS 变量。
 *
 * 为什么这条必须有：`theme-inherit-skin` 的页面不注入任何 `--feige-*`，
 * 但节点里显式写的 `token:primary` 仍要有值——否则渲染报告会把它记成
 * "token 未定义"，运营以为页面坏了，实际只是跟着皮肤走。
 */
import { describe, expect, it } from 'vitest'
import { resolveTokenValue } from './tokens'
import { resolveThemeTokens } from './theme'

describe('resolveTokenValue', () => {
  it('非 token 引用原样返回', () => {
    expect(resolveTokenValue('#123456', undefined)).toEqual({ value: '#123456' })
  })

  it('有主题时取主题表的值', () => {
    const theme = resolveThemeTokens('theme-campus-night-v1')
    expect(resolveTokenValue('token:primary', theme)).toEqual({ value: '#4c8dff' })
  })

  it('跟随小程序皮肤时回落成 var(--feige-*) 引用，而不是报未定义', () => {
    const theme = resolveThemeTokens('theme-inherit-skin')
    expect(theme).toBeUndefined()
    expect(resolveTokenValue('token:primary', theme)).toEqual({ value: 'var(--feige-primary)' })
    expect(resolveTokenValue('token:surface', theme)).toEqual({ value: 'var(--feige-surface)' })
  })

  it('既无主题也无对应变量时仍然把问题暴露出来', () => {
    const result = resolveTokenValue('token:not-a-real-token', undefined)
    expect(result.value).toBeUndefined()
    expect(result.issue, '未知 token 必须可见，不能静默兜底').toBeTypeOf('string')
  })
})
