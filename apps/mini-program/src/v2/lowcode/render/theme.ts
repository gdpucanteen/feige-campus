/**
 * 低代码主题 token 注册表（端侧入口）。
 *
 * 主题库已上移到契约层（packages/api-contract/src/lowcode/theme-registry.ts），
 * 与编辑器共用同一张表——避免"编辑器选到的主题"与"端侧解析出的颜色"分叉。
 * 本文件只做转出，保持既有导入路径（'./theme'）与导出名稳定。
 */
import type { LowcodeThemeTokens } from '../../../../../../packages/api-contract/src/lowcode/theme-registry'
import { lowcodeThemeCssVars } from './theme-style'

export {
  LOWCODE_THEMES,
  LOWCODE_THEME_DEFINITIONS,
  LOWCODE_THEME_TOKEN_NAMES,
  DEFAULT_THEME_REF,
  findThemeDefinition,
  resolveThemeTokens,
} from '../../../../../../packages/api-contract/src/lowcode/theme-registry'
export type {
  LowcodeThemeTokens,
  LowcodeThemeDefinition,
} from '../../../../../../packages/api-contract/src/lowcode/theme-registry'

/**
 * 把主题 token 落成页面可继承的 CSS 变量 + 根底色/正文色。
 *
 * 低代码组件的默认色都走 `var(--feige-*)`；只给节点传 token 表只能让显式
 * `token:xxx` 生效，页面自身底色和“没写颜色的文本”仍读全局浅色值。这里在
 * 低代码壳根节点覆盖同一组变量，主题才会真正作用到卡片、输入、正文。
 */
export function themeCssVariables(theme: LowcodeThemeTokens | undefined): Record<string, string> {
  return lowcodeThemeCssVars(theme) ?? {}
}

export function themeSurfaceStyle(theme: LowcodeThemeTokens | undefined): Record<string, string> {
  // 「跟随小程序皮肤」解析出空 token 表：一个变量都不写，让子树直接消费全局皮肤。
  if (!theme || Object.keys(theme).length === 0) return {}
  const variables = themeCssVariables(theme)
  if (!variables) return {}
  return {
    ...variables,
    backgroundColor: theme.background,
    color: theme.text,
  }
}

/** 页面根样式：运营手填页面底色优先于主题底色；主题变量仍全部保留。 */
export function pageSurfaceStyle(
  theme: LowcodeThemeTokens | undefined,
  manualBackground: unknown,
): Record<string, string> {
  const style = themeSurfaceStyle(theme)
  if (typeof manualBackground !== 'string' || manualBackground.trim() === '') return style
  return {
    ...style,
    background: manualBackground,
    backgroundColor: manualBackground,
    '--feige-bg': manualBackground,
  }
}
