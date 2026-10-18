/**
 * 低代码主题 token 注册表（端侧入口）。
 *
 * 主题库已上移到契约层（packages/api-contract/src/lowcode/theme-registry.ts），
 * 与编辑器共用同一张表——避免"编辑器选到的主题"与"端侧解析出的颜色"分叉。
 * 本文件只做转出，保持既有导入路径（'./theme'）与导出名稳定。
 */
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
