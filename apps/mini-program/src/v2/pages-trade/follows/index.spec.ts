/**
 * V2 关注/粉丝列表用例：游标加载、代际守卫（过期响应丢弃）、tab 切换重载、
 * 取关/回关（含进行中互斥、失败 toast、本地标记）、他人列表只读渲染、
 * 相对时间口径、行点击进主页、无 userId 空态、错误态重试。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi, identityApi, reachBottom, freshClient } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    navigateTo: vi.fn(),
    showToast: vi.fn(),
  },
  contentApi: {
    listFollows: vi.fn(),
    setFollow: vi.fn(),
  },
  identityApi: {
    me: vi.fn(),
  },
  reachBottom: { handler: null as null | (() => void) },
  // resetModules 后页面会 import 到全新的 client 模块实例，V2ApiError 必须同源才能 instanceof
  freshClient: { V2ApiError: null as unknown as new (init: Record<string, unknown>) => Error },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  useReachBottom: (fn: () => void) => { reachBottom.handler = fn },
}))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/identity', () => identityApi)

function follow(userId: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    userId,
    handle: `同学${userId}`,
    verification: 'NONE',
    followedAt: '2026-10-14T11:59:30.000Z',
    viewerFollows: false,
    ...overrides,
  }
}

function page(items: unknown[], hasMore = false, nextCursor: string | null = null) {
  return { items, hasMore, nextCursor }
}

function routerParams(params: Record<string, string | undefined>): void {
  taro.getCurrentInstance.mockReturnValue({ router: { params } })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

type Vm = {
  state: string
  relation: 'FOLLOWING' | 'FOLLOWERS'
  items: Array<Record<string, unknown>>
  hasMore: boolean
  loadingMore: boolean
  moreError: string
  errorText: string
  selfUserId: string
  canUnfollow: (id: string) => boolean
  load: () => Promise<void>
  loadMore: () => Promise<void>
  switchRelation: (r: 'FOLLOWING' | 'FOLLOWERS') => void
  unfollow: (entry: Record<string, unknown>) => Promise<void>
  openProfile: (id: string) => void
}

function vmOf(wrapper: VueWrapper<unknown>): Vm {
  return wrapper.vm as unknown as Vm
}

beforeEach(async () => {
  // 页面模块级状态（userId computed 无响应式依赖、loadGeneration/nextCursor/followedBackIds）
  // 会跨测试缓存，resetModules 让每测试拿到全新页面模块；vi.mock 的 mock 注册表不受影响。
  vi.resetModules()
  vi.clearAllMocks()
  // 同源 client：重置后动态取，保证 instanceof V2ApiError 判定稳定
  freshClient.V2ApiError = (await import('../../services/api/client')).V2ApiError as never
  reachBottom.handler = null
  routerParams({ userId: 'u-self' })
  identityApi.me.mockResolvedValue({ userId: 'u-self' })
  contentApi.setFollow.mockResolvedValue({ targetUserId: 'x', following: false })
})

describe('v2 关注/粉丝列表', () => {
  it('加载并渲染列表：行内头像首字母/昵称/关注时间；VERIFIED 出认证标', async () => {
    contentApi.listFollows.mockResolvedValueOnce(page([
      follow('u-2', { handle: 'alice', verification: 'VERIFIED', followedAt: new Date(Date.now() - 30_000).toISOString() }),
    ]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('success')
    expect(contentApi.listFollows).toHaveBeenCalledWith({ userId: 'u-self', relation: 'FOLLOWING' })
    const text = wrapper.text()
    expect(text).toContain('alice')
    expect(text).toContain('刚刚') // 30 秒前
    expect(wrapper.find('.feige-i-verified-blue').exists()).toBe(true)
    wrapper.unmount()
  })

  it('空列表：空态文案按关系切换（关注/粉丝）', async () => {
    contentApi.listFollows.mockResolvedValue(page([]))
    const wrapper = await mountPage()
    expect(vmOf(wrapper).state).toBe('empty')
    expect(wrapper.text()).toContain('还没有关注任何人')
    wrapper.unmount()

    const followers = await mountPage()
    expect(vmOf(followers).state).toBe('empty')
    followers.find('.v2-follows__tabs').findAll('text')[1]!.trigger('tap')
    await flushPromises()
    expect(vmOf(followers).state).toBe('empty')
    expect(followers.text()).toContain('还没有粉丝')
    expect(contentApi.listFollows).toHaveBeenLastCalledWith({ userId: 'u-self', relation: 'FOLLOWERS' })
    followers.unmount()
  })

  it('加载失败（服务端错误）：错误态渲染服务端文案，点"重新加载"后恢复', async () => {
    contentApi.listFollows.mockRejectedValueOnce(new freshClient.V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: '服务开小差', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('服务开小差')
    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
    expect(wrapper.text()).toContain('服务开小差')
    // 非认证错误：给"重新加载"重试入口
    const retry = wrapper.find('.feige-error-phase__action')
    expect(retry.text()).toBe('重新加载')

    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2')]))
    retry.trigger('tap')
    await flushPromises()
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('加载失败（认证态 401）：给"去登录"引导，点击跳转认证页', async () => {
    contentApi.listFollows.mockRejectedValueOnce(new freshClient.V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_401, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('登录已过期')
    expect(wrapper.text()).toContain('需要登录')
    wrapper.find('.feige-error-phase__action').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })

  it('无 userId：直接空态，不发请求', async () => {
    routerParams({})
    const wrapper = await mountPage()
    expect(vmOf(wrapper).state).toBe('empty')
    expect(contentApi.listFollows).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('游标加载更多：追加第二页；无游标/无更多/进行中时不再请求', async () => {
    contentApi.listFollows
      .mockResolvedValueOnce(page([follow('u-2')], true, 'cur-2'))
      .mockResolvedValueOnce(page([follow('u-3')], false, null))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.hasMore).toBe(true)

    await vm.loadMore()
    expect(contentApi.listFollows).toHaveBeenLastCalledWith({ userId: 'u-self', relation: 'FOLLOWING', cursor: 'cur-2' })
    expect(vm.items.map((i) => i.userId)).toEqual(['u-2', 'u-3'])
    expect(vm.hasMore).toBe(false)

    // hasMore=false：不再请求
    await vm.loadMore()
    expect(contentApi.listFollows).toHaveBeenCalledTimes(2)

    // 无 nextCursor（hasMore=true 但 cursor 为 null 的越界态）：不再请求
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-4')], true, null))
    const w2 = await mountPage()
    const vm2 = vmOf(w2)
    expect(vm2.hasMore).toBe(false)
    await vm2.loadMore()
    expect(contentApi.listFollows).toHaveBeenCalledTimes(3)
    wrapper.unmount()
    w2.unmount()
  })

  it('加载更多失败：错误文案 + 重试入口，loadingMore 复位', async () => {
    contentApi.listFollows
      .mockResolvedValueOnce(page([follow('u-2')], true, 'cur-2'))
      .mockRejectedValueOnce(new Error('network down'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.loadMore()
    expect(vm.moreError).toBe('加载更多失败')
    expect(vm.loadingMore).toBe(false)
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('tab 切换：同关系不重载；切到粉丝走新 relation 重载', async () => {
    contentApi.listFollows.mockResolvedValue(page([follow('u-2')]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    contentApi.listFollows.mockClear()

    vm.switchRelation('FOLLOWING')
    await flushPromises()
    expect(contentApi.listFollows).not.toHaveBeenCalled()

    vm.switchRelation('FOLLOWERS')
    await flushPromises()
    expect(contentApi.listFollows).toHaveBeenCalledWith({ userId: 'u-self', relation: 'FOLLOWERS' })
    wrapper.unmount()
  })

  it('取关成功：行移除 + toast；进行中互斥；失败 toast 且行保留', async () => {
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2'), follow('u-3')]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)

    await vm.unfollow(vm.items[0]!)
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'u-2', follow: false })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已取消关注', icon: 'none' })
    expect(vm.items.map((i) => i.userId)).toEqual(['u-3'])

    // 失败：toast 服务端文案，行保留
    contentApi.setFollow.mockRejectedValueOnce(new freshClient.V2ApiError({
      code: 'FOLLOW_FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能操作他人关系', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.unfollow(vm.items[0]!)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '不能操作他人关系', icon: 'none' })
    expect(vm.items.map((i) => i.userId)).toEqual(['u-3'])

    // 进行中互斥：第一次未 resolve 时第二次直接返回
    // （本用例已弹过一次「已取消关注」，3s 去重窗会吞掉下面的成功 toast；
    // beforeEach 里 vi.resetModules() 让组件拿到全新的 toast 模块实例，
    // 所以必须动态 import 组件正在用的同一实例来清窗，静态导入的是陈旧副本）
    const { resetToastDedupeForTest: resetDedupeForCurrentModules } = await import('../../shared/toast')
    resetDedupeForCurrentModules()
    contentApi.setFollow.mockClear()
    let release: (v: unknown) => void = () => undefined
    contentApi.setFollow.mockImplementationOnce(() => new Promise((r) => { release = r }))
    const first = vm.unfollow(vm.items[0]!)
    await vm.unfollow(vm.items[0]!)
    expect(contentApi.setFollow).toHaveBeenCalledTimes(1) // 第二次被 pendingId 互斥挡掉
    release({ targetUserId: 'u-3', following: false })
    await first
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已取消关注', icon: 'none' })
    expect(vm.items.map((i) => i.userId)).toEqual([])
    wrapper.unmount()
  })

  it('回关粉丝：成功后本地标记"已关注"+ toast；失败 toast 且保持待回关', async () => {
    routerParams({ userId: 'u-self', relation: 'FOLLOWERS' })
    contentApi.listFollows.mockResolvedValue(page([follow('u-9'), follow('u-10')], false, null))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.relation).toBe('FOLLOWERS')
    const buttons = wrapper.findAll('.v2-follows__followback')
    expect(buttons).toHaveLength(2)

    // 回关第一个：成功后本地标记为"已关注"
    buttons[0]!.trigger('tap')
    await flushPromises()
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'u-9', follow: true })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已回关', icon: 'none' })
    expect(wrapper.findAll('.v2-follows__followedback')[0]!.text()).toBe('已关注')
    expect(wrapper.findAll('.v2-follows__followback')).toHaveLength(1)

    // 回关第二个失败：toast 文案，仍显示回关按钮（未标记）
    contentApi.setFollow.mockRejectedValueOnce(new Error('boom'))
    wrapper.find('.v2-follows__followback').trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '回关失败', icon: 'none' })
    expect(wrapper.findAll('.v2-follows__followback')).toHaveLength(1)
    wrapper.unmount()
  })

  it('初始态来自契约 viewerFollows：已回关的粉丝首屏直接显示「已关注」，不再失真显示回关', async () => {
    routerParams({ userId: 'u-self', relation: 'FOLLOWERS' })
    contentApi.listFollows.mockResolvedValue(page([
      follow('u-9', { viewerFollows: true }),
      follow('u-10'),
    ], false, null))
    const wrapper = await mountPage()
    expect(vmOf(wrapper).relation).toBe('FOLLOWERS')
    // 已回关的 u-9 首屏即「已关注」，回关按钮只剩待回关的 u-10 一个（旧实现此处失真为 2 个回关按钮）
    expect(wrapper.findAll('.v2-follows__followback')).toHaveLength(1)
    expect(wrapper.findAll('.v2-follows__followedback')[0]!.text()).toBe('已关注')
    wrapper.unmount()
  })

  it('canUnfollow/canFollowBack 门槛：他人列表只读；自己行不显示操作', async () => {
    routerParams({ userId: 'u-other', relation: 'FOLLOWING' })
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-self')]))
    const otherView = await mountPage()
    expect(vmOf(otherView).canUnfollow('u-self')).toBe(false)
    expect(otherView.find('.v2-follows__unfollow').exists()).toBe(false)
    otherView.unmount()

    routerParams({ userId: 'u-self' })
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2')]))
    const selfView = await mountPage()
    const vm = vmOf(selfView)
    expect(vm.canUnfollow('u-2')).toBe(true)
    // 自己出现在自己列表里（异常数据）：不展示取关
    expect(vm.canUnfollow('u-self')).toBe(false)
    selfView.unmount()

    // FOLLOWING 关系下没有"回关"门槛渲染（follow-back 按钮只属于粉丝列表）
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2')]))
    const followingView = await mountPage()
    expect(followingView.find('.v2-follows__followback').exists()).toBe(false)
    expect(followingView.find('.v2-follows__unfollow').exists()).toBe(true)
    followingView.unmount()
  })

  it('触底加载：useReachBottom 回调接入 loadMore', async () => {
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2')], true, 'cur-2'))
    const wrapper = await mountPage()
    expect(reachBottom.handler).toBeTypeOf('function')
    await reachBottom.handler?.()
    expect(contentApi.listFollows).toHaveBeenLastCalledWith({ userId: 'u-self', relation: 'FOLLOWING', cursor: 'cur-2' })
    wrapper.unmount()
  })

  it('行点击进对方主页；空 id 不跳转', async () => {
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2', { handle: 'bob' })]))
    const wrapper = await mountPage()
    wrapper.find('.v2-follows__row').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=u-2' })
    taro.navigateTo.mockClear()
    vmOf(wrapper).openProfile('')
    expect(taro.navigateTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('me() 失败：selfUserId 置空，列表仍可读（他人列表只读态）', async () => {
    identityApi.me.mockRejectedValueOnce(new Error('offline'))
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2')]))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.selfUserId).toBe('')
    expect(vm.canUnfollow('u-2')).toBe(false)
    wrapper.unmount()
  })

  it('代际守卫：过期响应（切换到粉丝后旧关注页才回来）被丢弃', async () => {
    let releaseFirst: (v: unknown) => void = () => undefined
    contentApi.listFollows.mockImplementationOnce(() => new Promise((r) => { releaseFirst = r }))
    contentApi.listFollows.mockImplementationOnce(async () => page([follow('u-9')]))
    const wrapper = await mountPage()
    // 首屏 load（gen 1）挂起；切 tab 触发 gen 2 并立即 resolve
    vmOf(wrapper).switchRelation('FOLLOWERS')
    await flushPromises()
    expect(vmOf(wrapper).items.map((i) => i.userId)).toEqual(['u-9'])

    // 旧 gen 1 响应迟来：应被丢弃，不覆盖粉丝列表
    releaseFirst(page([follow('u-2')]))
    await flushPromises()
    expect(vmOf(wrapper).items.map((i) => i.userId)).toEqual(['u-9'])
    wrapper.unmount()
  })

  it('代际守卫（错误路径）：过期错误响应被丢弃，不落入错误态', async () => {
    let rejectFirst: (e: unknown) => void = () => undefined
    contentApi.listFollows.mockImplementationOnce(() => new Promise((_, rej) => { rejectFirst = rej }))
    contentApi.listFollows.mockImplementationOnce(async () => page([follow('u-9')]))
    const wrapper = await mountPage()
    vmOf(wrapper).switchRelation('FOLLOWERS')
    await flushPromises()
    rejectFirst(new Error('stale failure'))
    await flushPromises()
    expect(vmOf(wrapper).state).toBe('success')
    expect(vmOf(wrapper).errorText).toBe('')
    wrapper.unmount()
  })
})

describe('followTimeOf 相对时间口径', () => {
  it.each([
    ['刚刚', 30_000],
    ['关注于 5 分钟前', 5 * 60_000],
    ['关注于 3 小时前', 3 * 3_600_000],
    ['关注于 2 天前', 2 * 86_400_000],
  ])('%s', async (expected, ageMs) => {
    contentApi.listFollows.mockResolvedValueOnce(page([
      follow('u-2', { followedAt: new Date(Date.now() - ageMs).toISOString() }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain(expected)
    wrapper.unmount()
  })

  it('超过 7 天：回落到具体月日', async () => {
    const old = new Date('2026-01-05T08:00:00Z')
    contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2', { followedAt: old.toISOString() })]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain(`关注于 ${old.getMonth() + 1} 月 ${old.getDate()} 日`)
    wrapper.unmount()
  })

  it('缺省/非法 followedAt：不渲染时间', async () => {
    for (const followedAt of [undefined, 'not-a-date']) {
      contentApi.listFollows.mockResolvedValueOnce(page([follow('u-2', { followedAt })]))
      const wrapper = await mountPage()
      expect(wrapper.find('.v2-follows__meta').text()).toBe('')
      wrapper.unmount()
    }
  })
})
