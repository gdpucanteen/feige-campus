/**
 * 板块 / 活动两页的测试（Agent D 整改后）：两条写路径已装配（BoardApplicationService /
 * ActivityApplicationService），页面提供"读 + 新建"。用例钉的是：建单表单的本地校验、
 * 成功与失败路径、可选事实显示「未下发」、本地筛选有口径说明。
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

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function board(overrides: Partial<BoardRow> = {}): BoardRow {
  return { id: ID, tenantId: '101', name: '失物招领', sortIndex: 10, state: 'ACTIVE', ...overrides } as BoardRow
}

function activity(overrides: Partial<ActivityRow> = {}): ActivityRow {
  return {
    id: ID, tenantId: '101', title: '开学市集', state: 'OPEN',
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
  it('首屏只带 cursor/limit，新建走表单而不是能力禁用', async () => {
    const wrapper = await mountPage('./boards/index.vue')
    expect(mockAdminApi.listBoards).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.vm.CREATE_NOTICE).toBeUndefined()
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
    wrapper.unmount()
  })

  it('建板块：slug 非法被本地校验拦下，不打服务端', async () => {
    const wrapper = await mountPage('./boards/index.vue')
    wrapper.vm.openCreate()
    wrapper.vm.createForm.name = '跳蚤市场'
    wrapper.vm.createForm.slug = 'Flea Market!'
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createBoard).not.toHaveBeenCalled()
    expect(wrapper.vm.createError).toContain('slug')
    wrapper.unmount()
  })

  it('建板块成功：契约体只带 name/slug/requiresVerification/sortIndex，成功后刷新列表', async () => {
    mockAdminApi.createBoard.mockResolvedValue(board({ name: '跳蚤市场', slug: 'flea-market', state: 'ACTIVE' }))
    const wrapper = await mountPage('./boards/index.vue')
    const before = mockAdminApi.listBoards.mock.calls.length
    wrapper.vm.openCreate()
    wrapper.vm.createForm.name = '跳蚤市场'
    wrapper.vm.createForm.slug = 'flea-market'
    wrapper.vm.createForm.requiresVerification = true
    wrapper.vm.createForm.sortIndex = 3
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createBoard).toHaveBeenCalledWith({
      name: '跳蚤市场',
      slug: 'flea-market',
      requiresVerification: true,
      sortIndex: 3,
    })
    expect(mockAdminApi.createBoard.mock.calls[0][0], 'description 无列，表单不发该字段')
      .not.toHaveProperty('description')
    expect(mockAdminApi.listBoards.mock.calls.length, '建单成功后重拉列表').toBe(before + 1)
    expect(wrapper.vm.createVisible).toBe(false)
    wrapper.unmount()
  })

  it('建板块重复 slug：服务端 409 通过 describeActionFailure 呈现，不假成功', async () => {
    mockAdminApi.createBoard.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 10_003, httpStatus: 409, message: '同校下已存在同 slug 板块: flea-market',
      traceId: 'tr-2', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage('./boards/index.vue')
    wrapper.vm.openCreate()
    wrapper.vm.createForm.name = '跳蚤市场'
    wrapper.vm.createForm.slug = 'flea-market'
    await wrapper.vm.submitCreate()
    expect(wrapper.vm.createVisible).toBe(true)
    expect(wrapper.vm.createError).toContain('flea-market')
    wrapper.unmount()
  })
})

describe('活动列表页（V2）', () => {
  it('首屏带契约 state 参数', async () => {
    const wrapper = await mountPage('./activities/index.vue')
    expect(mockAdminApi.listActivities).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    wrapper.unmount()
  })

  it('票价 0 是"免费"的事实，与「未下发」区分', async () => {
    const wrapper = await mountPage('./activities/index.vue')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 0 }))).toBe('免费')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 3000, currency: 'CNY' }))).toBe('¥30.00')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: undefined }))).toBe('未下发')
    wrapper.unmount()
  })

  it('读失败进 error 态并透出服务端码', async () => {
    mockAdminApi.listActivities.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500, message: '服务内部错误',
      traceId: 'tr-7', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage('./activities/index.vue')
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('服务内部错误')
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

  it('建活动：起期在过去被本地校验拦下（服务端同样拒绝，双重防线）', async () => {
    const wrapper = await mountPage('./activities/index.vue')
    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '过期活动'
    wrapper.vm.createForm.startsAt = '2020-01-01T00:00:00Z'
    wrapper.vm.createForm.endsAt = '2020-01-02T00:00:00Z'
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createActivity).not.toHaveBeenCalled()
    expect(wrapper.vm.createError).toContain('未来')
    wrapper.unmount()
  })

  it('建活动成功：不带 location/coverMediaId（无列），票价 0 也原样提交（免费是事实）', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜', state: 'OPEN' }))
    const wrapper = await mountPage('./activities/index.vue')
    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.capacity = 100
    wrapper.vm.createForm.ticketAmountMinor = 0
    const futureStart = new Date(Date.now() + 60 * 60 * 1000).toISOString()
    const futureEnd = new Date(Date.now() + 2 * 60 * 60 * 1000).toISOString()
    wrapper.vm.createForm.startsAt = futureStart
    wrapper.vm.createForm.endsAt = futureEnd
    await wrapper.vm.submitCreate()
    const body = mockAdminApi.createActivity.mock.calls[0][0]
    expect(body.title).toBe('社团之夜')
    expect(body.ticketAmountMinor).toBe(0)
    expect(body).not.toHaveProperty('location')
    expect(body).not.toHaveProperty('coverMediaId')
    expect(wrapper.vm.createVisible).toBe(false)
    wrapper.unmount()
  })
})
