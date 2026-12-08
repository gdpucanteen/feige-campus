/**
 * V2 个人中心用例：me() 主态、钱包 404=未开户如实展示、订单/钱包分区独立降级、认证引导。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetProfileMenuLayout } from './profile-layout'

const { taro, moneyApi, identityApi, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  moneyApi: {
    getWallet: vi.fn(),
    listPayments: vi.fn(),
  },
  identityApi: {
    me: vi.fn(),
    myVerification: vi.fn(),
    getProfilePrivacy: vi.fn(),
  },
  contentApi: {
    // 二手对标统计行（收藏/关注/粉丝）：默认空页与空夹，个别用例自行覆盖
    listFavoriteFolders: vi.fn((): Promise<{ items: { id: string; itemCount: number }[]; nextCursor: null; hasMore: boolean }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false })),
    // P3-8：total 是契约 FollowListResponse 的必填真实总数，计数行改读它
    listFollows: vi.fn((): Promise<{ items: unknown[]; nextCursor: null; hasMore: boolean; total: number }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false, total: 0 })),
    // 个人中心入口版式：默认服务端档位 1（分组宫格）
    getForumSettingsClient: vi.fn((): Promise<{ values: { 'profile.menuLayout': number; 'profile.menuItems'?: string } }> =>
      Promise.resolve({ values: { 'profile.menuLayout': 1 } })),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useDidShow: vi.fn() }))
vi.mock('../../services/api/money', () => moneyApi)
vi.mock('../../services/api/identity', () => identityApi)
vi.mock('../../services/api/content', () => contentApi)

function apiError(code: string, httpStatus: number): V2ApiError {
  return new V2ApiError({
    code, number: 10_004, httpStatus, message: '错误', traceId: 't',
    retryable: false, details: {}, envelope: true,
  })
}

function wallet(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    accountId: 'w-1',
    currency: 'CNY',
    availableAmountMinor: 12500,
    frozenAmountMinor: 0,
    escrowHeldAmountMinor: 3000,
    pointsBalance: 88,
    state: 'ACTIVE',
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
  resetProfileMenuLayout()
  taro.getStorageSync.mockReturnValue('')
  identityApi.me.mockResolvedValue({
    userId: 'u-1', nickname: '小明', role: 'STUDENT', verification: 'PENDING',
    tenantId: '101', tenantName: '测试大学',
  })
  identityApi.myVerification.mockResolvedValue({ id: 'v-1', status: 'PENDING', submittedAt: '2026-09-19T08:00:00Z' })
  identityApi.getProfilePrivacy.mockResolvedValue({ showWalletEntry: true, directMessagePolicy: 'EVERYONE' })
  moneyApi.getWallet.mockResolvedValue(wallet())
  moneyApi.listPayments.mockResolvedValue({
    items: [
      { id: 'p-1', bizType: 'WALLET_TOP_UP', bizId: 'b-1', amountMinor: 5000, currency: 'CNY', status: 'PAID' },
      { id: 'p-2', bizType: 'SECONDHAND', bizId: 'b-2', amountMinor: 1800, currency: 'CNY', status: 'PAYING' },
    ],
    nextCursor: null,
    hasMore: false,
  })
})

describe('v2 个人中心', () => {
  it('me() 成功 → success：身份卡 + 钱包三金额 + 订单列表与业务标签', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; verificationLabel: string; bizLabel: (type: string) => string }
    expect(vm.state).toBe('success')
    expect(vm.verificationLabel).toBe('审核中')
    expect(vm.bizLabel('WALLET_TOP_UP')).toBe('充值')
    expect(vm.bizLabel('SECONDHAND')).toBe('二手')
    expect(wrapper.text()).toContain('小明')
    expect(wrapper.text()).toContain('¥125.00')
    wrapper.unmount()
  })

  it('me() 失败 → 整页 error；钱包 404（未开户）不是错误，如实展示引导文案', async () => {
    identityApi.me.mockRejectedValueOnce(new NetworkError('断网'))
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    failed.unmount()

    moneyApi.getWallet.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', 404))
    const noWallet = await mountPage()
    const vm = noWallet.vm as unknown as { state: string; walletError: string; wallet: unknown }
    expect(vm.state).toBe('success')
    expect(vm.walletError).toBe('')
    expect(vm.wallet).toBeNull()
    expect(noWallet.text()).toContain('尚未开通钱包')
    noWallet.unmount()
  })

  it('钱包非 404 失败 → 只在钱包卡显示错误，订单区照常渲染（分区独立降级）', async () => {
    moneyApi.getWallet.mockRejectedValueOnce(new NetworkError('断网'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; walletError: string; payments: unknown[] }
    expect(vm.state).toBe('success')
    expect(vm.walletError).toBe('网络不稳定，请检查网络后重试')
    expect(vm.payments).toHaveLength(2)
    wrapper.unmount()
  })

  it('未认证（verification 404 / me.verification=UNVERIFIED）→ 出"去认证"按钮并跳认证页；隐私设置入口跳设置页', async () => {
    identityApi.me.mockResolvedValueOnce({
      userId: 'u-1', nickname: '小明', role: 'STUDENT', verification: 'UNVERIFIED', tenantId: '101',
    })
    identityApi.myVerification.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { verificationLabel: string; goAuth: () => void; goSettings: () => void; goSecurity: () => void }
    expect(vm.verificationLabel).toBe('未认证')
    vm.goAuth()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    vm.goSettings()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/settings/index' })
    // 改密入口必须真的在页面上（不只是有个函数）：VC-169 的整条链就靠这一跳被用户走到
    expect(wrapper.text()).toContain('账号安全')
    vm.goSecurity()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/security/index' })
    wrapper.unmount()
  })

  it('订单加载失败 → 只在订单卡显示错误；空订单 → "暂无订单"', async () => {
    moneyApi.listPayments.mockRejectedValueOnce(new NetworkError('断网'))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as { paymentsError: string; wallet: Record<string, unknown> | null }
    expect(failedVm.paymentsError).toBe('网络不稳定，请检查网络后重试')
    expect(failedVm.wallet).not.toBeNull()
    failed.unmount()

    moneyApi.listPayments.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const empty = await mountPage()
    expect(empty.text()).toContain('暂无订单')
    empty.unmount()
  })

  it('隐私开关 showWalletEntry=false → 不渲染钱包卡；读取失败按开处理（本人视角 fail-open）', async () => {
    identityApi.getProfilePrivacy.mockResolvedValueOnce({ showWalletEntry: false })
    const hidden = await mountPage()
    const hiddenVm = hidden.vm as unknown as { walletEntryVisible: boolean; walletError: string }
    expect(hiddenVm.walletEntryVisible).toBe(false)
    expect(hiddenVm.walletError).toBe('')
    expect(hidden.text()).not.toContain('¥125.00')
    hidden.unmount()

    identityApi.getProfilePrivacy.mockRejectedValueOnce(new NetworkError('断网'))
    const fallback = await mountPage()
    expect((fallback.vm as unknown as { walletEntryVisible: boolean }).walletEntryVisible).toBe(true)
    fallback.unmount()
  })

  it('功能入口：通知/校园/收藏/发布二手/骑手入驻/跑腿/切换学校/反馈 八个入口都可跳转', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { go: (url: string) => void }
    vm.go('/v2/pages-trade/notifications/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/notifications/index' })
    vm.go('/v2/pages-trade/campus/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/campus/index' })
    vm.go('/v2/pages-trade/favorites/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/favorites/index' })
    vm.go('/v2/pages-trade/listing-publish/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/listing-publish/index' })
    vm.go('/v2/pages-trade/rider-onboarding/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/rider-onboarding/index' })
    // F1 顶部减法后新增的两个入口：跑腿产品线 + 切校身份动作（原 feed 四宫格撤下）
    vm.go('/v2/pages-trade/errand-order/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/errand-order/index' })
    vm.go('/v2/pages/school-switch/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/school-switch/index' })
    vm.go('/v2/pages/feedback/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/feedback/index' })
    expect(wrapper.text()).toContain('校园跑腿')
    expect(wrapper.text()).toContain('切换学校')
    wrapper.unmount()
  })

  it('统计行与我的交易宫格（二手对标）：收藏/关注/粉丝计数渲染并可跳转', async () => {
    contentApi.listFavoriteFolders.mockResolvedValue({
      items: [{ id: 'f-1', itemCount: 3 }, { id: 'f-2', itemCount: 4 }],
      nextCursor: null, hasMore: false,
    })
    // 关注/粉丝计数取契约 total，而不是一页 items 长度（items 刻意给不同长度以钉住这一点）
    contentApi.listFollows
      .mockResolvedValueOnce({ items: [{}], nextCursor: null, hasMore: false, total: 2 })
      .mockResolvedValueOnce({ items: [{}, {}], nextCursor: null, hasMore: false, total: 5 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      favoriteCount: number | null
      followingCount: number | null
      followersCount: number | null
      goFollows: (relation: 'FOLLOWING' | 'FOLLOWERS') => void
    }
    await flushPromises()
    expect(vm.state).toBe('success')
    // 收藏数 = 各夹 itemCount 求和；关注/粉丝取契约 total（不是 items 长度）
    expect(vm.favoriteCount).toBe(7)
    expect(vm.followingCount).toBe(2)
    expect(vm.followersCount).toBe(5)
    expect(wrapper.text()).toContain('我的交易')
    expect(wrapper.text()).toContain('我卖出的')
    expect(wrapper.text()).toContain('我买到的')

    vm.goFollows('FOLLOWERS')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/follows/index?userId=u-1&relation=FOLLOWERS',
    })
    wrapper.unmount()
  })

  it('默认分组宫格：23 个入口一个不少，分 4 组渲染且目标页仍是原路由', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-profile__menu-grid--grid').exists()).toBe(true)
    expect(wrapper.findAll('.v2-profile__menu-card')).toHaveLength(4)
    expect(wrapper.findAll('.v2-profile__menu-tile')).toHaveLength(23)
    expect(wrapper.text()).toContain('交易与收藏')
    expect(wrapper.text()).toContain('跑腿与骑手')
    expect(wrapper.text()).toContain('账号与帮助')
    // 入口换版式不能丢目标页：拿一个只在分组里出现的入口验证跳转
    const offers = wrapper.findAll('.v2-profile__menu-tile').find((tile) => tile.text().includes('我的还价'))
    expect(offers).toBeDefined()
    await offers!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/offers/index' })
    wrapper.unmount()
  })

  it('后台档位 2 → 分组 2 列横向卡片；档位 0 → 旧单列 23 行', async () => {
    contentApi.getForumSettingsClient.mockResolvedValueOnce({ values: { 'profile.menuLayout': 2 } })
    const bento = await mountPage()
    await flushPromises()
    expect(bento.find('.v2-profile__menu-grid--bento').exists()).toBe(true)
    expect(bento.findAll('.v2-profile__menu-tile--bento')).toHaveLength(23)
    bento.unmount()

    resetProfileMenuLayout()
    contentApi.getForumSettingsClient.mockResolvedValueOnce({ values: { 'profile.menuLayout': 0 } })
    const list = await mountPage()
    await flushPromises()
    expect(list.find('.feige-cells').exists()).toBe(true)
    expect(list.findAll('.feige-cell')).toHaveLength(23)
    expect(list.findAll('.v2-profile__menu-row')).toHaveLength(23)
    expect(list.find('.v2-profile__menu-tile').exists()).toBe(false)
    list.unmount()
  })

  it('新三版：3 列彩色卡 / 拼图 Bento / 柔光面板都保留 23 个入口与分组', async () => {
    for (const [mode, layout] of [[4, 'tiles'], [5, 'mosaic'], [6, 'glass']] as const) {
      resetProfileMenuLayout()
      contentApi.getForumSettingsClient.mockResolvedValueOnce({ values: { 'profile.menuLayout': mode } })
      const wrapper = await mountPage()
      await flushPromises()
      expect(wrapper.find(`.v2-profile__menu-grid--${layout}`).exists()).toBe(true)
      expect(wrapper.findAll('.v2-profile__menu-tile')).toHaveLength(23)
      expect(wrapper.findAll('.v2-profile__menu-card')).toHaveLength(4)
      wrapper.unmount()
    }
  })

  it('后台低代码编排：入口顺序、分组、改名与目标页都由 profile.menuItems 驱动', async () => {
    contentApi.getForumSettingsClient.mockResolvedValueOnce({
      values: {
        'profile.menuLayout': 1,
        'profile.menuItems': JSON.stringify([
          { key: 'notifications', group: 'content', label: '', path: '/v2/pages-trade/notifications/index' },
          { key: 'settings', group: 'account', label: '账号设置', path: '/v2/pages/help/index' },
        ]),
      },
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.v2-profile__menu-card')).toHaveLength(2)
    expect(wrapper.findAll('.v2-profile__menu-tile')).toHaveLength(2)
    expect(wrapper.text()).toContain('通知中心')
    expect(wrapper.text()).toContain('账号设置')
    const renamed = wrapper.findAll('.v2-profile__menu-tile').find((tile) => tile.text().includes('账号设置'))
    expect(renamed).toBeDefined()
    await renamed!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/help/index' })
    wrapper.unmount()
  })

  it('我的页不再挂管理入口（2026-11-07 改造）：管理员与普通学生看到的功能菜单完全同形', async () => {
    // 管理能力改由后台授权 + 长按触发；个人页不再有"管理员订单"这类长期昭示身份的格子，
    // 也不再有"管理模式"黄条。这里锁死回归：两种身份的功能菜单都不出现该文案。
    identityApi.me.mockResolvedValueOnce({
      userId: 'u-9', nickname: '管理员', role: 'PLATFORM_ADMIN', verification: 'VERIFIED', tenantId: '101',
    })
    const admin = await mountPage()
    expect(admin.text()).not.toContain('管理员订单')
    expect(admin.text()).not.toContain('管理模式')
    admin.unmount()

    const student = await mountPage()
    expect(student.text()).not.toContain('管理员订单')
    student.unmount()
  })
})
