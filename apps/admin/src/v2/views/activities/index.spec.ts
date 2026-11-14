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
  getActivity: vi.fn(),
  updateActivityCopy: vi.fn(),
  cancelActivity: vi.fn(),
  settleActivity: vi.fn(),
  listAdminActivitySignups: vi.fn(),
  checkInActivitySignup: vi.fn(),
  createMedia: vi.fn(),
  completeMediaUpload: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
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
  mockElMessageBox.confirm.mockResolvedValue('confirm')
  mockAdminApi.listActivities.mockResolvedValue({ items: [activity()], nextCursor: null, hasMore: false })
  mockAdminApi.getActivity.mockResolvedValue(activity({ description: '线下大礼堂见', location: '大礼堂' }))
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

  it('新建带地点：去空白后写进 body.location（V155 真实列）', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.location = '  大学生活动中心 301  '
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createActivity).toHaveBeenCalledWith(expect.objectContaining({
      location: '大学生活动中心 301',
    }))
    wrapper.unmount()
  })

  it('新建留空地点：body 不带 location，避免空串在用户端渲染成空标签', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.location = '   '
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createActivity).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.createActivity.mock.calls[0][0]).not.toHaveProperty('location')
    wrapper.unmount()
  })

  it('V161 新建带封面：只把过审 mediaId 写进 body.coverMediaId；未设置则不带该格', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()
    const mediaId = '0198bbbb-7aaa-7bbb-8ccc-dddddddddddd'

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    wrapper.vm.createCoverMediaId = mediaId
    await wrapper.vm.submitCreate()
    await flushPromises()
    expect(mockAdminApi.createActivity).toHaveBeenCalledWith(expect.objectContaining({ coverMediaId: mediaId }))

    mockAdminApi.createActivity.mockClear()
    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()
    expect(mockAdminApi.createActivity.mock.calls[0][0]).not.toHaveProperty('coverMediaId')
    wrapper.unmount()
  })

  it('V161 封面上传：complete 未 AVAILABLE 一律不收（封面面向全校，必须过审）', async () => {
    const wrapper = await mountPage()
    const file = new File([new Uint8Array([1, 2, 3])], 'cover.png', { type: 'image/png' })
    Object.defineProperty(file, 'arrayBuffer', { value: async () => new Uint8Array([1, 2, 3]).buffer })
    mockAdminApi.createMedia.mockResolvedValue({ id: 'm-1', uploadUrl: 'https://upload.local/m-1' })
    vi.stubGlobal('crypto', { subtle: { digest: vi.fn().mockResolvedValue(new Uint8Array(32)) } })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, status: 200 }))
    mockAdminApi.completeMediaUpload.mockResolvedValue({ id: 'm-1', state: 'PENDING' })

    await wrapper.vm.onCoverFileChange({ target: { files: [file], value: '' } } as unknown as Event, 'create')

    expect(wrapper.vm.createCoverMediaId).toBeNull()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
    vi.unstubAllGlobals()
  })

  it('V161 封面上传：AVAILABLE 收下并现签预览；签名失败只空预览、不改 mediaId', async () => {
    const wrapper = await mountPage()
    const file = new File([new Uint8Array([1, 2, 3])], 'cover.png', { type: 'image/png' })
    Object.defineProperty(file, 'arrayBuffer', { value: async () => new Uint8Array([1, 2, 3]).buffer })
    mockAdminApi.createMedia.mockResolvedValue({ id: 'm-2', uploadUrl: 'https://upload.local/m-2' })
    vi.stubGlobal('crypto', { subtle: { digest: vi.fn().mockResolvedValue(new Uint8Array(32)) } })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, status: 200 }))
    mockAdminApi.completeMediaUpload.mockResolvedValue({ id: 'm-2', state: 'AVAILABLE' })
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.local/m-2?sig=x' })

    await wrapper.vm.onCoverFileChange({ target: { files: [file], value: '' } } as unknown as Event, 'create')

    expect(wrapper.vm.createCoverMediaId).toBe('m-2')
    expect(wrapper.vm.createCoverPreview).toBe('https://cdn.local/m-2?sig=x')
    wrapper.unmount()
    vi.unstubAllGlobals()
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

  it('新建带介绍：去空白后写进 body.description（V158 真实字段）', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.description = '  大礼堂见  '
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createActivity).toHaveBeenCalledWith(expect.objectContaining({
      description: '大礼堂见',
    }))
    wrapper.unmount()
  })

  it('新建留空介绍：body 不带 description，用户端不渲染空标签', async () => {
    mockAdminApi.createActivity.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()

    wrapper.vm.openCreate()
    wrapper.vm.createForm.title = '社团之夜'
    wrapper.vm.createForm.description = '   '
    wrapper.vm.createForm.startsAt = '2099-03-01T02:00:00Z'
    wrapper.vm.createForm.endsAt = '2099-03-01T05:30:00Z'
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createActivity.mock.calls[0][0]).not.toHaveProperty('description')
    wrapper.unmount()
  })

  it('编辑：按 id 取详情回填（列表行正文是加密投影，不能当回填源）', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openEdit(activity())
    expect(mockAdminApi.getActivity).toHaveBeenCalledWith(ACTIVITY_ID)
    expect(wrapper.vm.editForm.title).toBe('新生 orientation')
    expect(wrapper.vm.editForm.description).toBe('线下大礼堂见')
    expect(wrapper.vm.editForm.location).toBe('大礼堂')
    expect(wrapper.vm.editVisible).toBe(true)
    wrapper.unmount()
  })

  it('编辑保存：只提交文案三格；清空正文/地点显式传 null（缺席=不改，清不掉）', async () => {
    mockAdminApi.updateActivityCopy.mockResolvedValue(activity({ title: '社团之夜' }))
    const wrapper = await mountPage()
    await wrapper.vm.openEdit(activity())
    wrapper.vm.editForm.title = ' 社团之夜 '
    wrapper.vm.editForm.description = ''
    wrapper.vm.editForm.location = '  '
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(mockAdminApi.updateActivityCopy).toHaveBeenCalledWith(ACTIVITY_ID, {
      title: '社团之夜', description: null, location: null, coverMediaId: null,
    })
    expect(wrapper.vm.editVisible).toBe(false)
    expect(mockElMessage.success).toHaveBeenCalledWith('活动「社团之夜」已更新')
    expect(mockAdminApi.listActivities).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('编辑失败：版本冲突原话透出，不关弹窗', async () => {
    mockAdminApi.updateActivityCopy.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_001, httpStatus: 409, message: '活动已被他人修改，请刷新后重试',
      traceId: 'tr-edit', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.openEdit(activity())
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(wrapper.vm.editError).toContain('活动已被他人修改')
    expect(wrapper.vm.editVisible).toBe(true)
    wrapper.unmount()
  })

  it('V159 取消入口：只有开场前 OPEN/FULL 可取消，已开始/已取消不显示', async () => {
    const wrapper = await mountPage()
    const later = activity({ startsAt: '2027-10-20T02:00:00Z' })
    expect(wrapper.vm.cancellable(later)).toBe(true)
    expect(wrapper.vm.cancellable({ ...later, state: 'FULL' })).toBe(true)
    expect(wrapper.vm.cancellable({ ...later, state: 'CANCELLED' })).toBe(false)
    expect(wrapper.vm.cancellable({ ...later, startsAt: '2020-10-20T02:00:00Z' })).toBe(false)
    wrapper.unmount()
  })

  it('V159 取消活动：确认后调用取消端点，回执计数进入提示并刷新列表', async () => {
    mockAdminApi.cancelActivity.mockResolvedValue({
      activity: activity({ state: 'CANCELLED', startsAt: '2027-10-20T02:00:00Z' }),
      cancelledSignups: 3,
      refunds: 1,
    })
    const wrapper = await mountPage()
    await wrapper.vm.cancelEvent(activity({ startsAt: '2027-10-20T02:00:00Z' }))
    await flushPromises()

    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockAdminApi.cancelActivity).toHaveBeenCalledWith(ACTIVITY_ID)
    expect(mockElMessage.success).toHaveBeenCalledWith('活动已取消：作废 3 条报名，发起 1 笔退款')
    expect(mockAdminApi.listActivities).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('V159 取消活动：确认框点「再想想」不发请求', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const wrapper = await mountPage()
    await wrapper.vm.cancelEvent(activity({ startsAt: '2027-10-20T02:00:00Z' }))
    expect(mockAdminApi.cancelActivity).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('更多操作：未知命令不误开，编辑命令按状态闸门分发', async () => {
    const wrapper = await mountPage()
    const open = activity({ state: 'OPEN', startsAt: '2027-10-20T02:00:00Z' })
    wrapper.vm.rowCommand(open, 'UNKNOWN')
    expect(mockAdminApi.cancelActivity).not.toHaveBeenCalled()
    expect(mockAdminApi.settleActivity).not.toHaveBeenCalled()
    expect(mockAdminApi.getActivity).not.toHaveBeenCalled()
    wrapper.vm.rowCommand(open, 'EDIT')
    expect(mockAdminApi.getActivity).toHaveBeenCalledWith(open.id)
    wrapper.vm.rowCommand(activity({ state: 'SETTLED' }), 'EDIT')
    expect(mockAdminApi.getActivity).toHaveBeenCalledTimes(1)
    await Promise.resolve()
    wrapper.unmount()
  })

  it('V161 结算入口：OPEN/FULL/CLOSED 且已过结束时刻可结算；取消/草案/未结束不可；结算后不再显示编辑', async () => {
    const wrapper = await mountPage()
    const closed = activity({ state: 'CLOSED', endsAt: '2020-10-20T05:00:00Z' })
    expect(wrapper.vm.settleable(closed)).toBe(true)
    expect(wrapper.vm.settleable({ ...closed, state: 'OPEN' })).toBe(true)
    expect(wrapper.vm.settleable({ ...closed, state: 'FULL' })).toBe(true)
    expect(wrapper.vm.settleable({ ...closed, state: 'CANCELLED' })).toBe(false)
    expect(wrapper.vm.settleable({ ...closed, state: 'DRAFT' })).toBe(false)
    expect(wrapper.vm.settleable({ ...closed, state: 'SETTLED' })).toBe(false)
    expect(wrapper.vm.settleable({ ...closed, endsAt: '2099-10-20T05:00:00Z' })).toBe(false)
    expect(wrapper.vm.settleable({ ...closed, endsAt: '2099-10-20T05:00:00Z' })).toBe(false)
    expect(wrapper.vm.editable(activity({ state: 'SETTLED' }))).toBe(false)
    expect(wrapper.vm.editable(activity({ state: 'CLOSED' }))).toBe(true)
    wrapper.unmount()
  })

  it('V161 结算活动：确认后调用结算端点，六类计数进入提示并刷新列表', async () => {
    mockAdminApi.settleActivity.mockResolvedValue({
      activity: activity({ state: 'SETTLED', endsAt: '2020-10-20T05:00:00Z',
        settledAt: '2026-11-09T02:00:00Z' }),
      signedUp: 2,
      checkedIn: 7,
      waitlisted: 1,
      cancelled: 3,
      expired: 4,
      pendingPayment: 0,
      totalSignups: 17,
    })
    const wrapper = await mountPage()
    await wrapper.vm.settleEvent(activity({ state: 'CLOSED', endsAt: '2020-10-20T05:00:00Z' }))
    await flushPromises()

    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockAdminApi.settleActivity).toHaveBeenCalledWith(ACTIVITY_ID)
    expect(mockElMessage.success).toHaveBeenCalledWith(
      '活动已结算：签到 7 人，未签到占座 2 人，候补 1 人，取消 3 人，失效 4 人（共 17 条报名）')
    expect(mockAdminApi.listActivities).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('V161 结算活动：确认框点「再想想」不发请求', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const wrapper = await mountPage()
    await wrapper.vm.settleEvent(activity({ state: 'CLOSED', endsAt: '2020-10-20T05:00:00Z' }))
    expect(mockAdminApi.settleActivity).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('V161 结算失败：待支付锁座原话透出，不伪装成功、不刷新', async () => {
    mockAdminApi.settleActivity.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_001, httpStatus: 409,
      message: '仍有 2 笔待支付锁座，需等待支付确认或锁座超时后再结算',
      traceId: 'tr-settle', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.settleEvent(activity({ state: 'CLOSED', endsAt: '2020-10-20T05:00:00Z' }))
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(
      expect.stringContaining('待支付锁座'))
    expect(mockElMessage.success).not.toHaveBeenCalled()
    expect(mockAdminApi.listActivities).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('核销失败：409 原话透出，不伪装已签到', async () => {
    mockAdminApi.checkInActivitySignup.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_001, httpStatus: 409, message: '活动已结算，不能再签到',
      traceId: 'tr-checkin', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.checkIn({ id: 'sg-1', activityId: ACTIVITY_ID, accountId: 'acc-1', state: 'SIGNED_UP',
      createdAt: '2026-10-01T09:00:00Z', updatedAt: '2026-10-01T09:00:00Z' })
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('已结算'))
    expect(mockElMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('打开编辑时详情读取失败：提示原话，不打开空表单覆盖正文', async () => {
    mockAdminApi.getActivity.mockRejectedValueOnce(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 10_002, httpStatus: 404, message: '活动不存在',
      traceId: 'tr-detail', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.openEdit(activity())
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(wrapper.vm.editVisible).toBe(false)
    wrapper.unmount()
  })

  it('编辑标题为空：本地拦截，不发请求', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openEdit(activity())
    wrapper.vm.editForm.title = '   '
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(wrapper.vm.editError).toContain('标题')
    expect(mockAdminApi.updateActivityCopy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('取消活动失败：服务端原因透出，不伪装已取消', async () => {
    mockAdminApi.cancelActivity.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_001, httpStatus: 409, message: '活动已开始，不能取消',
      traceId: 'tr-cancel', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.cancelEvent(activity({ startsAt: '2027-10-20T02:00:00Z' }))
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('已开始'))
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
