/**
 * Lowcode 组件注册协议与首期组件注册表（阶段二冻结件）。
 *
 * - 本文件是编辑器组件面板、双端运行时分发、发布前校验的唯一组件事实源；
 *   不允许任何一端另写硬编码组件清单（工程手册 §4.3.2）。
 * - propsSchema/styleSchema 是 JSON Schema（受限子集），运行时与发布前共用
 *   validateAgainstLowcodeJsonSchema 做组件级 props 校验。
 * - 可完全编排（orchestration: free）与受控业务组件（controlled）在此显式标注；
 *   受控业务组件不得暴露支付密钥、订单状态机或任意后端方法（§4.3.7）。
 * - 未实现运行时的组件：注册表照常登记，运行时分发器按 fallback 显式降级并上报，
 *   不允许静默空白（失败必须可见）。
 */
import type { components } from '../../generated/typescript/schema'
import type { LowcodeSchemaIssue } from './page-schema-v3'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export type LowcodeTarget = 'h5' | 'mini-program'
export type LowcodeComponentCategory = 'basic' | 'layout' | 'data' | 'business'
/** free = 可完全编排；controlled = 受控业务组件（只暴露注册动作/受限数据）。 */
export type LowcodeOrchestrationLevel = 'free' | 'controlled'
export type LowcodeSecurityClass = 'content' | 'navigation' | 'data' | 'business'
export type LowcodeEventName = 'tap' | 'long-press'
export type LowcodeDataState = 'loading' | 'empty' | 'error'

export interface LowcodeFallbackSpec {
  mode: 'message' | 'placeholder' | 'hidden'
  message?: string
}

export interface LowcodeEventSchema {
  event: LowcodeEventName
  description?: string
}

export interface LowcodeDataBindingSchema {
  /** 允许 fieldMapping.to 写入的目标路径前缀（相对组件 props）。 */
  fieldMappingTargets: readonly string[]
  /** 组件声明支持的数据态。 */
  states: readonly LowcodeDataState[]
  pagination?: 'cursor'
}

/** JSON Schema 受限子集：覆盖组件 props/style 描述所需能力，不做完整 JSON Schema。 */
export interface LowcodeJsonSchemaNode {
  type?: 'object' | 'string' | 'number' | 'boolean' | 'array'
  required?: readonly string[]
  properties?: Record<string, LowcodeJsonSchemaNode>
  additionalProperties?: false
  maxProperties?: number
  minLength?: number
  maxLength?: number
  minimum?: number
  maximum?: number
  enum?: readonly (string | number)[]
  items?: LowcodeJsonSchemaNode
  maxItems?: number
  /** 运营向字段说明：编辑器属性面板悬浮提示；纯展示元数据，不参与校验。 */
  description?: string
}

export interface LowcodeComponentManifest {
  componentType: string
  componentVersion: string
  displayName: string
  category: LowcodeComponentCategory
  orchestration: LowcodeOrchestrationLevel
  securityClass: LowcodeSecurityClass
  propsSchema: LowcodeJsonSchemaNode
  styleSchema: LowcodeJsonSchemaNode
  eventSchema: readonly LowcodeEventSchema[]
  dataBindingSchema?: LowcodeDataBindingSchema
  capabilities: readonly string[]
  /** 3.1：允许携带 `nodes` 子节点（容器类组件）；注册表交叉校验据此放行递归节点。 */
  supportsChildren?: boolean
  supportedTargets: readonly LowcodeTarget[]
  minRuntimeVersion: string
  fallback: LowcodeFallbackSpec
  owner: string
  /** 组件包体预算（KB gzip），运行时纳入分包体积观测。 */
  sizeBudgetKb: number
  deprecation?: { deprecatedAt: string; replacement?: string }
  migration?: { from: string; to: string; strategy: string }
}

export const LOWCODE_EVENT_NAMES: readonly LowcodeEventName[] = ['tap', 'long-press']

const SEMVER_RE = /^\d+\.\d+\.\d+$/
const COMPONENT_TYPE_RE = /^[a-z][a-z0-9-]{0,63}$/
const FIELD_PATH_RE = /^[a-zA-Z0-9_][a-zA-Z0-9_.]{0,63}$/
const RFC3339_RE = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$/

// ---------- JSON Schema 子集校验（props 校验的执行器） ----------

export function validateAgainstLowcodeJsonSchema(
  value: unknown,
  schema: LowcodeJsonSchemaNode,
  path: string,
  issues: LowcodeSchemaIssue[],
  code = 'COMPONENT_PROPS_INVALID',
): void {
  const expected = schema.type
  if (expected === undefined) {
    // 空 schema = 任意值
    return
  }
  if (expected === 'object') {
    if (typeof value !== 'object' || value === null || Array.isArray(value)) {
      issues.push({ code, path, message: '必须是对象', messageKey: 'validationMsgs.jsonSchemaMustBeObject'})
      return
    }
    const record = value as Record<string, unknown>
    if (schema.required) {
      for (const key of schema.required) {
        if (record[key] === undefined) {
          issues.push({ code, path: path ? `${path}.${key}` : key, message: `必填字段 "${key}" 缺失`, messageKey: 'validationMsgs.jsonSchemaRequiredMissing', messageParams: { field: key }})
        }
      }
    }
    const keys = Object.keys(record)
    if (schema.additionalProperties === false && schema.properties) {
      for (const key of keys) {
        if (!(key in schema.properties)) {
          issues.push({ code, path: path ? `${path}.${key}` : key, message: `字段 "${key}" 不在该组件 props 白名单内`, messageKey: 'validationMsgs.jsonSchemaFieldNotAllowed', messageParams: { field: key }})
        }
      }
    }
    if (schema.maxProperties !== undefined && keys.length > schema.maxProperties) {
      issues.push({ code, path, message: `最多 ${schema.maxProperties} 个字段`, messageKey: 'validationMsgs.jsonSchemaMaxProperties', messageParams: { max: schema.maxProperties }})
    }
    if (schema.properties) {
      for (const [key, child] of Object.entries(schema.properties)) {
        if (record[key] !== undefined) {
          validateAgainstLowcodeJsonSchema(record[key], child, path ? `${path}.${key}` : key, issues, code)
        }
      }
    }
    return
  }
  if (expected === 'array') {
    if (!Array.isArray(value)) {
      issues.push({ code, path, message: '必须是数组', messageKey: 'validationMsgs.jsonSchemaMustBeArray'})
      return
    }
    if (schema.maxItems !== undefined && value.length > schema.maxItems) {
      issues.push({ code, path, message: `最多 ${schema.maxItems} 项`, messageKey: 'validationMsgs.jsonSchemaMaxItems', messageParams: { max: schema.maxItems }})
    }
    if (schema.items) {
      value.forEach((item, i) => validateAgainstLowcodeJsonSchema(item, schema.items!, `${path}[${i}]`, issues, code))
    }
    return
  }
  if (expected === 'string') {
    if (typeof value !== 'string') {
      issues.push({ code, path, message: '必须是字符串', messageKey: 'validationMsgs.jsonSchemaMustBeString'})
      return
    }
    if (schema.minLength !== undefined && value.length < schema.minLength) {
      issues.push({ code, path, message: `长度不得小于 ${schema.minLength}`, messageKey: 'validationMsgs.jsonSchemaMinLength', messageParams: { min: schema.minLength }})
    }
    if (schema.maxLength !== undefined && value.length > schema.maxLength) {
      issues.push({ code, path, message: `长度不得超过 ${schema.maxLength}`, messageKey: 'validationMsgs.jsonSchemaMaxLength', messageParams: { max: schema.maxLength }})
    }
  } else if (expected === 'number') {
    if (typeof value !== 'number' || !Number.isFinite(value)) {
      issues.push({ code, path, message: '必须是有限数字', messageKey: 'validationMsgs.jsonSchemaMustBeNumber'})
      return
    }
    if (schema.minimum !== undefined && value < schema.minimum) {
      issues.push({ code, path, message: `不得小于 ${schema.minimum}`, messageKey: 'validationMsgs.jsonSchemaMinimum', messageParams: { min: schema.minimum }})
    }
    if (schema.maximum !== undefined && value > schema.maximum) {
      issues.push({ code, path, message: `不得大于 ${schema.maximum}`, messageKey: 'validationMsgs.jsonSchemaMaximum', messageParams: { max: schema.maximum }})
    }
  } else if (expected === 'boolean') {
    if (typeof value !== 'boolean') {
      issues.push({ code, path, message: '必须是布尔值', messageKey: 'validationMsgs.jsonSchemaMustBeBoolean'})
    }
  }
  if (schema.enum && !schema.enum.includes(value as string | number)) {
    issues.push({ code, path, message: `必须是 ${schema.enum.join('/')}`, messageKey: 'validationMsgs.jsonSchemaEnum', messageParams: { values: schema.enum.join('/') }})
  }
}

// ---------- 注册表自检 ----------

const STYLE_FIELD_KEYS = [
  'width', 'height', 'left', 'top', 'padding', 'margin', 'backgroundColor', 'color', 'borderColor',
  'fontSize', 'fontWeight', 'textAlign', 'borderRadius', 'borderWidth', 'boxShadow', 'opacity', 'overflow',
  // 2026-10-28 自定义能力补齐：四向独立间距、四角独立圆角、行高/字距/字体族
  'marginTop', 'marginRight', 'marginBottom', 'marginLeft',
  'paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft',
  'borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomLeftRadius', 'borderBottomRightRadius',
  'lineHeight', 'letterSpacing', 'fontFamily',
] as const

type StyleFieldKey = (typeof STYLE_FIELD_KEYS)[number]

/** 组件 styleSchema 助手：声明该组件允许的样式字段（值约束由 Page Schema 层统一负责）。 */
export function styleAllowing(...fields: StyleFieldKey[]): LowcodeJsonSchemaNode {
  const properties: Record<string, LowcodeJsonSchemaNode> = {}
  for (const field of fields) properties[field] = {}
  return { type: 'object', additionalProperties: false, properties }
}

/** 全量样式（多数展示组件适用）。 */
export const FULL_STYLE = styleAllowing(...STYLE_FIELD_KEYS)

function propsSchemaOf(properties: Record<string, LowcodeJsonSchemaNode>, required: readonly string[] = []): LowcodeJsonSchemaNode {
  return { type: 'object', additionalProperties: false, required, properties }
}

const str = (minLength = 0, maxLength = 500, description?: string): LowcodeJsonSchemaNode =>
  ({ type: 'string', minLength, maxLength, description })
const num = (minimum: number, maximum: number, description?: string): LowcodeJsonSchemaNode =>
  ({ type: 'number', minimum, maximum, description })
const bool: LowcodeJsonSchemaNode = { type: 'boolean' }
const enumOf = (...values: (string | number)[]): LowcodeJsonSchemaNode => ({ type: 'string', enum: values })
/** 给 bool/enum/object 等字面 schema 节点补运营描述。 */
const desc = (schema: LowcodeJsonSchemaNode, description: string): LowcodeJsonSchemaNode =>
  ({ ...schema, description })
const obj = (properties: Record<string, LowcodeJsonSchemaNode>, maxProperties = 16): LowcodeJsonSchemaNode => ({
  type: 'object', additionalProperties: false, maxProperties, properties,
})
/** 数据负载对象（数据绑定写入的 DTO 分片）：键开放但数量受限，供 fieldMapping 写入面使用。 */
const looseObj = (maxProperties = 32): LowcodeJsonSchemaNode => ({ type: 'object', maxProperties })
const strArray = (maxItems: number, minLength = 0, maxLength = 200): LowcodeJsonSchemaNode => ({
  type: 'array', maxItems, items: { type: 'string', minLength, maxLength },
})

export function validateComponentRegistry(manifests: readonly LowcodeComponentManifest[]): LowcodeSchemaIssue[] {
  const issues: LowcodeSchemaIssue[] = []
  const seen = new Set<string>()
  manifests.forEach((m, i) => {
    const p = `registry[${i}](${m.componentType ?? '?'})`
    if (typeof m.componentType !== 'string' || !COMPONENT_TYPE_RE.test(m.componentType)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.componentType`, message: 'componentType 必须是小写 kebab-case' })
    } else if (seen.has(m.componentType)) {
      issues.push({ code: 'REGISTRY_DUPLICATE', path: `${p}.componentType`, message: `组件 "${m.componentType}" 重复登记` })
    } else {
      seen.add(m.componentType)
    }
    if (typeof m.componentVersion !== 'string' || !SEMVER_RE.test(m.componentVersion)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.componentVersion`, message: 'componentVersion 必须是 semver' })
    }
    if (typeof m.minRuntimeVersion !== 'string' || !SEMVER_RE.test(m.minRuntimeVersion)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.minRuntimeVersion`, message: 'minRuntimeVersion 必须是 semver' })
    }
    if (!['basic', 'layout', 'data', 'business'].includes(m.category)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.category`, message: 'category 只允许 basic/layout/data/business' })
    }
    if (!['content', 'navigation', 'data', 'business'].includes(m.securityClass)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.securityClass`, message: 'securityClass 只允许 content/navigation/data/business' })
    }
    if (!['free', 'controlled'].includes(m.orchestration)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.orchestration`, message: 'orchestration 只允许 free/controlled' })
    }
    if (m.orchestration === 'controlled' && m.securityClass !== 'business') {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}`, message: '受控组件（controlled）必须标 business 安全级' })
    }
    if (m.orchestration === 'free' && m.securityClass === 'business') {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}`, message: 'free 组件不得标 business 安全级' })
    }
    if (!Array.isArray(m.supportedTargets) || m.supportedTargets.length === 0 || m.supportedTargets.some((t) => t !== 'h5' && t !== 'mini-program')) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.supportedTargets`, message: 'supportedTargets 必须是 h5/mini-program 的非空组合' })
    }
    const events = Array.isArray(m.eventSchema) ? m.eventSchema.map((e) => e?.event) : []
    if (events.some((e) => !LOWCODE_EVENT_NAMES.includes(e as LowcodeEventName))) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.eventSchema`, message: `事件只允许 ${LOWCODE_EVENT_NAMES.join('/')}` })
    }
    if (new Set(events).size !== events.length) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.eventSchema`, message: '事件声明重复' })
    }
    if (!['message', 'placeholder', 'hidden'].includes(m.fallback?.mode ?? '')) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.fallback.mode`, message: 'fallback.mode 只允许 message/placeholder/hidden' })
    }
    if (m.fallback?.message !== undefined && (typeof m.fallback.message !== 'string' || m.fallback.message.length > 120)) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.fallback.message`, message: 'fallback.message 不超过 120 字符' })
    }
    if (m.propsSchema?.type !== 'object') {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.propsSchema`, message: 'propsSchema 必须是 object schema' })
    }
    if (m.styleSchema?.type !== 'object') {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.styleSchema`, message: 'styleSchema 必须是 object schema' })
    }
    if (typeof m.sizeBudgetKb !== 'number' || m.sizeBudgetKb <= 0 || m.sizeBudgetKb > 200) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.sizeBudgetKb`, message: 'sizeBudgetKb 必须在 (0, 200] 内' })
    }
    if (typeof m.owner !== 'string' || m.owner.length === 0 || m.owner.length > 64) {
      issues.push({ code: 'REGISTRY_INVALID', path: `${p}.owner`, message: 'owner 必填（负责人）' })
    }
    if (m.dataBindingSchema) {
      const targets = m.dataBindingSchema.fieldMappingTargets
      if (!Array.isArray(targets) || targets.length === 0 || targets.some((t) => !FIELD_PATH_RE.test(t))) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.dataBindingSchema.fieldMappingTargets`, message: 'fieldMappingTargets 必须是非空受限字段路径数组' })
      }
      const states = m.dataBindingSchema.states
      if (!Array.isArray(states) || states.some((s) => !['loading', 'empty', 'error'].includes(s))) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.dataBindingSchema.states`, message: 'states 只允许 loading/empty/error' })
      }
    }
    if (m.deprecation) {
      if (typeof m.deprecation.deprecatedAt !== 'string' || !RFC3339_RE.test(m.deprecation.deprecatedAt)) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.deprecation.deprecatedAt`, message: 'deprecatedAt 必须是 RFC3339 时间' })
      }
      if (m.deprecation.replacement !== undefined && !COMPONENT_TYPE_RE.test(m.deprecation.replacement)) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.deprecation.replacement`, message: 'replacement 必须是已登记组件类型' })
      }
    }
    if (m.migration) {
      if (typeof m.migration.from !== 'string' || !SEMVER_RE.test(m.migration.from) || typeof m.migration.to !== 'string' || !SEMVER_RE.test(m.migration.to)) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.migration`, message: 'migration.from/to 必须是 semver' })
      }
      if (typeof m.migration.strategy !== 'string' || m.migration.strategy.length === 0) {
        issues.push({ code: 'REGISTRY_INVALID', path: `${p}.migration.strategy`, message: 'migration.strategy 必填' })
      }
    }
  })
  return issues
}

// ---------- 组件注册表（45 个：首期 30 + 页面壳 6 + 业务组件 9，v1 = 1.0.0） ----------

const BASIC_STYLE = FULL_STYLE
const INTERACTIVE = ['units', 'theme-token', 'a11y', 'track', 'tap-feedback'] as const
const STATIC = ['units', 'theme-token', 'a11y', 'track'] as const
const DATA_STATES: readonly LowcodeDataState[] = ['loading', 'empty', 'error']

/** 首期注册表。登记即承诺：manifest 变更必须过契约测试与迁移策略（§4.5）。 */
export const LOWCODE_COMPONENTS: readonly LowcodeComponentManifest[] = [
  // ===== 基础展示（可完全编排） =====
  {
    componentType: 'container', componentVersion: '1.0.0', displayName: '容器', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      direction: desc(enumOf('vertical', 'horizontal', 'absolute'), '子节点排列方向；absolute = 自由坐标定位（3.2），子节点按 style.left/top 摆放'),
      minHeight: num(0, 2000),
      padding: str(0, 64, '内边距（CSS 长度，如 20rpx 或 16rpx 24rpx）'),
      margin: str(0, 64, '外边距（CSS 长度）'),
      bgColor: str(0, 64, '背景色'),
      radius: num(0, 96, '圆角（rpx）'),
      borderWidth: num(0, 20, '边框粗细（rpx）'),
      borderColor: str(0, 64, '边框颜色'),
      shadow: desc(bool, '是否显示阴影'),
    }, ['direction']),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC, 'tap-feedback'],
    supportsChildren: true,
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'text', componentVersion: '1.0.0', displayName: '文本', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      content: str(1, 2000, '展示的文本内容，最多 2000 字'),
      lines: num(1, 20, '固定行数，超出按行数截断'),
      ellipsis: desc(bool, '超出时显示省略号'),
    }, ['content']),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC, 'tap-feedback'],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'rich-text', componentVersion: '1.0.0', displayName: '富文本（受限 Markdown）', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      markdown: str(1, 20000),
      fontSize: num(12, 80, '字号（rpx）'),
      lineHeight: num(1, 4, '行高（无单位倍数）'),
      textColor: str(0, 64, '文字颜色'),
      textAlign: enumOf('left', 'center', 'right'),
    }, ['markdown']),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '富文本暂时无法显示' }, owner: 'lowcode-platform', sizeBudgetKb: 12,
  },
  {
    componentType: 'image', componentVersion: '1.0.0', displayName: '图片', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      asset: obj({ assetId: str(1, 64), alt: str(0, 120), widthRatio: num(0, 100) }, 8),
      fit: enumOf('cover', 'contain', 'fill'), lazy: bool,
    }, ['asset']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '图片加载失败' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'icon', componentVersion: '1.0.0', displayName: '图标', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      iconKey: enumOf('arrow-right', 'close', 'location', 'clock', 'fire', 'star'),
      size: num(16, 96),
    }, ['iconKey']),
    styleSchema: styleAllowing('color', 'margin', 'marginTop', 'marginBottom', 'opacity', 'left', 'top'), eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'divider', componentVersion: '1.0.0', displayName: '分割线', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      orientation: enumOf('horizontal', 'vertical'),
      inset: bool,
      color: str(0, 64, '分割线颜色'),
      thickness: num(1, 20, '分割线粗细（rpx）'),
      dashed: desc(bool, '是否虚线'),
      margin: str(0, 64, '外边距'),
    }),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'backgroundColor', 'opacity', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 1,
  },
  {
    componentType: 'spacer', componentVersion: '1.0.0', displayName: '占位', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({}),
    styleSchema: styleAllowing('height', 'width', 'margin', 'marginTop', 'marginBottom', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 1,
  },
  {
    componentType: 'form-input', componentVersion: '1.0.0', displayName: '表单输入框', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      placeholder: str(0, 60, '占位提示文案'),
      value: str(0, 500, '输入值'),
      type: desc(enumOf('text', 'number', 'textarea'), '输入类型'),
      fieldKey: str(0, 64, '表单字段 key（form-submit 提交映射用；未设置不参与收集）'),
      bgColor: str(0, 64, '背景色'),
      radius: num(0, 48, '圆角（rpx）'),
      textColor: str(0, 64, '文字颜色'),
      height: num(48, 200, '高度（rpx）'),
      fontSize: num(12, 48, '字号（rpx）'),
      borderColor: str(0, 64, '边框颜色（未指定回退设计令牌）'),
      borderWidth: num(0, 20, '边框粗细（rpx），0=无边框'),
      textAlign: desc(enumOf('left', 'center', 'right'), '文字对齐（默认 left）'),
    }),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'padding', 'left', 'top', 'width'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'form-button', componentVersion: '1.0.0', displayName: '表单按钮', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      label: str(1, 20, '按钮文案'),
      bgColor: str(0, 64, '背景色'),
      textColor: str(0, 64, '文字颜色'),
      radius: num(0, 96, '圆角（rpx）'),
      height: num(48, 200, '高度（rpx）'),
      fontSize: num(12, 48, '字号（rpx）'),
      fontWeight: str(0, 24, '字重'),
      borderColor: str(0, 64, '边框颜色（配合 borderWidth 描边按钮）'),
      borderWidth: num(0, 20, '边框粗细（rpx），未指定=无边框'),
    }, ['label']),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'padding', 'left', 'top', 'width'), eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'address-picker', componentVersion: '1.0.0', displayName: '地址选择器', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      label: str(0, 12, '字段标签（如 取件地址）'),
      placeholder: str(0, 40, '未选择时的占位提示'),
      value: str(0, 64, '当前选中值'),
      fieldKey: str(0, 64, '表单字段 key（form-submit 提交映射用；未设置不参与收集）'),
      options: desc(
        { type: 'array', maxItems: 30, items: obj({ value: str(1, 32, '选项值'), label: str(1, 12, '选项文案') }, 4) },
        '可选项列表（下拉选择）',
      ),
      bgColor: str(0, 64, '输入区背景色'),
      textColor: str(0, 64, '文字颜色'),
      placeholderColor: str(0, 64, '占位文字颜色'),
      borderColor: str(0, 64, '边框颜色（配合 borderWidth 显示）'),
      borderWidth: num(0, 20, '边框粗细（rpx），0=无边框'),
      radius: num(0, 48, '圆角（rpx）'),
      height: num(48, 160, '高度（rpx）'),
      fontSize: num(12, 48, '字号（rpx）'),
    }, []),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'padding', 'left', 'top', 'width'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'badge', componentVersion: '1.0.0', displayName: '标签', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      text: str(1, 20, '角标文案'),
      tone: desc(enumOf('neutral', 'primary', 'success', 'warning', 'danger'), '配色语义'),
    }, ['text']),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'fontSize', 'borderRadius', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'button', componentVersion: '1.0.0', displayName: '按钮', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      label: str(1, 20, '按钮文案'),
      size: desc(enumOf('small', 'medium', 'large'), '尺寸'),
      tone: desc(enumOf('primary', 'secondary', 'ghost', 'danger'), '配色语义'),
      disabled: desc(bool, '置灰禁点'),
    }, ['label']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '按钮不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  // ===== 页面壳（可完全编排：顶栏/底栏/快捷入口/运营位/公告条） =====
  {
    componentType: 'page-header', componentVersion: '1.0.0', displayName: '页面顶栏', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      title: str(1, 40, '顶栏居中标题文字'),
      titleColor: str(0, 64, '标题颜色（CSS 颜色或 token 引用）'),
      titleSize: num(12, 64, '标题字号（rpx）'),
      showBack: desc(bool, '是否显示左侧返回按钮（默认 true）'),
      backIcon: str(0, 32, '返回图标 key'),
      rightText: str(0, 20, '右侧操作区文案'),
      rightIcon: str(0, 32, '右侧图标 key'),
      bgColor: str(0, 64, '顶栏背景色'),
      height: num(48, 200, '顶栏高度（rpx）'),
      showBorder: desc(bool, '是否显示底部分隔发丝线（默认 true）'),
    }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'page-footer', componentVersion: '1.0.0', displayName: '底部固定操作栏', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      buttons: desc(
        { type: 'array', maxItems: 3, items: obj({
          label: str(1, 10, '按钮文案'),
          type: desc(enumOf('primary', 'secondary'), '按钮配色语义：primary = CTA 蓝胶囊，secondary = 灰色胶囊'),
          icon: str(0, 32, '按钮图标 key'),
          actionId: str(0, 64, '按钮点击动作 ID'),
        }, 6) },
        '底部按钮列表（1-3 个）',
      ),
      bgColor: str(0, 64, '操作栏背景色'),
      showSafeArea: desc(bool, '是否适配底部安全区（默认 true）'),
    }, ['buttons']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'quick-entry-grid', componentVersion: '1.0.0', displayName: '快捷入口九宫格', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      entries: desc(
        { type: 'array', maxItems: 10, items: obj({
          icon: str(1, 32, '入口图标（字形/emoji）'),
          label: str(1, 10, '入口文案'),
          link: str(0, 500, '点击跳转链接'),
        }, 4) },
        '快捷入口列表，最多 10 个',
      ),
      columns: num(3, 5, '列数（3/4/5，默认 4）'),
      iconSize: num(24, 96, '图标大小（rpx）'),
      bgColor: str(0, 64, '网格背景色'),
    }, ['entries']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'operation-slot', componentVersion: '1.0.0', displayName: '运营位插槽', category: 'basic',
    orchestration: 'free', securityClass: 'navigation',
    propsSchema: propsSchemaOf({
      title: str(1, 40, '运营位标题'),
      subtitle: str(0, 60, '运营位子标题（可选）'),
      bgColor: str(0, 64, '卡片背景色'),
      link: str(0, 500, '点击跳转链接（可选）'),
      radius: num(0, 48, '卡片圆角（rpx）'),
    }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'notice-bar', componentVersion: '1.0.0', displayName: '公告条', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      text: str(1, 100, '公告文案'),
      icon: str(0, 32, '左侧图标（字形/emoji，默认喇叭）'),
      scrollable: desc(bool, '是否横向滚动播放（默认 false）'),
      bgColor: str(0, 64, '公告条背景色'),
      textColor: str(0, 64, '公告文字颜色'),
    }, ['text']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  // ===== 布局（可完全编排） =====
  {
    componentType: 'stack', componentVersion: '1.0.0', displayName: '纵向堆叠', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({ gap: num(0, 100), align: enumOf('start', 'center', 'end', 'stretch') }),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    supportsChildren: true,
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'row', componentVersion: '1.0.0', displayName: '横向排列', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      gap: num(0, 100), justify: enumOf('start', 'center', 'end', 'between'), wrap: bool,
    }),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    supportsChildren: true,
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'grid', componentVersion: '1.0.0', displayName: '网格', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({ columns: num(1, 6), gap: num(0, 100) }, ['columns']),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    supportsChildren: true,
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'card', componentVersion: '1.0.0', displayName: '卡片', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      headerTitle: str(0, 40), padded: bool,
    }),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportsChildren: true,
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'tabs', componentVersion: '1.0.0', displayName: '选项卡', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      items: desc({ type: 'array', maxItems: 6, items: obj({ key: str(1, 32, '条目唯一标识'), label: str(1, 12, '选项卡展示文案') }, 4) }, '选项卡条目列表'),
    }, ['items']),
    styleSchema: styleAllowing('backgroundColor', 'color', 'fontSize', 'margin', 'marginTop', 'marginBottom', 'left', 'top'), eventSchema: [{ event: 'tap' }],
    capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '选项卡不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  {
    componentType: 'collapse', componentVersion: '1.0.0', displayName: '折叠面板', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      title: str(1, 40), defaultOpen: bool,
    }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '折叠面板不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'swiper-banner', componentVersion: '1.0.0', displayName: '轮播 Banner', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      autoplay: desc(bool, '自动轮播'),
      intervalMs: num(1000, 10000, '切换间隔（毫秒）'),
      height: num(120, 600, '高度（rpx）'),
      slides: desc(
        { type: 'array', maxItems: 8, items: obj({ assetId: str(1, 64, '素材库资源 ID'), alt: str(0, 120, '无障碍描述/加载失败提示') }, 4) },
        '轮播图条目列表，最多 8 张',
      ),
    }),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '轮播暂时无法显示' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  {
    componentType: 'banner-carousel', componentVersion: '1.0.0', displayName: '轮播 Banner（URL 直出）', category: 'layout',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      images: desc(
        { type: 'array', maxItems: 8, items: obj({
          url: str(1, 500, '图片地址'),
          link: str(0, 500, '点击跳转链接（可选）'),
        }, 4) },
        '轮播图片列表，最多 8 张',
      ),
      height: num(120, 600, '高度（rpx）'),
      radius: num(0, 48, '圆角（rpx）'),
      autoPlay: desc(bool, '自动播放（默认 true）'),
      interval: num(1000, 10000, '自动播放间隔（毫秒）'),
      showDots: desc(bool, '是否显示底部指示点（默认 true）'),
    }, ['images']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '轮播暂时无法显示' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  // ===== 数据组件（可完全编排，数据面受白名单约束） =====
  {
    componentType: 'data-list', componentVersion: '1.0.0', displayName: '数据列表', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({
      itemLayout: enumOf('plain', 'card'), showDivider: bool,
      items: desc({ type: 'array', maxItems: 50, items: looseObj(32) }, '数据绑定写入的列表条目；键开放、单条最多 32 个字段'),
      titleSize: num(12, 60, '条目标题字号（rpx）'),
      titleColor: str(0, 64, '条目标题颜色'),
      titleWeight: num(400, 900, '条目标题字重（400-900）'),
      descriptionSize: num(12, 60, '条目描述字号（rpx）'),
      descriptionColor: str(0, 64, '条目描述颜色'),
      priceSize: num(12, 60, '条目价格字号（rpx）'),
      priceColor: str(0, 64, '条目价格颜色（如 token:warning）'),
      priceWeight: num(400, 900, '条目价格字重'),
      statusSize: num(12, 60, '条目状态/成色字号（rpx）'),
      statusColor: str(0, 64, '条目状态/成色颜色'),
      cardRadius: num(0, 48, '卡片圆角（rpx，card 布局）'),
      cardPadding: num(0, 60, '卡片内距（rpx，card 布局）'),
      cardBackground: str(0, 64, '卡片背景色'),
    }),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }],
    dataBindingSchema: { fieldMappingTargets: ['props.items'], states: DATA_STATES, pagination: 'cursor' },
    capabilities: [...INTERACTIVE, 'states'], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '列表暂时无法加载' }, owner: 'lowcode-platform', sizeBudgetKb: 8,
  },
  {
    componentType: 'data-card', componentVersion: '1.0.0', displayName: '数据卡片', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({ padded: bool, data: looseObj(32) }),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }],
    dataBindingSchema: { fieldMappingTargets: ['props.data'], states: DATA_STATES },
    capabilities: [...INTERACTIVE, 'states'], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '卡片暂时无法加载' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  {
    componentType: 'empty-state', componentVersion: '1.0.0', displayName: '空态', category: 'data',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({ title: str(1, 30), description: str(0, 120) }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'loading-state', componentVersion: '1.0.0', displayName: '加载态', category: 'data',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({ text: str(0, 30) }),
    styleSchema: styleAllowing('height', 'margin', 'marginTop', 'marginBottom', 'color', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'error-state', componentVersion: '1.0.0', displayName: '错误态', category: 'data',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({ title: str(1, 30), retryable: bool }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'load-more', componentVersion: '1.0.0', displayName: '加载更多', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({ text: str(0, 20), exhaustedText: str(0, 20), state: str(0, 20) }),
    styleSchema: styleAllowing('height', 'margin', 'marginTop', 'marginBottom', 'color', 'fontSize', 'left', 'top'), eventSchema: [{ event: 'tap' }],
    dataBindingSchema: { fieldMappingTargets: ['props.state'], states: ['loading'] },
    capabilities: [...INTERACTIVE], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  // ===== 受控业务组件（只暴露注册动作与受限数据） =====
  {
    componentType: 'activity-entry', componentVersion: '1.0.0', displayName: '活动入口', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      title: str(1, 40), coverAssetId: str(1, 64), entryActionKey: str(1, 64),
    }, ['title', 'entryActionKey']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '活动入口不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 5,
  },
  {
    componentType: 'activity-countdown', componentVersion: '1.0.0', displayName: '活动倒计时', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({ endsAt: str(1, 64), prefixText: str(0, 20) }, ['endsAt']),
    styleSchema: styleAllowing('color', 'fontSize', 'margin', 'marginTop', 'marginBottom', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    dataBindingSchema: { fieldMappingTargets: ['props.endsAt'], states: ['loading', 'error'] },
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'signup-entry', componentVersion: '1.0.0', displayName: '报名入口', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      label: str(1, 20), signupActionKey: str(1, 64), requireVerified: bool,
    }, ['label', 'signupActionKey']),
    styleSchema: styleAllowing('width', 'height', 'margin', 'marginTop', 'marginBottom', 'borderRadius', 'backgroundColor', 'left', 'top'), eventSchema: [{ event: 'tap' }],
    capabilities: [...INTERACTIVE], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '报名入口不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 5,
  },
  {
    componentType: 'product-info', componentVersion: '1.0.0', displayName: '商品信息', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      title: str(1, 120), sellingPoints: strArray(6, 1, 60),
      showSellingPoints: bool, titleLines: num(1, 3),
      titleSize: num(12, 64, '标题字号（rpx）'), titleColor: str(0, 64, '标题颜色'),
    }, ['title']),
    styleSchema: BASIC_STYLE, eventSchema: [],
    dataBindingSchema: { fieldMappingTargets: ['props.title', 'props.sellingPoints'], states: DATA_STATES },
    capabilities: [...STATIC, 'states'], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '商品信息暂时无法显示' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  {
    componentType: 'product-gallery', componentVersion: '1.0.0', displayName: '商品图集', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      showThumbs: desc(bool, '显示缩略图栏'),
      autoplay: desc(bool, '自动轮播'),
      images: desc(
        { type: 'array', maxItems: 9, items: obj({ assetId: str(1, 64, '素材库资源 ID'), alt: str(0, 120, '无障碍描述/加载失败提示') }, 4) },
        '商品图集，最多 9 张',
      ),
    }),
    styleSchema: styleAllowing('height', 'margin', 'marginTop', 'marginBottom', 'borderRadius', 'left', 'top'),
    dataBindingSchema: { fieldMappingTargets: ['props.images'], states: DATA_STATES },
    eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE, 'states'],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '图集暂时无法显示' }, owner: 'lowcode-platform', sizeBudgetKb: 6,
  },
  {
    componentType: 'product-purchase-entry', componentVersion: '1.0.0', displayName: '原生购买入口', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      purchaseActionKey: str(1, 64), label: str(1, 10),
    }, ['purchaseActionKey', 'label']),
    styleSchema: styleAllowing('height', 'borderRadius', 'margin', 'marginTop', 'marginBottom', 'backgroundColor', 'left', 'top'), eventSchema: [{ event: 'tap' }],
    capabilities: [...INTERACTIVE], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '购买入口不可用' }, owner: 'lowcode-platform', sizeBudgetKb: 5,
  },
  {
    componentType: 'login-gate', componentVersion: '1.0.0', displayName: '登录闸门', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      hint: str(0, 60), gateActionKey: str(1, 64),
    }, ['gateActionKey']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '需要登录后查看' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'native-order-status', componentVersion: '1.0.0', displayName: '原生订单状态', category: 'business',
    orchestration: 'controlled', securityClass: 'business',
    propsSchema: propsSchemaOf({
      showTimeline: desc(bool, '展示状态时间线'),
      statusLabel: str(0, 60, '状态文案覆盖'),
      timeline: desc({ type: 'array', maxItems: 10, items: looseObj(8) }, '数据绑定写入的状态时间线；键开放、单条最多 8 个字段'),
    }),
    styleSchema: BASIC_STYLE, eventSchema: [],
    dataBindingSchema: { fieldMappingTargets: ['props.statusLabel', 'props.timeline'], states: ['loading', 'error'] },
    capabilities: [...STATIC, 'states'], supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'placeholder', message: '订单状态以原生页面为准' }, owner: 'lowcode-platform', sizeBudgetKb: 5,
  },
  // ===== 业务展示族（3.4：纯展示组件，无后端动作；样式配置项丰富） =====
  {
    componentType: 'post-card', componentVersion: '1.0.0', displayName: '帖子卡片', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({
      authorName: str(1, 40, '作者昵称'),
      authorAvatar: str(0, 500, '头像 URL（可选）'),
      content: str(0, 2000, '正文内容'),
      imageUrl: str(0, 500, '图片 URL（可选）'),
      time: str(0, 40, '发布时间文案'),
      likeCount: num(0, 9999999, '点赞数'),
      commentCount: num(0, 9999999, '评论数'),
      avatarSize: num(32, 200, '头像大小（rpx）'),
      avatarRadius: num(0, 50, '头像圆角（%，0=方，50=圆）'),
      nameSize: num(20, 48, '昵称字号（rpx）'),
      nameColor: str(0, 64, '昵称颜色'),
      contentSize: num(20, 48, '正文字号（rpx）'),
      contentLineHeight: num(1, 3, '正文行高（倍数）'),
      contentColor: str(0, 64, '正文颜色'),
      imageRadius: num(0, 48, '图片圆角（rpx）'),
      bgColor: str(0, 64, '卡片背景色'),
      padding: num(0, 80, '卡片内边距（rpx）'),
    }, ['authorName']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 5,
  },
  {
    componentType: 'order-card', componentVersion: '1.0.0', displayName: '订单卡片', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({
      orderNo: str(1, 64, '订单号'),
      status: str(1, 20, '状态文案'),
      productTitle: str(1, 120, '商品标题'),
      price: num(0, 9999999, '价格（元）'),
      statusColor: str(0, 64, '状态文字颜色'),
      statusBgColor: str(0, 64, '状态标签背景色'),
      statusRadius: num(0, 48, '状态标签圆角（rpx）'),
      priceColor: str(0, 64, '价格颜色'),
      priceSize: num(20, 80, '价格字号（rpx）'),
      bgColor: str(0, 64, '卡片背景色'),
      padding: num(0, 80, '卡片内边距（rpx）'),
    }, ['orderNo', 'status', 'productTitle', 'price']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'user-card', componentVersion: '1.0.0', displayName: '用户卡片', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({
      name: str(1, 40, '用户昵称'),
      avatar: str(0, 500, '头像 URL（可选）'),
      bio: str(0, 200, '个人简介'),
      isVerified: desc(bool, '是否认证'),
      followStatus: str(0, 12, '关注按钮文案（关注/已关注/私信等）'),
      avatarSize: num(40, 200, '头像大小（rpx）'),
      avatarBorder: str(0, 120, '头像边框（CSS border）'),
      nameSize: num(20, 48, '昵称字号（rpx）'),
      nameColor: str(0, 64, '昵称颜色'),
      bioColor: str(0, 64, '简介颜色'),
      bioSize: num(20, 36, '简介字号（rpx）'),
      buttonBgColor: str(0, 64, '按钮背景色'),
      buttonTextColor: str(0, 64, '按钮文字颜色'),
      bgColor: str(0, 64, '卡片背景色'),
      padding: num(0, 80, '卡片内边距（rpx）'),
    }, ['name']),
    styleSchema: BASIC_STYLE, eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 4,
  },
  {
    componentType: 'topic-chip', componentVersion: '1.0.0', displayName: '话题标签', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      name: str(1, 40, '话题名'),
      count: num(0, 9999999, '内容数（可选）'),
      bgColor: str(0, 64, '背景色'),
      textColor: str(0, 64, '文字颜色'),
      radius: num(0, 48, '圆角（rpx）'),
      padding: num(0, 40, '横向内边距（rpx）'),
      fontSize: num(18, 40, '字号（rpx）'),
    }, ['name']),
    styleSchema: styleAllowing('margin', 'opacity', 'left', 'top'), eventSchema: [{ event: 'tap' }], capabilities: [...INTERACTIVE],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'stats-row', componentVersion: '1.0.0', displayName: '数据统计行', category: 'data',
    orchestration: 'free', securityClass: 'data',
    propsSchema: propsSchemaOf({
      stats: desc({ type: 'array', maxItems: 6, items: obj({ value: str(0, 32, '统计值'), label: str(0, 20, '标签') }, 4) }, '统计项列表，最多 6 个'),
      layout: desc(enumOf('horizontal', 'vertical'), '布局方向（默认横向）'),
      valueSize: num(20, 80, '数字字号（rpx）'),
      valueColor: str(0, 64, '数字颜色'),
      valueWeight: num(100, 900, '数字字重'),
      labelColor: str(0, 64, '标签颜色'),
      labelSize: num(18, 36, '标签字号（rpx）'),
      bgColor: str(0, 64, '容器背景色'),
      padding: num(0, 80, '容器内边距（rpx）'),
    }),
    styleSchema: BASIC_STYLE, eventSchema: [], capabilities: [...STATIC],
    dataBindingSchema: { fieldMappingTargets: ['props.stats'], states: ['loading', 'empty', 'error'] },
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 3,
  },
  {
    componentType: 'price-tag', componentVersion: '1.0.0', displayName: '价格标签', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      price: num(0, 9999999, '当前价格（元）'),
      originalPrice: num(0, 9999999, '划线原价（元，可选）'),
      unit: str(0, 12, '单位（如 斤/份/月）'),
      priceColor: str(0, 64, '价格颜色'),
      priceSize: num(24, 120, '价格字号（rpx）'),
      priceWeight: num(100, 900, '价格字重'),
      originalPriceColor: str(0, 64, '划线价颜色'),
      bgColor: str(0, 64, '背景色'),
      radius: num(0, 48, '圆角（rpx）'),
    }, ['price']),
    styleSchema: styleAllowing('margin', 'marginTop', 'marginBottom', 'color', 'fontSize', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
  {
    componentType: 'status-pill', componentVersion: '1.0.0', displayName: '状态胶囊', category: 'basic',
    orchestration: 'free', securityClass: 'content',
    propsSchema: propsSchemaOf({
      text: str(1, 20, '状态文字'),
      tone: desc(enumOf('success', 'warning', 'danger', 'info', 'neutral'), '语义色（默认 neutral）'),
      bgColor: str(0, 64, '背景色'),
      textColor: str(0, 64, '文字颜色'),
      radius: num(0, 48, '圆角（rpx）'),
      fontSize: num(18, 36, '字号（rpx）'),
      padding: num(0, 40, '横向内边距（rpx）'),
    }, ['text']),
    styleSchema: styleAllowing('margin', 'opacity', 'left', 'top'), eventSchema: [], capabilities: [...STATIC],
    supportedTargets: ['h5', 'mini-program'], minRuntimeVersion: '1.0.0',
    fallback: { mode: 'hidden' }, owner: 'lowcode-platform', sizeBudgetKb: 2,
  },
]

// ---------- 组件解析 ----------

export type ComponentResolution =
  | { status: 'ok'; manifest: LowcodeComponentManifest }
  | { status: 'unknown-type' }
  | { status: 'version-incompatible'; registeredVersion: string }

function parseSemver(version: string): [number, number, number] {
  const [major, minor, patch] = version.split('.').map((n) => Number.parseInt(n, 10))
  return [major, minor, patch]
}

/**
 * 版本兼容规则：主版本必须一致；请求版本 ≤ 注册表版本（注册表只增不破）。
 * 请求 1.2.0 / 注册表 1.3.0 → ok；请求 1.4.0 / 注册表 1.3.0 → incompatible。
 */
export function resolveComponent(
  componentType: string,
  componentVersion?: string,
  registry: readonly LowcodeComponentManifest[] = LOWCODE_COMPONENTS,
): ComponentResolution {
  const manifest = registry.find((m) => m.componentType === componentType)
  if (!manifest) return { status: 'unknown-type' }
  if (componentVersion === undefined) return { status: 'ok', manifest }
  const [rMaj, rMin, rPat] = parseSemver(manifest.componentVersion)
  const [qMaj, qMin, qPat] = parseSemver(componentVersion)
  if (rMaj !== qMaj || rMin < qMin || (rMin === qMin && rPat < qPat)) {
    return { status: 'version-incompatible', registeredVersion: manifest.componentVersion }
  }
  return { status: 'ok', manifest }
}

// ---------- Schema × 注册表交叉校验（发布前阻断的执行器） ----------

export interface LowcodeRegistryCheck {
  /** 阻断发布的问题。 */
  blocking: LowcodeSchemaIssue[]
  /** 不阻断但必须可见的降级（某端将按 manifest fallback 渲染）。 */
  advisories: LowcodeSchemaIssue[]
}

function bindingTargetAllowed(manifest: LowcodeComponentManifest, to: string): boolean {
  const schema = manifest.dataBindingSchema
  if (!schema) return false
  return schema.fieldMappingTargets.some((t) => to === t || to.startsWith(`${t}.`))
}

export function checkSchemaAgainstRegistry(
  schema: LowcodePageSchemaV3,
  registry: readonly LowcodeComponentManifest[] = LOWCODE_COMPONENTS,
): LowcodeRegistryCheck {
  const blocking: LowcodeSchemaIssue[] = []
  const advisories: LowcodeSchemaIssue[] = []
  const nodeById = new Map<string, LowcodeComponentNodeView>()

  interface LowcodeComponentNodeView {
    componentType: string
    componentVersion?: string
    props?: Record<string, unknown>
    style?: Record<string, unknown>
    events?: readonly { event: string; actionId: string }[]
    nodes?: readonly unknown[]
  }

  const checkOne = (node: unknown, p: string): void => {
    const view = node as unknown as LowcodeComponentNodeView
    if (typeof view.componentType === 'string') nodeById.set(String((node as { id: unknown }).id), view)
    const resolution = resolveComponent(view.componentType, view.componentVersion, registry)
    if (resolution.status === 'unknown-type') {
      blocking.push({ code: 'COMPONENT_NOT_REGISTERED', path: `${p}.componentType`, message: `组件 "${String(view.componentType)}" 未在注册表登记`, messageKey: 'validationMsgs.componentNotRegistered', messageParams: { type: String(view.componentType) }})
      return
    }
    if (resolution.status === 'version-incompatible') {
      blocking.push({ code: 'COMPONENT_VERSION_INCOMPATIBLE', path: `${p}.componentVersion`, message: `请求 ${String(view.componentVersion)} 与注册表 ${resolution.registeredVersion} 不兼容（主版本一致且注册表 ≥ 请求）`, messageKey: 'validationMsgs.componentVersionIncompatible', messageParams: { requested: String(view.componentVersion), registered: resolution.registeredVersion }})
      return
    }
    const manifest = resolution.manifest
    for (const target of schema.target ?? []) {
      if (!manifest.supportedTargets.includes(target)) {
        if (manifest.securityClass === 'business') {
          blocking.push({ code: 'COMPONENT_TARGET_UNSUPPORTED', path: `${p}`, message: `业务组件 "${manifest.componentType}" 不支持端 ${target}，且不允许以 fallback 顶替业务入口`, messageKey: 'validationMsgs.componentTargetUnsupported', messageParams: { type: manifest.componentType, target }})
        } else {
          advisories.push({ code: 'COMPONENT_TARGET_FALLBACK', path: `${p}`, message: `组件 "${manifest.componentType}" 在端 ${target} 将按 fallback（${manifest.fallback.mode}）渲染`, messageKey: 'validationMsgs.componentTargetFallback', messageParams: { type: manifest.componentType, target, mode: manifest.fallback.mode }})
        }
      }
    }
    for (const [ei, event] of (view.events ?? []).entries()) {
      if (!manifest.eventSchema.some((e) => e.event === event.event)) {
        blocking.push({ code: 'EVENT_NOT_ALLOWED', path: `${p}.events[${ei}]`, message: `组件 "${manifest.componentType}" 未声明事件 ${event.event}`, messageKey: 'validationMsgs.eventNotAllowed', messageParams: { type: manifest.componentType, event: event.event }})
      }
    }
    const propsIssues: LowcodeSchemaIssue[] = []
    if (view.props !== undefined) {
      validateAgainstLowcodeJsonSchema(view.props, manifest.propsSchema, `${p}.props`, propsIssues)
    }
    blocking.push(...propsIssues)
    const styleIssues: LowcodeSchemaIssue[] = []
    if (view.style !== undefined) {
      validateAgainstLowcodeJsonSchema(view.style, manifest.styleSchema, `${p}.style`, styleIssues, 'COMPONENT_STYLE_INVALID')
    }
    blocking.push(...styleIssues)
    // 3.1 children：只有声明 supportsChildren 的容器类组件可携带子节点；放行后递归校验子树
    if (view.nodes !== undefined && (!Array.isArray(view.nodes) || view.nodes.length > 0 || manifest.supportsChildren === true)) {
      if (manifest.supportsChildren !== true) {
        blocking.push({ code: 'COMPONENT_CHILDREN_FORBIDDEN', path: `${p}.nodes`, message: `组件 "${manifest.componentType}" 不支持子节点（nodes 仅容器类组件可携带）`, messageKey: 'validationMsgs.childrenForbidden', messageParams: { type: manifest.componentType }})
        return
      }
      for (const [ci, child] of (view.nodes as readonly unknown[]).entries()) {
        checkOne(child, `${p}.nodes[${ci}]`)
      }
    }
  }

  for (const [ri, region] of (schema.regions ?? []).entries()) {
    for (const [ni, node] of (region.nodes ?? []).entries()) {
      checkOne(node, `regions[${ri}].nodes[${ni}]`)
    }
  }

  for (const [bi, binding] of (schema.dataBindings ?? []).entries()) {
    const p = `dataBindings[${bi}]`
    const node = nodeById.get(String(binding.targetNodeId))
    if (!node) continue // 引用完整性由 validateLowcodePageSchema 负责
    const resolution = resolveComponent(node.componentType, undefined, registry)
    if (resolution.status !== 'ok') continue
    const manifest = resolution.manifest
    if (!manifest.dataBindingSchema) {
      blocking.push({ code: 'DATA_BINDING_NOT_ALLOWED', path: `${p}`, message: `组件 "${manifest.componentType}" 未声明数据绑定能力`, messageKey: 'validationMsgs.dataBindingNotAllowed', messageParams: { type: manifest.componentType }})
      continue
    }
    for (const [mi, mapping] of ((binding.fieldMapping ?? []) as readonly { from: string; to: string }[]).entries()) {
      if (!bindingTargetAllowed(manifest, String(mapping.to))) {
        blocking.push({ code: 'DATA_BINDING_TARGET_INVALID', path: `${p}.fieldMapping[${mi}].to`, message: `写入目标 "${String(mapping.to)}" 不在组件声明的绑定面 [${manifest.dataBindingSchema.fieldMappingTargets.join(', ')}] 内`, messageKey: 'validationMsgs.dataBindingTargetInvalid', messageParams: { target: String(mapping.to), targets: manifest.dataBindingSchema.fieldMappingTargets.join(', ') }})
      }
    }
  }

  return { blocking, advisories }
}
