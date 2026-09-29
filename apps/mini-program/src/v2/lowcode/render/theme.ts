/**
 * 低代码主题 token 注册表（阶段六）。
 * Schema 中的 token:xxx 引用在此解析；新增主题必须登记于此（主题资产版本化，手册 §5.2）。
 */
import type { LowcodeThemeTokens } from './tokens'

export const LOWCODE_THEMES: Record<string, LowcodeThemeTokens> = {
  'theme-campus-default-v1': {
    primary: '#1677ff',
    'text-secondary': '#909399',
    warning: '#d48806',
    success: '#52c41a',
    danger: '#ff4d4f',
    background: '#f5f6fa',
  },
}

/** 按主题引用解析 token 表；未登记主题回退默认主题并保留引用原样（失败可见由样式层上报）。 */
export function resolveThemeTokens(themeRef?: string): LowcodeThemeTokens {
  if (themeRef && LOWCODE_THEMES[themeRef]) return LOWCODE_THEMES[themeRef]
  return LOWCODE_THEMES['theme-campus-default-v1']
}
