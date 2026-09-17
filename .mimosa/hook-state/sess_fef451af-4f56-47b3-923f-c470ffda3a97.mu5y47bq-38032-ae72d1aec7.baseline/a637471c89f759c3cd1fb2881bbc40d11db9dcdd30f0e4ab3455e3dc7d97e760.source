/**
 * 跨校广场页测试 — V3-R4-03 修复回归
 * 后端 ContentController.getHomeContents 仅绑定 targetSchoolId（cross 分支），
 * 非 cross 分支的 schoolId 由 JWT 锁定不读客户端参数。
 * 因此 cross 请求必须传 targetSchoolId，否则"切换学校"静默回落本校。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

// ============ Mock Taro ============
const mockTaro = {
  navigateTo: vi.fn(),
  showToast: vi.fn(),
  stopPullDownRefresh: vi.fn(),
  getStorageSync: vi.fn(() => ''),
  setStorageSync: vi.fn(),
  eventCenter: { on: vi.fn(), off: vi.fn(), trigger: vi.fn() },
}
const taroHooks: { load: Array<() => void>; pull: Array<() => void> } = { load: [], pull: [] }
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useLoad: (cb: () => void) => { taroHooks.load.push(cb) },
  usePullDownRefresh: (cb: () => void) => { taroHooks.pull.push(cb) },
}))

// ============ Mock vue-i18n ============
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

// ============ Mock API ============
const mockGetHome = vi.fn()
const mockGetSchools = vi.fn()
vi.mock('@/services/api', () => ({
  contentApi: { getHome: mockGetHome, getSchools: mockGetSchools },
}))

// ============ Mock auth store（可变，便于按用例调整默认学校） ============
const authState = { schoolId: 1 }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => authState,
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))

const stubComponents = {
  'scroll-view': { template: '<div class="scroll-view"><slot /></div>' },
}

const mountPage = async () => {
  const mod = await import('./index.vue')
  return mount(mod.default, { global: { stubs: stubComponents } })
}

const getSchoolChangedHandler = () => {
  const call = mockTaro.eventCenter.on.mock.calls.find((c) => c[0] === 'cross:schoolChanged')
  return call?.[1] as ((data: { schoolId: number; schoolName: string }) => void) | undefined
}

describe('package_cross/square 跨校广场', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taroHooks.load = []
    taroHooks.pull = []
    authState.schoolId = 1
    mockGetSchools.mockResolvedValue([])
  })

  it('V3-R4-03: cross 请求必须以 targetSchoolId 传参，不得再传 schoolId', async () => {
    mockGetHome.mockResolvedValue({ list: [], hasMore: false })
    await mountPage()
    taroHooks.load.forEach((cb) => cb())
    await flushPromises()

    expect(mockGetHome).toHaveBeenCalledTimes(1)
    const params = mockGetHome.mock.calls[0][0] as Record<string, unknown>
    expect(params.requestType).toBe('cross')
    expect(params.targetSchoolId).toBe(1)
    // 后端只绑定 targetSchoolId，传 schoolId 是静默失效的根因
    expect(params).not.toHaveProperty('schoolId')
  })

  it('切校事件后应以新的 targetSchoolId 重新加载，且卸载时移除监听', async () => {
    mockGetHome.mockResolvedValue({ list: [], hasMore: false })
    const wrapper = await mountPage()
    taroHooks.load.forEach((cb) => cb())
    await flushPromises()

    const handler = getSchoolChangedHandler()
    expect(handler).toBeDefined()
    handler!({ schoolId: 2, schoolName: '二校' })
    await flushPromises()

    const lastParams = mockGetHome.mock.calls.at(-1)![0] as Record<string, unknown>
    expect(lastParams.targetSchoolId).toBe(2)
    expect(lastParams).not.toHaveProperty('schoolId')

    wrapper.unmount()
    expect(mockTaro.eventCenter.off).toHaveBeenCalledWith('cross:schoolChanged', handler)
  })

  it('BUG-31: 切校后旧学校的在途响应应被丢弃，不污染列表', async () => {
    let resolveOld!: (v: { list: Array<Record<string, unknown>>; hasMore: boolean }) => void
    const oldResponse = new Promise<{ list: Array<Record<string, unknown>>; hasMore: boolean }>((resolve) => {
      resolveOld = resolve
    })
    mockGetHome
      .mockReturnValueOnce(oldResponse)
      .mockResolvedValueOnce({ list: [{ contentId: 'c2', title: '新校帖子' }], hasMore: false })

    const wrapper = await mountPage()
    taroHooks.load.forEach((cb) => cb())
    await flushPromises()

    // 第一请求（school 1）仍未返回时切校 → 第二请求（school 2）
    getSchoolChangedHandler()!({ schoolId: 2, schoolName: '二校' })
    await flushPromises()
    expect(wrapper.text()).toContain('新校帖子')

    // 旧响应迟到 → 序号过期被丢弃
    resolveOld({ list: [{ contentId: 'c1', title: '旧校帖子' }], hasMore: true })
    await flushPromises()
    expect(wrapper.text()).toContain('新校帖子')
    expect(wrapper.text()).not.toContain('旧校帖子')

    wrapper.unmount()
  })
})
