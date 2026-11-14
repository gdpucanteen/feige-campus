/**
 * Lowcode 动作注册表——事件→动作编排面板的表单派生源（与 component-registry 同模式）。
 *
 * 权威约束在 page-schema-v3 的 ACTION_TYPES/ACTION_RULES：本文件描述"每种动作如何填表"，
 * 字段集合、必填集、白名单由 tests/action-registry.spec.ts 与校验器钉住同步，两侧不得分叉。
 * config.params 为进阶字段（literal/item/route 参数映射），统一走 JSON 编辑，不计入 fields。
 */
import type { ActionRule } from './page-schema-v3'
import { LOWCODE_SETTINGS_OPERATION_KEYS } from './settings-operations'

export type LowcodeActionFieldType = 'string' | 'enum' | 'route' | 'phone' | 'url' | 'action-ref' | 'field-mapping'

export interface LowcodeActionFieldDescriptor {
  key: string
  label: string
  type: LowcodeActionFieldType
  required: boolean
  enumValues?: readonly string[]
  /** navigate.target 联动：仅在 target 取这些值时展示/必填（缺省=恒展示）。 */
  showForTargets?: readonly string[]
  description?: string
}

export interface LowcodeActionTypeManifest {
  actionType: string
  displayName: string
  description: string
  fields: readonly LowcodeActionFieldDescriptor[]
  /** 新建动作的 config 骨架：字段带受限默认值。 */
  defaultConfig: Record<string, unknown>
  /** 该类型是否允许 config.params（literal 参数映射，JSON 编辑）。 */
  supportsParams: boolean
}

export const LOWCODE_ACTION_TYPES: readonly LowcodeActionTypeManifest[] = [
  {
    actionType: 'navigate',
    displayName: '页面跳转',
    description: '跳转到登记的内部页面、小程序/H5 路由或受限外链',
    fields: [
      { key: 'target', label: '跳转目标类型', type: 'enum', required: true, enumValues: ['internal-page', 'mini-program-route', 'h5-route', 'external-link'] },
      { key: 'pageKey', label: '页面标识', type: 'string', required: true, description: 'internal-page 时必填，须在路由注册表内', showForTargets: ['internal-page'] },
      { key: 'route', label: '路由', type: 'route', required: true, description: '以 / 开头的登记路径', showForTargets: ['mini-program-route', 'h5-route'] },
      { key: 'externalUrl', label: '外链地址', type: 'url', required: true, description: '必须 https 且域名在白名单', showForTargets: ['external-link'] },
    ],
    defaultConfig: { target: 'internal-page', pageKey: '' },
    supportsParams: true,
  },
  {
    actionType: 'back',
    displayName: '返回上一页',
    description: '关闭当前页返回上一页；无上一页时由宿主兜底回首页',
    fields: [],
    defaultConfig: {},
    supportsParams: false,
  },
  {
    actionType: 'login-gate',
    displayName: '登录后继续',
    description: '未登录先登录，登录后继续执行另一动作',
    fields: [
      { key: 'continueActionId', label: '登录后继续的动作', type: 'action-ref', required: true, description: '引用本页其他动作；不允许指向另一个登录动作' },
    ],
    defaultConfig: { continueActionId: '' },
    supportsParams: false,
  },
  {
    actionType: 'open-modal',
    displayName: '弹出提示',
    description: '弹出标题+正文的内容提示框',
    fields: [
      { key: 'title', label: '标题', type: 'string', required: false },
      { key: 'content', label: '正文', type: 'string', required: false },
    ],
    defaultConfig: { title: '', content: '' },
    supportsParams: false,
  },
  {
    actionType: 'copy-text',
    displayName: '复制文本',
    description: '把指定文本复制到剪贴板',
    fields: [
      { key: 'text', label: '复制的文本', type: 'string', required: true },
    ],
    defaultConfig: { text: '' },
    supportsParams: false,
  },
  {
    actionType: 'call-phone',
    displayName: '拨打电话',
    description: '唤起拨号盘拨打指定号码',
    fields: [
      { key: 'phoneNumber', label: '电话号码', type: 'phone', required: true, description: '5~20 位数字/+/()-' },
    ],
    defaultConfig: { phoneNumber: '' },
    supportsParams: false,
  },
  {
    actionType: 'share',
    displayName: '分享',
    description: '唤起分享面板',
    fields: [
      { key: 'title', label: '分享标题', type: 'string', required: false },
    ],
    defaultConfig: { title: '' },
    supportsParams: false,
  },
  {
    actionType: 'track-event',
    displayName: '埋点上报',
    description: '上报一个行为事件（可带 literal 参数）',
    fields: [
      { key: 'eventKey', label: '事件 key', type: 'string', required: true, description: '小写字母/数字/._-，1~64 字符' },
    ],
    defaultConfig: { eventKey: '' },
    supportsParams: true,
  },
  {
    actionType: 'native-business-action',
    displayName: '原生业务动作',
    description: '打开受控原生业务流程（如二手发布）',
    fields: [
      { key: 'nativeActionKey', label: '注册动作 key', type: 'string', required: true, description: '形如 trade:secondhand:order-create' },
    ],
    defaultConfig: { nativeActionKey: '' },
    supportsParams: true,
  },
  {
    actionType: 'form-submit',
    displayName: '表单提交',
    description: '收集页面内表单字段值，跳转原生业务流程并预填（如跑腿下单）',
    fields: [
      { key: 'nativeActionKey', label: '注册动作 key', type: 'string', required: true, description: '形如 trade:errand:order-create' },
      { key: 'fieldMapping', label: '字段映射', type: 'field-mapping', required: true, description: '表单字段 → 原生页参数映射（面板逐行编辑）；字段值由用户输入实时收集；租户上下文字段被拒绝' },
    ],
    defaultConfig: { nativeActionKey: 'trade:errand:order-create', fieldMapping: {} },
    supportsParams: false,
  },
  {
    actionType: 'settings-save',
    displayName: '保存设置',
    description: '收集页面内设置控件（开关/单选/输入）的值，按登记操作写回服务端（如隐私设置）',
    fields: [
      { key: 'operationKey', label: '保存操作', type: 'enum', required: true, enumValues: [...LOWCODE_SETTINGS_OPERATION_KEYS], description: '只允许登记过的设置写操作；每个操作固定接口与字段表，不能自填 method/path' },
    ],
    defaultConfig: { operationKey: 'profile-privacy' },
    supportsParams: false,
  },
]

export function resolveActionType(actionType: string): { status: 'ok'; manifest: LowcodeActionTypeManifest } | { status: 'unknown' } {
  const manifest = LOWCODE_ACTION_TYPES.find((m) => m.actionType === actionType)
  return manifest ? { status: 'ok', manifest } : { status: 'unknown' }
}

/** 与 page-schema-v3 的 ACTION_RULES 同步校验用的派生视图（契约测试消费）。 */
export function registryRuleOf(manifest: LowcodeActionTypeManifest): ActionRule {
  const allowed = manifest.fields.map((f) => f.key)
  if (manifest.supportsParams) allowed.push('params')
  return {
    // 条件必填（如 navigate 的 pageKey/route/externalUrl 随 target 联动）不算无条件必填：
    // 校验器的 required 只含恒必填字段，条件约束由 per-type 细则负责
    required: manifest.fields.filter((f) => f.required && !f.showForTargets).map((f) => f.key),
    allowed,
  }
}
