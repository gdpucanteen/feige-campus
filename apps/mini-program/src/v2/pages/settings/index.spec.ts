/**
 * V2 隐私设置页用例：加载回填、全量 upsert 保存、保存失败文案、五态、字号五档本地即时生效、通知退订即时保存。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { locale, setLocale } from '../../i18n'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, identityApi, contentApi, silentAuth } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    reLaunch: vi.fn(() => Promise.resolve()),
    showModal: vi.fn(),
    showLoading: vi.fn(),
    hideLoading: vi.fn(),
  },
  identityApi: {
    getProfilePrivacy: vi.fn(),
    updateProfilePrivacy: vi.fn(),
    listConsentsRequired: vi.fn(),
    listMyConsents: vi.fn(),
    recordConsent: vi.fn(),
    logout: vi.fn(),
    deleteAccount: vi.fn(),
  },
  contentApi: {
    getNotificationPreferences: vi.fn(),
    updateNotificationPreferences: vi.fn(),
  },
  silentAuth: {
    markLoggedOut: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identityApi)
vi.mock('../../services/api/content', () => contentApi)
// 登录优化批次：登出抑制收口——settings 登出必须经 markLoggedOut 抑制无感重登。
vi.mock('../../services/auth/silent-login', () => silentAuth)

function serverPrivacy(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    directMessagePolicy: 'VERIFIED_ONLY',
    showFollowingList: false,
    showFavoritesList: true,
    showWalletEntry: false,
    allowSearchIndexing: true,
    showCampusBadge: false,
    updatedAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  identityApi.getProfilePrivacy.mockResolvedValue(serverPrivacy())
  identityApi.updateProfilePrivacy.mockImplementation(async (body: Record<string, unknown>) => ({
    ...body,
    updatedAt: '2026-09-20T09:30:00Z',
  }))
  contentApi.getNotificationPreferences.mockResolvedValue({ mutedKinds: [] })
  identityApi.listConsentsRequired.mockResolvedValue([])
  identityApi.listMyConsents.mockResolvedValue([])
  contentApi.updateNotificationPreferences.mockImplementation(async (body: { mutedKinds: string[] }) => ({
    mutedKinds: [...body.mutedKinds].sort(),
  }))
})

describe('v2 隐私设置页', () => {
  it('加载成功回填服务端事实（含 NONE 提示文案如实渲染）', async () => {
    identityApi.getProfilePrivacy.mockResolvedValueOnce(serverPrivacy({ directMessagePolicy: 'NONE' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; form: { directMessagePolicy: string; showFollowingList: boolean } }
    expect(vm.state).toBe('success')
    expect(vm.form.directMessagePolicy).toBe('NONE')
    expect(vm.form.showFollowingList).toBe(false)
    expect(wrapper.text()).toContain('已存在的会话也会停止投递')
    wrapper.unmount()
  })

  it('保存提交完整表单（全量 upsert）并回显保存时间', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      saveError: string
      savedAt: string
      form: { directMessagePolicy: string; showFollowingList: boolean }
      save: () => Promise<void>
    }
    vm.form.directMessagePolicy = 'FOLLOWERS_ONLY'
    vm.form.showFollowingList = true
    await vm.save()
    expect(identityApi.updateProfilePrivacy).toHaveBeenCalledWith({
      directMessagePolicy: 'FOLLOWERS_ONLY',
      showFollowingList: true,
      showFavoritesList: true,
      showWalletEntry: false,
      allowSearchIndexing: true,
      showCampusBadge: false,
    })
    expect(vm.saveError).toBe('')
    expect(vm.savedAt).toBe('2026-09-20T09:30:00Z')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('保存成功后按服务端合并投影回填表单（归一化/改写不以本地旧值重写）', async () => {
    identityApi.updateProfilePrivacy.mockResolvedValueOnce(serverPrivacy({
      directMessagePolicy: 'EVERYONE',
      showFollowingList: false,
      updatedAt: '2026-09-20T09:30:00Z',
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      form: { directMessagePolicy: string; showFollowingList: boolean }
      save: () => Promise<void>
    }
    vm.form.directMessagePolicy = 'FOLLOWERS_ONLY'
    vm.form.showFollowingList = true
    await vm.save()
    expect(vm.form.directMessagePolicy).toBe('EVERYONE')
    expect(vm.form.showFollowingList).toBe(false)
    wrapper.unmount()
  })

  it('保存期间 showLoading(mask) 且失败路径也 hideLoading 兜底（提交反馈统一通道）', async () => {
    identityApi.updateProfilePrivacy.mockRejectedValueOnce(new NetworkError('弱网'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { save: () => Promise<void> }
    await vm.save()
    await flushPromises()
    // withSubmitFeedback：showLoading(mask) 开启、finally hideLoading 兜底（失败路径同样收口）
    expect(taro.showLoading).toHaveBeenCalledTimes(1)
    expect(taro.showLoading).toHaveBeenCalledWith({ title: '', mask: true })
    expect(taro.hideLoading).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('保存失败 → 表单保持可重试，页面不整页翻红', async () => {
    identityApi.updateProfilePrivacy.mockRejectedValueOnce(new NetworkError('弱网'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; saveError: string; save: () => Promise<void> }
    await vm.save()
    expect(vm.saveError).toBe('网络不稳定，请检查网络后重试')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('加载失败（信封错误）→ error 态展示服务端 message', async () => {
    identityApi.getProfilePrivacy.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_001, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('登录已过期')
    wrapper.unmount()
  })

  it('字号五档：默认标准档，点击档位立即持久化且不改隐私表单', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      fontScale: string
      chooseFont: (value: string) => void
      form: Record<string, unknown>
    }
    expect(vm.state).toBe('success')
    expect(vm.fontScale).toBe('md')
    vm.chooseFont('lg')
    expect(vm.fontScale).toBe('lg')
    expect(taro.setStorageSync).toHaveBeenCalledWith('feige-font-scale', 'lg')
    // 字号是本地展示偏好：不得混入服务端隐私 upsert
    expect(identityApi.updateProfilePrivacy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('通知退订：服务端 mutedKinds 回填，切换以全量集合 PUT 并用服务端投影收敛', async () => {
    contentApi.getNotificationPreferences.mockResolvedValueOnce({ mutedKinds: ['LIKE', 'MENTION'] })
    contentApi.updateNotificationPreferences.mockResolvedValueOnce({ mutedKinds: ['MENTION'] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      prefState: string
      mutedKinds: Set<string>
      toggleNotificationKind: (kind: string) => Promise<void>
    }
    expect(vm.state).toBe('success')
    expect(vm.prefState).toBe('success')
    expect(vm.mutedKinds.has('LIKE')).toBe(true)
    expect(vm.mutedKinds.has('FOLLOW')).toBe(false)

    // 已退订的「点赞」再切 = 恢复接收：从退订集合移除 LIKE，PUT 全量集合
    await vm.toggleNotificationKind('LIKE')
    expect(contentApi.updateNotificationPreferences).toHaveBeenCalledWith({ mutedKinds: ['MENTION'] })
    // 服务端回读投影收敛会话内事实
    expect(vm.mutedKinds.has('LIKE')).toBe(false)
    wrapper.unmount()
  })

  it('二手降价与恢复在售提醒有独立的退订开关', async () => {
    contentApi.getNotificationPreferences.mockResolvedValueOnce({
      mutedKinds: ['secondhand.price.drop.subscribed'],
    })
    contentApi.updateNotificationPreferences.mockResolvedValueOnce({ mutedKinds: [] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mutedKinds: Set<string>
      toggleNotificationKind: (kind: string) => Promise<void>
    }

    expect(wrapper.text()).toContain('二手商品降价提醒')
    expect(wrapper.text()).toContain('二手商品恢复在售提醒')
    expect(vm.mutedKinds.has('secondhand.price.drop.subscribed')).toBe(true)
    await vm.toggleNotificationKind('secondhand.price.drop.subscribed')

    expect(contentApi.updateNotificationPreferences).toHaveBeenCalledWith({ mutedKinds: [] })
    expect(vm.mutedKinds.has('secondhand.price.drop.subscribed')).toBe(false)
    wrapper.unmount()
  })

  it('通知退订失败：乐观翻面回滚 + toast，不静默伪装成功', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mutedKinds: Set<string>
      toggleNotificationKind: (kind: string) => Promise<void>
    }
    contentApi.updateNotificationPreferences.mockRejectedValueOnce(new NetworkError('弱网'))
    await vm.toggleNotificationKind('REPLY')
    expect(vm.mutedKinds.has('REPLY')).toBe(false)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '网络不稳定，请检查网络后重试', icon: 'none' })
    wrapper.unmount()
  })

  it('两个 kind 快速切换（D-FA-081）：在途写入落地后检测到偏离，用最新集合重发，服务端终态不丢切换', async () => {
    let releaseStalePut: (value: { mutedKinds: string[] }) => void = vi.fn()
    // 第一笔 PUT 挂住（模拟在途）；第二笔返回收敛投影
    contentApi.updateNotificationPreferences
      .mockImplementationOnce(() => new Promise((resolve) => { releaseStalePut = resolve }))
      .mockResolvedValueOnce({ mutedKinds: ['LIKE', 'FOLLOW'] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      mutedKinds: Set<string>
      toggleNotificationKind: (kind: string) => Promise<void>
    }

    const firstWrite = vm.toggleNotificationKind('LIKE')
    await flushPromises()
    // 第一笔在途时切第二个 kind：乐观集合 {LIKE, FOLLOW}，但不另发 PUT（在途唯一）
    await vm.toggleNotificationKind('FOLLOW')
    expect(contentApi.updateNotificationPreferences).toHaveBeenCalledTimes(1)

    // 第一笔带着过期快照 ['LIKE'] 回来：不能落地覆盖用户在途切换，
    // 必须检测偏离并以最新集合重发
    releaseStalePut({ mutedKinds: ['LIKE'] })
    await firstWrite
    await flushPromises()

    expect(contentApi.updateNotificationPreferences).toHaveBeenCalledTimes(2)
    expect(contentApi.updateNotificationPreferences).toHaveBeenLastCalledWith({
      mutedKinds: ['LIKE', 'FOLLOW'],
    })
    expect(vm.mutedKinds.has('LIKE')).toBe(true)
    expect(vm.mutedKinds.has('FOLLOW')).toBe(true)
    wrapper.unmount()
  })

  it('通知退订加载失败：偏好卡内联错误可重试，不拖垮整页隐私表单', async () => {
    contentApi.getNotificationPreferences.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_001, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; prefState: string; prefError: string }
    expect(vm.state).toBe('success')
    expect(vm.prefState).toBe('error')
    expect(vm.prefError).toBe('登录已过期')
    expect(wrapper.text()).toContain('登录已过期 · 点击重试')
    wrapper.unmount()
  })

  it('语言切换：选 English 立即生效（持久化由 i18n 运行时单测覆盖）', async () => {
    const wrapper = await mountPage()
    const rows = wrapper.findAll('.v2-settings__option')
    const english = rows.find((row) => row.text().includes('English'))
    expect(english).toBeTruthy()
    await english!.trigger('tap')
    expect(locale.value).toBe('en-US')
    // 切回中文，避免污染同文件后续用例
    setLocale('zh-CN')
    wrapper.unmount()
  })

  it('协议同意记录（V-20）：展示待同意版本；点同意提交当前版本并回源刷新', async () => {
    identityApi.listConsentsRequired.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', name: '用户服务协议', url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' },
      { docKey: 'PRIVACY_POLICY', version: 'v2.1', name: '隐私政策', url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' },
    ])
    identityApi.listMyConsents.mockResolvedValueOnce([])
    identityApi.recordConsent.mockResolvedValue({
      docKey: 'USER_AGREEMENT', version: 'v3.0', consentedAt: '2026-11-06T00:00:00Z',
    })
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('协议同意记录')
    expect(wrapper.text()).toContain('待同意')
    expect(wrapper.text()).toContain('暂无同意记录')
    const actions = wrapper.findAll('.v2-settings__consent-action')
    expect(actions).toHaveLength(2)

    // 提交成功后回源：最新记录覆盖 USER_AGREEMENT 的当前版本
    identityApi.listMyConsents.mockResolvedValueOnce([
      { docKey: 'USER_AGREEMENT', version: 'v3.0', consentedAt: '2026-11-06T00:00:00Z' },
    ])
    await actions[0].trigger('tap')
    await flushPromises()

    expect(identityApi.recordConsent).toHaveBeenCalledWith({ docKey: 'USER_AGREEMENT', version: 'v3.0' })
    expect(identityApi.listMyConsents).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('已同意')
    wrapper.unmount()
  })

  it('字号档位从本地存储回读（持久化跨会话）', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'feige-font-scale' ? 'xxl' : ''))
    // theme.ts 是模块级单例：重置模块后重新初始化，才能验证「新会话从存储回读」。
    // 本用例放在末尾：resetModules 会刷新整个模块图，先跑会让后续用例拿旧 client 类引用导致 instanceof 失配。
    vi.resetModules()
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()
    const vm = wrapper.vm as unknown as { fontScale: string }
    expect(vm.fontScale).toBe('xxl')
    expect(wrapper.text()).toContain('超大')
    wrapper.unmount()
  })
})

describe('退出登录抑制（登录优化批次）', () => {
  it('handleLogout 必须调用 markLoggedOut：防止登出后被无感自动签回（缺陷回归防线）', async () => {
    taro.showModal.mockResolvedValue({ confirm: true })
    // logout API 返回 promise，否则页面 `.catch` 链在测试环境抛 TypeError
    identityApi.logout.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { handleLogout: () => Promise<void> }
    await vm.handleLogout()
    await flushPromises()
    expect(silentAuth.markLoggedOut).toHaveBeenCalledTimes(1)
    expect(identityApi.logout).toHaveBeenCalledWith({ scope: 'CURRENT_SESSION' }, { skipRetry: true })
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2_search_history')
    expect(taro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })

  it('注销账号同样抑制：deleteAccount 成功后 markLoggedOut（防自动签回新账号）', async () => {
    taro.showModal.mockResolvedValue({ confirm: true })
    identityApi.deleteAccount.mockResolvedValue({})
    // showToast 返回 promise，否则页面 `.catch` 链在测试环境抛 TypeError
    taro.showToast.mockResolvedValue({})
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { handleDeleteAccount: () => Promise<void> }
    await vm.handleDeleteAccount()
    await flushPromises()
    expect(silentAuth.markLoggedOut).toHaveBeenCalledTimes(1)
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2_search_history')
    expect(taro.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })
})

/**
 * 主题 × 配色两条轴：用户在小程序里既能换整体风格，也能在当前风格内换强调色，
 * 并且切回经典黑白时配色必须彻底失效（不能残留彩色按钮）。
 * 主题状态是模块级单例，因此每个用例都先 resetModules 再按存储预置"新会话"。
 */
describe('主题 + 配色双轴', () => {
  async function mountFresh(storage: Record<string, string>) {
    taro.getStorageSync.mockImplementation((key: string) => storage[key] ?? '')
    vi.resetModules()
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()
    return wrapper
  }

  it('明亮黄下展示五个配色并回读已存选择，点选后写入本地存储', async () => {
    const wrapper = await mountFresh({ 'feige-ui-skin': 'sunny', 'feige-ui-palette': 'mist' })
    const vm = wrapper.vm as unknown as { paletteId: string }

    expect(vm.paletteId).toBe('mist')
    expect(wrapper.text()).toContain('雾蓝')

    const options = wrapper.findAll('.v2-settings__palette-option')
    expect(options).toHaveLength(5)
    await options[1].trigger('tap')
    expect(taro.setStorageSync).toHaveBeenCalledWith('feige-ui-palette', 'tangerine')
    expect(wrapper.vm && (wrapper.vm as unknown as { paletteId: string }).paletteId).toBe('tangerine')
    wrapper.unmount()
  })

  it('切回经典黑白：配色行不出现，生效配色回落跟随主题', async () => {
    const wrapper = await mountFresh({ 'feige-ui-skin': 'threads', 'feige-ui-palette': 'sakura' })
    const vm = wrapper.vm as unknown as { paletteId: string }

    expect(vm.paletteId).toBe('honey')
    expect(wrapper.findAll('.v2-settings__palette-option')).toHaveLength(0)
    expect(wrapper.text()).toContain('经典黑白')
    wrapper.unmount()
  })

  /**
   * 后台「强制统一」= 用户端没有这个入口。
   * 只置灰是不够的：一个点不动的开关只会让人反复点、反复猜，所以整块不渲染；
   * 生效皮肤仍必须是管理员那套，用户自己的历史偏好留在本地、不写回、不弹窗。
   */
  it('后台强制统一：界面风格整块隐藏，生效皮肤取管理员那套', async () => {
    const wrapper = await mountFresh({
      'feige_nav_config_v1': JSON.stringify({
        skinPolicy: { skin: 'sunny', policy: 'FORCED', tabBarFollowSkin: true },
      }),
    })
    const vm = wrapper.vm as unknown as { skinId: string; skinLocked: boolean }

    expect(vm.skinLocked).toBe(true)
    expect(vm.skinId).toBe('sunny')
    expect(wrapper.find('[data-test="settings-skin-card"]').exists()).toBe(false)
    expect(wrapper.findAll('.v2-settings__skin-option')).toHaveLength(0)
    expect(wrapper.findAll('.v2-settings__palette-option')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('界面风格')
    // 深浅模式是另一条轴，管理员锁皮肤不等于锁黑白：它必须还在。
    expect(wrapper.text()).toContain('深色')
    wrapper.unmount()
  })

  it('解除强制：入口回来，并回到用户自己选的那套', async () => {
    const wrapper = await mountFresh({
      'feige-ui-skin': 'mint',
      'feige_nav_config_v1': JSON.stringify({
        skinPolicy: { skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: false },
      }),
    })
    const vm = wrapper.vm as unknown as { skinId: string; skinLocked: boolean }

    expect(vm.skinLocked).toBe(false)
    expect(vm.skinId).toBe('mint')
    expect(wrapper.find('[data-test="settings-skin-card"]').exists()).toBe(true)
    expect(wrapper.findAll('.v2-settings__skin-option')).toHaveLength(6)
    wrapper.unmount()
  })
})
