/**
 * 低代码路由安全契约测试（工程手册 §6.3 / §6.4 恶意用例矩阵）。
 * 必须全部被拒并有明确错误码：未知 pageKey、未登记路由、白名单外外链、
 * 租户上下文参数、页面白名单外参数、开放重定向登录链、登录链成环。
 */
import { describe, expect, it } from 'vitest'
import {
  findPageRoute,
  isAllowedExternalUrl,
  LOWCODE_PAGE_ROUTES,
  validateSchemaRoutes,
} from '../src/lowcode/route-registry'
import { instantiateTemplate } from '../src/lowcode/templates'
import type { LowcodePageSchemaV3 } from '../src/lowcode/page-schema-v3'

function schemaWithActions(actions: unknown): LowcodePageSchemaV3 {
  return { actions } as unknown as LowcodePageSchemaV3
}

function codesOf(actions: unknown): string[] {
  return validateSchemaRoutes(schemaWithActions(actions)).map((i) => i.code)
}

describe('路由注册表', () => {
  it('首期登记路由覆盖 3 个低代码页与受控原生入口', () => {
    expect(LOWCODE_PAGE_ROUTES.map((r) => r.pageKey)).toEqual([
      'home', 'activity-detail', 'product-detail', 'auth', 'campus', 'publish', 'chat', 'secondhand-order',
    ])
    expect(findPageRoute('activity-detail')?.allowedParams).toEqual(['activityId', 'from'])
    expect(findPageRoute('home')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('activity-detail')?.miniProgram).toBe('/v2/pages/lowcode/index')
    expect(findPageRoute('product-detail')?.miniProgram).toBe('/v2/pages/lowcode/index')
  })

  it('外链白名单：feige.com 及子域放行，其他一律拒绝', () => {
    expect(isAllowedExternalUrl('https://feige.com/help')).toBe(true)
    expect(isAllowedExternalUrl('https://docs.feige.com/guide')).toBe(true)
    expect(isAllowedExternalUrl('https://evil-feige.com')).toBe(false)
    expect(isAllowedExternalUrl('https://feige.com.evil.example.com')).toBe(false)
    expect(isAllowedExternalUrl('http://feige.com')).toBe(false)
    expect(isAllowedExternalUrl('javascript:alert(1)')).toBe(false)
  })
})

describe('恶意导航用例（§6.4）', () => {
  it('未知 pageKey 被拒', () => {
    expect(codesOf([
      { id: 'a1', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'secret-admin' } },
    ])).toContain('PAGE_KEY_NOT_REGISTERED')
  })

  it('未登记路由被拒（含协议形态路由——Schema 层拦截后此处双保险）', () => {
    expect(codesOf([
      { id: 'a2', actionType: 'navigate', config: { target: 'h5-route', route: '/evil-land' } },
      { id: 'a3', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/pay/bypass' } },
    ])).toEqual(['ROUTE_NOT_REGISTERED', 'ROUTE_NOT_REGISTERED'])
  })

  it('白名单外域名外链被拒', () => {
    expect(codesOf([
      { id: 'a4', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://evil.example.com/x' } },
    ])).toContain('EXTERNAL_HOST_FORBIDDEN')
  })

  it('租户上下文参数被拒（越权切校防线）', () => {
    expect(codesOf([
      { id: 'a5', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { schoolId: { type: 'literal', value: '999' } } } },
    ])).toContain('NAV_PARAM_FORBIDDEN')
  })

  it('页面白名单外参数被拒', () => {
    expect(codesOf([
      { id: 'a6', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { callbackUrl: { type: 'literal', value: 'x' } } } },
    ])).toContain('NAV_PARAM_NOT_ALLOWED')
  })

  it('登录后继续链指向外链 = 开放重定向，被拒', () => {
    expect(codesOf([
      { id: 'g1', actionType: 'login-gate', config: { continueActionId: 'a7' } },
      { id: 'a7', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://feige.com/ok' } },
    ])).toContain('LOGIN_CHAIN_OPEN_REDIRECT')
  })

  it('合法登录链（登录后去站内动作）放行', () => {
    expect(codesOf([
      { id: 'g2', actionType: 'login-gate', config: { continueActionId: 'a8' } },
      { id: 'a8', actionType: 'track-event', config: { eventKey: 'activity.signup.tap' } },
    ])).toEqual([])
  })

  it('登记路由 + 白名单参数的合法导航放行', () => {
    expect(codesOf([
      { id: 'a9', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'literal', value: '0197aaaa' } } } },
      { id: 'a10', actionType: 'navigate', config: { target: 'h5-route', route: '/campus' } },
    ])).toEqual([])
  })
})

describe('模板路由安全', () => {
  it('三模板通过路由校验（站内跳转/登记路由/参数均在白名单内）', () => {
    for (const key of ['campus-home-v1', 'activity-detail-v1', 'product-detail-v1']) {
      expect(validateSchemaRoutes(instantiateTemplate(key)), key).toEqual([])
    }
  })
})
