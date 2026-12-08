/**
 * 动作执行器测试（阶段四，工程手册 §6.1/§6.4）。
 * 平台能力全部 fake；钉住白名单导航、登录闸门回跳（防开放重定向）、
 * 外链白名单、原生动作注册、拒绝动作可见且上报。
 */
import { describe, expect, it, vi } from 'vitest'
import type { components } from '@api-schema'
import { createActionRunner, findNativeAction, type ActionPlatform } from './action-executor'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

function schemaWithActions(actions: unknown, pageKey?: string): LowcodePageSchemaV3 {
  return { actions, ...(pageKey === undefined ? {} : { pageKey }) } as unknown as LowcodePageSchemaV3
}

function fakePlatform(overrides: Partial<ActionPlatform> = {}): ActionPlatform & Record<string, ReturnType<typeof vi.fn>> {
  const platform = {
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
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
    getFormValues: vi.fn(() => ({})),
    ...overrides,
  }
  return platform as ActionPlatform & Record<string, ReturnType<typeof vi.fn>>
}

describe('createActionRunner', () => {
  it('规则中心目录与指定协议在未登录时可由低代码入口直达', () => {
    const platform = fakePlatform({ isAuthenticated: vi.fn(() => false) })
    const runner = createActionRunner(schemaWithActions([
      { id: 'rules', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'agreement' } },
      { id: 'doc', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'agreement', params: { docKey: { type: 'literal', value: 'TRADING_RULES' } } } },
    ]), platform)
    expect(runner.run('rules').ok).toBe(true)
    expect(runner.run('doc').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenNthCalledWith(1, '/v2/pages/agreement/index')
    expect(platform.navigateTo).toHaveBeenNthCalledWith(2, '/v2/pages/agreement/index?docKey=TRADING_RULES')
    expect(platform.navigateToLogin).not.toHaveBeenCalled()
  })
  it('站内导航：登记 pageKey + 白名单参数放行，拼参跳转', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'go', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'activity-detail', params: { activityId: { type: 'literal', value: 'abc123' } } } },
    ]), platform)
    const result = runner.run('go')
    expect(result.ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/lowcode/index?pageKey=activity-detail&activityId=abc123')
  })

  it('整页低代码回原生写：自动带 __lc=native，避免宿主二次接管成死循环', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'open-native-feedback', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/feedback/index' } },
    ], 'feedback-lowcode'), platform)
    expect(runner.run('open-native-feedback').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/feedback/index?__lc=native')
  })

  it('整页低代码带业务参数回原生：业务参数保留且追加旁路，不互相顶掉', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'open-native-board', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages-trade/errand-order/index', params: { tab: { type: 'literal', value: 'OPEN' } } } },
    ], 'errand-order-lowcode'), platform)
    expect(runner.run('open-native-board').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages-trade/errand-order/index?tab=OPEN&__lc=native')
  })

  it('非整页低代码跳同一原生路由不加旁路（正常入口仍可被已发布方案接管）', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'open-feedback', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/feedback/index' } },
    ], 'help-shell'), platform)
    expect(runner.run('open-feedback').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/feedback/index')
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
    // 复制提示由 setClipboard 自己发：执行器不得再补一条，否则失败时会同时出现"已复制"与失败指引
    expect(platform.toast).not.toHaveBeenCalled()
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

  it('item 参数：从被点击行取字段（标量），缺行/缺字段/对象值显式失败', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'row', actionType: 'navigate', config: { target: 'internal-page', pageKey: 'product-detail', params: { listingId: { type: 'item', value: 'id' } } } },
    ]), platform)
    expect(runner.run('row', { item: { id: 'listing-0197' } }).ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/lowcode/index?pageKey=product-detail&listingId=listing-0197')

    vi.mocked(platform.navigateTo).mockClear()
    expect(runner.run('row').code).toBe('ITEM_PARAM_MISSING')
    expect(runner.run('row', { item: { title: '没有 id' } }).code).toBe('ITEM_PARAM_MISSING')
    expect(runner.run('row', { item: { id: { nested: true } } }).code).toBe('ITEM_PARAM_MISSING')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('route 参数：从页面路由上下文取键，缺键显式失败；租户字段仍被二次拒绝', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'signup', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:open', params: { activityId: { type: 'route', value: 'activityId' } } } },
      { id: 'sneaky', actionType: 'native-business-action', config: { nativeActionKey: 'activity:signup:open', params: { schoolId: { type: 'route', value: 'schoolId' } } } },
    ]), platform)
    expect(runner.run('signup', { routeContext: { activityId: 'act-0197' } }).ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages-trade/campus/index?activityId=act-0197')

    vi.mocked(platform.navigateTo).mockClear()
    expect(runner.run('signup').code).toBe('ROUTE_PARAM_MISSING')
    expect(runner.run('sneaky', { routeContext: { schoolId: '42' } }).code).toBe('NAV_PARAM_NOT_ALLOWED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('不存在的动作与白名单外动作类型都显式失败', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'x1', actionType: 'invoke-api', config: {} },
    ]), platform)
    expect(runner.run('missing').code).toBe('ACTION_NOT_FOUND')
    expect(runner.run('x1').code).toBe('ACTION_TYPE_FORBIDDEN')
  })

  it('form-submit：收集表单字段映射到原生页参数并预填跳转', () => {
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({
        errandPickupPoint: '宿舍楼 A 栋',
        errandDeliverToPoint: '图书馆',
        errandTipYuan: '5',
        unusedField: 'x',
      })),
    })
    const runner = createActionRunner(schemaWithActions([
      {
        id: 'fs1',
        actionType: 'form-submit',
        config: {
          nativeActionKey: 'trade:errand:order-create',
          fieldMapping: {
            pickupPoint: 'errandPickupPoint',
            deliverToPoint: 'errandDeliverToPoint',
            tipYuanText: 'errandTipYuan',
          },
        },
      },
    ]), platform)
    const result = runner.run('fs1')
    expect(result.ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith(
      '/v2/pages-trade/errand-publish/index?pickupPoint=%E5%AE%BF%E8%88%8D%E6%A5%BC%20A%20%E6%A0%8B&deliverToPoint=%E5%9B%BE%E4%B9%A6%E9%A6%86&tipYuanText=5',
    )
  })

  it('form-submit：空表单字段不携带参数；未填映射不报错', () => {
    const platform = fakePlatform({ getFormValues: vi.fn(() => ({})) })
    const runner = createActionRunner(schemaWithActions([
      {
        id: 'fs2',
        actionType: 'form-submit',
        config: {
          nativeActionKey: 'trade:errand:order-create',
          fieldMapping: { pickupPoint: 'errandPickupPoint' },
        },
      },
    ]), platform)
    expect(runner.run('fs2').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages-trade/errand-publish/index')
  })

  it('form-submit：未注册原生动作与缺失 fieldMapping 显式失败', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'fs3', actionType: 'form-submit', config: { nativeActionKey: 'pay:hack', fieldMapping: { a: 'b' } } },
      { id: 'fs4', actionType: 'form-submit', config: { nativeActionKey: 'trade:errand:order-create' } },
    ]), platform)
    expect(runner.run('fs3').code).toBe('NATIVE_ACTION_NOT_REGISTERED')
    expect(runner.run('fs4').code).toBe('FORM_MAPPING_INVALID')
  })

  it('form-submit：目标页参数白名单外字段运行时拒绝', () => {
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({ injected: 'x' })),
    })
    const runner = createActionRunner(schemaWithActions([
      {
        id: 'fs5',
        actionType: 'form-submit',
        config: { nativeActionKey: 'trade:errand:order-create', fieldMapping: { schoolId: 'injected' } },
      },
    ]), platform)
    const result = runner.run('fs5')
    expect(result.ok).toBe(false)
    expect(result.code).toBe('NAV_PARAM_NOT_ALLOWED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('h5/mini-program 路由：登记 route + 白名单参数拼 query 跳转（非 internal-page 通道）', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'r1', actionType: 'navigate', config: { target: 'h5-route', route: '/activity', params: { activityId: { type: 'literal', value: 'abc123' }, from: { type: 'literal', value: 'banner' } } } },
      { id: 'r2', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/lowcode/index' } },
    ]), platform)
    expect(runner.run('r1').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/activity?activityId=abc123&from=banner')
    expect(runner.run('r2').ok).toBe(true)
    expect(platform.navigateTo).toHaveBeenCalledWith('/v2/pages/lowcode/index')
  })

  it('路由通道：requiresAuth 页面未登录 → LOGIN_REQUIRED；导航目标非法 → ACTION_CONFIG_INVALID', () => {
    const unauth = fakePlatform({ isAuthenticated: vi.fn(() => false) })
    const runner = createActionRunner(schemaWithActions([
      { id: 'r3', actionType: 'navigate', config: { target: 'mini-program-route', route: '/v2/pages/publish/index' } },
      { id: 'r4', actionType: 'navigate', config: { target: 'wechat-mini', appId: 'wx123' } },
    ]), unauth)
    expect(runner.run('r3').code).toBe('LOGIN_REQUIRED')
    expect(unauth.navigateTo).not.toHaveBeenCalled()
    expect(runner.run('r4').code).toBe('ACTION_CONFIG_INVALID')
  })

  it('登录闸门：continueActionId 缺失 → ACTION_NOT_FOUND；链深超限 → LOGIN_CHAIN_TOO_DEEP', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'g4', actionType: 'login-gate', config: { continueActionId: '' } },
      { id: 'g5', actionType: 'login-gate', config: { continueActionId: 'g6' } },
      { id: 'g6', actionType: 'login-gate', config: { continueActionId: 'g7' } },
      { id: 'g7', actionType: 'login-gate', config: { continueActionId: 'g8' } },
      { id: 'g8', actionType: 'login-gate', config: { continueActionId: 'g9' } },
      { id: 'g9', actionType: 'login-gate', config: { continueActionId: 'g10' } },
      { id: 'g10', actionType: 'login-gate', config: { continueActionId: 'g11' } },
      { id: 'g11', actionType: 'track-event', config: { eventKey: 'deep.end' } },
    ]), platform)
    expect(runner.run('g4').code).toBe('ACTION_NOT_FOUND')
    // MAX_LOGIN_CHAIN_DEPTH=4：g5→g6→g7→g8→g9（第 5 层）超限
    expect(runner.run('g5').code).toBe('LOGIN_CHAIN_TOO_DEEP')
  })

  it('原生业务动作：白名单外参数运行时拒绝；requiresAuth 未登录 → LOGIN_REQUIRED', () => {
    const platform = fakePlatform({ isAuthenticated: vi.fn(() => false) })
    const runner = createActionRunner(schemaWithActions([
      { id: 'n3', actionType: 'native-business-action', config: { nativeActionKey: 'trade:secondhand:order-create', params: { schoolId: { type: 'literal', value: '42' } } } },
      { id: 'n4', actionType: 'native-business-action', config: { nativeActionKey: 'trade:secondhand:order-create', params: { listingId: { type: 'literal', value: 'L1' } } } },
    ]), platform)
    expect(runner.run('n3').code).toBe('NAV_PARAM_NOT_ALLOWED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
    expect(runner.run('n4').code).toBe('LOGIN_REQUIRED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('form-submit：requiresAuth 原生页未登录 → LOGIN_REQUIRED（预填跳转也受登录闸门约束）', () => {
    const platform = fakePlatform({
      isAuthenticated: vi.fn(() => false),
      getFormValues: vi.fn(() => ({ errandPickupPoint: '宿舍楼 A 栋' })),
    })
    const runner = createActionRunner(schemaWithActions([
      {
        id: 'fs6',
        actionType: 'form-submit',
        config: { nativeActionKey: 'trade:errand:order-create', fieldMapping: { pickupPoint: 'errandPickupPoint' } },
      },
    ]), platform)
    expect(runner.run('fs6').code).toBe('LOGIN_REQUIRED')
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('back：调用平台返回，不走导航；无 config 也放行', () => {
    const platform = fakePlatform()
    const runner = createActionRunner(schemaWithActions([
      { id: 'b1', actionType: 'back', config: {} },
    ]), platform)
    expect(runner.run('b1').ok).toBe(true)
    expect(platform.navigateBack).toHaveBeenCalledTimes(1)
    expect(platform.navigateTo).not.toHaveBeenCalled()
  })

  it('settings-save：未登记 operationKey 拒绝；缺必填项整单失败，不提交半个 body', async () => {
    const platform = fakePlatform({ getFormValues: vi.fn(() => ({ directMessagePolicy: 'EVERYONE' })), saveSettings: vi.fn(async () => ({ ok: true })) })
    const runner = createActionRunner(schemaWithActions([
      { id: 's1', actionType: 'settings-save', config: { operationKey: 'nope' } },
      { id: 's2', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
    ]), platform)
    expect((await runner.run('s1')).code).toBe('SETTINGS_OPERATION_UNKNOWN')
    expect((await runner.run('s2')).code).toBe('SETTINGS_FIELD_MISSING')
    expect(platform.saveSettings).not.toHaveBeenCalled()
  })

  it('settings-save：布尔只认 true/false 字符串，收到 "1" 显式拒绝', async () => {
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({
        directMessagePolicy: 'FOLLOWERS_ONLY',
        showFollowingList: '1',
        showFavoritesList: 'false',
        showWalletEntry: 'false',
        allowSearchIndexing: 'false',
        showCampusBadge: 'false',
      })),
      saveSettings: vi.fn(async () => ({ ok: true })),
    })
    const runner = createActionRunner(schemaWithActions([
      { id: 's3', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
    ]), platform)
    expect((await runner.run('s3')).code).toBe('SETTINGS_FIELD_INVALID')
    expect(platform.saveSettings).not.toHaveBeenCalled()
  })

  it('settings-save：全部字段齐备 → 布尔转真值、按登记接口写回并提示成功', async () => {
    const saveSettings = vi.fn(async () => ({ ok: true }))
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({
        directMessagePolicy: 'VERIFIED_ONLY',
        showFollowingList: 'true',
        showFavoritesList: 'false',
        showWalletEntry: 'true',
        allowSearchIndexing: 'false',
        showCampusBadge: 'true',
      })),
      saveSettings,
    })
    const runner = createActionRunner(schemaWithActions([
      { id: 's4', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
    ]), platform)
    const result = await runner.run('s4')
    expect(result.ok).toBe(true)
    // 真实异步动作必须把完成信号交给宿主，按钮才能 loading 到服务端返回为止。
    expect(result.pending).toBeInstanceOf(Promise)
    await result.pending
    expect(saveSettings).toHaveBeenCalledWith('profile-privacy', {
      directMessagePolicy: 'VERIFIED_ONLY',
      showFollowingList: true,
      showFavoritesList: false,
      showWalletEntry: true,
      allowSearchIndexing: false,
      showCampusBadge: true,
    })
    await saveSettings.mock.results[0].value
    expect(platform.toast).toHaveBeenCalledWith('隐私设置已保存')
    expect(platform.track).toHaveBeenCalledWith('lowcode.settings.saved', { operationKey: 'profile-privacy' })
  })

  it('settings-save：服务端失败弹失败提示，不弹成功提示、不上报成功埋点', async () => {
    const saveSettings = vi.fn(async () => ({ ok: false, code: 'HTTP_403', message: '无权限' }))
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({
        directMessagePolicy: 'EVERYONE',
        showFollowingList: 'false',
        showFavoritesList: 'false',
        showWalletEntry: 'false',
        allowSearchIndexing: 'false',
        showCampusBadge: 'false',
      })),
      saveSettings,
    })
    const runner = createActionRunner(schemaWithActions([
      { id: 's5', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
    ]), platform)
    const result = await runner.run('s5')
    expect(result.ok).toBe(true)
    await result.pending
    expect(platform.toast).toHaveBeenCalledWith('无权限')
    expect(platform.toast).not.toHaveBeenCalledWith('隐私设置已保存')
    expect(platform.track).not.toHaveBeenCalledWith('lowcode.settings.saved', expect.anything())
  })

  it('settings-save：连点保存不并发，第二次返回进行中且不再发请求', async () => {
    let resolveSave: ((value: { ok: boolean }) => void) | undefined
    const saveSettings = vi.fn(() => new Promise<{ ok: boolean }>((resolve) => { resolveSave = resolve }))
    const platform = fakePlatform({
      getFormValues: vi.fn(() => ({
        directMessagePolicy: 'EVERYONE',
        showFollowingList: 'false',
        showFavoritesList: 'false',
        showWalletEntry: 'false',
        allowSearchIndexing: 'false',
        showCampusBadge: 'false',
      })),
      saveSettings,
    })
    const runner = createActionRunner(schemaWithActions([
      { id: 's6', actionType: 'settings-save', config: { operationKey: 'profile-privacy' } },
    ]), platform)
    expect((await runner.run('s6')).ok).toBe(true)
    expect((await runner.run('s6')).code).toBe('SETTINGS_SAVE_IN_FLIGHT')
    expect(saveSettings).toHaveBeenCalledTimes(1)
    resolveSave?.({ ok: true })
    await Promise.resolve()
  })
})
