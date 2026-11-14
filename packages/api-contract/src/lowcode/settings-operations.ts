/**
 * 低代码「设置保存」动作的受控写面板（2026-11-10）。
 *
 * 为什么不是通用"调用任意 API"：低代码 schema 由运营在后台编辑，放开 method/path/body 等于
 * 给页面一个可写任意后端的通道（改他人资料、改租户配置都只差一个 path）。这里把可写面收成
 * **显式登记的操作**：每个操作固定 method/path、固定字段表与类型，动作只能引用 operationKey。
 *
 * 字段表同时是运行时校验与编辑器提示的同一出处：
 * - formKey 必须与页面里 switch-row / radio-group / form-input 的 fieldKey 一致；
 * - boolean 字段只接受 "true"/"false"（控件原样上抛该字符串），不做 JS 真值转换；
 * - required 字段缺失时动作显式失败，不提交半个 upsert（服务端隐私接口是全量覆盖）。
 */
export type LowcodeSettingsFieldType = 'string' | 'boolean'

export interface LowcodeSettingsOperationField {
  /** 页面表单字段 key（与组件 props.fieldKey 对齐）。 */
  formKey: string
  /** 提交到服务端请求体的字段名。 */
  payloadKey: string
  type: LowcodeSettingsFieldType
  required: boolean
  label: string
}

export interface LowcodeSettingsOperation {
  operationKey: string
  displayName: string
  description: string
  method: 'PUT'
  path: string
  fields: readonly LowcodeSettingsOperationField[]
  successMessage: string
}

const PRIVACY_FIELDS: readonly LowcodeSettingsOperationField[] = [
  { formKey: 'directMessagePolicy', payloadKey: 'directMessagePolicy', type: 'string', required: true, label: '谁可以私信我' },
  { formKey: 'showFollowingList', payloadKey: 'showFollowingList', type: 'boolean', required: true, label: '展示我的关注列表' },
  { formKey: 'showFavoritesList', payloadKey: 'showFavoritesList', type: 'boolean', required: true, label: '展示我的收藏夹' },
  { formKey: 'showWalletEntry', payloadKey: 'showWalletEntry', type: 'boolean', required: true, label: '展示钱包入口' },
  { formKey: 'allowSearchIndexing', payloadKey: 'allowSearchIndexing', type: 'boolean', required: true, label: '允许被搜索到' },
  { formKey: 'showCampusBadge', payloadKey: 'showCampusBadge', type: 'boolean', required: true, label: '展示校园认证标识' },
]

export const LOWCODE_SETTINGS_OPERATIONS: readonly LowcodeSettingsOperation[] = [
  {
    operationKey: 'profile-privacy',
    displayName: '保存隐私设置',
    description: '把页面内收集的隐私开关与私信权限全量写回服务端（PUT /api/v2/profile-privacy）',
    method: 'PUT',
    path: '/api/v2/profile-privacy',
    fields: PRIVACY_FIELDS,
    successMessage: '隐私设置已保存',
  },
]

export function findSettingsOperation(operationKey: string): LowcodeSettingsOperation | null {
  return LOWCODE_SETTINGS_OPERATIONS.find((operation) => operation.operationKey === operationKey) ?? null
}

export const LOWCODE_SETTINGS_OPERATION_KEYS: readonly string[] = LOWCODE_SETTINGS_OPERATIONS.map(
  (operation) => operation.operationKey,
)
