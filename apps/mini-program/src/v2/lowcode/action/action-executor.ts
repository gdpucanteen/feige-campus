import { t } from '../../i18n'
/**
 * 低代码动作执行器（阶段四，工程手册 §6.1）。
 *
 * - 只执行 Schema 动作白名单内的 8 类动作；平台能力全部注入（weapp/H5 适配器由宿主提供）；
 * - 站内导航只走登记路由；导航参数键双保险（Schema 层 + 此处运行时）过滤；
 * - 登录闸门：未登录跳登录页并回跳"当前页"（回跳目标取自运行时真实路径，
 *   结构上杜绝开放重定向）；登录后继续链若指向外链，运行时二次拒绝；
 * - native-business-action 只能命中注册表；未注册动作显式拒绝并埋点上报。
 */
import type { components } from '@api-schema'
import { findPageRoute, isAllowedExternalUrl, LOWCODE_PAGE_ROUTES } from '../../../../../../packages/api-contract/src/lowcode/route-registry'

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

export interface NativeActionRegistration {
  key: string
  path: string
  requiresAuth: boolean
  allowedParams: readonly string[]
}

/** 原生业务动作注册表：key 只能映射到页面纳管清单批次 C 已登记的原生页。 */
export const NATIVE_BUSINESS_ACTIONS: readonly NativeActionRegistration[] = [
  { key: 'auth:login:start', path: '/v2/pages/auth/index', requiresAuth: false, allowedParams: [] },
  { key: 'content:post:create', path: '/v2/pages/publish/index', requiresAuth: true, allowedParams: [] },
  { key: 'trade:secondhand:order-create', path: '/v2/pages-trade/secondhand-order/index', requiresAuth: true, allowedParams: ['listingId', 'mode'] },
  { key: 'trade:secondhand:contact-dm', path: '/v2/pages/chat/index', requiresAuth: true, allowedParams: ['targetUserId'] },
  { key: 'trade:errand:order-create', path: '/v2/pages-trade/errand-publish/index', requiresAuth: true, allowedParams: ['pickupPoint', 'deliverToPoint', 'itemType', 'itemDescription', 'itemValueYuanText', 'tipYuanText'] },
]

export function findNativeAction(key: string): NativeActionRegistration | null {
  return NATIVE_BUSINESS_ACTIONS.find((a) => a.key === key) ?? null
}

export interface ActionResult {
  ok: boolean
  code?: string
  message?: string
}

const FORBIDDEN_NAV_PARAM_KEYS: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']
const MAX_LOGIN_CHAIN_DEPTH = 4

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

  function buildQuery(
    params: ActionView['config']['params'],
    allowedParams: readonly string[] | undefined,
  ): { query: string; error?: string } {
    const keys = Object.keys(params ?? {})
    for (const key of keys) {
      if (FORBIDDEN_NAV_PARAM_KEYS.includes(key)) {
        return { query: '', error: `导航参数 ${key} 属于租户上下文，已拒绝` }
      }
      if (allowedParams !== undefined && !allowedParams.includes(key)) {
        return { query: '', error: `目标页面不接受参数 ${key}` }
      }
    }
    const search = keys
      .map((key) => `${encodeURIComponent(key)}=${encodeURIComponent(String(params?.[key]?.value ?? ''))}`)
      .join('&')
    return { query: search === '' ? '' : '?' + search }
  }

  function requireAuthOrLogin(requiresAuth: boolean): boolean {
    if (!requiresAuth || platform.isAuthenticated()) return true
    platform.navigateToLogin(platform.currentPath())
    return false
  }

  function runNavigate(action: ActionView): ActionResult {
    const config = action.config
    if (config.target === 'internal-page') {
      const registration = findPageRoute(String(config.pageKey))
      if (!registration) {
        return reject('PAGE_KEY_NOT_REGISTERED', `页面 ${String(config.pageKey)} 未登记，无法跳转`)
      }
      const { query, error } = buildQuery(config.params, registration.allowedParams)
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
      const { query, error } = buildQuery(config.params, registration.allowedParams)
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

  function runById(actionId: string, depth: number): ActionResult {
    const action = findAction(actionId)
    if (!action) return reject('ACTION_NOT_FOUND', `动作 ${actionId} 不存在`)
    if (depth > MAX_LOGIN_CHAIN_DEPTH) return reject('LOGIN_CHAIN_TOO_DEEP', '登录后继续链过深')

    switch (action.actionType) {
      case 'navigate':
        return runNavigate(action)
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
        return runById(continueId, depth + 1)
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
        const literalParams: Record<string, string> = {}
        for (const [key, spec] of Object.entries(action.config.params ?? {})) {
          literalParams[key] = String(spec?.value ?? '')
        }
        platform.track(String(action.config.eventKey ?? ''), literalParams)
        return { ok: true }
      }
      case 'native-business-action': {
        const key = String(action.config.nativeActionKey ?? '')
        const registration = findNativeAction(key)
        if (!registration) {
          return reject('NATIVE_ACTION_NOT_REGISTERED', `原生动作 ${key} 未注册`)
        }
        const { query, error } = buildQuery(action.config.params, registration.allowedParams)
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
        const { query, error } = buildQuery(params, registration.allowedParams)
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
    /** 执行页面 Schema 中登记的动作（事件系统只允许传 actionId，不允许传动作体）。 */
    run(actionId: string): ActionResult {
      return runById(actionId, 0)
    },
  }
}
