/**
 * 动作执行器测试（阶段四，工程手册 §6.1/§6.4）。
 * 平台能力全部 fake；钉住白名单导航、登录闸门回跳（防开放重定向）、
 * 外链白名单、原生动作注册、拒绝动作可见且上报。
 */
import { describe, expect, it, vi } from 'vitest'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { createActionRunner, findNativeAction, type ActionPlatform } from './action-executor'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

function schemaWithActions(actions: unknown): LowcodePageSchemaV3 {
  return { actions } as unknown as LowcodePageSchemaV3
}

function fakePlatform(overrides: Partial<ActionPlatform> = {}): ActionPlatform & Record<string, ReturnType<typeof vi.fn>> {
  const platform = {
    navigateTo: vi.fn(),
    currentPath: vi.fn(() => '/v2/pages/home/index'),
    navigateToLogin: vi.fn(),
    isAuthenticated: vi.fn(() => true),
    showModal: vi.fn(async () => true),
    setClipboard: vi.fn(),
    callPhone: vi.fn(),
    openExternal: vi.fn(),
    sharePage: vi.fn(),
    track: vi.fn(),
    toast: vi.fn(),
    ...overrides,
  }
  return platform as ActionPlatform & Record<string, ReturnType<typeof vi.fn>>
}

describe('createActionRunner', () => {
  it('站内导航：登记 pageKey + 白名单参数放行，拼参跳转', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'go', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'literal', value: 'abc123' } } } },
    ]), platform)
    const result = runner.run('go')
    expect(result.ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/lowcode/index?pageKey=activity-detail&activityId=abc123')
  })

  it('未知 pageKey / 未登记路由 / 白名单外参数均拒绝且上报', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'a1', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'secret' } },
      { id: 'a2', actionType: 'navigate', config: { target: 'h5-route', route: '/nowhere' } },
      { id: 'a3', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { callback: { type: 'literal', value: 'x' } } } },
    ]), platform)
    expect(runner.run('a1').code).toBe('PAGE_KEY_NOT_REGISTERED')
    expect(runner.run('a2').code).toBe('ROUTE_NOT_REGISTERED')
    expect(runner.run('a3').code).toBe('NAV_PARAM_NOT_ALLOWED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
    expect(platform.track).toHaveBeenCalledWith('lowcode.action.rejected', expect.objectContaining({ code: 'NAV_PARAM_NOT_ALLOWED' }))
  })

  it('租户上下文参数在运行时被二次拒绝', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'a4', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { schoolId: { type: 'literal', value: '42' } } } },
    ]), platform)
    expect(runner.run('a4').code).toBe('NAV_PARAM_NOT_ALLOWED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('需要登录的页面：未登录跳登录并回跳当前页（不是攻击者给的地址）', () => {
    const platform = fakePlatform({ isAuthenticated: vi.fn(() => false) })
    const runner = createActionRunner(schemaWithActions([
      { id: 'a5', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'publish' } },
    ]), platform)
    const result = runner.run('a5')
    expect(result.code).toBe('LOGIN_REQUIRED')
    expect(platform.navigateToLogin).toHaveBeenCalledWith('/v2/pages/home/index')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('登录闸门：未登录 → 登录页；已登录 → 继续执行链上动作', () => {
    const unauth = fakePlatform({ isAuthenticated: vi.fn(() => false) })
    const runnerUnauth = createActionRunner(schemaWithActions([
      { id: 'g1', actionType: 'login-gate', config: { continueActionId: 't1' } },
      { id: 't1', actionType: 'track-event', config: { eventKey: 'activity.signup.tap' } },
    ]), unauth)
    expect(runnerUnauth.run('g1').code).toBe('LOGIN_REQUIRED')
    expect(unauth.track).not.toHaveBeenCalledWith('activity.signup.tap', expect.anything())

    const auth = fakePlatform()
    const runnerAuth = createActionRunner(schemaWithActions([
      { id: 'g2', actionType: 'login-gate', config: { continueActionId: 't2' } },
      { id: 't2', actionType: 'track-event', config: { eventKey: 'activity.signup.tap' } },
    ]), auth)
    expect(runnerAuth.run('g2').ok).toBe(true)
    expect(auth.track).toHaveBeenCalledWith('activity.signup.tap', {})
  })

  it('登录后继续链指向外链：运行时二次拒绝（防开放重定向纵深）', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'g3', actionType: 'login-gate', config: { continueActionId: 'e1' } },
      { id: 'e1', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://feige.com/x' } },
    ]), platform)
    expect(runner.run('g3').code).toBe('LOGIN_CHAIN_OPEN_REDIRECT')
    expect(platform.openExternal).not.toHaveBeenCalled()
  })

  it('外链：白名单内放行，白名单外拒绝', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'ok1', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://docs.feige.com/guide' } },
      { id: 'bad1', actionType: 'navigate', config: { target: 'external-link', externalUrl: 'https://evil.example.com' } },
    ]), platform)
    expect(runner.run('ok1').ok).toBe(true)
    expect(platform.openExternal).toHaveBeenCalledWith('https://docs.feige.com/guide')
    expect(runner.run('bad1').code).toBe('EXTERNAL_HOST_FORBIDDEN')
  })

  it('open-modal / copy-text / call-phone（需确认）/ share / track-event', async () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'm1', actionType: 'open-modal', config: { title: '提示', content: '内容' } },
      { id: 'c1', actionType: 'copy-text', config: { text: '校园好物' } },
      { id: 'p1', actionType: 'call-phone', config: { phoneNumber: '0755-1234567' } },
      { id: 's1', actionType: 'share', config: { title: '飞鸽校园' } },
      { id: 't9', actionType: 'track-event', config: { eventKey: 'page.view', params: { from: { type: 'literal', value: 'home' } } } },
    ]), platform)
    expect(runner.run('m1').ok).toBe(true)
    expect(platform.showModal).toHaveBeenCalledWith('提示', '内容')
    runner.run('c1')
    expect(platform.setClipboard).toHaveBeenCalledWith('校园好物')
    runner.run('p1')
    await vi.waitFor(() => expect(platform.callPhone).toHaveBeenCalledWith('0755-1234567'))
    runner.run('s1')
    expect(platform.sharePage).toHaveBeenCalledWith('飞鸽校园')
    runner.run('t9')
    expect(platform.track).toHaveBeenCalledWith('page.view', { from: 'home' })
  })

  it('call-phone 用户取消则不拨打', async () => {
    const platform = fakePlatform({ showModal: vi.fn(async () => false) })
    const runner = createActionRunner(schemaWithActions([
      { id: 'p2', actionType: 'call-phone', config: { phoneNumber: '0755-1234567' } },
    ]), platform)
    runner.run('p2')
    await vi.waitFor(() => expect(platform.showModal).toHaveBeenCalled())
    expect(platform.callPhone).not.toHaveBeenCalled()
  })

  it('原生业务动作：注册表命中走原生页，未注册拒绝', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'n1', actionType: 'native-business-action', config: { nativeActionKey: 'trade:secondhand:order-create', params: { listingId: { type: 'literal', value: 'L1' } } } },
      { id: 'n2', actionType: 'native-business-action', config: { nativeActionKey: 'pay:wechat:hack' } },
    ]), platform)
    expect(runner.run('n1').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages-trade/secondhand-order/index?listingId=L1')
    expect(runner.run('n2').code).toBe('NATIVE_ACTION_NOT_REGISTERED')
    expect(findNativeAction('pay:wechat:hack')).toBeNull()
  })

  it('不存在的动作与白名单外动作类型都显式失败', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'x1', actionType: 'invoke-api', config: {} },
    ]), platform)
    expect(runner.run('missing').code).toBe('ACTION_NOT_FOUND')
    expect(runner.run('x1').code).toBe('ACTION_TYPE_FORBIDDEN')
  })
})
