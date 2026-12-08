/**
 * 低代码主题 Token 解析（阶段二）。
 *
 * Schema 中的颜色/尺寸可以引用 `token:xxx`；实际值由宿主页面注入的主题表决定。
 * 解析失败必须可见（返回 issue），不允许静默用兜底色冒充主题生效。
 */
import type { LowcodeThemeTokens } from '../../../../../../packages/api-contract/src/lowcode/theme-registry'
import { t } from '../../i18n'
import { tokenCssVar } from './theme-style'

// 类型上移到契约层（与 theme.ts 同源），此处转出以保持既有导入路径稳定。
export type { LowcodeThemeTokens }

export interface TokenResolution {
  value?: string
  issue?: string
}

export function resolveTokenValue(reference: string, theme: LowcodeThemeTokens | undefined): TokenResolution {
  if (!reference.startsWith('token:')) return { value: reference }
  const name = reference.slice('token:'.length)
  const value = theme?.[name]
  if (value !== undefined && value !== '') return { value }
  // 「跟随小程序皮肤」的页面没有主题表：显式 token 回落成全局变量引用，
  // 皮肤换色它跟着换，也不把"没主题"误报成"token 未定义"。
  const fromSkin = tokenCssVar(name)
  if (fromSkin) return { value: fromSkin }
  return { issue: t('mini.misc.tokenUndefined', { name }) }
}
