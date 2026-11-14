/**
 * 原生页皮肤的令牌白名单（与 `PageSkinTokens` 契约、PageSkinService.COLOR_TOKENS/
 * LENGTH_TOKENS 逐项一致）。服务端对未登记 token 直接 400，本表是管理端可编辑面的
 * 唯一渲染依据；新增 token 必须同时改契约、服务端白名单和这里。
 *
 * 缺省值取 design-tokens 浅/深两档的真实值，用于"未覆盖时"的预览基线。
 * 品牌已统一纯黑白：所有 color token 缺省只允许 #000000 / #ffffff，不再保留灰阶或语义色；
 * 改 design-tokens 必须同步本表，否则预览与端上会漂移。
 */
export interface SkinTokenDef {
  key: string
  label: string
  kind: 'color' | 'length'
  max?: number
  light: string
  dark: string
}

export interface SkinTokenGroup {
  title: string
  hint: string
  tokens: SkinTokenDef[]
}

export const SKIN_TOKEN_GROUPS: SkinTokenGroup[] = [
  {
    title: '基础色',
    hint: '页面底色与三层文字：整页观感的第一层',
    tokens: [
      { key: 'bg', label: '页面底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'surface', label: '卡面 / 面板底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'surfaceMuted', label: '次级面（分组底）', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'text', label: '正文', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'textSecondary', label: '次要文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'textTertiary', label: '元信息 / 占位', kind: 'color', light: '#000000', dark: '#ffffff' },
    ],
  },
  {
    title: '线与面',
    hint: '分隔线、发丝线与描边：决定页面"有没有边框"',
    tokens: [
      { key: 'border', label: '常规描边', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'borderStrong', label: '强描边', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'hairline', label: '发丝线（实色）', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'dividerColor', label: '分隔线颜色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'dividerWidth', label: '分隔线粗细', kind: 'length', max: 20, light: '1', dark: '1' },
    ],
  },
  {
    title: '输入框',
    hint: '论坛/聊天/发布等所有输入面：不要"一块灰贴黑底"',
    tokens: [
      { key: 'fieldBg', label: '输入框底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'fieldBorder', label: '输入框描边', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'inputBg', label: '输入框底色（组件级）', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'inputBorderColor', label: '输入框描边（组件级）', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'inputBorderWidth', label: '输入框描边粗细', kind: 'length', max: 20, light: '2', dark: '2' },
      { key: 'inputRadius', label: '输入框圆角', kind: 'length', max: 200, light: '20', dark: '20' },
    ],
  },
  {
    title: '按钮',
    hint: '主按钮/胶囊按钮的底色、文字、描边与圆角',
    tokens: [
      { key: 'btnBg', label: '按钮底色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnText', label: '按钮文字', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'onCta', label: 'CTA 上的压字 / 指示点', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'btnBorderColor', label: '按钮描边色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnBorderWidth', label: '按钮描边粗细', kind: 'length', max: 20, light: '0', dark: '0' },
      { key: 'btnRadius', label: '按钮圆角', kind: 'length', max: 200, light: '999', dark: '999' },
    ],
  },
  {
    title: '按钮变体',
    hint: '软底/朴素/描边/危险/描边危险：每类按钮的底色、文字、描边都可单独覆盖',
    tokens: [
      { key: 'btnSoftBg', label: '软底按钮底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'btnSoftText', label: '软底按钮文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnPlainBg', label: '朴素按钮底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'btnPlainText', label: '朴素按钮文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnGhostText', label: '描边按钮文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnGhostBorderColor', label: '描边按钮边框色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnGhostBorderWidth', label: '描边按钮边框粗细', kind: 'length', max: 20, light: '2', dark: '2' },
      { key: 'btnDangerBg', label: '危险按钮底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'btnDangerText', label: '危险按钮文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnDangerBorderWidth', label: '危险按钮边框粗细', kind: 'length', max: 20, light: '2', dark: '2' },
      { key: 'btnGhostDangerBg', label: '危险描边按钮底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'btnGhostDangerText', label: '危险描边按钮文字', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnGhostDangerBorderColor', label: '危险描边按钮边框色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'btnGhostDangerBorderWidth', label: '危险描边按钮边框粗细', kind: 'length', max: 20, light: '2', dark: '2' },
    ],
  },
  {
    title: '卡片',
    hint: '信息流卡片、设置分组、订单卡：底色 + 边框 + 圆角',
    tokens: [
      { key: 'cardBg', label: '卡片底色', kind: 'color', light: '#ffffff', dark: '#000000' },
      { key: 'cardBorderColor', label: '卡片描边色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'cardBorderWidth', label: '卡片描边粗细', kind: 'length', max: 20, light: '0', dark: '0' },
      { key: 'cardRadius', label: '卡片圆角', kind: 'length', max: 200, light: '0', dark: '0' },
    ],
  },
  {
    title: '品牌与状态',
    hint: '主色、行动色与语义色；改这里会同时影响按钮/链接/徽标',
    tokens: [
      { key: 'primary', label: '品牌主色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'cta', label: '主行动色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'danger', label: '危险色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'success', label: '成功色', kind: 'color', light: '#000000', dark: '#ffffff' },
      { key: 'warning', label: '警告色', kind: 'color', light: '#000000', dark: '#ffffff' },
    ],
  },
  {
    title: '圆角尺度',
    hint: '全局小/中/大圆角；组件级圆角未覆盖时继承这里',
    tokens: [
      { key: 'radiusSm', label: '小圆角', kind: 'length', max: 200, light: '8', dark: '8' },
      { key: 'radiusMd', label: '中圆角', kind: 'length', max: 200, light: '20', dark: '20' },
      { key: 'radiusLg', label: '大圆角', kind: 'length', max: 200, light: '32', dark: '32' },
    ],
  },
]

export const SKIN_TOKEN_DEFS: SkinTokenDef[] = SKIN_TOKEN_GROUPS.flatMap((g) => g.tokens)

export function tokenLabel(key: string): string {
  return SKIN_TOKEN_DEFS.find((t) => t.key === key)?.label ?? key
}
