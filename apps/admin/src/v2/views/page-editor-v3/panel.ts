/**
 * 低代码编辑器面板派生（阶段三）——全部由组件注册表驱动，不允许页面内另写组件清单。
 * 纯函数：便于单测与未来编辑器/运行时复用。
 */
import {
  LOWCODE_COMPONENTS,
  type LowcodeComponentManifest,
  type LowcodeJsonSchemaNode,
  type LowcodeTarget,
} from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import {
  LOWCODE_STYLE_FIELDS,
  type LowcodeStyleFieldSpec,
} from '../../../../../../packages/api-contract/src/lowcode/style-spec'

export interface ComponentPanelItem {
  componentType: string
  displayName: string
  componentVersion: string
  orchestration: 'free' | 'controlled'
  securityClass: string
  supportedTargets: LowcodeTarget[]
}

export interface ComponentPanelGroup {
  category: string
  label: string
  items: ComponentPanelItem[]
}

/**
 * 类目标签的**兜底**中文：查 i18n 的调用方应传入 labelOf（见 componentPanelGroups）。
 * 这里保留一份是为了纯函数单测与非 Vue 消费方（脚本/未来运行时）不必依赖 i18n。
 * 注册表侧不存在类目清单，故此处即 zh-CN 的出处；check-registry-labels.mjs 会与本文件对表。
 */
const CATEGORY_LABELS: Record<string, string> = {
  basic: '基础展示',
  layout: '布局',
  data: '数据',
  business: '业务（受控）',
}

/** 类目标签解析器：由调用方注入本地化实现（编辑器传 i18n，单测/脚本用默认中文）。 */
export type ComponentCategoryLabelResolver = (category: string) => string

const defaultCategoryLabel: ComponentCategoryLabelResolver = (category) => CATEGORY_LABELS[category] ?? category

const CATEGORY_ORDER = ['basic', 'layout', 'data', 'business'] as const

/** 按目标端过滤后的组件面板分组；未支持当前端的组件不出现（不允许渲染不可用项）。 */
export function componentPanelGroups(
  targets: readonly LowcodeTarget[] = ['h5', 'mini-program'],
  labelOf: ComponentCategoryLabelResolver = defaultCategoryLabel,
): ComponentPanelGroup[] {
  const grouped = new Map<string, ComponentPanelItem[]>()
  for (const manifest of LOWCODE_COMPONENTS) {
    if (!manifest.supportedTargets.some((t) => targets.includes(t))) continue
    const item: ComponentPanelItem = {
      componentType: manifest.componentType,
      displayName: manifest.displayName,
      componentVersion: manifest.componentVersion,
      orchestration: manifest.orchestration,
      securityClass: manifest.securityClass,
      supportedTargets: [...manifest.supportedTargets],
    }
    const list = grouped.get(manifest.category) ?? []
    list.push(item)
    grouped.set(manifest.category, list)
  }
  return CATEGORY_ORDER.filter((c) => grouped.has(c)).map((category) => ({
    category,
    label: labelOf(category),
    items: grouped.get(category)!,
  }))
}

/**
 * 组件面板搜索（P0：30 组件的检索底线）：按显示名/类型 key/类目（key 与当前语言标签）
 * 的大小写不敏感包含匹配过滤，保持注册表顺序与原分组结构。
 * 空关键词 = 全量（即 componentPanelGroups 的原样输出）。
 *
 * 类目匹配走 `group.category`（协议 key，语言无关）**与** `group.label`（调用方已本地化的标签），
 * 于是「布局」「layout」两种输入都能命中——不再回头查本模块的中文兜底表。
 */
export function searchPanelItems(
  groups: ComponentPanelGroup[],
  keyword: string,
): ComponentPanelGroup[] {
  // 运行时容错：el-input 的测试替身/受控绑定可能传入非字符串（数字/Event），归一后再匹配
  const needle = String(keyword ?? '').trim().toLowerCase()
  if (!needle) return groups
  return groups
    .map((group) => {
      // 类目标签在分组层匹配（ComponentPanelItem 不携带 category——它属于分组）
      const groupKeys = `${group.category} ${group.label}`.toLowerCase()
      const items = group.items.filter((item) =>
        item.displayName.toLowerCase().includes(needle)
        || item.componentType.toLowerCase().includes(needle)
        || groupKeys.includes(needle))
      return { ...group, items }
    })
    .filter((group) => group.items.length > 0)
}

export interface PropFieldItemPropertyDescriptor {
  key: string
  type: 'string' | 'number' | 'boolean'
  required: boolean
  minLength?: number
  maxLength?: number
  minimum?: number
  maximum?: number
  enumValues?: Array<string | number>
  description?: string
}

export interface PropFieldDescriptor {
  key: string
  type: 'string' | 'number' | 'boolean' | 'array' | 'object'
  required: boolean
  minLength?: number
  maxLength?: number
  minimum?: number
  maximum?: number
  enumValues?: Array<string | number>
  /** manifest propsSchema 注记的运营描述，属性面板悬浮提示透出。 */
  description?: string
  /** 数组字段的结构化编辑描述：itemSchema 为含标量属性的扁平对象时给出；否则走 JSON 编辑。 */
  itemProperties?: PropFieldItemPropertyDescriptor[]
  itemMaxItems?: number
}

const SCALAR_ITEM_TYPES: readonly string[] = ['string', 'number', 'boolean']

function itemPropertiesFromSchema(itemsSchema: LowcodeJsonSchemaNode): PropFieldItemPropertyDescriptor[] | undefined {
  if (itemsSchema.type !== 'object' || !itemsSchema.properties) return undefined
  const required = new Set(itemsSchema.required ?? [])
  const props: PropFieldItemPropertyDescriptor[] = []
  for (const [key, child] of Object.entries(itemsSchema.properties)) {
    if (!SCALAR_ITEM_TYPES.includes(child.type ?? '')) return undefined
    props.push({
      key,
      type: (child.type ?? 'string') as PropFieldItemPropertyDescriptor['type'],
      required: required.has(key),
      minLength: child.minLength,
      maxLength: child.maxLength,
      minimum: child.minimum,
      maximum: child.maximum,
      enumValues: child.enum ? [...child.enum] : undefined,
      description: child.description,
    })
  }
  return props.length > 0 ? props : undefined
}

/**
 * 对象字段的结构化描述（如 image.asset = { assetId, alt, widthRatio }）：
 * 标量子属性全量可编辑时给出，让最常用的"选图"走素材库选择 + 预览，
 * 而不是让运营手写 JSON（2026-10-12 深度优化）。含非标量子属性时回退 JSON 编辑。
 */
function objectPropertiesFromSchema(schema: LowcodeJsonSchemaNode): PropFieldItemPropertyDescriptor[] | undefined {
  if (schema.type !== 'object' || !schema.properties) return undefined
  return itemPropertiesFromSchema(schema)
}

function descriptorFromSchema(key: string, schema: LowcodeJsonSchemaNode, required: boolean): PropFieldDescriptor {
  return {
    key,
    type: schema.type ?? 'string',
    required,
    minLength: schema.minLength,
    maxLength: schema.maxLength,
    minimum: schema.minimum,
    maximum: schema.maximum,
    enumValues: schema.enum ? [...schema.enum] : undefined,
    description: schema.description,
    itemProperties: schema.type === 'array' && schema.items
      ? itemPropertiesFromSchema(schema.items)
      : objectPropertiesFromSchema(schema),
    itemMaxItems: schema.type === 'array' ? schema.maxItems : undefined,
  }
}

/** 从 manifest propsSchema 派生属性面板字段描述（编辑器不做协议外的硬编码表单）。 */
export function propFieldDescriptors(manifest: LowcodeComponentManifest): PropFieldDescriptor[] {
  const properties = manifest.propsSchema.properties ?? {}
  const required = new Set(manifest.propsSchema.required ?? [])
  return Object.entries(properties).map(([key, schema]) => descriptorFromSchema(key, schema, required.has(key)))
}

/** 必填 props 的默认值：插入节点即带骨架，校验面板引导运营补齐内容。 */
export function defaultPropsFor(manifest: LowcodeComponentManifest): Record<string, unknown> {
  const defaults: Record<string, unknown> = {}
  for (const field of propFieldDescriptors(manifest)) {
    if (!field.required) continue
    if (field.type === 'string') defaults[field.key] = ''
    else if (field.type === 'number') defaults[field.key] = field.minimum ?? 0
    else if (field.type === 'boolean') defaults[field.key] = false
    else if (field.type === 'array') defaults[field.key] = []
    else defaults[field.key] = {}
  }
  return defaults
}

/** 组件允许的样式字段（styleSchema 白名单）。 */
export function styleFieldKeys(manifest: LowcodeComponentManifest): string[] {
  return Object.keys(manifest.styleSchema.properties ?? {})
}

/**
 * 组件可编辑样式 = 注册表白名单 ∩ style-spec，按表的分组顺序输出。
 *
 * 为什么必须有这一层：编辑器原先自己抄了一份"哪些键渲染成什么控件"的清单
 * （EDITABLE_NUMBER_STYLE_KEYS + EDITABLE_COLOR_STYLE_KEYS，共 11 枚），
 * 而注册表全量样式有 17 枚 ⇒ padding/margin/fontWeight/textAlign/boxShadow/overflow
 * 长期没有控件；其中 padding/margin 的合法取值还是 {value, unit} 结构体，
 * 拿文本框去填只会写进一个校验不过的字符串。现在值域/枚举/控件类别都取自
 * packages/api-contract/src/lowcode/style-spec.ts，与发布校验同一出处。
 */
export function styleFieldDescriptors(manifest: LowcodeComponentManifest): LowcodeStyleFieldSpec[] {
  const allowed = new Set(styleFieldKeys(manifest))
  return LOWCODE_STYLE_FIELDS.filter((spec) => allowed.has(spec.key))
}

/**
 * 协议里有、但这个组件不开放的样式键。
 * 面板把它们渲染成禁用行：运营看到"padding 存在但对本组件不吃"，
 * 而不是控件凭空少了几条、读成编辑器坏了（面板标题已声明"组件白名单内"）。
 */
export function lockedStyleDescriptors(manifest: LowcodeComponentManifest): LowcodeStyleFieldSpec[] {
  const allowed = new Set(styleFieldKeys(manifest))
  return LOWCODE_STYLE_FIELDS.filter((spec) => !allowed.has(spec.key))
}
