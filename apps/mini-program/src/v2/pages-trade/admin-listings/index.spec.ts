/**
 * 二手商品人工排序（P2-3）回归：长按进排序、定高行拖拽换位、保存整批提交、部分落位如实播报。
 * 拖拽只在本地改数组（松手不发请求）是这一版的核心设计，用例把这条也锁住。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { __setAbilitiesForTest, resetAbilities } from '../../pages/shared/abilities'
import { NetworkError } from '../../services/api/client'

const { taro, tradeApi, modal } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    vibrateShort: vi.fn(),
    navigateBack: vi.fn(),
    navigateTo: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ windowWidth: 375 })),
    useDidShow: vi.fn(),
  },
  tradeApi: {
    listListings: vi.fn(),
    adminReorderListings: vi.fn(),
  },
  modal: { showReasonModal: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro },
  useDidShow: taro.useDidShow,
}))
vi.mock('../../services/api/trade', () => tradeApi)
vi.mock('../../pages/shared/editable-modal', () => modal)
vi.mock('../../i18n', () => ({
  useMiniI18n: () => ({ t: (key: string, params?: Record<string, string | number>) => {
    const text = key.replace(/^mini\./, '')
    if (!params) return text
    return Object.entries(params).reduce((acc, [name, value]) => acc.replace(`{${name}}`, String(value)), text)
  } }),
}))

function listing(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    title: `商品 ${id}`,
    priceAmountMinor: 1990,
    currency: 'CNY',
    mediaIds: [],
    state: 'ON_SALE',
    seller: { authorId: 'a-1' },
    createdAt: '2026-11-01T08:00:00Z',
    ...overrides,
  }
}

async function mountPage() {
  taro.useDidShow.mockImplementation((callback: () => void) => callback())
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  await flushPromises()
  return wrapper
}

type Vm = {
  items: Array<{ id: string; curatable: boolean }>
  sortMode: boolean
  saving: boolean
  state: string
  enterSort: () => void
  exitSort: () => void
  onTouchStart: (index: number, event: { touches: Array<{ clientY: number }> }) => void
  onTouchMove: (event: { touches: Array<{ clientY: number }> }) => void
  onTouchEnd: () => void
  saveSort: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  resetAbilities()
  __setAbilitiesForTest(['secondhand.review'])
  tradeApi.listListings.mockResolvedValue({
    items: [listing('L1'), listing('L2'), listing('L3')], nextCursor: null, hasMore: false,
  })
  tradeApi.adminReorderListings.mockResolvedValue({ requested: 3, applied: 3, firstListingId: 'L1' })
  modal.showReasonModal.mockResolvedValue({ confirm: true, text: '把热门商品提到前面' })
})

afterEach(() => {
  __setAbilitiesForTest([])
  resetAbilities()
})

describe('v2 商品排序页', () => {
  it('无 secondhand.review：落静态无权态、不加载列表并弹出无权提示（随后自动退回）', async () => {
    __setAbilitiesForTest([])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    expect(tradeApi.listListings).not.toHaveBeenCalled()
    expect(vm.state).toBe('forbidden')
    // 退回是延迟 600ms（先让提示被看见），延迟没跑完不影响"这条路径已被走到"的判定
    expect(taro.showToast).toHaveBeenCalledWith({ title: 'tpl.no-permission', icon: 'none' })
    wrapper.unmount()
  })

  it('长按进入排序模式；定高行拖过一行就换位，且松手不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    expect(vm.items.map((row) => row.id)).toEqual(['L1', 'L2', 'L3'])
    vm.enterSort()
    expect(vm.sortMode).toBe(true)

    // 行高 132rpx @375 视口 = 66px：向下拖过一整行才换位
    vm.onTouchStart(0, { touches: [{ clientY: 100 }] })
    vm.onTouchMove({ touches: [{ clientY: 166 }] })
    vm.onTouchEnd()
    expect(vm.items.map((row) => row.id)).toEqual(['L2', 'L1', 'L3'])
    // 拖拽阶段不该写库
    expect(tradeApi.adminReorderListings).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('保存按最终次序整批提交，理由进请求；全部落位提示成功条数', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    vm.enterSort()
    vm.onTouchStart(2, { touches: [{ clientY: 200 }] })
    vm.onTouchMove({ touches: [{ clientY: 134 }] })
    vm.onTouchEnd()
    await vm.saveSort()
    expect(tradeApi.adminReorderListings).toHaveBeenCalledWith(['L1', 'L3', 'L2'], '把热门商品提到前面')
    expect(taro.showToast).toHaveBeenCalledWith({ title: 'tpl.sort-saved', icon: 'none' })
    expect(vm.sortMode).toBe(false)
    wrapper.unmount()
  })

  it('部分已不在售：applied < requested 时如实提示差额', async () => {
    tradeApi.adminReorderListings.mockResolvedValue({ requested: 3, applied: 2, firstListingId: 'L1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    vm.enterSort()
    await vm.saveSort()
    // applied(2) < requested(3)：走"部分落位"文案，而不是假装全部成功
    expect(taro.showToast).toHaveBeenCalledWith({ title: 'tpl.sort-partial', icon: 'none' })
    wrapper.unmount()
  })

  it('取消确认：不提交、保持排序模式（不把用户拖了一半的状态丢掉）', async () => {
    modal.showReasonModal.mockResolvedValue({ confirm: false, text: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    vm.enterSort()
    await vm.saveSort()
    expect(tradeApi.adminReorderListings).not.toHaveBeenCalled()
    expect(vm.sortMode).toBe(true)
    wrapper.unmount()
  })

  it('保存失败：退出排序模式并重载回服务端次序，不保留本地脏预览', async () => {
    tradeApi.adminReorderListings.mockRejectedValue(new NetworkError('弱网'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as Vm
    vm.enterSort()
    const callsBefore = tradeApi.listListings.mock.calls.length
    await vm.saveSort()
    await flushPromises()
    expect(vm.sortMode).toBe(false)
    expect(vm.saving).toBe(false)
    // exitSort 触发 load() 回源：失败后列表重新拉一次服务端次序
    expect(tradeApi.listListings.mock.calls.length).toBeGreaterThan(callsBefore)
    wrapper.unmount()
  })
})
