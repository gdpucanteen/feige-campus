/**
 * 板块 / 活动两页的测试：这两条写路径恒 503，所以页面只允许"读 + 按住新建"。
 * 用例钉的是：不出现可用提交入口、可选事实显示「未下发」、本地筛选有口径说明。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../api/client'
import type { components } from '../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type BoardRow = Schemas['Board']
type ActivityRow = Schemas['Activity']

const mockAdminApi = {
  listBoards: vi.fn(),
  listActivities: vi.fn(),
  createBoard: vi.fn(),
  createActivity: vi.fn(),
}
vi.mock('../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function board(overrides: Partial<BoardRow> = {}): BoardRow {
  return { id: ID, tenantId: '101', name: '失物招领', sortIndex: 10, state: 'PUBLISHED', ...overrides } as BoardRow
}

function activity(overrides: Partial<ActivityRow> = {}): ActivityRow {
  return {
    id: ID, tenantId: '101', title: '开学市集', state: 'PUBLISHED',
    startsAt: '2026-09-01T01:00:00Z', endsAt: '2026-09-01T09:00:00Z', ...overrides,
  } as ActivityRow
}

async function mountPage(path: './boards/index.vue' | './activities/index.vue') {
  const mod = path === './boards/index.vue' ? await import('./boards/index.vue') : await import('./activities/index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listBoards.mockResolvedValue({ items: [board()], nextCursor: null, hasMore: false })
  mockAdminApi.listActivities.mockResolvedValue({ items: [activity()], nextCursor: null, hasMore: false })
})

describe('板块列表页（V2）', () => {
  it('首屏只带 cursor/limit，并显示"新建未装配"的理由', async () => {
    const wrapper = await mountPage('./boards/index.vue')
    expect(mockAdminApi.listBoards).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.text()).toContain('BoardApplicationService 未落地')
    expect(wrapper.vm.CREATE_NOTICE).not.toBe('')
    wrapper.unmount()
  })

  it('行视图没有的三项显示「未下发」，不补默认值', async () => {
    const wrapper = await mountPage('./boards/index.vue')
    expect(wrapper.vm.optional(undefined)).toBe('未下发')
    expect(wrapper.vm.optional(false)).toBe('false')
    expect(wrapper.text()).toContain('未下发')
    wrapper.unmount()
  })

  it('本地按名称筛选已加载行', async () => {
    mockAdminApi.listBoards.mockResolvedValue({
      items: [board(), board({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', name: '考研交流' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage('./boards/index.vue')
    wrapper.vm.nameFilter = '考研'
    await flushPromises()
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    expect(wrapper.vm.list.localNote.value).toContain('本地筛选')
    wrapper.unmount()
  })

  it('读失败进 error 态并透出服务端码', async () => {
    mockAdminApi.listBoards.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500, message: '未登记的 subjectType',
      traceId: 'tr-1', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage('./boards/index.vue')
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('未登记的 subjectType')
    // 真进程复现：这条列表路由自己就必然 500（投影引用 board.created_at），重试不会改变结果
    expect(wrapper.vm.LIST_NOTICE).toContain('board.created_at')
    expect(wrapper.text()).toContain('必然 500')
    wrapper.unmount()
  })
})

describe('活动列表页（V2）', () => {
  it('首屏带契约 state 参数并显示"新建未装配"的理由', async () => {
    const wrapper = await mountPage('./activities/index.vue')
    expect(mockAdminApi.listActivities).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    expect(wrapper.text()).toContain('活动管理用例尚未装配')
    wrapper.unmount()
  })

  it('票价 0 是"免费"的事实，与「未下发」区分', async () => {
    const wrapper = await mountPage('./activities/index.vue')
    // ElTable 桩用自己的假行渲染插槽，列内容只能在 vm 上断言
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 0 }))).toBe('免费')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 3000, currency: 'CNY' }))).toBe('¥30.00')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: undefined }))).toBe('未下发')
    wrapper.unmount()
  })

  it('活动列表同样必然 500：错误态要点名结构性缺陷，而不是让人反复重试', async () => {
    mockAdminApi.listActivities.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500, message: '服务内部错误',
      traceId: 'tr-7', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage('./activities/index.vue')
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.LIST_NOTICE).toContain('activity.created_at')
    expect(wrapper.text()).toContain('必然 500')
    wrapper.unmount()
  })

  it('换状态是带参数重新打服务端，不是在已加载行里自己筛', async () => {
    mockAdminApi.listActivities.mockResolvedValue({
      items: [activity(), activity({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004', state: 'DRAFT' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage('./activities/index.vue')
    const before = mockAdminApi.listActivities.mock.calls.length

    wrapper.vm.stateFilter = 'DRAFT'
    await flushPromises()

    expect(mockAdminApi.listActivities.mock.calls.length, '换筛选必须重新打一次服务端').toBe(before + 1)
    expect(mockAdminApi.listActivities).toHaveBeenLastCalledWith(expect.objectContaining({ state: 'DRAFT' }))
    expect(wrapper.vm.list.rows.value, '页面再筛一次就会把"服务端没筛"这件事永远藏住').toHaveLength(2)
    wrapper.unmount()
  })
})
