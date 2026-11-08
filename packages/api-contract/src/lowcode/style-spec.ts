/**
 * 低代码样式字段规格（单一出处）。
 *
 * 为什么要有这个文件：样式值的规则原本写死在 page-schema-v3.ts 的 checkStyle 里
 * （一段过程式 if/循环），而注册表的 styleSchema 只声明"允许哪些键"、值约束一律留空
 * （`styleAllowing()` 生成的属性节点是 `{}`）。结果编辑器面板只能自己再抄一张
 * "哪些键渲染成什么控件"的清单——抄漏的键就没有控件。实测抄漏的是 5 枚：
 * padding、margin、fontWeight、textAlign、boxShadow、overflow 中的绝大多数，
 * 其中 padding/margin 的合法取值还是 `{value, unit}` 结构体，压根不是文本框能表达的形状。
 *
 * 本文件只放**元数据**（键、类别、值域、枚举、标签），不放校验代码也不放正则：
 * 值域/枚举的判定改由 page-schema-v3 按 kind 分派到它已有的 helper，
 * 于是 COLOR_RE / BOX_SHADOW_RE / STYLE_STRING_RE 这些仍然只有一处。
 * 谁改这张表，page-schema-v3.spec.ts 的边界探针会当场红——那张表就是防漂移的牙。
 *
 * 依赖方向：本模块不 import 任何 lowcode 模块（component-registry 反向依赖
 * page-schema-v3 的类型，若把表放进任一侧都会成环）。
 */

/** 样式控件类别：决定面板渲染什么控件、校验器走哪条 helper。 */
export type LowcodeStyleFieldKind =
  /** 纯数字且在 [minimum, maximum] 内（fontSize/borderRadius/borderWidth/opacity）。 */
  | 'number'
  /** 数字或受限字符串（width/height/left/top——画布拖拽与缩放两种写法都合法）。 */
  | 'styleValue'
  /** `{value, unit}` 结构体（padding/margin）。 */
  | 'length'
  /** 颜色：#RGB/#RRGGBB/#RRGGBBAA 或 token:xxx 引用。 */
  | 'color'
  /** 闭枚举，取值见 enumValues。 */
  | 'enum'
  /** 受限字符串（boxShadow 走专用字符集）。 */
  | 'pattern'

export interface LowcodeStyleFieldSpec {
  key: string
  kind: LowcodeStyleFieldKind
  /** 面板上的中文标签。 */
  label: string
  /** kind='number' 的下界（含）。 */
  minimum?: number
  /** kind='number' 的上界（含）。 */
  maximum?: number
  /** kind='number' 的步进；opacity 用 0.05，其余默认 1。 */
  step?: number
  /** kind='enum' 的允许值。 */
  enumValues?: readonly string[]
  /** 面板 placeholder / 悬浮提示里透出的取值说明。 */
  hint?: string
  /** 分组：面板按这个顺序折叠展示。 */
  group: 'box' | 'size' | 'position' | 'text' | 'color' | 'decoration'
}

export const LOWCODE_STYLE_FIELDS: readonly LowcodeStyleFieldSpec[] = [
  { key: 'width', kind: 'styleValue', label: '宽度', hint: '数字或 100% / 200rpx / 12px 之类受限串', group: 'size' },
  { key: 'height', kind: 'styleValue', label: '高度', hint: '数字或 100% / 200rpx / 12px 之类受限串', group: 'size' },
  { key: 'left', kind: 'styleValue', label: '横向位置', hint: '自由定位用；画布拖拽会写回这里', group: 'position' },
  { key: 'top', kind: 'styleValue', label: '纵向位置', hint: '自由定位用；画布拖拽会写回这里', group: 'position' },
  // 注：hint 文案不得出现 `{...}`——它会与 vue-i18n 的插值语法撞车（`{值, 单位}` 会被当作
  // 插值占位符编译）。故此处用自然语言描述两段结构。
  { key: 'padding', kind: 'length', label: '内边距', hint: '数值与单位两段都要填；四向同值', group: 'box' },
  { key: 'margin', kind: 'length', label: '外边距', hint: '数值与单位两段都要填；四向同值', group: 'box' },
  // 四向独立间距（2026-10-28）：简写键四向同值，这八枚单独定向。
  // 「距前一行间隔」= marginTop、「后面空行」= marginBottom；与简写共存时 per-side 后写，CSS 级联胜出。
  { key: 'marginTop', kind: 'length', label: '距前一行间隔（上外边距）', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'marginRight', kind: 'length', label: '右外边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'marginBottom', kind: 'length', label: '后面空行（下外边距）', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'marginLeft', kind: 'length', label: '左外边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'paddingTop', kind: 'length', label: '上内边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'paddingRight', kind: 'length', label: '右内边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'paddingBottom', kind: 'length', label: '下内边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'paddingLeft', kind: 'length', label: '左内边距', hint: '数值与单位两段都要填', group: 'box' },
  { key: 'backgroundColor', kind: 'color', label: '背景色', group: 'color' },
  { key: 'color', kind: 'color', label: '文字色', group: 'color' },
  { key: 'borderColor', kind: 'color', label: '边框色', group: 'color' },
  { key: 'fontSize', kind: 'number', label: '字号', minimum: 8, maximum: 96, group: 'text' },
  { key: 'fontWeight', kind: 'enum', label: '字重', enumValues: ['normal', 'bold'], group: 'text' },
  { key: 'textAlign', kind: 'enum', label: '对齐', enumValues: ['left', 'center', 'right'], group: 'text' },
  // 字体族/字距/行高（2026-10-28）：行高原为渲染端已读但协议拒收的假能力，本轮转正；
  // fontFamily 走 styleValue 受限串（单字体族名，如 PingFang SC），不允许逗号族列防注入。
  { key: 'lineHeight', kind: 'number', label: '行高', minimum: 0.8, maximum: 3, step: 0.1, group: 'text' },
  { key: 'letterSpacing', kind: 'number', label: '字间距', minimum: -10, maximum: 40, group: 'text' },
  { key: 'fontFamily', kind: 'styleValue', label: '字体族', hint: '单字体族名，如 PingFang SC / sans-serif', group: 'text' },
  { key: 'borderRadius', kind: 'number', label: '圆角', minimum: 0, maximum: 200, group: 'decoration' },
  // 四角独立圆角（2026-10-28）：与 borderRadius 共存时四角键后写，逐角覆盖简写。
  { key: 'borderTopLeftRadius', kind: 'number', label: '左上圆角', minimum: 0, maximum: 200, group: 'decoration' },
  { key: 'borderTopRightRadius', kind: 'number', label: '右上圆角', minimum: 0, maximum: 200, group: 'decoration' },
  { key: 'borderBottomLeftRadius', kind: 'number', label: '左下圆角', minimum: 0, maximum: 200, group: 'decoration' },
  { key: 'borderBottomRightRadius', kind: 'number', label: '右下圆角', minimum: 0, maximum: 200, group: 'decoration' },
  { key: 'borderWidth', kind: 'number', label: '边框粗细', minimum: 0, maximum: 20, group: 'decoration' },
  // 2026-11-09 逐边边框：此前只能四边同宽同色，做"只留一条发丝线"（Threads 通栏列表）
  // 只能靠组件 props/默认样式，节点级改不动。线型同时转正（solid/dashed/dotted）。
  { key: 'borderStyle', kind: 'enum', label: '边框线型', enumValues: ['solid', 'dashed', 'dotted'], group: 'decoration' },
  { key: 'borderTopWidth', kind: 'number', label: '上边框粗细', minimum: 0, maximum: 20, group: 'decoration' },
  { key: 'borderRightWidth', kind: 'number', label: '右边框粗细', minimum: 0, maximum: 20, group: 'decoration' },
  { key: 'borderBottomWidth', kind: 'number', label: '下边框粗细', minimum: 0, maximum: 20, group: 'decoration' },
  { key: 'borderLeftWidth', kind: 'number', label: '左边框粗细', minimum: 0, maximum: 20, group: 'decoration' },
  { key: 'borderTopColor', kind: 'color', label: '上边框色', group: 'color' },
  { key: 'borderRightColor', kind: 'color', label: '右边框色', group: 'color' },
  { key: 'borderBottomColor', kind: 'color', label: '下边框色', group: 'color' },
  { key: 'borderLeftColor', kind: 'color', label: '左边框色', group: 'color' },
  { key: 'boxShadow', kind: 'pattern', label: '阴影', hint: '只允许字母/数字/空格与 . % _ -（受限字符集）', group: 'decoration' },
  { key: 'opacity', kind: 'number', label: '透明度', minimum: 0, maximum: 1, step: 0.05, group: 'decoration' },
  { key: 'overflow', kind: 'enum', label: '溢出', enumValues: ['visible', 'hidden'], group: 'box' },
]

/** 键 → 规格。未登记的键返回 undefined（调用方必须显式处理，别静默当成某种控件）。 */
const SPEC_BY_KEY = new Map(LOWCODE_STYLE_FIELDS.map((spec) => [spec.key, spec]))

export function styleFieldSpec(key: string): LowcodeStyleFieldSpec | undefined {
  return SPEC_BY_KEY.get(key)
}

/** 全量样式键（校验器的未知键拒绝清单与注册表的键池共用这一份）。 */
export const LOWCODE_STYLE_KEYS: readonly string[] = LOWCODE_STYLE_FIELDS.map((spec) => spec.key)
