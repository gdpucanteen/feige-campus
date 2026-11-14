/**
 * 广告位投放管理页：契约形状与分页回归。
 *
 * 旧行为缺陷：
 *  1) 队列行（AdminAdSlotRecord）契约只保证 id/placement/state，旧页面却按全量投影渲染
 *     素材/链接/起止时间列——真实队列这些列恒空，动作回执后又突然补全，同一表格两种形状；
 *  2) startAt/endAt 直接输出 RFC3339 UTC 原串（与同仓 formatRfc3339 的本地时区口径不一致）；
 *  3) listAdSlots({limit:50}) 固定一页、无游标，超过 50 条静默截断。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Slot = Schemas['AdminAdSlotRecord']

const mockAdminApi = {
  listAdSlots: vi.fn(),
  createAdSlot: vi.fn(),
  activateAdSlot: vi.fn(),
  pauseAdSlot: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockConfirm = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: mockConfirm },
}))

function page(items: Slot[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

/** 队列行：契约只保证这三格（读模型无 creative/targetUrl/时间段）。 */
function queueRow(overrides: Partial<Slot> = {}): Slot {
  return { id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', placement: 'home-banner', state: 'DRAFT', ...overrides }
}

/** 动作回执投影：全量行。 */
function fullRow(overrides: Partial<Slot> = {}): Slot {
  return {
    ...queueRow(),
    creative: '开学季主视觉',
    targetUrl: 'https://example.com/act',
    startAt: '2026-10-18T02:00:00Z',
    endAt: '2026-10-25T02:00:00Z',
    impressionsCap: 10000,
    version: 2,
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./ad-slots.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PageVm = {
  list: {
    rows: { value: Slot[] }
    phase: { value: string }
    hasMore: { value: boolean }
    loadMore: () => Promise<void>
  }
  visibleColumns: Record<string, boolean>
  form: Record<string, unknown>
  createVisible: boolean
  submitCreate: () => Promise<void>
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdSlots.mockResolvedValue(page([queueRow()]))
  mockAdminApi.createAdSlot.mockResolvedValue(fullRow())
  mockAdminApi.activateAdSlot.mockResolvedValue(fullRow({ state: 'ACTIVE' }))
  mockAdminApi.pauseAdSlot.mockResolvedValue(fullRow({ state: 'PAUSED' }))
  mockConfirm.mockResolvedValue('confirm')
})

describe('广告位投放管理', () => {
  it('常驻"投放链路未闭环"提示：任何数据形态下都在（不让管理员误以为上线即生效）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('[data-test="ad-slots-client-gap"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('队列行只含 id/placement/state 时，不渲染素材/链接/时间/曝光列（不把缺列当空值事实）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.list.rows.value).toHaveLength(1)
    expect(vm.visibleColumns).toEqual({
      creative: false,
      targetUrl: false,
      startAt: false,
      endAt: false,
      impressionsCap: false,
    })
    wrapper.unmount()
  })

  it('回执行带全量字段时对应列才出现', async () => {
    mockAdminApi.listAdSlots.mockResolvedValue(page([fullRow()]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.visibleColumns).toEqual({
      creative: true,
      targetUrl: true,
      startAt: true,
      endAt: true,
      impressionsCap: true,
    })
    wrapper.unmount()
  })

  it('游标分页：hasMore 时出现"加载更多"，点击带上一页 nextCursor 再取', async () => {
    mockAdminApi.listAdSlots
      .mockResolvedValueOnce(page([queueRow()], { nextCursor: 'cur-2', hasMore: true }))
      .mockResolvedValueOnce(page([queueRow({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002' })], { hasMore: false }))
    const wrapper = await mountPage()
    const moreButton = wrapper.find('.v2-adslots__more button')
    expect(moreButton.exists()).toBe(true)
    await moreButton.trigger('click')
    await flushPromises()
    expect(mockAdminApi.listAdSlots).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listAdSlots.mock.calls[1][0]).toMatchObject({ cursor: 'cur-2' })
    expect((wrapper.vm as unknown as PageVm).list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('列表失败：渲染错误态与重试入口，不渲染表格', async () => {
    mockAdminApi.listAdSlots.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.find('[data-test="ad-slots-error"]').exists()).toBe(true)
    expect(wrapper.find('.v2-adslots__more').exists()).toBe(false)
    wrapper.unmount()
  })

  it('创建：必填未齐不发请求；齐备时按 RFC3339 提交并重拉列表', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.submitCreate()
    expect(mockAdminApi.createAdSlot).not.toHaveBeenCalled()

    vm.form.placement = 'feed-card'
    vm.form.creative = '素材'
    vm.form.targetUrl = '/v2/feed'
    vm.form.startAt = '2026-10-19T10:00:00+08:00'
    vm.form.endAt = '2026-10-20T10:00:00+08:00'
    vm.form.impressionsCap = 500
    await vm.submitCreate()
    expect(mockAdminApi.createAdSlot).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.createAdSlot).toHaveBeenCalledWith({
      placement: 'feed-card',
      creative: '素材',
      targetUrl: '/v2/feed',
      startAt: new Date('2026-10-19T10:00:00+08:00').toISOString(),
      endAt: new Date('2026-10-20T10:00:00+08:00').toISOString(),
      impressionsCap: 500,
    })
    // 创建成功后重拉队列（初始 1 次 + 创建后 1 次）
    expect(mockAdminApi.listAdSlots).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('上线/暂停 409：提示冲突并重拉列表（不把冲突吞成成功）', async () => {
    const { V2ApiError } = await import('../../api/client')
    mockAdminApi.activateAdSlot.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 40900, httpStatus: 409, message: '状态冲突', traceId: 't-1',
      retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { changeState: (row: Slot, action: 'activate' | 'pause') => Promise<void> }
    await vm.changeState(queueRow(), 'activate')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    // 初始 1 次 + 冲突后重拉 1 次
    expect(mockAdminApi.listAdSlots).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})
