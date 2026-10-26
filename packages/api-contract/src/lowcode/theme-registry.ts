/**
 * 低代码页面主题注册表（契约级资产）。
 *
 * 背景：Page Schema v3 的根字段 `themeRef` 指向一套主题 token 表；节点样式里的
 * `token:xxx` 引用由该表解析出实际值（端侧见 apps/mini-program .../render/tokens.ts）。
 * 主题因此必须**跨端同源**：编辑器要按同一张表给运营出选项，端侧要按同一张表渲染，
 * 否则"编辑器选到的主题"与"端侧解析出的颜色"会分叉。
 *
 * 纪律：
 * - 本表是主题的**唯一出处**。新增主题只在此加一条；`displayName`/`description` 是
 *   契约里的中文，四语言由 check-registry-labels 门禁钉住（与组件/动作/模板同规则）。
 * - 所有主题必须携带**同一组 token 名**（LOWCODE_THEME_TOKEN_NAMES）；缺名会让端侧
 *   对 `token:xxx` 的解析失败——失败必须可见，不允许用兜底色冒充主题生效。
 * - `themeRef` 形态约束仍在 page-schema-v3（THEME_REF_RE），本表不改变 schema 合法性；
 *   它只决定"引用能否解析出 token"。
 */

/** 主题 token 表：token 名 → 具体值（颜色等）。 */
export type LowcodeThemeTokens = Record<string, string>

/**
 * 主题必须提供的 token 名集合；缺任一即视为非法主题。
 *
 * `text` 是**页面正文色**：页面根容器以 theme.background 作底色、theme.text 作默认前景色。
 * 没有它，深色主题只能改底色——未显式设色的节点文字会继承浏览器默认黑，形成黑底黑字。
 * 这是"主题选了却不可读"的 fail-open，故正文色必须是主题的必填 token 而非端侧猜。
 */
export const LOWCODE_THEME_TOKEN_NAMES: readonly string[] = [
  'primary', 'text', 'text-secondary', 'warning', 'success', 'danger', 'background',
  'border', 'surface', 'text-tertiary', 'cta',
]

/** 单套主题的定义：引用名 + 契约中文标签 + token 表。 */
export interface LowcodeThemeDefinition {
  /** 供 schema.themeRef 引用的稳定 id（须匹配 THEME_REF_RE）。 */
  ref: string
  /** 契约中文名（门禁钉住，四语言由 i18n 映射）。 */
  displayName: string
  /** 契约中文说明（同上）。 */
  description: string
  /** token 名 → 值。 */
  tokens: LowcodeThemeTokens
}

/** 默认主题：themeRef 缺省或指向未登记主题时的回退目标。 */
export const DEFAULT_THEME_REF = 'theme-campus-default-v1'

/**
 * 主题库。新增主题在此追加一条即可；token 名必须覆盖 LOWCODE_THEME_TOKEN_NAMES。
 */
export const LOWCODE_THEME_DEFINITIONS: readonly LowcodeThemeDefinition[] = [
  {
    ref: 'theme-campus-default-v1',
    displayName: '校园蓝',
    description: '默认主题，蓝色主色调，适合大多数校园场景',
    tokens: {
      primary: '#1677ff',
      text: '#1f2329',
      'text-secondary': '#909399',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#f5f6fa',
      border: '#d9d9d9',
      surface: '#ffffff',
      'text-tertiary': '#c0c4cc',
      cta: '#1677ff',
    },
  },
  {
    ref: 'theme-campus-ocean-v1',
    displayName: '深海蓝',
    description: '低饱和深蓝主色，适合资讯与阅读类页面',
    tokens: {
      primary: '#0f5ea8',
      text: '#1a2b3c',
      'text-secondary': '#7b8794',
      warning: '#d48806',
      success: '#2f9e44',
      danger: '#e03131',
      background: '#eef4fb',
      border: '#d0d7de',
      surface: '#ffffff',
      'text-tertiary': '#a7b2be',
      cta: '#0f5ea8',
    },
  },
  {
    ref: 'theme-campus-vitality-v1',
    displayName: '活力橙',
    description: '橙红主色，适合活动与社团类页面',
    tokens: {
      primary: '#fa8c16',
      text: '#262626',
      'text-secondary': '#8c8c8c',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#fff7e6',
      border: '#f0d9b5',
      surface: '#ffffff',
      'text-tertiary': '#c4b4a0',
      cta: '#fa8c16',
    },
  },
  {
    ref: 'theme-campus-forest-v1',
    displayName: '青松绿',
    description: '绿色主色调，适合公益与环保类页面',
    tokens: {
      primary: '#237804',
      text: '#1f2b1a',
      'text-secondary': '#7d8c7a',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#cf1322',
      background: '#f2f9ef',
      border: '#d9e6d2',
      surface: '#ffffff',
      'text-tertiary': '#b3c0ae',
      cta: '#237804',
    },
  },
  {
    ref: 'theme-campus-night-v1',
    displayName: '暗夜',
    description: '深色底 + 亮蓝主色，适合夜间浏览场景',
    tokens: {
      primary: '#4c8dff',
      text: '#e6e8ee',
      'text-secondary': '#8b93a7',
      warning: '#e6a23c',
      success: '#49aa19',
      danger: '#ff6b6b',
      background: '#14161c',
      border: '#3a4252',
      surface: '#1f2530',
      'text-tertiary': '#5f6673',
      cta: '#4c8dff',
    },
  },
  {
    ref: 'theme-campus-minimal-v1',
    displayName: '简约灰',
    description: '中性灰主色，适合工具与表单类页面',
    tokens: {
      primary: '#4b5563',
      text: '#1f2937',
      'text-secondary': '#9ca3af',
      warning: '#b45309',
      success: '#15803d',
      danger: '#b91c1c',
      background: '#f9fafb',
      border: '#e5e7eb',
      surface: '#ffffff',
      'text-tertiary': '#c6ccd6',
      cta: '#4b5563',
    },
  },
  {
    ref: 'theme-campus-feige-v1',
    displayName: '肥哥外卖',
    description: '品牌运营配色：暖橙 CTA + 奶油底，外卖/跑腿类页面高食欲主视觉（线上运营沉淀）',
    tokens: {
      primary: '#f25d27',
      text: '#3a2e26',
      'text-secondary': '#9a8d84',
      warning: '#d48806',
      success: '#2f9e44',
      danger: '#e03131',
      background: '#fdf6ef',
      border: '#f0dfd0',
      surface: '#ffffff',
      'text-tertiary': '#c8b8aa',
      cta: '#f25d27',
    },
  },
]

/**
 * ref → token 表 的查表视图。由定义派生，保证与 LOWCODE_THEME_DEFINITIONS 不分叉；
 * 端侧 resolveThemeTokens 以此为唯一数据源。
 */
export const LOWCODE_THEMES: Record<string, LowcodeThemeTokens> = LOWCODE_THEME_DEFINITIONS.reduce<
  Record<string, LowcodeThemeTokens>
>((acc, def) => {
  acc[def.ref] = def.tokens
  return acc
}, {})

/** 按 ref 取主题定义；未登记返回 undefined（不静默回退，便于调用方显式判空）。 */
export function findThemeDefinition(ref?: string): LowcodeThemeDefinition | undefined {
  if (!ref) return undefined
  return LOWCODE_THEME_DEFINITIONS.find((def) => def.ref === ref)
}

/** 编辑器下拉用的目录视图：ref + 契约中文标签。 */
export function themeCatalog(): readonly LowcodeThemeDefinition[] {
  return LOWCODE_THEME_DEFINITIONS
}

/**
 * 按 themeRef 解析 token 表；未登记或未提供时回退默认主题。
 *
 * 注意：回退是**渲染兜底**，不等于引用合法——page-schema-v3 只校验 themeRef 形态，
 * "引用了未登记主题"应由编辑器侧在选择时规避（下拉只给已登记项）。
 */
export function resolveThemeTokens(themeRef?: string): LowcodeThemeTokens {
  return LOWCODE_THEMES[themeRef ?? ''] ?? LOWCODE_THEMES[DEFAULT_THEME_REF]
}
