import { t } from '../../i18n'
/**
 * 低代码动作执行器（阶段四，工程手册 §6.1）。
 *
 * - 只执行 Schema 动作白名单内的 9 类动作；平台能力全部注入（weapp/H5 适配器由宿主提供）；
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

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface ActionPlatform {
  navigateTo(path: string): void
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
  /** 页面内表单字段收集值（form-submit 动作读取；宿主用 use-lowcode-page 的 formValues 提供） */
  getFormValues(): Record<string, string>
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
}

const FORBIDDEN_NAV_PARAM_KEYS: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']
const MAX_LOGIN_CHAIN_DEPTH = 4
const MAX_RESOLVED_PARAM_LENGTH = 256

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

export function createActionRunner(schema: LowcodePageSchemaV3, platform: ActionPlatform) {
  const actions = schema.actions ?? []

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
          return { params: {}, error: { code: 'NAV_PARAM_NOT_ALLOWED', message: `动作参数 ${key} 不能取租户上下文字段 ${spec.value}` } }
        }
        const value = context.item ? readItemField(context.item, spec.value) : null
        if (value === null) {
          return { params: {}, error: { code: 'ITEM_PARAM_MISSING', message: `动作参数 ${key} 需要列表行数据（字段 ${spec.value}）` } }
        }
        params[key] = value
        continue
      }
      if (spec.type === 'route') {
        if (FORBIDDEN_NAV_PARAM_KEYS.includes(spec.value)) {
          return { params: {}, error: { code: 'NAV_PARAM_NOT_ALLOWED', message: `动作参数 ${key} 不能取租户上下文字段 ${spec.value}` } }
        }
        const value = context.routeContext?.[spec.value]
        if (typeof value !== 'string' || value === '' || value.length > MAX_RESOLVED_PARAM_LENGTH) {
          return { params: {}, error: { code: 'ROUTE_PARAM_MISSING', message: `动作参数 ${key} 需要页面路由参数 ${spec.value}` } }
        }
        params[key] = value
        continue
      }
      return { params: {}, error: { code: 'ACTION_CONFIG_INVALID', message: `参数 ${key} 的类型 ${String(spec.type)} 不受支持` } }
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
        return { query: '', error: `导航参数 ${key} 属于租户上下文，已拒绝` }
      }
      if (allowedParams !== undefined && !allowedParams.includes(key)) {
        return { query: '', error: `目标页面不接受参数 ${key}` }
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
        return reject('PAGE_KEY_NOT_REGISTERED', `页面 ${String(config.pageKey)} 未登记，无法跳转`)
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
      platform.navigateTo(path)
      return { ok: true }
    }
    if (config.target === 'mini-program-route' || config.target === 'h5-route') {
      const route = String(config.route ?? '')
      const field = config.target === 'h5-route' ? 'h5' as const : 'miniProgram' as const
      const registration = LOWCODE_PAGE_ROUTES.find((r) => r[field] === route) ?? null
      if (!registration) {
        return reject('ROUTE_NOT_REGISTERED', `路由 ${route} 未登记，无法跳转`)
      }
      const { query, error } = buildQuery(resolved.params, registration.allowedParams)
      if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
      if (!requireAuthOrLogin(registration.requiresAuth === true)) return { ok: true, code: 'LOGIN_REQUIRED' }
      platform.navigateTo(route + query)
      return { ok: true }
    }
    if (config.target === 'external-link') {
      const url = String(config.externalUrl ?? '')
      if (!isAllowedExternalUrl(url)) {
        return reject('EXTERNAL_HOST_FORBIDDEN', '外链域名不在平台白名单内')
      }
      platform.openExternal(url)
      return { ok: true }
    }
    return reject('ACTION_CONFIG_INVALID', '导航目标不合法')
  }

  function runById(actionId: string, depth: number, context: ActionContext): ActionResult {
    const action = findAction(actionId)
    if (!action) return reject('ACTION_NOT_FOUND', `动作 ${actionId} 不存在`)
    if (depth > MAX_LOGIN_CHAIN_DEPTH) return reject('LOGIN_CHAIN_TOO_DEEP', '登录后继续链过深')

    switch (action.actionType) {
      case 'navigate':
        return runNavigate(action, context)
      case 'login-gate': {
        const continueId = String(action.config.continueActionId ?? '')
        const next = findAction(continueId)
        if (!next) return reject('ACTION_NOT_FOUND', `登录后继续动作 ${continueId} 不存在`)
        if (next.actionType === 'navigate' && next.config.target === 'external-link') {
          return reject('LOGIN_CHAIN_OPEN_REDIRECT', '登录后不允许跳转外站')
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
        platform.setClipboard(String(action.config.text ?? ''))
        platform.toast(t('mini.common.copied'))
        return { ok: true }
      case 'call-phone': {
        const phoneNumber = String(action.config.phoneNumber ?? '')
        void platform.showModal('拨打客服电话', phoneNumber).then((confirmed) => {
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
          return reject('NATIVE_ACTION_NOT_REGISTERED', `原生动作 ${key} 未注册`)
        }
        const resolved = resolveParams(action.config.params, context)
        if (resolved.error !== undefined) return reject(resolved.error.code, resolved.error.message)
        const { query, error } = buildQuery(resolved.params, registration.allowedParams)
        if (error !== undefined) return reject('NAV_PARAM_NOT_ALLOWED', error)
        if (!requireAuthOrLogin(registration.requiresAuth)) return { ok: true, code: 'LOGIN_REQUIRED' }
        platform.navigateTo(registration.path + query)
        return { ok: true }
      }
      case 'form-submit': {
        // 表单提交：收集页面内表单字段值（用户实时输入），按 fieldMapping 映射到
        // 原生业务页参数并预填跳转。字段值运行时收集，租户上下文字段在 Schema 层已被拒绝，
        // 此处仍与 buildQuery 的白名单做双保险。
        const key = String(action.config.nativeActionKey ?? '')
        const registration = findNativeAction(key)
        if (!registration) {
          return reject('NATIVE_ACTION_NOT_REGISTERED', `原生动作 ${key} 未注册`)
        }
        const fieldMapping = action.config.fieldMapping as Record<string, string> | undefined
        if (!fieldMapping || typeof fieldMapping !== 'object') {
          return reject('FORM_MAPPING_INVALID', 'form-submit 缺少 fieldMapping')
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
        platform.navigateTo(registration.path + query)
        return { ok: true }
      }
      default:
        return reject('ACTION_TYPE_FORBIDDEN', `动作类型 ${action.actionType} 不在白名单内`)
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
