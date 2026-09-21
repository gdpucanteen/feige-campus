/**
 * 列表页本地筛选的开关自检。
 *
 * 一页一条规矩：只要页面挂了本地谓词，就必须由 shared/capability.ts 的 `filter` 类条目驱动。
 * 这里两层一起断言——① 该页声明依赖的键确实在登记表里且分类正确；② 页面实例上
 * `LOCAL_FILTER` 为真、口径说明真的出现在 `list.localNote` 里。
 * 删掉登记条目（= W1 把那条筛选接进 SQL）时第二层会跟着变红，逼着改动者把本地筛选一起撤掉，
 * 而不是留下一个"看起来在筛"的空壳。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { capabilityGap } from './capability'

const PAGE_GAPS: ReadonlyArray<{ dir: string; key: string; note: string }> = [
  { dir: 'content-review', key: 'GET /api/v2/admin/contents#state', note: '不按 state' },
  { dir: 'courses', key: 'GET /api/v2/admin/courses#keyword', note: '不按 keyword' },
  { dir: 'orders', key: 'GET /api/v2/admin/orders#bizType', note: '不按 bizType/state' },
  { dir: 'users', key: 'GET /api/v2/admin/users#keyword', note: '不按 keyword' },
]

/**
 * C4 切片一之后反向成立的另一半：已经接进 SQL 的五条筛选，条目必须不在册、页面不得再挂本地谓词，
 * 而且**换筛选要真的重新打服务端**——少这一条断言，把下拉框接成摆设也能全绿。
 */
const SERVER_FILTERED: ReadonlyArray<{ dir: string; key: string; api: string; state: string }> = [
  { dir: 'activities', key: 'GET /api/v2/admin/activities#state', api: 'listActivities', state: 'PUBLISHED' },
  { dir: 'announcements', key: 'GET /api/v2/admin/announcements#state', api: 'listAnnouncements', state: 'PUBLISHED' },
  { dir: 'feedback', key: 'GET /api/v2/admin/feedback#state', api: 'listFeedback', state: 'OPEN' },
  { dir: 'page-release', key: 'GET /api/v2/admin/pages#state', api: 'listPages', state: 'PUBLISHED' },
  { dir: 'ratings', key: 'GET /api/v2/admin/ratings#state', api: 'listRatings', state: 'PENDING' },
]

const mockAdminApi = {
  listActivities: vi.fn(),
  listAnnouncements: vi.fn(),
  createAnnouncement: vi.fn(),
  listAdminContents: vi.fn(),
  moderateContent: vi.fn(),
  listCourses: vi.fn(),
  importCourses: vi.fn(),
  listFeedback: vi.fn(),
  replyFeedback: vi.fn(),
  listAdminOrders: vi.fn(),
  actOnOrder: vi.fn(),
  listPages: vi.fn(),
  releasePage: vi.fn(),
  listRatings: vi.fn(),
  moderateRating: vi.fn(),
  listAdminUsers: vi.fn(),
  actOnUser: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)
vi.mock('../../api/auth', () => ({ me: vi.fn(async () => ({ userId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0009' })) }))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

const EMPTY_PAGE = { items: [], nextCursor: null, hasMore: false }

describe('本地筛选开关（登记表驱动）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    for (const fn of Object.values(mockAdminApi)) fn.mockResolvedValue(EMPTY_PAGE)
  })

  it.each(PAGE_GAPS)('$dir 依赖的键在册且是 filter 类', ({ key }) => {
    const gap = capabilityGap(key)
    expect(gap, `登记表里没有 ${key}：页面会把本地筛选挂在一个没人认领的键上`).toBeDefined()
    expect(gap?.kind).toBe('filter')
  })

  it.each(PAGE_GAPS)('$dir：LOCAL_FILTER 为真并给出与服务端事实一致的说明', async ({ dir, note }) => {
    const mod = await import(`../${dir}/index.vue`)
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(wrapper.vm.LOCAL_FILTER).toBe(true)
    expect(wrapper.vm.list.localNote.value).toContain('本地筛选')
    expect(wrapper.vm.list.localNote.value).toContain(note)
    wrapper.unmount()
  })

  it.each(SERVER_FILTERED)('$dir：登记条目已摘、本地谓词已撤', ({ key }) => {
    expect(capabilityGap(key), '条目还在册 = 页面会退回本地筛').toBeUndefined()
  })

  it.each(SERVER_FILTERED)('$dir：换 state 会带着参数重新打服务端', async ({ dir, api, state }) => {
    const mod = await import(`../${dir}/index.vue`)
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const apiFn = mockAdminApi[api as keyof typeof mockAdminApi]
    const calls = apiFn.mock.calls.length
    expect(wrapper.vm.LOCAL_FILTER).toBe(false)
    expect(wrapper.vm.list.localNote.value, '不该再有本地筛选口径').toBe('')

    wrapper.vm.stateFilter = state
    await flushPromises()

    expect(apiFn.mock.calls.length, '换筛选没重新打服务端 = 下拉框是摆设').toBe(calls + 1)
    expect(apiFn).toHaveBeenLastCalledWith(expect.objectContaining({ state }))
    wrapper.unmount()
  })
})
