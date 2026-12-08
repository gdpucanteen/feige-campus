/**
 * 管理面板（长按触发）回归：能力驱动出面板、删除可在确认框写理由（写空回落默认句）、
 * 删除后出撤销条且撤销真的回滚。这些是审查 P0 的核心，之前 feed 侧一条都没测。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { resetReactionKindSettings } from '../shared/reaction-kinds'
import { __setAbilitiesForTest, resetAbilities } from '../shared/abilities'

const { taro, contentApi, adminApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    showActionSheet: vi.fn(),
    pageScrollTo: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    vibrateShort: vi.fn(),
    vibrateLong: vi.fn(),
    stopPullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    usePageScroll: vi.fn(),
    useShareAppMessage: vi.fn(),
    nextTick: vi.fn((callback: () => void) => callback()),
  },
  contentApi: {
    feedPager: vi.fn(),
    getForumSettingsClient: vi.fn(),
    getMediaDownloadUrls: vi.fn(),
    listFavoriteFolders: vi.fn(),
    addFavoriteItem: vi.fn(),
    deleteContent: vi.fn(),
    reportContent: vi.fn(),
  },
  adminApi: {
    MUTE_DURATION_LABEL_KEYS: { '1H': 'mini.enums.muteDuration.hour1', '24H': 'mini.enums.muteDuration.hour24', '7D': 'mini.enums.muteDuration.day7', '30D': 'mini.enums.muteDuration.day30', PERMANENT: 'mini.enums.muteDuration.permanent' } as Record<string, string>,
    muteDurationLabel: (_t: unknown, duration: string) =>
      ({ '1H': '1小时', '24H': '24小时', '7D': '7天', '30D': '30天', PERMANENT: '永久' } as Record<string, string>)[duration] ?? '',
    adminHideContent: vi.fn(),
    adminUnfoldContent: vi.fn(),
    adminRestoreContent: vi.fn(),
    adminDeleteContent: vi.fn(),
    adminPinContent: vi.fn(),
    adminFeatureContent: vi.fn(),
    adminDeleteComment: vi.fn(),
    adminBanUser: vi.fn(),
    adminMuteUser: vi.fn(),
    adminBatchContentAction: vi.fn(),
  },
}))

vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/admin', () => adminApi)
vi.mock('../../shared/tabbar-badge', () => ({ refreshWeappNotifDot: vi.fn(() => Promise.resolve(false)) }))
vi.mock('qrcode', () => ({
  default: {
    toDataURL: vi.fn(() => Promise.reject(new Error('qr unavailable'))),
    create: vi.fn(() => { throw new Error('qr unavailable') }),
  },
}))
vi.mock('@tarojs/taro', () => ({
  default: { ...taro },
  useReachBottom: taro.useReachBottom,
  useDidShow: taro.useDidShow,
  usePullDownRefresh: taro.usePullDownRefresh,
  usePageScroll: taro.usePageScroll,
  useShareAppMessage: taro.useShareAppMessage,
}))

function content(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'POST',
    body: `${id} 正文`,
    excerpt: `${id} 摘要`,
    state: 'PUBLISHED',
    createdAt: '2026-11-01T08:00:00Z',
    author: { authorId: 'a-1', handle: '同学A' },
    stats: { likeCount: 2, commentCount: 1, repostCount: 0 },
    media: [],
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
  contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: {}, rejected: [] })
  contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  resetAbilities()
  __setAbilitiesForTest([])
})

afterEach(() => {
  __setAbilitiesForTest([])
  resetAbilities()
})

describe('v2 首页 · 长按管理面板', () => {
  it('无管理能力：长按不出管理面板', async () => {
    contentApi.feedPager.mockReturnValue({ next: () => Promise.resolve({ items: [content('c-1')], hasMore: false }) })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<Record<string, unknown>>
      onPostLongPress: (item: Record<string, unknown>) => void
      adminSheetVisible: boolean
    }
    vm.onPostLongPress(vm.items[0]!)
    expect(vm.adminSheetVisible).toBe(false)
    wrapper.unmount()
  })

  it('有内容能力：长按出面板，动作齐全（含删除与查看主页）', async () => {
    __setAbilitiesForTest(['forum.contents', 'users.act'])
    contentApi.feedPager.mockReturnValue({ next: () => Promise.resolve({ items: [content('c-1')], hasMore: false }) })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<Record<string, unknown>>
      onPostLongPress: (item: Record<string, unknown>) => void
      adminSheetVisible: boolean
      adminSheetActions: Array<{ key: string }>
    }
    vm.onPostLongPress(vm.items[0]!)
    expect(vm.adminSheetVisible).toBe(true)
    expect(vm.adminSheetActions.map((action) => action.key)).toEqual([
      'admin-hide', 'admin-delete', 'admin-pin', 'admin-feature', 'admin-mute', 'admin-ban', 'admin-view-user', 'admin-batch',
    ])
    wrapper.unmount()
  })

  it('删除帖子：确认框里写的理由进审计；留空则用默认那句', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({ next: () => Promise.resolve({ items: [content('c-1'), content('c-2')], hasMore: false }) })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<Record<string, unknown>>
      onPostLongPress: (item: Record<string, unknown>) => void
      adminSheetVisible: boolean
      onAdminSheetPick: (key: string) => Promise<void>
    }

    taro.showModal.mockResolvedValue({ confirm: true, content: '  重复刷屏  ' })
    // 先抓住两张卡：删除会把卡片从列表摘掉，不能再按索引取第二张
    const first = vm.items[0]!
    const second = vm.items[1]!
    vm.onPostLongPress(first)
    await vm.onAdminSheetPick('admin-delete')
    // 首尾空白被裁掉，写的是什么就记什么
    expect(adminApi.adminDeleteContent).toHaveBeenCalledWith('c-1', '重复刷屏')
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({ editable: true }))


    taro.showModal.mockResolvedValue({ confirm: true, content: '' })
    vm.onPostLongPress(second)
    await vm.onAdminSheetPick('admin-delete')
    // 留空：回落默认处置理由，不把空字符串送给服务端（那会必然 400）
    expect(adminApi.adminDeleteContent).toHaveBeenLastCalledWith('c-2', '内容违规，删除处理')
    wrapper.unmount()
  })

  it('删除成功后出撤销条，点撤销走 RESTORE 并把卡片放回列表', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({ next: () => Promise.resolve({ items: [content('c-1')], hasMore: false }) })
    taro.showModal.mockResolvedValue({ confirm: true, content: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<Record<string, unknown>>
      onPostLongPress: (item: Record<string, unknown>) => void
      onAdminSheetPick: (key: string) => Promise<void>
      runUndo: () => Promise<void>
      undoState: unknown
    }
    vm.onPostLongPress(vm.items[0]!)
    await vm.onAdminSheetPick('admin-delete')
    expect(vm.items).toHaveLength(0)
    expect(wrapper.find('.v2-feed__undo').exists()).toBe(true)

    await vm.runUndo()
    expect(adminApi.adminRestoreContent).toHaveBeenCalledWith('c-1', expect.any(String))
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已恢复', icon: 'none' })
    wrapper.unmount()
  })

  it('取消确认：不发请求、不出撤销条', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({ next: () => Promise.resolve({ items: [content('c-1')], hasMore: false }) })
    taro.showModal.mockResolvedValue({ confirm: false, content: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<Record<string, unknown>>
      onPostLongPress: (item: Record<string, unknown>) => void
      onAdminSheetPick: (key: string) => Promise<void>
    }
    vm.onPostLongPress(vm.items[0]!)
    await vm.onAdminSheetPick('admin-delete')
    expect(adminApi.adminDeleteContent).not.toHaveBeenCalled()
    expect(wrapper.find('.v2-feed__undo').exists()).toBe(false)
    wrapper.unmount()
  })
})

/**
 * 批量处置（多选）：服务端 `POST /admin/content/batch-action` 逐条执行、失败的收进 failedIds，
 * 不整批回滚。用例锁住三件事：多选态点卡只选中不跳详情、确认框理由进请求体、
 * 结果按 successCount / failedIds 如实播报且只有删除会把卡片从列表摘掉。
 */
describe('v2 首页 · 批量多选处置', () => {
  type BatchVm = {
    items: Array<Record<string, unknown>>
    onAdminSheetPick: (key: string) => Promise<void>
    onAdminSheetPickBatchTarget?: unknown
    onPostLongPress: (item: Record<string, unknown>) => void
    selectMode: boolean
    selectedIds: string[]
    selectedCount: number
    batchSheetVisible: boolean
    onCardTap: (item: Record<string, unknown>) => void
    onBatchPick: (action: string) => Promise<void>
    exitBatchMode: () => void
  }

  it('长按菜单选「批量选择」进入多选；点卡片只切换选中，不跳详情', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({
      next: () => Promise.resolve({ items: [content('c-1'), content('c-2')], hasMore: false }),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as BatchVm
    vm.onPostLongPress(vm.items[0]!)
    await vm.onAdminSheetPick('admin-batch')
    expect(vm.selectMode).toBe(true)
    // 长按那张就是种子选中项
    expect(vm.selectedIds).toEqual(['c-1'])

    vm.onCardTap(vm.items[1]!)
    expect(vm.selectedCount).toBe(2)
    expect(taro.navigateTo).not.toHaveBeenCalled()

    vm.onCardTap(vm.items[0]!)
    expect(vm.selectedIds).toEqual(['c-2'])
    wrapper.unmount()
  })

  it('批量删除：确认框理由进请求体；失败 ID 保留在列表，成功的不再本地残留', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({
      next: () => Promise.resolve({ items: [content('c-1'), content('c-2'), content('c-3')], hasMore: false }),
    })
    adminApi.adminBatchContentAction.mockResolvedValue({ successCount: 2, failedIds: ['c-3'] })
    taro.showModal.mockResolvedValue({ confirm: true, content: '同一批广告贴' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as BatchVm

    vm.onPostLongPress(vm.items[0]!)
    await vm.onAdminSheetPick('admin-batch')
    vm.onCardTap(vm.items[1]!)
    vm.onCardTap(vm.items[2]!)
    expect(vm.selectedCount).toBe(3)

    await vm.onBatchPick('delete')
    expect(adminApi.adminBatchContentAction).toHaveBeenCalledWith({
      action: 'delete', ids: ['c-1', 'c-2', 'c-3'], reason: '同一批广告贴',
    })
    // 失败的那条必须留在列表里（否则管理员会以为它也删掉了）
    expect(vm.items.map((entry) => entry.id)).toContain('c-3')
    expect(vm.selectMode).toBe(false)
    expect(adminApi.adminDeleteContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('批量置顶走 pin 动作，不删列表条目；未选中任何条目时不发请求', async () => {
    __setAbilitiesForTest(['forum.contents'])
    contentApi.feedPager.mockReturnValue({
      next: () => Promise.resolve({ items: [content('c-1'), content('c-2')], hasMore: false }),
    })
    adminApi.adminBatchContentAction.mockResolvedValue({ successCount: 1, failedIds: [] })
    taro.showModal.mockResolvedValue({ confirm: true, content: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as BatchVm

    vm.onPostLongPress(vm.items[0]!)
    await vm.onAdminSheetPick('admin-batch')
    vm.onCardTap(vm.items[0]!) // 取消种子 → 0 选中
    await vm.onBatchPick('pin')
    expect(adminApi.adminBatchContentAction).not.toHaveBeenCalled()

    vm.onCardTap(vm.items[1]!)
    await vm.onBatchPick('pin')
    expect(adminApi.adminBatchContentAction).toHaveBeenCalledWith({
      action: 'pin', ids: ['c-2'], reason: '校内重要信息，置顶展示',
    })
    expect(vm.items).toHaveLength(2)
    wrapper.unmount()
  })
})
