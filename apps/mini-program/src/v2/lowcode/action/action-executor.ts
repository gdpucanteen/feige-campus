import { t } from '../../i18n'
/**
 * 低代码动作执行器（阶段四，工程手册 §6.1）。
 *
 * - 只执行 Schema 动作白名单内的 10 类动作；平台能力全部注入（weapp/H5 适配器由宿主提供）；
 * - 站内导航只走登记路由；导航参数键双保险（Schema 层 + 此处运行时）过滤；
 * - 登录闸门：未登录跳登录页并回跳"当前页"（回跳目标取自运行时真实路径，
 *   结构上杜绝开放重定向）；登录后继续链若指向外链，运行时二次拒绝；
 * - native-business-action 只能命中注册表；未注册动作显式拒绝并埋点上报。
 */
import type { components } from '@api-schema'
import { findPageRoute, isAllowedExternalUrl, LOWCODE_PAGE_ROUTES } from '../../../../../../packages/api-contract/src/lowcode/route-registry'
import {
  findLowcodeNativeAction,
  LOWCODE_NATIVE_ACTIONS,
  type LowcodeNativeActionRegistration,
} from '../../../../../../packages/api-contract/src/lowcode/native-actions'
import { findSettingsOperation } from '../../../../../../packages/api-contract/src/lowcode/settings-operations'
import { NATIVE_BYPASS_PARAM, NATIVE_BYPASS_VALUE } from '../native-bypass'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface ActionPlatform {
  navigateTo(path: string): void
  /** 返回上一页；无历史栈时由宿主兜底（例如回首页）。 */
  navigateBack(): void
  /** 运行时真实当前页路径（登录回跳目标，永不接受外部传入的回跳地址） */
  currentPath(): string
  navigateToLogin(returnPath: string): void
  isAuthenticated(): boolean
  showModal(title: string, content: string): Promise<boolean>
  setClipboard(text: string): void
  callPhone(phoneNumber: string): void
  openExternal(url: string): void
  sharePage(title: string): void
  track(eventKey: string, params?: Record<string, string>): void
  toast(message: string): void
  /** 页面内表单字段收集值（form-submit / settings-save 动作读取；宿主用 use-lowcode-page 的 formValues 提供） */
  getFormValues(): Record<string, string>
  /** 按登记操作写回设置（settings-save）；只允许注册表内 operationKey，平台不接收任意 path。 */
  saveSettings?(operationKey: string, payload: Record<string, unknown>): Promise<{ ok: boolean; code?: string; message?: string }>
}

/** 动作参数绑定的运行时上下文：item=数据列表被点击的行，routeContext=当前页面路由参数。 */
export interface ActionContext {
  item?: Record<string, unknown>
  routeContext?: Record<string, string>
}

export type NativeActionRegistration = LowcodeNativeActionRegistration
/** 原生业务动作注册表：key 只能映射到页面纳管清单批次 C 已登记的原生页（共享契约登记）。 */
export const NATIVE_BUSINESS_ACTIONS: readonly NativeActionRegistration[] = LOWCODE_NATIVE_ACTIONS

export function findNativeAction(key: string): NativeActionRegistration | null {
  return findLowcodeNativeAction(key)
}

export interface ActionResult {
  ok: boolean
  code?: string
  message?: string
  /**
   * 异步动作的真实完成信号（目前只有 settings-save）。执行器本身保持同步返回，
   * 宿主用它把按钮切到 loading/aria-busy，避免“点了没反应”或重复提交。
   */
  pending?: Promise<void>
}

const FORBIDDEN_NAV_PARAM_KEYS: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']
const MAX_LOGIN_CHAIN_DEPTH = 4
const MAX_RESOLVED_PARAM_LENGTH = 256
const LOWCODE_HOST_PATH = '/v2/pages/lowcode/index'

/**
 * 整页低代码模板的“回原生写”旁路。
 *
 * 七个 P2 原生页外层都挂了 `<LowcodeShell page-key="*-lowcode">`。如果模板里的
 * “打开原生页”只跳同一个原生路由，发布后会被宿主再次接管，形成死循环。
 * 这里只在“当前方案是整页低代码（pageKey 以 -lowcode 结尾）且目标是已登记的原生页”
 * 时补一个 `__lc=native`；普通低代码页/普通跳转不受影响。
 * 该参数不进入业务参数白名单，只关闭低代码渲染。
 */
function appendNativeBypass(pageKey: string | undefined, path: string): string {
  if (!pageKey?.endsWith('-lowcode')) return path
  const basePath = path.split('?')[0] ?? path
  const isNativeHost = LOWCODE_PAGE_ROUTES.some((route) =>
    route.miniProgram !== LOWCODE_HOST_PATH
    && (route.miniProgram === basePath || route.h5 === basePath))
  if (!isNativeHost) return path
  const separator = path.includes('?') ? '&' : '?'
  return `${path}${separator}${NATIVE_BYPASS_PARAM}=${NATIVE_BYPASS_VALUE}`
}

/** 行字段读取：只走自有属性、只接受标量；对象/数组/空串一律视为不可用。 */
function readItemField(item: Record<string, unknown>, fieldPath: string): string | null {
  let cursor: unknown = item
  for (const segment of fieldPath.split('.')) {
    if (cursor === null || typeof cursor !== 'object' || Array.isArray(cursor)) return null
    if (!Object.prototype.hasOwnProperty.call(cursor, segment)) return null
    cursor = (cursor as Record<string, unknown>)[segment]
  }
  if (typeof cursor === 'string') return cursor.length > 0 && cursor.length <= MAX_RESOLVED_PARAM_LENGTH ? cursor : null
  if (typeof cursor === 'number' && Number.isFinite(cursor)) return String(cursor)
  if (typeof cursor === 'boolean') return String(cursor)
  return null
}

/**
 * 动作行直接取契约行 `LowcodeAction`：`schema.actions` 本来就是 `LowcodeAction[]`，
 * 此前本地复刻了一份（config 内联成松形状）再用 `as unknown as` 强转，等于把契约形状
 * 从类型检查里摘出去。绑定契约后由类型检查兜底。
 */
type ActionView = components['schemas']['LowcodeAction']

/**
 * 注册表自带中文（设置操作的字段名 / 成功提示）在展示层优先取译文。
 * 键未命中时回退注册表原文——新增 operation 而词典没跟上，运营看到中文而不是裸键。
 */
function registryText(key: string, fallback: string): string {
  const text = t(key)
  return text === key ? fallback : text
}

export function createActionRunner(schema: LowcodePageSchemaV3, platform: ActionPlatform) {
  const actions = schema.actions ?? []
  /** 设置写回是网络请求；同一页面连点保存时不并发，避免旧响应覆盖新结果。 */
  let settingsSaveInFlight = false

  function reject(code: string, message: string): ActionResult {
    platform.toast(message)
    platform.track('lowcode.action.rejected', { code, actionMessage: message })
    return { ok: false, code, message }
  }

  function findAction(actionId: string): ActionView | null {
    return actions.find((a) => a.id === actionId) ?? null
  }

  /**
   * 参数解析：literal 原样；item 从被点击的列表行取字段；route 从当前页面路由上下文取键。
   * 绑定值只接受字符串/数字/布尔标量，长度与 schema 同口径（≤256 字符）；
   * 取不到值时显式失败（不做空串兜底）——否则用户会被带到一个缺少身份参数的详情页。
   */
  function resolveParams(
    specs: ActionView['config']['params'],
    context: ActionContext,
  ): { params: Record<string, string>; error?: { code: string; message: string } } {
    const params: Record<string, string> = {}
    for (const [key, spec] of Object.entries(specs ?? {})) {
      if (spec.type === 'literal') {
        params[key] = String(spec.value ?? '')
        continue
      }
      if (spec.type === 'item') {
        if (FORBIDDEN_NAV_PARAM_KEYS.includes(spec.value)) {
          return {
            params: {},
            error: {
              code: 'NAV_PARAM_NOT_ALLOWED',
              message: t('mini.lowcode.action.paramTenantForbidden', { key, field: spec.value }),
            },
          }
        }
        const value = context.item ? readItemField(context.item, spec.value) : null
        if (value === null) {
          return {
            params: {},
            error: {
              code: 'ITEM_PARAM_MISSING',
              message: t('mini.lowcode.action.paramItemMissing', { key, field: spec.value }),
            },
          }
        }
        params[key] = value
        continue
      }
      if (spec.type === 'route') {
        if (FORBIDDEN_NAV_PARAM_KEYS.includes(spec.value)) {
          return {
            params: {},
            error: {
              code: 'NAV_PARAM_NOT_ALLOWED',
              message: t('mini.lowcode.action.paramTenantForbidden', { key, field: spec.value }),
            },
          }
        }
        const value = context.routeContext?.[spec.value]
        if (typeof value !== 'string' || value === '' || value.length > MAX_RESOLVED_PARAM_LENGTH) {
          return {
            params: {},
            error: {
              code: 'ROUTE_PARAM_MISSING',
              message: t('mini.lowcode.action.paramRouteMissing', { key, field: spec.value }),
            },
          }
        }
        params[key] = value
        continue
      }
      return {
        params: {},
        error: {
          code: 'ACTION_CONFIG_INVALID',
          message: t('mini.lowcode.action.paramTypeUnsupported', { key, type: String(spec.type) }),
        },
      }
    }
    return { params }
  }

  function buildQuery(
    params: Record<string, string>,
    allowedParams: readonly string[] | undefined,
  ): { query: string; error?: string } {
    const keys = Object.keys(params)
    for (const key of keys) {
      if (FORBIDDEN_NAV_PARAM_KEYS.includes(key)) {
        return { query: '', error: t('mini.lowcode.action.navParamTenantForbidden', { key }) }
      }
      if (allowedParams !== undefined && !allowedParams.includes(key)) {
        return { query: '', error: t('mini.lowcode.action.navParamNotAccepted', { key }) }
      }
    }
    const search = keys
      .map((key) => `${encodeURIComponent(key)}=${encodeURIComponent(params[key])}`)
      .join('&')
    return { query: search === '' ? '' : '?' + search }
  }

  function requireAuthOrLogin(requiresAuth: boolean): boolean {
    if (!requiresAuth || platform.isAuthenticated()) return true
    platform.navigateToLogin(platform.currentPath())
    return false
  }

  function runNavigate(action: ActionView, context: ActionContext): ActionResult {
    const config = action.config
    const resolved = resolveParams(config.params, context)
    if (resolved.error !== undefined) return reject(resolved.error.code, resolved.error.message)
    if (config.target === 'internal-page') {
      const registration = findPageRoute(String(config.pageKey))
      if (!registration) {
        return reject('PAGE_KEY_NOT_REGISTERED', t('mini.lowcode.action.pageNotRegistered', { pageKey: String(config.pageKey) }))
      }
      const { query, error } = buildQuery(resolved.params, registration.allowedParams)
      if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
      if (!requireAuthOrLogin(registration.requiresAuth === true)) return { ok: true, code: 'LOGIN_REQUIRED' }
      const basePath = registration.miniProgram ?? registration.h5 ?? ''
      // The shared low-code host uses one registered path for multiple page keys.
      // Keep pageKey out of the registered route itself (the schema forbids query strings)
      // and inject the trusted registry value only at runtime.
      const pageKeyQuery = basePath === '/v2/pages/lowcode/index'
        ? `?pageKey=${encodeURIComponent(registration.pageKey)}`
        : ''
      const path = basePath + pageKeyQuery + (query === '' ? '' : (basePath.includes('?') || pageKeyQuery !== '' ? '&' : '?') + query.slice(1))
      platform.navigateTo(appendNativeBypass(schema.pageKey, path))
      return { ok: true }
    }
    if (config.target === 'mini-program-route' || config.target === 'h5-route') {
      const route = String(config.route ?? '')
      const field = config.target === 'h5-route' ? 'h5' as const : 'miniProgram' as const
      const registration = LOWCODE_PAGE_ROUTES.find((r) => r[field] === route) ?? null
      if (!registration) {
        return reject('ROUTE_NOT_REGISTERED', t('mini.lowcode.action.routeNotRegistered', { route }))
      }
      const { query, error } = buildQuery(resolved.params, registration.allowedParams)
      if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
      if (!requireAuthOrLogin(registration.requiresAuth === true)) return { ok: true, code: 'LOGIN_REQUIRED' }
      platform.navigateTo(appendNativeBypass(schema.pageKey, route + query))
      return { ok: true }
    }
    if (config.target === 'external-link') {
      const url = String(config.externalUrl ?? '')
      if (!isAllowedExternalUrl(url)) {
        return reject('EXTERNAL_HOST_FORBIDDEN', t('mini.lowcode.action.externalHostForbidden'))
      }
      platform.openExternal(url)
      return { ok: true }
    }
    return reject('ACTION_CONFIG_INVALID', t('mini.lowcode.action.navTargetInvalid'))
  }

  function runById(actionId: string, depth: number, context: ActionContext): ActionResult {
    const action = findAction(actionId)
    if (!action) return reject('ACTION_NOT_FOUND', t('mini.lowcode.action.actionNotFound', { actionId }))
    if (depth > MAX_LOGIN_CHAIN_DEPTH) return reject('LOGIN_CHAIN_TOO_DEEP', t('mini.lowcode.action.loginChainTooDeep'))

    switch (action.actionType) {
      case 'navigate':
        return runNavigate(action, context)
      case 'back':
        platform.navigateBack()
        return { ok: true }
      case 'login-gate': {
        const continueId = String(action.config.continueActionId ?? '')
        const next = findAction(continueId)
        if (!next) return reject('ACTION_NOT_FOUND', t('mini.lowcode.action.continueActionNotFound', { actionId: continueId }))
        if (next.actionType === 'navigate' && next.config.target === 'external-link') {
          return reject('LOGIN_CHAIN_OPEN_REDIRECT', t('mini.lowcode.action.loginChainOpenRedirect'))
        }
        if (!platform.isAuthenticated()) {
          platform.navigateToLogin(platform.currentPath())
          return { ok: true, code: 'LOGIN_REQUIRED' }
        }
        return runById(continueId, depth + 1, context)
      }
      case 'open-modal':
        void platform.showModal(String(action.config.title ?? ''), String(action.config.content ?? ''))
        return { ok: true }
      case 'copy-text':
        // 成功/失败提示都由 platform.setClipboard 自己发（含非安全上下文的长按指引）。
        // 这里再无条件 toast "已复制" 会在失败时和指引同时出现、互相打脸（审查 P1-5）。
        platform.setClipboard(String(action.config.text ?? ''))
        return { ok: true }
      case 'call-phone': {
        const phoneNumber = String(action.config.phoneNumber ?? '')
        void platform.showModal(t('mini.lowcode.action.callPhoneTitle'), phoneNumber).then((confirmed) => {
          if (confirmed) platform.callPhone(phoneNumber)
        })
        return { ok: true }
      }
      case 'share':
        platform.sharePage(String(action.config.title ?? ''))
        return { ok: true }
      case 'track-event': {
        const resolved = resolveParams(action.config.params, context)
        if (resolved.error !== undefined) return reject(resolved.error.code, resolved.error.message)
        platform.track(String(action.config.eventKey ?? ''), resolved.params)
        return { ok: true }
      }
      case 'native-business-action': {
        const key = String(action.config.nativeActionKey ?? '')
        const registration = findNativeAction(key)
        if (!registration) {
          return reject('NATIVE_ACTION_NOT_REGISTERED', t('mini.lowcode.action.nativeActionNotRegistered', { key }))
        }
        const resolved = resolveParams(action.config.params, context)
        if (resolved.error !== undefined) return reject(resolved.error.code, resolved.error.message)
        const { query, error } = buildQuery(resolved.params, registration.allowedParams)
        if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
        if (!requireAuthOrLogin(registration.requiresAuth)) return { ok: true, code: 'LOGIN_REQUIRED' }
        platform.navigateTo(appendNativeBypass(schema.pageKey, registration.path + query))
        return { ok: true }
      }
      case 'form-submit': {
        // 表单提交：收集页面内表单字段值（用户实时输入），按 fieldMapping 映射到
        // 原生业务页参数并预填跳转。字段值运行时收集，租户上下文字段在 Schema 层已被拒绝，
        // 此处仍与 buildQuery 的白名单做双保险。
        const key = String(action.config.nativeActionKey ?? '')
        const registration = findNativeAction(key)
        if (!registration) {
          return reject('NATIVE_ACTION_NOT_REGISTERED', t('mini.lowcode.action.nativeActionNotRegistered', { key }))
        }
        const fieldMapping = action.config.fieldMapping as Record<string, string> | undefined
        if (!fieldMapping || typeof fieldMapping !== 'object') {
          return reject('FORM_MAPPING_INVALID', t('mini.lowcode.action.formMappingMissing'))
        }
        const formValues = platform.getFormValues()
        const params: Record<string, { type: 'literal'; value: string }> = {}
        for (const [paramKey, fieldKey] of Object.entries(fieldMapping)) {
          const value = formValues[fieldKey]
          if (value !== undefined && value !== '') {
            params[paramKey] = { type: 'literal', value }
          }
        }
        const resolved = resolveParams(params, context)
        if (resolved.error !== undefined) return reject(resolved.error.code, resolved.error.message)
        const { query, error } = buildQuery(resolved.params, registration.allowedParams)
        if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
        if (!requireAuthOrLogin(registration.requiresAuth)) return { ok: true, code: 'LOGIN_REQUIRED' }
        platform.navigateTo(appendNativeBypass(schema.pageKey, registration.path + query))
        return { ok: true }
      }
      case 'settings-save': {
        // 设置写回：操作表固定接口与字段。只收登记字段，缺必填就整单失败——
        // 隐私接口是全量 upsert，半个 body 会把未提交的字段写成默认值（静默改用户设置）。
        const operationKey = String(action.config.operationKey ?? '')
        const operation = findSettingsOperation(operationKey)
        if (!operation) {
          return reject('SETTINGS_OPERATION_UNKNOWN', t('mini.lowcode.action.settingsOperationUnknown', { key: operationKey }))
        }
        const formValues = platform.getFormValues()
        const payload: Record<string, unknown> = {}
        /** 字段名同样是注册表中文（契约数据），展示前按 operationKey + formKey 取译文。 */
        const fieldLabelOf = (field: { formKey: string; label: string }) =>
          registryText(`mini.lowcode.action.settingsFields.${operation.operationKey}.${field.formKey}`, field.label)
        for (const field of operation.fields) {
          const raw = formValues[field.formKey]
          if (raw === undefined || raw === '') {
            if (field.required) {
              return reject(
                'SETTINGS_FIELD_MISSING',
                t('mini.lowcode.action.settingsFieldMissing', { label: fieldLabelOf(field), formKey: field.formKey }),
              )
            }
            continue
          }
          if (field.type === 'boolean') {
            if (raw !== 'true' && raw !== 'false') {
              return reject(
                'SETTINGS_FIELD_INVALID',
                t('mini.lowcode.action.settingsFieldInvalid', { label: fieldLabelOf(field), value: raw }),
              )
            }
            payload[field.payloadKey] = raw === 'true'
          } else {
            payload[field.payloadKey] = raw
          }
        }
        if (typeof platform.saveSettings !== 'function') {
          return reject('SETTINGS_PLATFORM_UNAVAILABLE', t('mini.lowcode.action.settingsPlatformUnavailable'))
        }
        if (settingsSaveInFlight) {
          platform.toast(t('mini.lowcode.action.settingsSaving'))
          return { ok: true, code: 'SETTINGS_SAVE_IN_FLIGHT' }
        }
        settingsSaveInFlight = true
        // 执行器对外是同步契约（事件系统只拿 actionId、同步返回接受/拒绝），
        // 网络写回不能在这里 await——校验全过后把请求发出去，结果用 toast 告知，
        // 失败既不改本地状态也不吞掉（catch 兜住宿主异常）。
        // 网络写回必须给宿主一个可等待的完成信号：执行器仍同步返回“已受理”，
        // 但把真实 promise 放在 pending，按钮据此显示 loading 并在 finally 后复位。
        const pending = platform.saveSettings(operation.operationKey, payload)
          .then((result) => {
            if (!result.ok) {
              platform.toast(result.message ?? t('mini.lowcode.action.settingsSaveFailed'))
              return
            }
            platform.toast(registryText(`mini.lowcode.action.settingsSaved.${operation.operationKey}`, operation.successMessage))
            platform.track('lowcode.settings.saved', { operationKey: operation.operationKey })
          })
          .catch(() => platform.toast(t('mini.lowcode.action.settingsSaveFailedRetry')))
          .finally(() => {
            settingsSaveInFlight = false
          })
        return { ok: true, pending }
      }
      default:
        return reject('ACTION_TYPE_FORBIDDEN', t('mini.lowcode.action.actionTypeForbidden', { type: action.actionType }))
    }
  }

  return {
    /** 执行页面 Schema 中登记的动作（事件系统只允许传 actionId，不允许传动作体）；
     *  列表现场点击可携带该行数据，供 item 类型参数解析。 */
    run(actionId: string, context: ActionContext = {}): ActionResult {
      return runById(actionId, 0, context)
    },
  }
}
