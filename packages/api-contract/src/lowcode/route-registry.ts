/**
 * 低代码路由注册表与导航校验（阶段四，工程手册 §6.3）。
 *
 * - 站内跳转只能指向登记页面；H5/小程序路由都必须是登记路由（精确匹配）；
 * - 外链域名必须在平台白名单（feige.com 及其子域）；
 * - 导航参数键必须在目标页 allowedParams 白名单内；租户上下文字段永不放行；
 * - login-gate 继续链不允许成环、不允许把登录后的用户带去外链（开放重定向）。
 */
import type { components } from '../../generated/typescript/schema'
import type { LowcodeSchemaIssue } from './page-schema-v3'
import { findLowcodeNativeAction } from './native-actions'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface LowcodePageRouteRegistration {
  pageKey: string
  h5?: string
  miniProgram?: string
  /** 导航参数键白名单；未声明表示不允许任何参数 */
  allowedParams?: readonly string[]
  requiresAuth?: boolean
}

/**
 * 首期登记路由：3 个低代码页面 + 动作可到达的原生页（页面纳管清单批次 C 的受控入口）。
 * 扩展登记必须同步《页面纳管清单》，不允许只在这里加。
 */
export const LOWCODE_PAGE_ROUTES: readonly LowcodePageRouteRegistration[] = [
  { pageKey: 'home', h5: '/home', miniProgram: '/v2/pages/lowcode/index' },
  {
    pageKey: 'activity-detail',
    h5: '/activity',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['activityId', 'from'],
  },
  {
    pageKey: 'product-detail',
    h5: '/product',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['listingId', 'from'],
  },
  { pageKey: 'auth', h5: '/auth', miniProgram: '/v2/pages/auth/index', requiresAuth: false },
  { pageKey: 'campus', h5: '/campus', miniProgram: '/v2/pages-trade/campus/index', allowedParams: ['activityId'] },
  { pageKey: 'publish', h5: '/publish', miniProgram: '/v2/pages/publish/index', requiresAuth: true, allowedParams: [] },
  {
    pageKey: 'chat',
    miniProgram: '/v2/pages/chat/index',
    requiresAuth: true,
    allowedParams: ['targetUserId'],
  },
  {
    pageKey: 'secondhand-order',
    h5: '/trade/secondhand',
    miniProgram: '/v2/pages-trade/secondhand-order/index',
    requiresAuth: true,
    allowedParams: ['listingId', 'mode'],
  },
  {
    pageKey: 'secondhand-list',
    h5: '/secondhand',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['keyword', 'category', 'page'],
  },
  { pageKey: 'forum-home', h5: '/forum', miniProgram: '/v2/pages/lowcode/index' },
  { pageKey: 'errand-publish', h5: '/errand', miniProgram: '/v2/pages/lowcode/index' },
  { pageKey: 'feed', h5: '/feed', miniProgram: '/v2/pages/feed/index' },
  { pageKey: 'profile', h5: '/profile', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'activity-list', h5: '/list', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['page'] },
  { pageKey: 'article', h5: '/article', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['articleId'] },
  {
    pageKey: 'listing-publish',
    h5: '/trade/publish',
    miniProgram: '/v2/pages-trade/listing-publish/index',
    requiresAuth: true,
    allowedParams: [],
  },
  { pageKey: 'wallet', h5: '/wallet', miniProgram: '/v2/pages-trade/wallet/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'address-book', h5: '/address-book', miniProgram: '/v2/pages-trade/address-book/index', requiresAuth: true, allowedParams: ['mode'] },
  { pageKey: 'favorites', h5: '/favorites', miniProgram: '/v2/pages-trade/favorites/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'membership', h5: '/membership', miniProgram: '/v2/pages-trade/membership/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'notifications', h5: '/notifications', miniProgram: '/v2/pages-trade/notifications/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'search', h5: '/search', miniProgram: '/v2/pages-trade/search/index', requiresAuth: true, allowedParams: ['scope'] },
  { pageKey: 'security', h5: '/security', miniProgram: '/v2/pages-trade/security/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'settings', h5: '/settings', miniProgram: '/v2/pages/settings/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'topics', h5: '/topics', miniProgram: '/v2/pages/topics/index' },
  { pageKey: 'topic-feed', h5: '/topic', miniProgram: '/v2/pages/topic-feed/index', allowedParams: ['topicId', 'page'] },
  { pageKey: 'content-detail', h5: '/content', miniProgram: '/v2/pages/content-detail/index', allowedParams: ['articleId'] },
  { pageKey: 'user-profile', h5: '/user', miniProgram: '/v2/pages/user-profile/index', allowedParams: ['userId', 'from'] },
  { pageKey: 'errand-order', h5: '/errand/orders', miniProgram: '/v2/pages-trade/errand-order/index', requiresAuth: true, allowedParams: ['orderNo'] },
  { pageKey: 'feedback', h5: '/feedback', miniProgram: '/v2/pages/feedback/index', requiresAuth: true, allowedParams: [] },
]

/** 平台外链域名白名单：精确域或其子域。 */
export const LOWCODE_EXTERNAL_LINK_HOSTS: readonly string[] = ['feige.com']

/** 登录上下文永远不能触碰的参数键（与页面参数禁列同源口径）。 */
const FORBIDDEN_NAV_PARAM_KEYS: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']

export function findPageRoute(pageKey: string): LowcodePageRouteRegistration | null {
  return LOWCODE_PAGE_ROUTES.find((r) => r.pageKey === pageKey) ?? null
}

const EXTERNAL_URL_SHAPE = /^https:\/\/([a-zA-Z0-9.-]+)(:\d+)?(\/|$)/

/** https 外链且 host 命中白名单（精确或子域）才放行。 */
export function isAllowedExternalUrl(rawUrl: string): boolean {
  if (!rawUrl.startsWith('https://')) return false
  const match = rawUrl.match(EXTERNAL_URL_SHAPE)
  if (!match) return false
  const host = match[1].toLowerCase()
  return LOWCODE_EXTERNAL_LINK_HOSTS.some((allowed) => host === allowed || host.endsWith('.' + allowed))
}

interface NavigateActionView {
  id: string
  actionType: string
  config: {
    target?: string
    pageKey?: string
    route?: string
    externalUrl?: string
    continueActionId?: string
    nativeActionKey?: string
    fieldMapping?: Record<string, string>
    params?: Record<string, { type: string; value: string }>
  }
}

function checkParamKeys(
  params: Record<string, unknown> | undefined,
  allowedParams: readonly string[] | undefined,
  path: string,
  issues: LowcodeSchemaIssue[],
): void {
  for (const key of Object.keys(params ?? {})) {
    if (FORBIDDEN_NAV_PARAM_KEYS.includes(key)) {
      issues.push({ code: 'NAV_PARAM_FORBIDDEN', path: path + '.' + key, message: '导航参数 "' + key + '" 属于租户上下文，永不允许通过页面参数传递' })
      continue
    }
    if (allowedParams !== undefined && !allowedParams.includes(key)) {
      issues.push({ code: 'NAV_PARAM_NOT_ALLOWED', path: path + '.' + key, message: '目标页面不接受参数 "' + key + '"（白名单：' + (allowedParams.join(', ') || '无') + '）' })
    }
  }
}

function checkNavigateParams(
  action: NavigateActionView,
  path: string,
  registration: LowcodePageRouteRegistration | null,
  issues: LowcodeSchemaIssue[],
): void {
  checkParamKeys(action.config.params as Record<string, unknown> | undefined, registration?.allowedParams, path + '.config.params', issues)
}

/**
 * 原生动作目标校验：key 必须在注册表内，参数键必须在目标原生页的 allowedParams 内。
 * 未登记的 key 或白名单外参数在发布前就拒绝——端侧运行时再拦一次是纵深，不是唯一闸门。
 */
function checkNativeAction(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const key = String(action.config.nativeActionKey ?? '')
  const registration = findLowcodeNativeAction(key)
  if (!registration) {
    issues.push({ code: 'NATIVE_ACTION_NOT_REGISTERED', path: path + '.config.nativeActionKey', message: '原生动作 "' + key + '" 未在注册表登记' })
    return
  }
  checkParamKeys(action.config.params as Record<string, unknown> | undefined, registration.allowedParams, path + '.config.params', issues)
}

function checkFormSubmit(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const key = String(action.config.nativeActionKey ?? '')
  const registration = findLowcodeNativeAction(key)
  if (!registration) {
    issues.push({ code: 'NATIVE_ACTION_NOT_REGISTERED', path: path + '.config.nativeActionKey', message: 'form-submit 引用的原生动作 "' + key + '" 未在注册表登记' })
    return
  }
  const mapping = action.config.fieldMapping
  if (typeof mapping !== 'object' || mapping === null || Array.isArray(mapping)) {
    issues.push({ code: 'ACTION_CONFIG_INVALID', path: path + '.config.fieldMapping', message: 'fieldMapping 必须是 { 参数名: 表单字段 key } 对象' })
    return
  }
  for (const paramKey of Object.keys(mapping)) {
    if (FORBIDDEN_NAV_PARAM_KEYS.includes(paramKey)) {
      issues.push({ code: 'NAV_PARAM_FORBIDDEN', path: path + '.config.fieldMapping.' + paramKey, message: '表单映射参数 "' + paramKey + '" 属于租户上下文，永不允许传递' })
      continue
    }
    if (!registration.allowedParams.includes(paramKey)) {
      issues.push({ code: 'NAV_PARAM_NOT_ALLOWED', path: path + '.config.fieldMapping.' + paramKey, message: '原生动作 ' + key + ' 不接受参数 "' + paramKey + '"（白名单：' + (registration.allowedParams.join(', ') || '无') + '）' })
    }
  }
}

function routeRegistrationFor(target: string, route: string): LowcodePageRouteRegistration | null {
  return LOWCODE_PAGE_ROUTES.find((r) => (target === 'h5-route' ? r.h5 === route : r.miniProgram === route)) ?? null
}

function checkNavigate(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const target = action.config.target
  if (target === 'internal-page') {
    const registration = findPageRoute(String(action.config.pageKey))
    if (!registration) {
      issues.push({ code: 'PAGE_KEY_NOT_REGISTERED', path: path + '.config.pageKey', message: 'pageKey "' + String(action.config.pageKey) + '" 未在路由注册表登记' })
      return
    }
    checkNavigateParams(action, path, registration, issues)
    return
  }
  if (target === 'mini-program-route' || target === 'h5-route') {
    const route = String(action.config.route ?? '')
    const registration = routeRegistrationFor(target, route)
    if (!registration) {
      issues.push({ code: 'ROUTE_NOT_REGISTERED', path: path + '.config.route', message: '路由 "' + route + '" 不是登记路由（目标端 ' + target + '）' })
      return
    }
    checkNavigateParams(action, path, registration, issues)
    return
  }
  if (target === 'external-link') {
    if (!isAllowedExternalUrl(String(action.config.externalUrl ?? ''))) {
      issues.push({ code: 'EXTERNAL_HOST_FORBIDDEN', path: path + '.config.externalUrl', message: '外链域名不在平台白名单 [' + LOWCODE_EXTERNAL_LINK_HOSTS.join(', ') + '] 内' })
    }
  }
}

/**
 * login-gate 继续链检查：成环 → LOGIN_CHAIN_CYCLE；
 * 链上任何一步到达 navigate(external-link) → LOGIN_CHAIN_OPEN_REDIRECT（登录后不得被带去外站）。
 */
function checkLoginChains(actions: readonly NavigateActionView[], issues: LowcodeSchemaIssue[]): void {
  const byId = new Map(actions.map((a) => [a.id, a]))
  for (const action of actions) {
    if (action.actionType !== 'login-gate') continue
    const visited = new Set<string>([action.id])
    let cursor = byId.get(String(action.config.continueActionId))
    let depth = 0
    while (cursor && depth <= 8) {
      if (visited.has(cursor.id)) {
        issues.push({ code: 'LOGIN_CHAIN_CYCLE', path: 'actions.' + action.id, message: 'login-gate 继续链在 "' + cursor.id + '" 成环' })
        return
      }
      visited.add(cursor.id)
      if (cursor.actionType === 'navigate' && cursor.config.target === 'external-link') {
        issues.push({ code: 'LOGIN_CHAIN_OPEN_REDIRECT', path: 'actions.' + action.id, message: '登录后继续链经过外链动作 "' + cursor.id + '"——禁止把登录回跳导向外站（开放重定向）' })
        return
      }
      if (cursor.actionType !== 'login-gate') break
      cursor = byId.get(String(cursor.config.continueActionId))
      depth += 1
    }
  }
}

/** 发布前路由校验（§6.3）：动作导航、外链白名单、参数白名单、原生动作、登录链安全。 */
export function validateSchemaRoutes(schema: LowcodePageSchemaV3): LowcodeSchemaIssue[] {
  const issues: LowcodeSchemaIssue[] = []
  const actions = (schema.actions ?? []) as unknown as readonly NavigateActionView[]
  for (const [index, action] of actions.entries()) {
    if (action.actionType === 'navigate') {
      checkNavigate(action, 'actions[' + index + ']', issues)
    } else if (action.actionType === 'native-business-action') {
      checkNativeAction(action, 'actions[' + index + ']', issues)
    } else if (action.actionType === 'form-submit') {
      checkFormSubmit(action, 'actions[' + index + ']', issues)
    }
  }
  checkLoginChains(actions, issues)
  return issues
}
