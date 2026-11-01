/**
 * 活动管理交互测试——钉子钉在两类契约/行为事实上：
 * ① 展示口径：`ticketText` 三态（0=免费 / 缺席=未下发 / 其他=按 currency 折算），
 *    `optional` 的"0 与没下发是两件事"；
 * ② 新建校验链与服务端同源（标题 1~120、起止必填、ends>starts、starts 必须在未来——
 *    服务端拒绝过去的起期，本地先拦不是替服务端校验，是省一次必然失败的请求）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ActivityRow = Schemas['Activity']

const mockAdminApi = {
  listActivities: vi.fn(),
  createActivity: vi.fn(),
  listAdminActivitySignups: vi.fn(),
  checkInActivitySignup: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))
const ACTIVITY_ID = '0198aaaa-7aaa-7bbb-8ccc-dddddddddddd'

function activity(overrides: Partial<ActivityRow> = {}): ActivityRow {
  return {
    id: ACTIVITY_ID,
    title: '新生 orientation',
    state: 'OPEN',
    startsAt: '2026-10-20T02:00:00Z',
    endsAt: '2026-10-20T05:00:00Z',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listActivities.mockResolvedValue({ items: [activity()], nextCursor: null, hasMore: false })
  mockAdminApi.listAdminActivitySignups.mockResolvedValue({
    items: [
      { id: 'sg-1', activityId: ACTIVITY_ID, accountId: 'acc-1', state: 'SIGNED_UP',
        createdAt: '2026-10-01T09:00:00Z', updatedAt: '2026-10-01T09:00:00Z' },
      { id: 'sg-2', activityId: ACTIVITY_ID, accountId: 'acc-2', state: 'CANCELLED',
        createdAt: '2026-10-01T09:10:00Z', updatedAt: '2026-10-01T09:20:00Z' },
    ],
    nextCursor: null,
    hasMore: false,
  })
})

describe('活动管理（V2）', () => {
  it('首屏拉活动清单', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listActivities).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listActivities).toHaveBeenLastCalledWith(expect.objectContaining({ state: undefined }))
    wrapper.unmount()
  })

  it('状态筛选服务端化：改条件重打服务端（下拉不是本地响应式摆设）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listActivities.mockClear()
    wrapper.vm.stateFilter = 'CLOSED'
    await flushPromises()
    expect(mockAdminApi.listActivities).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: 'CLOSED' }),
    )
    wrapper.unmount()
  })

  it('报名名单：按活动打开抽屉；只有 SIGNED_UP 行给签到，签到后重拉名单', async () => {
    mockAdminApi.checkInActivitySignup.mockResolvedValue({
      id: 'sg-1', activityId: ACTIVITY_ID, accountId: 'acc-1', state: 'CHECKED_IN',
      checkedInAt: '2026-10-20T02:05:00Z',
      createdAt: '2026-10-01T09:00:00Z', updatedAt: '2026-10-20T02:05:00Z',
    })
    const wrapper = await mountPage()
    wrapper.vm.openSignups(activity())
    await flushPromises()

    expect(mockAdminApi.listAdminActivitySignups)
      .toHaveBeenCalledWith(ACTIVITY_ID, { cursor: undefined, limit: 20 })
    expect(wrapper.vm.signupDrawerVisible).toBe(true)
    expect(wrapper.vm.signups.rows.value).toHaveLength(2)
    expect(wrapper.vm.signupStateText('SIGNED_UP')).toBe('已报名')
    expect(wrapper.vm.signupStateText('CANCELLED')).toBe('已取消')
    expect(wrapper.vm.signupStateText('PENDING_PAYMENT')).toBe('待支付')
    expect(wrapper.vm.signupStateText('EXPIRED')).toBe('已失效')

    mockAdminApi.listAdminActivitySignups.mockClear()
    await wrapper.vm.checkIn(wrapper.vm.signups.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.checkInActivitySignup).toHaveBeenCalledWith('sg-1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已签到')
    expect(mockAdminApi.listAdminActivitySignups).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('ticketText 三态：0=免费、缺席=未下发、其他按 currency 折算（0 与没下发是两件事）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 0, currency: 'CNY' }))).toBe('免费')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: 1230, currency: 'CNY' }))).toContain('12')
    expect(wrapper.vm.ticketText(activity({ ticketAmountMinor: undefined }))).toBe('未下发')
    wrapper.unmount()
  })

  it('optional：0/空串/缺失的呈现区分（0 是事实，缺失是未下发）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.optional(0)).toBe('0')
    expect(wrapper.vm.optional(undefined)).toBe('未下发')
    expect(wrapper.vm.optional(null)).toBe('未下发')
    expect(wrapper.vm.optional('')).toBe('未下发')
    wrapper.unmount()
  })

  describe('新建校验链（与服务端同源，先拦必然 400 的那一类）', () => {
    it.each([
      ['标题为空', { title: '' }, '活动标题必填'],
      ['标题超 120 字符', { title: '标'.repeat(121) }, '120'],
      ['起期在过去', { startsAt: '2020-01-01T00:00:00Z' }, '开始时间必须在未来'],
    ])('拒绝：%s', async (_label, patch, expected) => {
      const wrapper = await mountPage()
      wrapper.vm.openCreate()
      wrapper.vm.createForm.title = (patch.title ?? '正常活动标题') as string
      wrapper.vm.createForm.startsAt = patch.startsAt ?? '2099-01-01T00:00:00Z'
      wrapper.vm.createForm.endsAt = '2099-01-02T00:00:00Z'
      await wrapper.vm.submitCreate()
      expect(mockAdminApi.createActivity).not.toHaveBeenCalled()
      expect(wrapper.vm.createError).toContain(expected)
      wrapper.unmount()
    })

    it('拒绝：结束时间不晚于开始时间', async () => {
      const wrapper = await mountPage()
      wrapper.vm.openCreate()
      wrapper.vm.createForm.title = '正常活动标题'
      wrapper.vm.createForm.startsAt = '2099-01-02T00:00:00Z'
      wrapper.vm.createForm.endsAt = '2099-01-01T00:00:00Z'
      await wrapper.vm.submitCreate()
      expect(mockAdminApi.createActivity).not.toHaveBeenCalled()
      expect(wrapper.vm.createError).toContain('结束时间必须晚于开始时间')
      wrapper.unmount()
    })

    it('拒绝：起止时间缺失', async () => {
      const wrapper = await mountPage()
      wrapper.vm.openCreate()
      wrapper.vm.createForm.title = '正常活动标题'
      wrapper.vm.createForm.startsAt = ''
      wrapper.vm.createForm.endsAt = ''
      await wrapper.vm.submitCreate()
      expect(mockAdminApi.createActivity).not.toHaveBeenCalled()
      expect(wrapper.vm.createError).toContain('必填')
      wrapper.unmount()
    })
  })

  it('新建成功：请求体去掉毫秒的 RFC3339，成功文案如实说（OPEN），成功后刷新', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '校园马拉松' }))
    const wrapper = await mountPage()
    mockAdminApi.listActivities.mockClear()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = ' 校园马拉松 '
    wrapper.vm.createForm.capacity = 100
    wrapper.vm.createForm.ticketAmountMinor = 0
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createActivity).toHaveBeenCalledWith(expect.objectContaining({
      title: '校园马拉松',
      capacity: 100,
      ticketAmountMinor: 0,
      currency: 'CNY',
      startsAt: '2099-03-01T02:00:00Z',
      endsAt: '2099-03-01T05:30:00Z',
    }))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('OPEN'))
    expect(wrapper.vm.createVisible).toBe(false)
    expect(mockAdminApi.listActivities).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('新建失败：错误原话透出到表单内（不走成功文案、不关弹窗）', async () => {
    mockAdminApi.createActivity.mockRejectedValueOnce(new V2ApiError({
      code: 'VALIDATION_FAILED', number: 10_000, httpStatus: 400, message: '起期必须晚于当前时刻',
      traceId: 'tr-act', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '迟到的活动'
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:00:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(wrapper.vm.createError).toContain('起期必须晚于当前时刻')
    expect(wrapper.vm.createVisible).toBe(true)
    expect(mockElMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('openCreate 每次打开都是干净表单（跨操作残留为零）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.createForm.title = '上一轮没提交的标题'
    wrapper.vm.createForm.capacity = 42
    wrapper.vm.openCreate()
    expect(wrapper.vm.createForm.title).toBe('')
    expect(wrapper.vm.createForm.capacity).toBe(0)
    expect(wrapper.vm.createForm.startsAt).toBe('')
    expect(wrapper.vm.createForm.endsAt).toBe('')
    expect(wrapper.vm.createError).toBe('')
    wrapper.unmount()
  })
})
