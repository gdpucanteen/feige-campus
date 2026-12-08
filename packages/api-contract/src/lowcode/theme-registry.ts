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
  /**
   * 跟随小程序皮肤：不自带 token，页面直接消费端上的 `--feige-*` 令牌。
   *
   * 背景（2026-12-01）：低代码壳会把主题 token 落到壳根节点覆盖 `--feige-*`，于是运营
   * 发布过区块的页面在用户切肤后仍保留"校园蓝"，黄皮页面里嵌一块蓝卡。多主题各发一份
   * 配置的做法是 56 页 × N 主题的组合爆炸，且换肤要重拉每页配置（丢掉了"同帧生效"）。
   * 这里把**颜色**与**结构**解耦：结构仍按页发布，颜色由 inherit 直接继承全局皮肤。
   */
  inheritsSkin?: boolean
  /**
   * 已下架：仍保留定义（历史页面 themeRef 仍能解析出原 token，不炸渲染），
   * 但编辑器不再允许新选。
   *
   * 2026-11-29：暗夜主题恢复可选。根节点注入作用域 `--feige-*` 变量后，卡片/输入/三级文字
   * 跟随主题而不是全局浅色令牌；正文/次级/三级在页面底与卡片面均 ≥4.5:1，且主色前景按亮度
   * 自动取黑/白。仍有微信真机 WebView/Skyline 暗色画布走查未做，但不再是“浅底浅字”的半成品。
   */
  withdrawn?: boolean
}

/** 默认主题：themeRef 指向未登记主题时的回退目标（脏数据兜底，保证渲染不炸）。 */
export const DEFAULT_THEME_REF = 'theme-campus-default-v1'

/**
 * 「跟随小程序皮肤」的稳定 ref。
 *
 * 解析结果为空 token 表：端侧不覆盖任何 `--feige-*`，节点默认样式直接读全局皮肤令牌，
 * 用户换肤即整块一起变；显式写了 `token:xxx` 的节点回落成 `var(--feige-xxx)`，同样跟随。
 * 它不属于"配色"，因此不可下架，只作为编辑器下拉里的一个选项存在。
 */
export const INHERIT_THEME_REF = 'theme-inherit-skin'

/**
 * 主题库。新增主题在此追加一条即可；token 名必须覆盖 LOWCODE_THEME_TOKEN_NAMES。
 */
export const LOWCODE_THEME_DEFINITIONS: readonly LowcodeThemeDefinition[] = [
  {
    ref: INHERIT_THEME_REF,
    displayName: '跟随小程序皮肤',
    description: '不自带配色：页面直接继承用户当前的小程序皮肤，换肤时整页一起变（推荐）',
    inheritsSkin: true,
    tokens: {},
  },
  {
    ref: 'theme-campus-default-v1',
    displayName: '校园蓝',
    description: '默认主题，蓝色主色调，适合大多数校园场景',
    tokens: {
      primary: '#1677ff',
      text: '#1f2329',
      'text-secondary': '#5c6370',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#f5f6fa',
      border: '#d9d9d9',
      surface: '#ffffff',
      'text-tertiary': '#666b78',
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
      'text-secondary': '#556270',
      warning: '#d48806',
      success: '#2f9e44',
      danger: '#e03131',
      background: '#eef4fb',
      border: '#d0d7de',
      surface: '#ffffff',
      'text-tertiary': '#5f6c7d',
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
      'text-secondary': '#6b5a48',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#ff4d4f',
      background: '#fff7e6',
      border: '#f0d9b5',
      surface: '#ffffff',
      'text-tertiary': '#7a6a58',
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
      'text-secondary': '#566552',
      warning: '#d48806',
      success: '#52c41a',
      danger: '#cf1322',
      background: '#f2f9ef',
      border: '#d9e6d2',
      surface: '#ffffff',
      'text-tertiary': '#66755f',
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
      'text-secondary': '#9aa3b8',
      warning: '#e6a23c',
      success: '#49aa19',
      danger: '#ff6b6b',
      background: '#14161c',
      border: '#3a4252',
      surface: '#1f2530',
      'text-tertiary': '#8a94a8',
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
      'text-secondary': '#4b5563',
      warning: '#b45309',
      success: '#15803d',
      danger: '#b91c1c',
      background: '#f9fafb',
      border: '#e5e7eb',
      surface: '#ffffff',
      'text-tertiary': '#5b6472',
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
      'text-secondary': '#6b5b4f',
      warning: '#d48806',
      success: '#2f9e44',
      danger: '#e03131',
      background: '#fdf6ef',
      border: '#f0dfd0',
      surface: '#ffffff',
      'text-tertiary': '#7a6a5e',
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
 * 按 themeRef 解析 token 表。
 *
 * 三种情形，语义各不相同，不要合并：
 * - `theme-inherit-skin`（或未指定 themeRef）：返回 `undefined`，端侧不覆盖 `--feige-*`，
 *   页面颜色由当前小程序皮肤决定——这是 2026-12-01 起的默认语义（"没选主题 = 跟皮肤"）。
 * - 已登记主题：返回该主题 token 表。
 * - 未登记（脏数据 / 历史下架）：回退 `DEFAULT_THEME_REF` 的 token，保证渲染不炸。
 */
export function resolveThemeTokens(themeRef?: string): LowcodeThemeTokens | undefined {
  if (!themeRef || themeRef === INHERIT_THEME_REF) return undefined
  return LOWCODE_THEMES[themeRef] ?? LOWCODE_THEMES[DEFAULT_THEME_REF]
}

/** 该 ref 是否表示"跟随小程序皮肤"（含未指定）。 */
export function isInheritTheme(themeRef?: string): boolean {
  return !themeRef || themeRef === INHERIT_THEME_REF
}
