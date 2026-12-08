/**
 * Lowcode Page Schema v3 可执行校验器（阶段一冻结件）。
 *
 * 与 openapi.yaml 的 Lowcode* schema 一一对应：
 *  - 本文件负责运行时/编辑器/契约测试共用的语义校验（引用完整性、按 actionType 的
 *    必填/禁用字段、节点与体积上限、危险内容深扫）；
 *  - openapi.yaml 负责形状与生成类型；两侧约束不得分叉，契约测试
 *    tests/page-schema-v3.spec.ts 中的同步用例守卫这一点。
 *
 * 红线（永不放宽）：任意脚本、任意 SQL、任意 URL 接口、任意租户覆盖不得进入 Schema。
 */
import type { components } from '../../generated/typescript/schema'
import { LOWCODE_STYLE_FIELDS, LOWCODE_STYLE_KEYS } from './style-spec'
import { LOWCODE_I18N_KEY_RE } from './i18n-key-spec'
import { findSettingsOperation } from './settings-operations'

export type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface LowcodeSchemaIssue {
  code: string
  path: string
  /** 中文原文（源语言基准 + 键缺失时的兜底）；界面显示优先走 messageKey。 */
  message: string
  /** 界面文案的 i18n 键（相对 admin.v2.pageEditor），键缺失时回退 message。 */
  messageKey?: string
  /** messageKey 对应译文的插值参数；与 §9 操作结果的 code/params 同口径。 */
  messageParams?: Record<string, unknown>
}

export type LowcodeSchemaValidation =
  | { ok: true; value: LowcodePageSchemaV3 }
  | { ok: false; issues: LowcodeSchemaIssue[] }

export const LOWCODE_SCHEMA_VERSION = '3.0'
/** 兼容解析器集合：3.1 = 容器节点（nodes 递归）；3.2 = 容器自由坐标定位（direction:absolute + style.left/top）。 */
export const LOWCODE_SCHEMA_VERSIONS: readonly string[] = ['3.0', '3.1', '3.2']
/** schemaVersion 升级判据：文档中出现任一小版本独有能力时必须升到对应版本（见 upgradeSchemaVersion）。 */
export const LOWCODE_SCHEMA_LATEST = '3.2'

export const LOWCODE_SCHEMA_LIMITS = {
  MAX_REGIONS: 30,
  MAX_NODES_PER_REGION: 100,
  MAX_NODES_TOTAL: 1000,
  MAX_NODES_TOTAL_HARD: 1000,
  MAX_ACTIONS: 64,
  MAX_DATA_BINDINGS: 32,
  MAX_EVENTS_PER_NODE: 8,
  MAX_FIELD_MAPPINGS: 16,
  MAX_PARAMS: 16,
  MAX_PROPS_PER_NODE: 32,
  /** 序列化字节上限：1000 节点带 9 个常规样式键实测 343,582 字节；原 256KB 会让“1000 节点”在发布层失效。 */
  MAX_SCHEMA_BYTES: 524288,
  /** 容器 nodes 嵌套层数上限：region 直属节点为第 1 层，容器子节点逐层 +1。 */
  MAX_NODE_DEPTH: 4,
} as const

/** 与 src/index.ts 的 FORBIDDEN_TENANT_FIELDS 同源并额外覆盖 tenantId：页面参数不得触碰租户上下文。 */
export const FORBIDDEN_PARAM_NAMES: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']

const DANGEROUS_SUBSTRINGS: readonly string[] = ['javascript:', 'vbscript:', 'data:text/html', '<script']

const ID_RE = /^[a-z0-9][a-z0-9-]{0,63}$/
const COMPONENT_TYPE_RE = /^[a-z][a-z0-9-]{0,63}$/
const SEMVER_RE = /^\d+\.\d+\.\d+$/
const ROUTE_RE = /^\/[a-zA-Z0-9/_-]*$/
// The low-code mini-program host carries pageKey in the registered query string.
const MINI_PROGRAM_ROUTE_RE = /^\/[a-zA-Z0-9/_-]*(?:\?[a-zA-Z0-9_-]+=[a-zA-Z0-9._~-]+(?:&[a-zA-Z0-9_-]+=[a-zA-Z0-9._~-]+)*)?$/
const EXTERNAL_URL_RE = /^https:\/\/[a-zA-Z0-9.-]+(:\d{2,5})?(\/[a-zA-Z0-9./_?&=%-]*)?$/
const COLOR_RE = /^(#[0-9a-fA-F]{3}|#[0-9a-fA-F]{6}|#[0-9a-fA-F]{8}|token:[a-z0-9][a-z0-9-]{0,39})$/
const THEME_REF_RE = /^theme-[a-z0-9][a-z0-9-]{0,62}$/
const RELEASE_ID_RE = /^rel_[a-zA-Z0-9][a-zA-Z0-9_-]{0,60}$/
const SOURCE_ID_RE = /^ds-[a-z0-9][a-z0-9-]{0,62}$/
const FIELD_PATH_RE = /^[a-zA-Z0-9_][a-zA-Z0-9_.]{0,63}$/
/** 循环条目字段路径：只允许 `$item.` + 受限字段路径，供循环子树内的 visibleWhen 使用。 */
const ITEM_FIELD_PATH_RE = /^\$item\.[a-zA-Z0-9_][a-zA-Z0-9_.]{0,56}$/
const NATIVE_ACTION_RE = /^[a-z0-9]+(:[a-z0-9-]+){1,4}$/
const EVENT_KEY_RE = /^[a-z0-9_.-]{1,64}$/
const PHONE_RE = /^[0-9+()-]{5,20}$/
const STYLE_STRING_RE = /^[a-zA-Z0-9 .%_-]{1,40}$/
/**
 * boxShadow 需要 rgba()/十六进制与逗号分隔的多层阴影，不能套用 STYLE_STRING_RE。
 * 与 Java 端 `LowcodeSchemaPrecheck.BOX_SHADOW` 必须逐字同形：此前 TS 无长度上限、
 * Java 走 `[a-zA-Z0-9 .%_-]{1,40}` 把括号/逗号/`#` 全拒掉，编辑器能存、存草稿即 400
 * （2026-11-28 审查 P1-4）。仍排除 `;` `{` `}` `/` `<` `>`，不留 CSS 注入面。
 */
const BOX_SHADOW_RE = /^[a-zA-Z0-9 ,.#%()_-]{1,120}$/

const ROOT_FIELDS: readonly string[] = [
  'schemaVersion', 'pageKey', 'releaseId', 'target', 'pageMeta', 'themeRef',
  'regions', 'actions', 'dataBindings', 'compatibility', 'fallback', 'releaseMeta',
]
/**
 * 页面背景色/导航栏配色的专用形态：**只收 #RRGGBB**。
 *
 * 不复用节点样式用的 COLOR_RE——那个允许 3/8 位与 `token:` 引用。页面级颜色是端侧直接
 * 写进根容器与导航栏 API 的，`token:` 在这里没有解析上下文（主题表由 themeRef 决定，
 * 再让背景引用 token 会形成"主题引用主题"的环）；3/8 位则会让小程序导航栏 API 与
 * H5 meta 行为分叉。收窄到 6 位是最小共同集。
 */
const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/
/** 素材 ID = UUIDv7（与 openapi 的 UuidV7 同源，分享图引用它）。 */
const UUID_V7_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const PAGE_META_FIELDS: readonly string[] = ['title', 'titleI18nKey', 'route', 'templateKey', 'pageBackground', 'navigation', 'share']
const NAVIGATION_FIELDS: readonly string[] = ['style', 'title', 'titleI18nKey', 'backgroundColor', 'textColor']
const SHARE_FIELDS: readonly string[] = ['title', 'titleI18nKey', 'description', 'imageAssetId']
const ROUTE_FIELDS: readonly string[] = ['h5', 'miniProgram']
const REGION_FIELDS: readonly string[] = ['id', 'layout', 'nodes']
const LAYOUT_FIELDS: readonly string[] = ['type', 'gap', 'columns']
const NODE_FIELDS: readonly string[] = ['id', 'componentType', 'componentVersion', 'props', 'style', 'events', 'visibleWhen', 'nodes']
/**
 * 交易关键组件：报名/购买/登录/订单状态这些原生业务入口。
 * 一旦被 visibleWhen 条件隐藏，页面会「校验通过、线上入口却消失」——用户看得见页面报不了名、
 * 下不了单，是 fail-open 的静默业务损失（与服务端 LowcodeSchemaPrecheck 逐字同步：两侧同判据）。
 * 这些组件禁止携带 visibleWhen，必须始终可见；普通展示组件不受此限。
 */
export const TRANSACTION_CRITICAL_COMPONENT_TYPES: readonly string[] = [
  'signup-entry', 'product-purchase-entry', 'login-gate', 'native-order-status',
]

/**
 * 交易入口 → 页面身份来源。
 *
 * 入口「报的是哪个活动 / 哪件商品」完全由该来源决定。取数失败时入口若仍然武装，用户点下去
 * 看似发起报名/购买，身份却根本没取到；同页主体展示位还在放模板占位（写死的倒计时时间戳、
 * 「商品标题（点击编辑）」）。这是 fail-open 的静默业务损失——对标美团/闲鱼：详情接口失败时
 * CTA 必须是不可用态，而不是一个还能点的假按钮。
 *
 * 边界（勿扩大化）：来源未在本页绑定的入口视为「静态入口」（如首页的快捷购买位，作者自带领路
 * 参数），保持武装；推荐位等装饰来源失败也不得连带关闭报名/购买入口。故降级条件同时要求
 * 「已绑定」与「取数失败」两者成立。
 *
 * 取值必须在数据源白名单登记：由 tests/data-source-registry.spec.ts 交叉校验，避免写错一个
 * sourceId 就静默失效（fail-open 的老毛病）。
 */
export const TRANSACTION_ENTRY_IDENTITY_SOURCES: Readonly<Record<string, string>> = {
  'signup-entry': 'ds-activity-detail',
  'product-purchase-entry': 'ds-product-summary',
}

/** 页面身份来源集合（上表取值去重）：失败时入口与其绑定目标一起降级为不可用态。 */
export const PAGE_IDENTITY_SOURCES: ReadonlySet<string> = new Set(Object.values(TRANSACTION_ENTRY_IDENTITY_SOURCES))

// 样式键的拒绝清单取自 style-spec（唯一出处）：加一枚样式键只改那张表，
// 校验器、注册表 allowlist、编辑器面板三侧同时跟着动。
const STYLE_FIELDS: readonly string[] = LOWCODE_STYLE_KEYS
const LENGTH_FIELDS: readonly string[] = ['value', 'unit']
const CONDITION_FIELDS: readonly string[] = ['fieldPath', 'operator', 'value', 'onMissing']
const EVENT_FIELDS: readonly string[] = ['event', 'actionId']
const ACTION_FIELDS: readonly string[] = ['id', 'actionType', 'config']
const ACTION_CONFIG_FIELDS: readonly string[] = [
  'target', 'pageKey', 'route', 'externalUrl', 'params', 'continueActionId',
  'title', 'content', 'text', 'phoneNumber', 'eventKey', 'nativeActionKey', 'fieldMapping', 'operationKey',
]
const PARAM_VALUE_FIELDS: readonly string[] = ['type', 'value']
const PARAM_VALUE_TYPES: readonly string[] = ['literal', 'item', 'route']
const BINDING_FIELDS: readonly string[] = ['sourceId', 'targetNodeId', 'fieldMapping']
const MAPPING_FIELDS: readonly string[] = ['from', 'to']
const COMPATIBILITY_FIELDS: readonly string[] = ['minSupportedVersion', 'supportedTargets', 'maxNodes', 'maxSchemaBytes']
const FALLBACK_FIELDS: readonly string[] = ['mode', 'message']
const RELEASE_META_FIELDS: readonly string[] = ['createdBy', 'createdAt']

/** 动作类型白名单；action-registry（编辑器表单派生源）与本清单由契约测试钉住同步。 */
export const ACTION_TYPES: readonly string[] = [
  'navigate', 'back', 'login-gate', 'open-modal', 'copy-text', 'call-phone', 'share', 'track-event', 'native-business-action',
  'form-submit',
  'settings-save',
]

export interface ActionRule {
  required: readonly string[]
  allowed: readonly string[]
}

export const ACTION_RULES: Record<string, ActionRule> = {
  navigate: { required: ['target'], allowed: ['target', 'pageKey', 'route', 'externalUrl', 'params'] },
  back: { required: [], allowed: [] },
  'login-gate': { required: ['continueActionId'], allowed: ['continueActionId'] },
  'open-modal': { required: [], allowed: ['title', 'content'] },
  'copy-text': { required: ['text'], allowed: ['text'] },
  'call-phone': { required: ['phoneNumber'], allowed: ['phoneNumber'] },
  share: { required: [], allowed: ['title'] },
  'track-event': { required: ['eventKey'], allowed: ['eventKey', 'params'] },
  'native-business-action': { required: ['nativeActionKey'], allowed: ['nativeActionKey', 'params'] },
  'form-submit': { required: ['nativeActionKey', 'fieldMapping'], allowed: ['nativeActionKey', 'fieldMapping'] },
  'settings-save': { required: ['operationKey'], allowed: ['operationKey'] },
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function rejectUnknownFields(
  value: Record<string, unknown>,
  allowed: readonly string[],
  path: string,
  issues: LowcodeSchemaIssue[],
): void {
  for (const key of Object.keys(value)) {
    if (!allowed.includes(key)) {
      issues.push({
        code: 'UNKNOWN_FIELD',
        path: path ? `${path}.${key}` : key,
        message: `字段 "${key}" 不在 Page Schema v3 白名单内`,
      })
    }
  }
}

function fail(
  issues: LowcodeSchemaIssue[],
  code: string,
  path: string,
  message: string,
  messageKey?: string,
  messageParams?: Record<string, unknown>,
): boolean {
  issues.push(
    messageKey === undefined
      ? { code, path, message }
      : { code, path, message, messageKey, ...(messageParams ? { messageParams } : {}) },
  )
  return false
}

/**
 * 页面级外观校验（pageBackground / navigation / share）。
 *
 * 抽成独立函数的原因：三者都是"页面外壳"配置，规则各自成组，塞进 validateLowcodePageSchema
 * 的主干会把 600 行函数继续撑大；同时它们共享同一套颜色形态约束，集中在这里便于一眼核对
 * 与 openapi.yaml 的 LowcodePageNavigation / LowcodePageShare 是否分叉。
 */
function checkPageBackground(value: unknown, issues: LowcodeSchemaIssue[]): void {
  if (value === undefined) return
  if (typeof value !== 'string' || !HEX_COLOR_RE.test(value)) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.pageBackground', '页面背景色必须是 #RRGGBB', 'validationMsgs.pageBackgroundShape')
  }
}

/**
 * 页面外壳文案的语言键：与组件 props 的 `*I18nKey` 共用形态（`i18n-key-spec`）。
 * 空串等同于"未配置"，让编辑器 clearable 清空后能直接保存。
 */
function checkPageI18nKey(value: unknown, path: string, issues: LowcodeSchemaIssue[]): void {
  if (value === undefined) return
  if (typeof value !== 'string' || (value !== '' && !LOWCODE_I18N_KEY_RE.test(value))) {
    // 同一个 messageKey（validationMsgs.jsonSchemaI18nKeyInvalid）在组件属性侧（component-registry.ts）
    // 用的是「字段 "X" 必须是合法语言键」，与 zh-CN 语言包原文一致。这里原先写短句「语言键形态非法」，
    // 会让 check-validation-msgs 判"同键两套文案"，用户看到的提示也少了字段路径——统一到带字段名的那一句。
    fail(issues, 'PAGE_META_INVALID', path, `字段 "${path}" 必须是合法语言键`, 'validationMsgs.jsonSchemaI18nKeyInvalid', { field: path })
  }
}

function checkPageNavigation(value: unknown, issues: LowcodeSchemaIssue[]): void {
  if (value === undefined) return
  if (!isPlainObject(value)) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.navigation', 'navigation 必须是对象', 'validationMsgs.navigationObject')
    return
  }
  rejectUnknownFields(value, NAVIGATION_FIELDS, 'pageMeta.navigation', issues)
  // style 必填：没有它就无法判断"用平台导航栏"还是"用自定义配色"，端侧只能猜。
  if (value.style !== 'default' && value.style !== 'custom') {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.navigation.style', 'navigation.style 必须是 default 或 custom', 'validationMsgs.navigationStyle')
  }
  if (value.title !== undefined && (typeof value.title !== 'string' || value.title.length > 30)) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.navigation.title', '导航栏标题不超过 30 字符', 'validationMsgs.navigationTitle')
  }
  checkPageI18nKey(value.titleI18nKey, 'pageMeta.navigation.titleI18nKey', issues)
  if (value.backgroundColor !== undefined && (typeof value.backgroundColor !== 'string' || !HEX_COLOR_RE.test(value.backgroundColor))) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.navigation.backgroundColor', '导航栏背景色必须是 #RRGGBB', 'validationMsgs.navigationColorShape')
  }
  // 小程序 setNavigationBarColor 只接受纯黑/纯白：收窄在这里，运营侧就不可能选出运行时被拒的值。
  if (value.textColor !== undefined && value.textColor !== '#000000' && value.textColor !== '#ffffff') {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.navigation.textColor', '导航栏文字色只能是 #000000 或 #ffffff', 'validationMsgs.navigationTextColor')
  }
}

function checkPageShare(value: unknown, issues: LowcodeSchemaIssue[]): void {
  if (value === undefined) return
  if (!isPlainObject(value)) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.share', 'share 必须是对象', 'validationMsgs.shareObject')
    return
  }
  rejectUnknownFields(value, SHARE_FIELDS, 'pageMeta.share', issues)
  if (typeof value.title !== 'string' || value.title.length < 1 || value.title.length > 60) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.share.title', '分享标题必填且不超过 60 字符', 'validationMsgs.shareTitle')
  }
  checkPageI18nKey(value.titleI18nKey, 'pageMeta.share.titleI18nKey', issues)
  if (value.description !== undefined && (typeof value.description !== 'string' || value.description.length > 120)) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.share.description', '分享描述不超过 120 字符', 'validationMsgs.shareDescription')
  }
  if (value.imageAssetId !== undefined && (typeof value.imageAssetId !== 'string' || !UUID_V7_RE.test(value.imageAssetId))) {
    fail(issues, 'PAGE_META_INVALID', 'pageMeta.share.imageAssetId', '分享图必须是合法的素材 ID', 'validationMsgs.shareImage')
  }
}

/** UTF-8 字节数；不依赖 TextEncoder，保证 weapp/H5/Node 行为一致。 */
export function utf8ByteLength(text: string): number {
  let bytes = 0
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i)
    if (c < 0x80) bytes += 1
    else if (c < 0x800) bytes += 2
    else if (c >= 0xd800 && c <= 0xdbff && i + 1 < text.length && text.charCodeAt(i + 1) >= 0xdc00) {
      bytes += 4
      i++
    } else bytes += 3
  }
  return bytes
}

const CONTAINER_COMPONENT_TYPE = 'container'

/** 3.0 → 3.1 升级判据：文档中存在容器节点（3.1 独有能力）时 schemaVersion 必须为 3.1。 */
export function requiresSchema31(schema: LowcodePageSchemaV3): boolean {
  return (schema.regions ?? []).some((region) =>
    (region.nodes ?? []).some((node) => hasContainerDescendant(node)))
}

function hasContainerDescendant(node: { componentType?: unknown; nodes?: unknown }): boolean {
  if (node.componentType === CONTAINER_COMPONENT_TYPE) return true
  return (Array.isArray(node.nodes) ? node.nodes : []).some((child) =>
    hasContainerDescendant(child as { componentType?: unknown; nodes?: unknown }))
}

/** 3.2 升级判据：含 direction:absolute 容器或任一节点声明 style.left/top（3.2 独有能力）。 */
export function requiresSchema32(schema: LowcodePageSchemaV3): boolean {
  return (schema.regions ?? []).some((region) =>
    (region.nodes ?? []).some((node) => hasAbsoluteFeature(node)))
}

function hasAbsoluteFeature(node: { componentType?: unknown; props?: unknown; style?: unknown; nodes?: unknown }): boolean {
  const props = isPlainObject(node.props) ? node.props : {}
  if (node.componentType === CONTAINER_COMPONENT_TYPE && props['direction'] === 'absolute') return true
  const style = isPlainObject(node.style) ? node.style : {}
  if (style['left'] !== undefined || style['top'] !== undefined) return true
  return (Array.isArray(node.nodes) ? node.nodes : []).some((child) =>
    hasAbsoluteFeature(child as { componentType?: unknown; props?: unknown; style?: unknown; nodes?: unknown }))
}

/**
 * 保存前统一升版：逐级判定独有能力——含 3.2 特征升 3.2，否则含容器升 3.1，
 * 其余保持不变（纯 3.0 文档字节兼容）。
 */
export function upgradeSchemaVersion<T extends { schemaVersion: string }>(schema: T): T {
  if (schema.schemaVersion !== '3.2' && requiresSchema32(schema as unknown as LowcodePageSchemaV3)) {
    return { ...schema, schemaVersion: '3.2' }
  }
  if (schema.schemaVersion === '3.0' && requiresSchema31(schema as unknown as LowcodePageSchemaV3)) {
    return { ...schema, schemaVersion: '3.1' }
  }
  return schema
}

/** 全量字符串深扫：props 等开放字段也不允许出现危险协议/脚本注入形态。 */
function scanDangerousContent(value: unknown, path: string, issues: LowcodeSchemaIssue[]): void {
  if (typeof value === 'string') {
    const lower = value.toLowerCase()
    for (const needle of DANGEROUS_SUBSTRINGS) {
      if (lower.includes(needle)) {
        issues.push({
          code: 'DANGEROUS_CONTENT',
          path,
          message: `包含被禁止的内容 "${needle}"——任意代码/协议注入永不放行`,
        })
      }
    }
    return
  }
  if (Array.isArray(value)) {
    value.forEach((item, i) => scanDangerousContent(item, `${path}[${i}]`, issues))
    return
  }
  if (isPlainObject(value)) {
    for (const [key, item] of Object.entries(value)) {
      scanDangerousContent(item, path ? `${path}.${key}` : key, issues)
    }
  }
}

function checkLengthValue(value: unknown, path: string, issues: LowcodeSchemaIssue[]): boolean {
  if (!isPlainObject(value)) return fail(issues, 'STYLE_INVALID', path, '长度取值必须是 {value, unit} 对象', 'validationMsgs.styleValueShape')
  rejectUnknownFields(value, LENGTH_FIELDS, path, issues)
  let ok = true
  if (typeof value.value !== 'number' || !Number.isFinite(value.value)) {
    ok = fail(issues, 'STYLE_INVALID', `${path}.value`, '长度值必须是有限数字', 'validationMsgs.styleValueNumber')
  }
  if (value.unit !== 'rpx' && value.unit !== 'px' && value.unit !== 'percent') {
    ok = fail(issues, 'STYLE_INVALID', `${path}.unit`, '长度单位只允许 rpx/px/percent', 'validationMsgs.styleValueUnit')
  }
  return ok
}

function checkStyleValue(value: unknown, path: string, issues: LowcodeSchemaIssue[]): boolean {
  if (typeof value === 'number') {
    if (!Number.isFinite(value)) return fail(issues, 'STYLE_INVALID', path, '样式数值必须是有限数字', 'validationMsgs.styleNumberFinite')
    return true
  }
  if (typeof value === 'string') {
    if (!STYLE_STRING_RE.test(value)) return fail(issues, 'STYLE_INVALID', path, '样式字符串只允许字母/数字/空格/./%/_/-', 'validationMsgs.styleStringCharset')
    return true
  }
  return fail(issues, 'STYLE_INVALID', path, '样式取值必须是数字或受限字符串', 'validationMsgs.styleValueType')
}

/**
 * 样式校验按 style-spec 的 kind 分派。值域/枚举/键清单都来自那张表，本函数不再自带数字——
 * 原实现把 fontSize 8~96、fontWeight 三枚枚举这些规则写死在这里，而编辑器面板另抄了一份控件清单，
 * 抄漏的键就没有控件（padding/margin 还必须是 {value,unit} 结构体）。现在两侧读同一张表，
 * 边界探针在 tests/page-schema-v3.spec.ts 里逐 kind 钉住。
 */
function checkStyle(style: unknown, path: string, issues: LowcodeSchemaIssue[]): void {
  if (style === undefined) return
  if (!isPlainObject(style)) {
    fail(issues, 'STYLE_INVALID', path, 'style 必须是对象', 'validationMsgs.styleObject')
    return
  }
  rejectUnknownFields(style, STYLE_FIELDS, path, issues)
  for (const spec of LOWCODE_STYLE_FIELDS) {
    const value = style[spec.key]
    if (value === undefined) continue
    const at = `${path}.${spec.key}`
    switch (spec.kind) {
      case 'number': {
        const min = spec.minimum ?? 0
        const max = spec.maximum ?? 0
        if (typeof value !== 'number' || !Number.isFinite(value) || value < min || value > max) {
          fail(issues, 'STYLE_INVALID', at, `${spec.key} 必须是 ${min}~${max} 的数字`, 'validationMsgs.styleSpecRange', { key: spec.key, min, max })
        }
        break
      }
      case 'styleValue':
        checkStyleValue(value, at, issues)
        break
      case 'length':
        checkLengthValue(value, at, issues)
        break
      case 'color': {
        if (typeof value !== 'string' || !COLOR_RE.test(value)) {
          fail(issues, 'STYLE_INVALID', at, '颜色必须是 #RGB/#RRGGBB/#RRGGBBAA 或 token:xxx 引用', 'validationMsgs.styleColorFormat')
        }
        break
      }
      case 'enum': {
        const allowed = spec.enumValues ?? []
        if (typeof value !== 'string' || !allowed.includes(value)) {
          fail(issues, 'STYLE_INVALID', at, `${spec.key} 只允许 ${allowed.join('/')}`, 'validationMsgs.styleSpecEnum', { key: spec.key, allowed: allowed.join('/') })
        }
        break
      }
      case 'pattern': {
        if (typeof value !== 'string' || !BOX_SHADOW_RE.test(value)) {
          fail(issues, 'STYLE_INVALID', at, 'boxShadow 只允许受限字符集', 'validationMsgs.styleBoxShadow')
        }
        break
      }
    }
  }
}

function checkCondition(cond: unknown, path: string, issues: LowcodeSchemaIssue[], allowItemPath = false): boolean {
  if (!isPlainObject(cond)) return fail(issues, 'CONDITION_INVALID', path, 'visibleWhen 条件必须是对象或 null', 'validationMsgs.conditionObject')
  rejectUnknownFields(cond, CONDITION_FIELDS, path, issues)
  let ok = true
  const fieldPath = typeof cond.fieldPath === 'string' ? cond.fieldPath : ''
  const itemPath = fieldPath.startsWith('$item.')
  const outsideRepeat = itemPath && !allowItemPath
  if (!FIELD_PATH_RE.test(fieldPath) && !(allowItemPath && ITEM_FIELD_PATH_RE.test(fieldPath))) {
    // 两个分支各写一条 fail()：messageKey 必须是字面量，发布校验消息门禁才扫得到这两个站点
    // （写成 ternary 表达式时 check-validation-msgs 读不出键，会把 conditionFieldPath 判成死键，
    //  2026-11-28 实测）。消息与键必须成对，改文案要同时改四语言 validationMsgs。
    ok = outsideRepeat
      ? fail(issues, 'CONDITION_INVALID', `${path}.fieldPath`,
          'visibleWhen 的 $item. 字段只能出现在循环容器子树内', 'validationMsgs.conditionItemFieldOutsideRepeat')
      : fail(issues, 'CONDITION_INVALID', `${path}.fieldPath`,
          'fieldPath 必须是受限字段路径', 'validationMsgs.conditionFieldPath')
  }
  const operator = cond.operator
  if (cond.onMissing !== undefined && cond.onMissing !== 'show' && cond.onMissing !== 'hide') {
    ok = fail(issues, 'CONDITION_INVALID', `${path}.onMissing`, 'onMissing 只允许 show/hide', 'validationMsgs.conditionOnMissing')
  }
  if (operator === 'eq' || operator === 'ne') {
    if (cond.value === undefined) {
      ok = fail(issues, 'CONDITION_INVALID', `${path}.value`, 'eq/ne 必须提供 value', 'validationMsgs.conditionValueRequired')
    } else if (typeof cond.value !== 'string' && typeof cond.value !== 'number' && typeof cond.value !== 'boolean') {
      ok = fail(issues, 'CONDITION_INVALID', `${path}.value`, 'value 只允许 string/number/boolean', 'validationMsgs.conditionValueType')
    }
  } else if (operator === 'exists' || operator === 'not_exists') {
    if (cond.value !== undefined) {
      ok = fail(issues, 'CONDITION_INVALID', `${path}.value`, 'exists/not_exists 不允许携带 value', 'validationMsgs.conditionValueForbidden')
    }
  } else {
    ok = fail(issues, 'CONDITION_INVALID', `${path}.operator`, 'operator 只允许 eq/ne/exists/not_exists', 'validationMsgs.conditionOperator')
  }
  return ok
}

function checkParams(
  params: unknown,
  path: string,
  issues: LowcodeSchemaIssue[],
): boolean {
  if (params === undefined) return true
  if (!isPlainObject(params)) return fail(issues, 'ACTION_CONFIG_INVALID', path, 'params 必须是对象', 'validationMsgs.paramsObject')
  let ok = true
  const keys = Object.keys(params)
  if (keys.length > LOWCODE_SCHEMA_LIMITS.MAX_PARAMS) {
    ok = fail(issues, 'ACTION_CONFIG_INVALID', path, `params 最多 ${LOWCODE_SCHEMA_LIMITS.MAX_PARAMS} 个`, 'validationMsgs.paramsMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_PARAMS })
  }
  for (const key of keys) {
    const paramPath = `${path}.${key}`
    if (!FIELD_PATH_RE.test(key)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', paramPath, '参数名必须是受限字段路径', 'validationMsgs.paramNamePath')
      continue
    }
    if (FORBIDDEN_PARAM_NAMES.includes(key)) {
      ok = fail(issues, 'FORBIDDEN_PARAM_FIELD', paramPath, `参数 "${key}" 属于租户上下文字段，页面参数不得触碰`, 'validationMsgs.paramForbiddenTenant', { name: key })
    }
    const spec = params[key]
    if (!isPlainObject(spec)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', paramPath, '参数必须是 {type, value} 对象', 'validationMsgs.paramShape')
      continue
    }
    rejectUnknownFields(spec, PARAM_VALUE_FIELDS, paramPath, issues)
    if (typeof spec.type !== 'string' || !PARAM_VALUE_TYPES.includes(spec.type)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${paramPath}.type`, '参数类型只允许 literal/item/route', 'validationMsgs.paramTypeUnsupported')
    }
    if (typeof spec.value !== 'string' || spec.value.length > 256) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${paramPath}.value`, '参数值必须是不超过 256 字符的字符串', 'validationMsgs.paramValueLength')
    } else if ((spec.type === 'item' || spec.type === 'route') && !FIELD_PATH_RE.test(spec.value)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${paramPath}.value`, '绑定参数的 value 必须是受限字段路径/参数键', 'validationMsgs.paramBindingShape')
    } else if ((spec.type === 'item' || spec.type === 'route') && FORBIDDEN_PARAM_NAMES.includes(spec.value)) {
      ok = fail(issues, 'FORBIDDEN_PARAM_FIELD', `${paramPath}.value`, `参数 "${spec.value}" 属于租户上下文字段，页面参数不得触碰`, 'validationMsgs.paramForbiddenTenant', { name: spec.value })
    }
  }
  return ok
}

function checkAction(
  action: unknown,
  index: number,
  actionIds: Set<string>,
  actionTypeById: Map<string, string>,
  path: string,
  issues: LowcodeSchemaIssue[],
): boolean {
  const p = `${path}[${index}]`
  if (!isPlainObject(action)) return fail(issues, 'ACTION_CONFIG_INVALID', p, 'action 必须是对象', 'validationMsgs.actionObject')
  rejectUnknownFields(action, ACTION_FIELDS, p, issues)
  let ok = true
  if (typeof action.id !== 'string' || !ID_RE.test(action.id)) {
    ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.id`, 'action id 必须匹配 ^[a-z0-9][a-z0-9-]{0,63}$', 'validationMsgs.actionIdFormat')
  }
  const actionType = action.actionType
  if (typeof actionType !== 'string' || !ACTION_TYPES.includes(actionType)) {
    return fail(issues, 'ACTION_TYPE_FORBIDDEN', `${p}.actionType`, `actionType "${String(actionType)}" 不在动作白名单内`, 'validationMsgs.actionTypeWhitelist', { type: String(actionType) }) && false
  }
  const config = action.config
  if (!isPlainObject(config)) {
    return fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config`, 'config 必须是对象', 'validationMsgs.configObject') && false
  }
  rejectUnknownFields(config, ACTION_CONFIG_FIELDS, `${p}.config`, issues)
  const rule = ACTION_RULES[actionType]
  for (const field of rule.required) {
    if (config[field] === undefined) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.${field}`, `${actionType} 动作必须提供 ${field}`, 'validationMsgs.actionFieldRequired', { type: actionType, field })
    }
  }
  for (const key of Object.keys(config)) {
    if (!rule.allowed.includes(key)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.${key}`, `${actionType} 动作不允许携带字段 ${key}`, 'validationMsgs.actionFieldForbidden', { type: actionType, field: key })
    }
  }
  if (actionType === 'navigate') {
    const target = config.target
    if (target === 'internal-page') {
      if (config.route !== undefined || config.externalUrl !== undefined) {
        ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config`, 'internal-page 只允许 pageKey + params', 'validationMsgs.internalPageFields')
      }
    } else if (target === 'mini-program-route' || target === 'h5-route') {
      if (typeof config.route !== 'string' || !ROUTE_RE.test(config.route)) {
        ok = fail(issues, 'ROUTE_INVALID', `${p}.config.route`, '路由必须是 / 开头的登记路径，查询参数走 params', 'validationMsgs.routeRegistered')
      }
      if (config.pageKey !== undefined || config.externalUrl !== undefined) {
        ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config`, `${String(target)} 只允许 route + params`, 'validationMsgs.targetRouteFields', { target: String(target) })
      }
    } else if (target === 'external-link') {
      if (typeof config.externalUrl !== 'string' || !EXTERNAL_URL_RE.test(config.externalUrl)) {
        ok = fail(issues, 'EXTERNAL_LINK_FORBIDDEN', `${p}.config.externalUrl`, '外链必须 https 且形态受限；域名白名单在发布前校验', 'validationMsgs.externalLinkHttps')
      }
      if (config.pageKey !== undefined || config.route !== undefined) {
        ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config`, 'external-link 只允许 externalUrl', 'validationMsgs.externalLinkFields')
      }
    } else {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.target`, 'target 只允许 internal-page/mini-program-route/h5-route/external-link', 'validationMsgs.targetWhitelist')
    }
  }
  if (actionType === 'login-gate') {
    // continueActionId 的存在性与禁链检查在 actions 收集完成后统一执行（允许前向引用）
  }
  if (actionType === 'call-phone') {
    if (typeof config.phoneNumber === 'string' && !PHONE_RE.test(config.phoneNumber)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.phoneNumber`, '电话号码形态非法', 'validationMsgs.phoneShape')
    }
  }
  if (actionType === 'track-event') {
    if (typeof config.eventKey === 'string' && !EVENT_KEY_RE.test(config.eventKey)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.eventKey`, 'eventKey 形态非法', 'validationMsgs.eventKeyShape')
    }
  }
  if (actionType === 'native-business-action') {
    if (typeof config.nativeActionKey === 'string' && !NATIVE_ACTION_RE.test(config.nativeActionKey)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.nativeActionKey`, 'nativeActionKey 必须是注册动作 key（形如 trade:secondhand:order-create）', 'validationMsgs.nativeActionKeyShape')
    }
  }
  if (actionType === 'form-submit') {
    if (typeof config.nativeActionKey !== 'string' || !NATIVE_ACTION_RE.test(config.nativeActionKey)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.nativeActionKey`, 'form-submit 必须引用注册动作 key（形如 trade:errand:order-create）', 'validationMsgs.nativeActionKeyFormSubmit')
    }
    // fieldMapping：目标参数名 → 页面内表单字段 key（字段值由端侧 formState 收集）。
    // 值必须是字符串键值对象，禁止租户上下文键（与 navigate.params 同规则）。
    if (!isPlainObject(config.fieldMapping)) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.fieldMapping`, 'fieldMapping 必须是 { 参数名: 表单字段 key } 对象', 'validationMsgs.fieldMappingShape')
    } else {
      for (const [paramKey, fieldKey] of Object.entries(config.fieldMapping)) {
        if (FORBIDDEN_PARAM_NAMES.includes(paramKey)) {
          ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.fieldMapping.${paramKey}`, `表单映射参数 ${paramKey} 属于租户上下文，已拒绝`, 'validationMsgs.paramForbiddenInMapping', { name: paramKey })
        }
        if (typeof fieldKey !== 'string' || fieldKey.length === 0 || fieldKey.length > 64) {
          ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.fieldMapping.${paramKey}`, '表单字段 key 必须是非空且不超过 64 字符的字符串', 'validationMsgs.fieldKeyShape')
        }
      }
    }
  }
  if (actionType === 'settings-save') {
    if (typeof config.operationKey !== 'string' || findSettingsOperation(config.operationKey) === null) {
      ok = fail(issues, 'ACTION_CONFIG_INVALID', `${p}.config.operationKey`, `settings-save 必须引用登记的设置操作（当前：${String(config.operationKey)}）`, 'validationMsgs.settingsOperationUnknown', { operation: String(config.operationKey) })
    }
  }
  if (!checkParams(config.params, `${p}.config.params`, issues)) ok = false
  if (typeof action.id === 'string') {
    if (actionIds.has(action.id)) {
      ok = fail(issues, 'ID_DUPLICATED', `${p}.id`, `动作 id "${action.id}" 重复`, 'validationMsgs.actionIdDuplicated', { id: action.id })
    } else {
      actionIds.add(action.id)
      actionTypeById.set(action.id, actionType)
    }
  }
  return ok
}

interface NodeAccumulator {
  total: number
  nodeIds: Set<string>
  maxNodes: number
}

function checkNode(
  node: unknown,
  p: string,
  depth: number,
  repeatDepth: number,
  acc: NodeAccumulator,
  actionIds: Set<string>,
  issues: LowcodeSchemaIssue[],
): void {
  if (!isPlainObject(node)) {
    fail(issues, 'NODE_STRUCTURE_INVALID', p, '节点必须是对象', 'validationMsgs.nodeObject')
    return
  }
  acc.total += 1
  rejectUnknownFields(node, NODE_FIELDS, p, issues)
  if (typeof node.id !== 'string' || !ID_RE.test(node.id)) {
    fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.id`, '节点 id 必须匹配 ^[a-z0-9][a-z0-9-]{0,63}$', 'validationMsgs.nodeIdFormat')
  } else if (acc.nodeIds.has(node.id)) {
    fail(issues, 'ID_DUPLICATED', `${p}.id`, `节点 id "${node.id}" 重复`, 'validationMsgs.nodeIdDuplicated', { id: node.id })
  } else {
    acc.nodeIds.add(node.id)
  }
  if (typeof node.componentType !== 'string' || !COMPONENT_TYPE_RE.test(node.componentType)) {
    fail(issues, 'COMPONENT_TYPE_INVALID', `${p}.componentType`, 'componentType 必须是小写 kebab-case；是否已注册由发布前组件注册表校验', 'validationMsgs.componentTypeFormat')
  }
  if (typeof node.componentVersion !== 'string' || !SEMVER_RE.test(node.componentVersion)) {
    fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.componentVersion`, 'componentVersion 必须是 semver（如 1.0.0）', 'validationMsgs.versionSemver')
  }
  if (node.props !== undefined) {
    if (!isPlainObject(node.props)) {
      fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.props`, 'props 必须是对象', 'validationMsgs.propsObject')
    } else if (Object.keys(node.props).length > LOWCODE_SCHEMA_LIMITS.MAX_PROPS_PER_NODE) {
      fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.props`, `props 最多 ${LOWCODE_SCHEMA_LIMITS.MAX_PROPS_PER_NODE} 个字段`, 'validationMsgs.propsMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_PROPS_PER_NODE })
    }
  }
  checkStyle(node.style, `${p}.style`, issues)
  if (node.events !== undefined) {
    if (!Array.isArray(node.events) || node.events.length > LOWCODE_SCHEMA_LIMITS.MAX_EVENTS_PER_NODE) {
      fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.events`, `events 必须是数组且最多 ${LOWCODE_SCHEMA_LIMITS.MAX_EVENTS_PER_NODE} 项`, 'validationMsgs.eventsArrayMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_EVENTS_PER_NODE })
    } else {
      for (const [i, event] of node.events.entries()) {
        const ep = `${p}.events[${i}]`
        if (!isPlainObject(event)) {
          fail(issues, 'NODE_STRUCTURE_INVALID', ep, '事件绑定必须是对象', 'validationMsgs.eventBindingObject')
          continue
        }
        rejectUnknownFields(event, EVENT_FIELDS, ep, issues)
        if (event.event !== 'tap' && event.event !== 'long-press') {
          fail(issues, 'NODE_STRUCTURE_INVALID', `${ep}.event`, '事件只允许 tap/long-press', 'validationMsgs.eventWhitelist')
        }
        if (typeof event.actionId !== 'string' || !actionIds.has(event.actionId)) {
          fail(issues, 'EVENT_ACTION_UNKNOWN', `${ep}.actionId`, `引用的动作 "${String(event.actionId)}" 未在 actions 中定义`, 'validationMsgs.eventActionUnknown', { id: String(event.actionId) })
        }
      }
    }
  }
  if (node.visibleWhen !== undefined && node.visibleWhen !== null) {
    if (TRANSACTION_CRITICAL_COMPONENT_TYPES.includes(String(node.componentType))) {
      fail(issues, 'TRANSACTION_CRITICAL_HIDDEN', `${p}.visibleWhen`, `交易关键组件 "${String(node.componentType)}" 不得使用 visibleWhen 条件显隐（入口必须始终可见）`, 'validationMsgs.transactionCriticalHidden', { type: String(node.componentType) })
    } else {
      checkCondition(node.visibleWhen, `${p}.visibleWhen`, issues, repeatDepth > 0)
    }
  }
  // 3.1 容器子节点：递归校验；仅形状在此把关，"哪些组件允许携带 children"由注册表交叉校验负责
  if (node.nodes !== undefined) {
    if (!Array.isArray(node.nodes) || node.nodes.length > LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION) {
      fail(issues, 'NODE_STRUCTURE_INVALID', `${p}.nodes`, `nodes 必须是数组且最多 ${LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION} 项`, 'validationMsgs.nodesArrayMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION })
    } else if (depth >= LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH) {
      fail(issues, 'NODE_DEPTH_EXCEEDED', `${p}.nodes`, `容器嵌套最多 ${LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH} 层`, 'validationMsgs.nodeDepthMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_NODE_DEPTH })
    } else {
      node.nodes.forEach((child, ci) => {
        checkNode(child, `${p}.nodes[${ci}]`, depth + 1, repeatDepth + (node.componentType === 'repeat-container' ? 1 : 0), acc, actionIds, issues)
      })
    }
  }
}

export function validateLowcodePageSchema(input: unknown): LowcodeSchemaValidation {
  if (!isPlainObject(input)) {
    return { ok: false, issues: [{ code: 'ROOT_NOT_OBJECT', path: '', message: 'Page Schema 必须是 JSON 对象' }] }
  }
  const root = input as Record<string, unknown>
  const issues: LowcodeSchemaIssue[] = []
  scanDangerousContent(input, '', issues)
  rejectUnknownFields(root, ROOT_FIELDS, '', issues)

  if (typeof root.schemaVersion !== 'string' || !LOWCODE_SCHEMA_VERSIONS.includes(root.schemaVersion)) {
    fail(issues, 'SCHEMA_VERSION_UNSUPPORTED', 'schemaVersion', `只支持 ${LOWCODE_SCHEMA_VERSIONS.join('/')}，收到 "${String(root.schemaVersion)}"；升级必须走 schema migration`, 'validationMsgs.schemaVersionUnsupported', { versions: LOWCODE_SCHEMA_VERSIONS.join('/'), actual: String(root.schemaVersion) })
  }
  if (typeof root.pageKey !== 'string' || !ID_RE.test(root.pageKey)) {
    fail(issues, 'PAGE_KEY_INVALID', 'pageKey', 'pageKey 必须是小写 kebab-case（1~64 字符）', 'validationMsgs.pageKeyFormat')
  }
  if (root.releaseId !== undefined) {
    if (typeof root.releaseId !== 'string' || !RELEASE_ID_RE.test(root.releaseId)) {
      fail(issues, 'RELEASE_ID_INVALID', 'releaseId', 'releaseId 必须由服务端发布时生成（rel_ 前缀）；草稿中不填', 'validationMsgs.releaseIdServerGenerated')
    }
  }

  const targets: string[] = []
  if (!Array.isArray(root.target) || root.target.length === 0) {
    fail(issues, 'TARGET_INVALID', 'target', 'target 必须是非空数组', 'validationMsgs.targetArray')
  } else {
    for (const t of root.target) {
      if (t !== 'h5' && t !== 'mini-program') fail(issues, 'TARGET_INVALID', 'target', `目标端 "${String(t)}" 不受支持`, 'validationMsgs.targetUnsupported', { target: String(t) })
      else if (!targets.includes(t)) targets.push(t)
    }
  }

  const pageMeta = root.pageMeta
  if (!isPlainObject(pageMeta)) {
    fail(issues, 'MISSING_REQUIRED_FIELD', 'pageMeta', 'pageMeta 必须是对象', 'validationMsgs.pageMetaObject')
  } else {
    rejectUnknownFields(pageMeta, PAGE_META_FIELDS, 'pageMeta', issues)
    if (typeof pageMeta.title !== 'string' || pageMeta.title.length < 1 || pageMeta.title.length > 60) {
      fail(issues, 'MISSING_REQUIRED_FIELD', 'pageMeta.title', 'title 必填且不超过 60 字符', 'validationMsgs.titleRequired')
    }
    checkPageI18nKey(pageMeta.titleI18nKey, 'pageMeta.titleI18nKey', issues)
    const route = pageMeta.route
    if (route !== undefined) {
      if (!isPlainObject(route)) {
        fail(issues, 'ROUTE_INVALID', 'pageMeta.route', 'route 必须是对象', 'validationMsgs.routeObject')
      } else {
        rejectUnknownFields(route, ROUTE_FIELDS, 'pageMeta.route', issues)
        for (const key of ROUTE_FIELDS) {
          const v = route[key]
          if (v === undefined) {
            if (targets.includes(key === 'h5' ? 'h5' : 'mini-program')) {
              fail(issues, 'ROUTE_INVALID', `pageMeta.route.${key}`, `target 声明了 ${key === 'h5' ? 'h5' : 'mini-program'}，必须提供对应路由`, 'validationMsgs.routeTargetMissing', { target: key === 'h5' ? 'h5' : 'mini-program' })
            }
            continue
          }
          const routePattern = key === 'miniProgram' ? MINI_PROGRAM_ROUTE_RE : ROUTE_RE
          if (typeof v !== 'string' || !routePattern.test(v)) {
            // 两个分支的文案与键都不同：拆成两条 fail，键与文案一一对应（不写三元键）
            if (key === 'miniProgram') {
              fail(issues, 'ROUTE_INVALID', 'pageMeta.route.' + key, '小程序路由必须是 / 开头的登记路径，查询参数仅允许安全键值对', 'validationMsgs.routeMiniProgram')
            } else {
              fail(issues, 'ROUTE_INVALID', 'pageMeta.route.' + key, '路由必须是 / 开头的登记路径，不允许查询串与协议', 'validationMsgs.routeWeb')
            }
          }
        }
      }
    } else if (targets.length > 0) {
      fail(issues, 'ROUTE_INVALID', 'pageMeta.route', 'target 声明了端，必须提供 pageMeta.route', 'validationMsgs.routeMissing')
    }
    if (pageMeta.templateKey !== undefined && (typeof pageMeta.templateKey !== 'string' || !ID_RE.test(pageMeta.templateKey))) {
      fail(issues, 'PAGE_KEY_INVALID', 'pageMeta.templateKey', 'templateKey 形态非法', 'validationMsgs.templateKeyShape')
    }
    checkPageBackground(pageMeta.pageBackground, issues)
    checkPageNavigation(pageMeta.navigation, issues)
    checkPageShare(pageMeta.share, issues)
  }

  if (root.themeRef !== undefined && (typeof root.themeRef !== 'string' || !THEME_REF_RE.test(root.themeRef))) {
    fail(issues, 'THEME_REF_INVALID', 'themeRef', 'themeRef 必须形如 theme-xxx', 'validationMsgs.themeRefShape')
  }

  const actionIds = new Set<string>()
  const actionTypeById = new Map<string, string>()
  if (root.actions !== undefined) {
    if (!Array.isArray(root.actions)) {
      fail(issues, 'ACTION_CONFIG_INVALID', 'actions', 'actions 必须是数组', 'validationMsgs.actionsArray')
    } else {
      if (root.actions.length > LOWCODE_SCHEMA_LIMITS.MAX_ACTIONS) {
        fail(issues, 'ACTION_CONFIG_INVALID', 'actions', `actions 最多 ${LOWCODE_SCHEMA_LIMITS.MAX_ACTIONS} 个`, 'validationMsgs.actionsMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_ACTIONS })
      }
      root.actions.forEach((action, i) => checkAction(action, i, actionIds, actionTypeById, 'actions', issues))
      // login-gate 引用完整性在全部动作收集完成后统一执行（允许前向引用）
      root.actions.forEach((action, i) => {
        if (!isPlainObject(action) || action.actionType !== 'login-gate') return
        const config = action.config
        if (!isPlainObject(config)) return
        const continueId = config.continueActionId
        const p = `actions[${i}].config.continueActionId`
        if (typeof continueId !== 'string' || continueId.length === 0) {
          fail(issues, 'ACTION_CONFIG_INVALID', p, 'login-gate 动作必须提供合法 continueActionId', 'validationMsgs.loginGateContinue')
          return
        }
        if (!actionIds.has(continueId)) {
          fail(issues, 'ACTION_CONFIG_INVALID', p, `引用的动作 "${continueId}" 不存在`, 'validationMsgs.loginGateTargetMissing', { id: continueId })
        } else if (actionTypeById.get(continueId) === 'login-gate') {
          fail(issues, 'ACTION_CONFIG_INVALID', p, 'login-gate 不允许链接到另一个 login-gate', 'validationMsgs.loginGateChain')
        }
      })
    }
  }

  const regions = root.regions
  if (!Array.isArray(regions) || regions.length === 0) {
    fail(issues, 'MISSING_REQUIRED_FIELD', 'regions', 'regions 必须是至少含一个区域的数组', 'validationMsgs.regionsNonEmpty')
  } else {
    if (regions.length > LOWCODE_SCHEMA_LIMITS.MAX_REGIONS) {
      fail(issues, 'REGION_LIMIT_EXCEEDED', 'regions', `区域数超过上限 ${LOWCODE_SCHEMA_LIMITS.MAX_REGIONS}`, 'validationMsgs.regionsMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_REGIONS })
    }
    const regionIds = new Set<string>()
    let maxNodes: number = LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL
    const compatibility = root.compatibility
    if (isPlainObject(compatibility) && typeof compatibility.maxNodes === 'number') {
      maxNodes = compatibility.maxNodes
    }
    const acc: NodeAccumulator = { total: 0, nodeIds: new Set(), maxNodes }
    regions.forEach((region, ri) => {
      const rp = `regions[${ri}]`
      if (!isPlainObject(region)) {
        fail(issues, 'NODE_STRUCTURE_INVALID', rp, 'region 必须是对象', 'validationMsgs.regionObject')
        return
      }
      rejectUnknownFields(region, REGION_FIELDS, rp, issues)
      if (typeof region.id !== 'string' || !ID_RE.test(region.id)) {
        fail(issues, 'NODE_STRUCTURE_INVALID', `${rp}.id`, 'region id 形态非法', 'validationMsgs.regionIdShape')
      } else if (regionIds.has(region.id)) {
        fail(issues, 'ID_DUPLICATED', `${rp}.id`, `区域 id "${region.id}" 重复`, 'validationMsgs.regionIdDuplicated', { id: region.id })
      } else {
        regionIds.add(region.id)
      }
      const layout = region.layout
      if (layout !== undefined) {
        if (!isPlainObject(layout)) {
          fail(issues, 'NODE_STRUCTURE_INVALID', `${rp}.layout`, 'layout 必须是对象', 'validationMsgs.layoutObject')
        } else {
          rejectUnknownFields(layout, LAYOUT_FIELDS, `${rp}.layout`, issues)
          if (layout.type !== undefined && layout.type !== 'stack' && layout.type !== 'row' && layout.type !== 'grid') {
            fail(issues, 'NODE_STRUCTURE_INVALID', `${rp}.layout.type`, '布局只允许 stack/row/grid', 'validationMsgs.layoutWhitelist')
          }
          if (layout.gap !== undefined) checkLengthValue(layout.gap, `${rp}.layout.gap`, issues)
          if (layout.columns !== undefined && (typeof layout.columns !== 'number' || layout.columns < 1 || layout.columns > 6)) {
            fail(issues, 'NODE_STRUCTURE_INVALID', `${rp}.layout.columns`, 'columns 必须是 1~6 的整数', 'validationMsgs.columnsRange')
          }
        }
      }
      if (!Array.isArray(region.nodes)) {
        fail(issues, 'NODE_STRUCTURE_INVALID', `${rp}.nodes`, 'nodes 必须是数组', 'validationMsgs.nodesArray')
        return
      }
      if (region.nodes.length > LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION) {
        fail(issues, 'NODE_LIMIT_EXCEEDED', `${rp}.nodes`, `单区域节点数超过上限 ${LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION}`, 'validationMsgs.nodesPerRegionMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_NODES_PER_REGION })
      }
      region.nodes.forEach((node, ni) => checkNode(node, `regions[${ri}].nodes[${ni}]`, 1, 0, acc, actionIds, issues))
    })
    // 全页零节点：区域数组非空但每个区域都没有节点，运行时 loaded 后会整屏空白。
    // 跨区域聚合的存在性下限，单区域 nodes 仍允许为空（容器可空）。
    if (acc.total === 0) {
      fail(issues, 'NODE_STRUCTURE_INVALID', 'regions', '页面至少需要一个节点（所有区域均为空）', 'validationMsgs.nodesTotalMin')
    }
    if (acc.total > Math.min(maxNodes, LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD)) {
      fail(issues, 'NODE_LIMIT_EXCEEDED', 'regions', `节点总数 ${acc.total} 超过上限 ${Math.min(maxNodes, LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD)}`, 'validationMsgs.nodesTotalMax', { total: acc.total, max: Math.min(maxNodes, LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD) })
    }
  }

  if (root.dataBindings !== undefined) {
    if (!Array.isArray(root.dataBindings)) {
      fail(issues, 'DATA_SOURCE_INVALID', 'dataBindings', 'dataBindings 必须是数组', 'validationMsgs.dataBindingsArray')
    } else {
      if (root.dataBindings.length > LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS) {
        fail(issues, 'DATA_SOURCE_INVALID', 'dataBindings', `dataBindings 最多 ${LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS} 条`, 'validationMsgs.dataBindingsMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_DATA_BINDINGS })
      }
      // 目标存在性判据：**任意深度**。
      // 为什么不能只看区域顶层：设计文档 §4 写的是"targetNodeId 必须是本页存在的节点 id"——
      // 规则是**存在性**，从未限定"区域顶层"。3.1 起容器可带 nodes 子节点（checkNode 亦递归校验），
      // 上一版实现只遍历 region.nodes ⇒ 容器内**真实存在**的节点被判成"不存在"：
      // 把已绑定节点拖进容器即触发（moveNodeTo），报错文案还与事实相反（"目标节点不存在"）。
      // 同一仓库的 checkSchemaAgainstRegistry 用递归 nodeById 解析绑定目标（component-registry.ts:1016/1071），
      // 本判据保持与之一致；节点 id 合法与否由 checkNode 的 NODE_STRUCTURE_INVALID / ID_DUPLICATED 各管一段。
      const nodeIds = new Set<string>()
      const nodeById = new Map<string, Record<string, unknown>>()
      const collectNodeIds = (nodes: unknown): void => {
        if (!Array.isArray(nodes)) return
        for (const node of nodes) {
          if (!isPlainObject(node)) continue
          if (typeof node.id === 'string') {
            nodeIds.add(node.id)
            nodeById.set(node.id, node)
          }
          collectNodeIds(node.nodes)
        }
      }
      if (Array.isArray(regions)) {
        for (const region of regions) {
          if (isPlainObject(region)) collectNodeIds(region.nodes)
        }
      }
      root.dataBindings.forEach((binding, i) => {
        const bp = `dataBindings[${i}]`
        if (!isPlainObject(binding)) {
          fail(issues, 'DATA_SOURCE_INVALID', bp, 'dataBinding 必须是对象', 'validationMsgs.dataBindingObject')
          return
        }
        rejectUnknownFields(binding, BINDING_FIELDS, bp, issues)
        if (typeof binding.sourceId !== 'string' || !SOURCE_ID_RE.test(binding.sourceId)) {
          fail(issues, 'DATA_SOURCE_INVALID', `${bp}.sourceId`, 'sourceId 必须形如 ds-xxx；Schema 不允许写 URL，是否已登记由发布前数据源白名单校验', 'validationMsgs.sourceIdShape')
        }
        if (typeof binding.targetNodeId !== 'string' || !nodeIds.has(binding.targetNodeId)) {
          fail(issues, 'DATA_BINDING_TARGET_UNKNOWN', `${bp}.targetNodeId`, `绑定的目标节点 "${String(binding.targetNodeId)}" 不存在`, 'validationMsgs.bindingTargetMissing', { node: String(binding.targetNodeId) })
        }
        if (!Array.isArray(binding.fieldMapping) || binding.fieldMapping.length > LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS) {
          fail(issues, 'DATA_SOURCE_INVALID', `${bp}.fieldMapping`, `fieldMapping 必须是数组且最多 ${LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS} 项`, 'validationMsgs.fieldMappingMax', { max: LOWCODE_SCHEMA_LIMITS.MAX_FIELD_MAPPINGS })
        } else {
          for (const [mi, mapping] of binding.fieldMapping.entries()) {
            const mp = `${bp}.fieldMapping[${mi}]`
            if (!isPlainObject(mapping)) {
              fail(issues, 'DATA_SOURCE_INVALID', mp, 'fieldMapping 项必须是 {from, to}', 'validationMsgs.fieldMappingShapeDs')
              continue
            }
            rejectUnknownFields(mapping, MAPPING_FIELDS, mp, issues)
            for (const key of MAPPING_FIELDS) {
              const v = mapping[key]
              if (typeof v !== 'string' || !FIELD_PATH_RE.test(v)) {
                fail(issues, 'DATA_SOURCE_INVALID', `${mp}.${key}`, '字段路径形态非法', 'validationMsgs.fieldPathShape')
              }
            }
          }
        }
      })
      // 身份来源的绑定目标不得条件隐藏（CT-B2 红线，静态形态）。
      // 交易入口「报的是哪个活动/商品」由身份来源决定，其绑定目标（倒计时/图集/商品信息）一旦
      // 被 visibleWhen 裁掉，页面就只剩一个武装的报名/购买按钮——与取数失败同构的 fail-open，
      // 只是发生时点在发布而非运行时。故此处发布期拦掉，运行时不兜底。
      root.dataBindings.forEach((binding, i) => {
        if (!isPlainObject(binding)) return
        if (typeof binding.sourceId !== 'string' || !PAGE_IDENTITY_SOURCES.has(binding.sourceId)) return
        if (typeof binding.targetNodeId !== 'string') return
        const target = nodeById.get(binding.targetNodeId)
        if (target === undefined) return
        const condition = target.visibleWhen
        if (condition !== undefined && condition !== null) {
          fail(issues, 'IDENTITY_TARGET_HIDDEN', `dataBindings[${i}].targetNodeId`,
            `身份来源 ${binding.sourceId} 的绑定目标 "${binding.targetNodeId}" 不得条件显隐（业务主体必须可见，否则报名/购买入口形同虚设）`,
            'validationMsgs.identityTargetHidden', { source: binding.sourceId, node: binding.targetNodeId })
        }
      })
    }
  }

  const compatibility = root.compatibility
  if (!isPlainObject(compatibility)) {
    fail(issues, 'COMPATIBILITY_INVALID', 'compatibility', 'compatibility 必须是对象', 'validationMsgs.compatibilityObject')
  } else {
    rejectUnknownFields(compatibility, COMPATIBILITY_FIELDS, 'compatibility', issues)
    if (typeof compatibility.minSupportedVersion !== 'string' || !SEMVER_RE.test(compatibility.minSupportedVersion)) {
      fail(issues, 'COMPATIBILITY_INVALID', 'compatibility.minSupportedVersion', 'minSupportedVersion 必须是 semver', 'validationMsgs.minSupportedVersionSemver')
    }
    if (
      !Array.isArray(compatibility.supportedTargets) ||
      compatibility.supportedTargets.length === 0 ||
      compatibility.supportedTargets.some((t) => t !== 'h5' && t !== 'mini-program')
    ) {
      fail(issues, 'COMPATIBILITY_INVALID', 'compatibility.supportedTargets', 'supportedTargets 只允许 h5/mini-program 的非空组合', 'validationMsgs.supportedTargets')
    }
    if (compatibility.maxNodes !== undefined) {
      const v = compatibility.maxNodes
      if (typeof v !== 'number' || v < 1 || v > LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD) {
        fail(issues, 'COMPATIBILITY_INVALID', 'compatibility.maxNodes', `maxNodes 必须是 1~${LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD}`, 'validationMsgs.maxNodesRange', { max: LOWCODE_SCHEMA_LIMITS.MAX_NODES_TOTAL_HARD })
      }
    }
    if (compatibility.maxSchemaBytes !== undefined) {
      const v = compatibility.maxSchemaBytes
      if (typeof v !== 'number' || v < 1024 || v > LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES) {
        fail(issues, 'COMPATIBILITY_INVALID', 'compatibility.maxSchemaBytes', `maxSchemaBytes 必须是 1024~${LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES}`, 'validationMsgs.maxSchemaBytesRange', { max: LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES })
      }
    }
  }

  const fallback = root.fallback
  if (!isPlainObject(fallback)) {
    fail(issues, 'FALLBACK_INVALID', 'fallback', 'fallback 必须是对象', 'validationMsgs.fallbackObject')
  } else {
    rejectUnknownFields(fallback, FALLBACK_FIELDS, 'fallback', issues)
    if (
      fallback.mode !== 'page-safe-fallback' &&
      fallback.mode !== 'region-safe-fallback' &&
      fallback.mode !== 'node-safe-fallback'
    ) {
      fail(issues, 'FALLBACK_INVALID', 'fallback.mode', 'mode 只允许 page-safe-fallback/region-safe-fallback/node-safe-fallback', 'validationMsgs.fallbackMode')
    }
    if (fallback.message !== undefined && (typeof fallback.message !== 'string' || fallback.message.length > 120)) {
      fail(issues, 'FALLBACK_INVALID', 'fallback.message', 'message 不超过 120 字符', 'validationMsgs.fallbackMessageLength')
    }
  }

  const releaseMeta = root.releaseMeta
  if (releaseMeta !== undefined) {
    if (!isPlainObject(releaseMeta)) {
      fail(issues, 'RELEASE_ID_INVALID', 'releaseMeta', 'releaseMeta 必须是对象', 'validationMsgs.releaseMetaObject')
    } else {
      rejectUnknownFields(releaseMeta, RELEASE_META_FIELDS, 'releaseMeta', issues)
      if (releaseMeta.createdBy !== undefined && (typeof releaseMeta.createdBy !== 'string' || releaseMeta.createdBy.length > 64)) {
        fail(issues, 'RELEASE_ID_INVALID', 'releaseMeta.createdBy', 'createdBy 不超过 64 字符', 'validationMsgs.createdByLength')
      }
      if (
        releaseMeta.createdAt !== undefined &&
        (typeof releaseMeta.createdAt !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$/.test(releaseMeta.createdAt))
      ) {
        fail(issues, 'RELEASE_ID_INVALID', 'releaseMeta.createdAt', 'createdAt 必须是 RFC3339 时间', 'validationMsgs.createdAtFormat')
      }
    }
  }

  let bytes = 0
  try {
    bytes = utf8ByteLength(JSON.stringify(input))
  } catch {
    fail(issues, 'ROOT_NOT_SERIALIZABLE', '', 'Schema 必须可 JSON 序列化', 'validationMsgs.rootSerializable')
  }
  const byteLimit = isPlainObject(compatibility) && typeof compatibility.maxSchemaBytes === 'number'
    ? Math.min(compatibility.maxSchemaBytes, LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES)
    : LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES
  if (bytes > byteLimit) {
    fail(issues, 'SCHEMA_BYTES_EXCEEDED', '', `Schema 序列化 ${bytes} 字节，超过上限 ${byteLimit}`, 'validationMsgs.schemaBytesExceeded', { bytes, limit: byteLimit })
  }

  if (issues.length > 0) return { ok: false, issues }
  return { ok: true, value: input as unknown as LowcodePageSchemaV3 }
}
