/**
 * 低代码主题 Token 解析（阶段二）。
 *
 * Schema 中的颜色/尺寸可以引用 `token:xxx`；实际值由宿主页面注入的主题表决定。
 * 解析失败必须可见（返回 issue），不允许静默用兜底色冒充主题生效。
 */
export type LowcodeThemeTokens = Record<string, string>

export interface TokenResolution {
  value?: string
  issue?: string
}

export function resolveTokenValue(reference: string, theme: LowcodeThemeTokens | undefined): TokenResolution {
  if (!reference.startsWith('token:')) return { value: reference }
  const name = reference.slice('token:'.length)
  const value = theme?.[name]
  if (value === undefined || value === '') {
    return { issue: `主题 token "${name}" 未在当前主题中定义` }
  }
  return { value }
}
