/**
 * 公告管理页（V2）交互测试。
 *
 * 关键钉子是那条"没有落点的字段就不给控件"：请求体里 audience 恒为契约缺省 ALL、
 * 不出现 boardId，且弹窗顶部把原因显示给管理员。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Row = Schemas['Announcement']

const mockAdminApi = {
  listAnnouncements: vi.fn(),
  createAnnouncement: vi.fn(),
  withdrawAnnouncement: vi.fn(),
  getAnnouncementDetail: vi.fn(),
  updateAnnouncement: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function row(overrides: Partial<Row> = {}): Row {
  return {
    id: ID,
    tenantId: '101',
    title: '国庆期间跑腿停运通知',
    state: 'PUBLISHED',
    audience: 'ALL',
    version: 3,
    publishedAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: Row[]): Schemas['AnnouncementListResponse'] {
  return { items, nextCursor: null, hasMore: false }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAnnouncements.mockResolvedValue(pageBody([row()]))
  mockAdminApi.createAnnouncement.mockResolvedValue(row())
  mockAdminApi.withdrawAnnouncement.mockResolvedValue(row({ state: 'WITHDRAWN' }))
  mockAdminApi.getAnnouncementDetail.mockResolvedValue(row({ body: '原正文' }))
  mockAdminApi.updateAnnouncement.mockResolvedValue(row({ title: '新标题', body: '新正文' }))
})

describe('公告管理页（V2）', () => {
  it('编辑草稿：按 id 取正文回填，保存只提交 title/body 并刷新', async () => {
    mockAdminApi.listAnnouncements.mockResolvedValue(pageBody([row({ state: 'DRAFT' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      list: { rows: { value: Row[] } }
      form: { title: string; body: string; offlineAt: string; publishImmediately: boolean }
      dialogMode: string
      openEdit: (row: Row) => Promise<void>
      confirm: () => Promise<void>
    }
    await vm.openEdit(vm.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getAnnouncementDetail).toHaveBeenCalledWith(ID)
    expect(vm.dialogMode).toBe('edit')
    expect(vm.form.body).toBe('原正文')

    vm.form.title = '新标题'
    vm.form.body = '新正文'
    await vm.confirm()
    await flushPromises()
    expect(mockAdminApi.updateAnnouncement).toHaveBeenCalledWith(ID, { title: '新标题', body: '新正文' })
    expect(mockAdminApi.createAnnouncement).not.toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockAdminApi.listAnnouncements).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })


  it('撤回已发布公告：取消不发请求；确认后调用撤回并刷新列表', async () => {
    const wrapper = await mountPage()
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.withdraw(wrapper.vm.list.rows.value[0])
    expect(mockAdminApi.withdrawAnnouncement).not.toHaveBeenCalled()

    mockElMessageBox.confirm.mockResolvedValueOnce('confirm')
    await wrapper.vm.withdraw(wrapper.vm.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.withdrawAnnouncement).toHaveBeenCalledWith(ID)
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockAdminApi.listAnnouncements).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })


  it('首屏带契约 state 参数；服务端已参与查询，页面不再声明本地筛选', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAnnouncements).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    expect(wrapper.vm.list.localNote.value,
            '条目已摘 = 不该再有本地筛选口径（那行字是在告诉管理员服务端没筛）').toBe('')
    wrapper.unmount()
  })

  it('发布：只提交服务端会消费的字段，audience 恒为 ALL、不带 boardId', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    wrapper.vm.form.title = '  国庆期间跑腿停运通知  '
    wrapper.vm.form.body = '10 月 1—3 日校园内跑腿暂停。'
    wrapper.vm.form.publishImmediately = true
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.createAnnouncement).toHaveBeenCalledWith({
      title: '国庆期间跑腿停运通知',
      body: '10 月 1—3 日校园内跑腿暂停。',
      audience: 'ALL',
      publishImmediately: true,
    })
    const sent = mockAdminApi.createAnnouncement.mock.calls[0][0] as Record<string, unknown>
    expect('boardId' in sent).toBe(false)
    expect('offlineAt' in sent).toBe(false)
    wrapper.unmount()
  })

  it('服务端不按 Idempotency-Key 去重：同一会话重复提交的条数要如实说出来', async () => {
    expect(mockElMessage.success).not.toHaveBeenCalled()
    const wrapper = await mountPage()
    expect(wrapper.vm.DEDUPE_NOTICE).toContain('Idempotency-Key')
    wrapper.vm.openCreate()
    wrapper.vm.form.title = '第一次'
    wrapper.vm.form.body = '第一条公告正文。'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.success.mock.calls[0][0]).not.toContain('本页已提交')

    wrapper.vm.openCreate()
    wrapper.vm.form.title = '第二次'
    wrapper.vm.form.body = '第二条公告正文。'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.success.mock.calls[1][0]).toContain('本页已提交 2 条')
    expect(mockAdminApi.createAnnouncement).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('存为草稿：publishImmediately=false 原样发送，文案不谎称已发布', async () => {
    // §76 起契约不再声称 publishedAt 必发，所以这里不必再 as unknown as string 绕过类型
    mockAdminApi.createAnnouncement.mockResolvedValue(row({ state: 'DRAFT', publishedAt: undefined }))
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    wrapper.vm.form.title = '待文案复核的公告'
    wrapper.vm.form.body = '正文草稿'
    wrapper.vm.form.publishImmediately = false
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.createAnnouncement).toHaveBeenCalledWith(expect.objectContaining({ publishImmediately: false }))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('草稿事实已落地'))
    wrapper.unmount()
  })

  it.each([
    ['空标题', { title: '   ', body: '正文' }],
    ['空正文', { title: '标题', body: '   ' }],
    ['下线时刻缺时区', { title: '标题', body: '正文', offlineAt: '2026-10-01 16:00:00' }],
  ])('%s：拦住不发请求', async (_label, values) => {
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    Object.assign(wrapper.vm.form, { title: '', body: '', offlineAt: '', publishImmediately: true }, values)
    await wrapper.vm.confirm()
    expect(mockAdminApi.createAnnouncement).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    wrapper.unmount()
  })

  it('合法的 RFC3339 下线时刻会进入请求体（时区由管理员显式写清，客户端不做换算）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    wrapper.vm.form.title = '期中周自习室延时'
    wrapper.vm.form.body = '至 11 月 10 日。'
    wrapper.vm.form.offlineAt = '2026-11-10T16:00:00Z'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.createAnnouncement).toHaveBeenCalledWith(expect.objectContaining({ offlineAt: '2026-11-10T16:00:00Z' }))
    wrapper.unmount()
  })

  it('409 CONFLICT（同名公告重复发布）：错误如实呈现且弹窗保留', async () => {
    mockAdminApi.createAnnouncement.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 40_900, httpStatus: 409, message: '同标题公告已存在',
      traceId: 'tr-6', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    wrapper.vm.form.title = '重复标题'
    wrapper.vm.form.body = '正文'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('同标题公告已存在'))
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('列表不下发正文时显示「列表不下发正文」而不是空白', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('列表不下发正文') // 恒等 t() 下渲染 key；zh-CN 资源里该 key 的文案即「列表不下发正文」
    wrapper.unmount()
  })
})
