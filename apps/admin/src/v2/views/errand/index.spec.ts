/**
 * 跑腿工作台（V2）交互测试——钉子钉在"不伪造敏感操作"上：
 * 七枚筛选全部服务端化、救援队列按需加载且不提供必然空页的 NONE 选项、
 * 重置收货码 approvalId 可选透传（D2）但形状非法拦下、码值永远不出现在界面、
 * 联系方式查看的 auditLogId 必须回显、phone 缺席按事实呈现而不是伪装成功。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { localWallClock } from '@/test/time-fixture'
import { V2ApiError } from '../../api/client'
import {
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_STATE_DOMAIN,
  elapsedText,
  remainingText,
} from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ErrandRow = Schemas['AdminErrandOrderRow']
type ErrandDetail = Schemas['AdminErrandOrderDetail']

const mockAdminApi = {
  listAdminErrandOrders: vi.fn(),
  getAdminErrandOrder: vi.fn(),
  getAdminErrandHandoffHistory: vi.fn(),
  getAdminErrandOrderRating: vi.fn(),
  resetErrandReceiptCode: vi.fn(),
  viewAdminErrandContact: vi.fn(),
  listErrandRescueQueue: vi.fn(),
  // P0-2 补齐的三个裁决/风险/违约动作（此前应用层有实现、前端零入口）
  resolveErrandDispute: vi.fn(),
  resolveErrandPostCompletionDispute: vi.fn(),
  markErrandRisk: vi.fn(),
  declareErrandRiderDefault: vi.fn(),
  // V175 定向邀约：详情打开时会并行拉「已请名单」，可接单态还会拉骑手候选池
  listErrandRiderInvites: vi.fn(),
  listAdminRiders: vi.fn(),
  listErrandRiderCandidates: vi.fn(),
  getErrandCampus: vi.fn(),
  inviteErrandRider: vi.fn(),
}

function appliedReceipt(action: string): Schemas['AdminActionReceipt'] {
  return {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action,
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '已受理',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminActionReceipt']
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockConfirm = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: (...args: unknown[]) => mockConfirm(...args) },
}))

const APPROVAL = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00aa'
const ORDER_ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const RIDER_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'
const PUBLISHER_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2'

const candidate = { riderId: RIDER_ID, displayName: '骑手小李', qualification: 'VERIFIED', invitable: true, eligibilityReason: 'ELIGIBLE' } as const

function row(overrides: Partial<ErrandRow> = {}): ErrandRow {
  return {
    id: ORDER_ID,
    orderNo: 'E202609180001',
    state: 'DELIVERED_AWAITING_CONFIRMATION',
    blockReason: 'NONE',
    riskLevel: 'LOW',
    disputeStatus: 'NONE',
    autoCompleteDeadlineAt: '2026-09-19T02:30:00Z',
    publisherId: PUBLISHER_ID,
    riderId: RIDER_ID,
    rewardAmountMinor: 800,
    currency: 'CNY',
    createdAt: '2026-09-18T02:30:00Z',
    version: 3,
    ...overrides,
  }
}

function detail(overrides: Partial<ErrandDetail> = {}): ErrandDetail {
  return {
    ...row(),
    capabilities: [],
    evidence: [
      {
        evidenceId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0e01',
        stage: 'PICKUP',
        mediaId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0m01',
        status: 'ACCEPTED',
        capturedAt: '2026-09-18T03:00:00Z',
        createdAt: '2026-09-18T03:00:05Z',
      },
      {
        evidenceId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0e02',
        stage: 'DELIVERY',
        mediaId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0m02',
        status: 'REJECTED',
        rejectReason: '照片模糊，无法辨认交接事实',
        uploadedBy: RIDER_ID,
        capturedAt: '2026-09-18T04:00:00Z',
        createdAt: '2026-09-18T04:00:05Z',
      },
    ],
    dispute: { status: 'NONE' },
    location: { status: 'ACTIVE', displayLatitude: 31.23, displayLongitude: 121.47, consented: true },
    phoneWindow: { visibleUntil: '2026-09-19T04:00:00Z' },
    receipt: { attempts: 1, maxAttempts: 5, resetCount: 0 },
    ...overrides,
  }
}

function pageBody(items: ErrandRow[], extra: { nextCursor?: string | null; hasMore?: boolean; serverNow?: string } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false, ...extra }
}

function failure(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code, number: 10_000, httpStatus, message, traceId: 'tr-7', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage(config = createGlobalConfig()) {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, config)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  Object.defineProperty(navigator, 'locks', { configurable: true, value: { request: async (_name: string, callback: () => unknown) => callback() } })
  localStorage.clear()
  sessionStorage.setItem('v2_access_token', 'errand-test-session')
  vi.resetAllMocks()
  mockAdminApi.listAdminErrandOrders.mockResolvedValue(pageBody([row()]))
  mockAdminApi.listErrandRescueQueue.mockResolvedValue(pageBody([]))
  mockAdminApi.getErrandCampus.mockResolvedValue({
    campusId: '018f0000-0000-7000-8000-000000000001',
    name: '本校',
  })
  mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
  mockAdminApi.getAdminErrandHandoffHistory.mockResolvedValue({ items: [], serverNow: '2026-09-20T02:30:00Z' })
  mockAdminApi.getAdminErrandOrderRating.mockResolvedValue([])
  mockAdminApi.listErrandRiderInvites.mockResolvedValue({ items: [] })
  mockAdminApi.listErrandRiderCandidates.mockResolvedValue({ items: [candidate], nextCursor: null, hasMore: false })
  mockAdminApi.resetErrandReceiptCode.mockResolvedValue({
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'RECEIPT_CODE_RESET',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '收货码已重置，新码仅下单用户可见',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.viewAdminErrandContact.mockResolvedValue({
    phone: '138****0001',
    masked: true,
    hidden: false,
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminErrandContactView'])
  mockAdminApi.resolveErrandDispute.mockResolvedValue(appliedReceipt('ERRAND_DISPUTE_RESOLVE'))
  mockAdminApi.resolveErrandPostCompletionDispute.mockResolvedValue(appliedReceipt('ERRAND_DISPUTE_RESOLVE'))
  mockAdminApi.markErrandRisk.mockResolvedValue(appliedReceipt('ERRAND_RISK_MARK'))
  mockAdminApi.declareErrandRiderDefault.mockResolvedValue(appliedReceipt('ERRAND_RIDER_DEFAULT'))
  mockConfirm.mockResolvedValue(true)
})

describe('跑腿工作台（V2）', () => {
  it('按跑腿单号、来源单号、骑手、校区与日期组合筛选服务器列表', async () => {
    const wrapper = await mountPage()
    wrapper.vm.campusIdFilter = '018f0000-0000-7000-8000-000000000001'
    await flushPromises()
    mockAdminApi.listAdminErrandOrders.mockClear()
    wrapper.vm.orderNoDraft = 'ER-1001'
    wrapper.vm.sourceOrderNoDraft = 'SH-1001'
    wrapper.vm.riderIdDraft = RIDER_ID
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).not.toHaveBeenCalled()
    wrapper.vm.applyTextSearch()
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledTimes(1)
    wrapper.vm.createdFromFilter = '2026-09-18'
    await flushPromises()
    wrapper.vm.createdToFilter = '2026-09-20'
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      orderNo: 'ER-1001',
      sourceOrderNo: 'SH-1001',
      riderId: RIDER_ID,
      campusId: '018f0000-0000-7000-8000-000000000001',
      createdFrom: expect.any(String),
      createdTo: expect.any(String),
    }))
    const request = mockAdminApi.listAdminErrandOrders.mock.lastCall?.[0]
    expect(Date.parse(request.createdTo) - Date.parse(request.createdFrom)).toBe(3 * 24 * 60 * 60 * 1000)
    wrapper.unmount()
  })

  it('用列表返回的服务端时刻校正救援截止提示时钟', async () => {
    const serverNow = '2026-09-20T02:30:00Z'
    mockAdminApi.listAdminErrandOrders.mockResolvedValueOnce(pageBody([row()], { serverNow }))
    const wrapper = await mountPage()
    expect(wrapper.vm.nowTick).toBe(Date.parse(serverNow))
    wrapper.unmount()
  })

  it('救援行显示由阻断事实推导的下一步原因', async () => {
    const rescueRow = {
      ...row({ blockReason: 'EVIDENCE_INCOMPLETE' }),
      nextStepReason: 'REVIEW_EVIDENCE',
    } as unknown as ErrandRow
    mockAdminApi.listErrandRescueQueue.mockResolvedValueOnce(pageBody([rescueRow]))
    const wrapper = await mountPage()
    wrapper.vm.activeTab = 'rescue'
    await flushPromises()

    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.queue.loaded.value[0]?.nextStepReason).toBe('REVIEW_EVIDENCE')
    expect(wrapper.vm.activeTab).toBe('rescue')
    expect(wrapper.vm.nextStepReasonText('REVIEW_EVIDENCE')).toBe('核验履约证据')
    wrapper.unmount()
  })

  it('首屏只打订单列表，查询参数全是契约枚举；没有本地筛选口径', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandRescueQueue).not.toHaveBeenCalled()
    expect(wrapper.vm.orders.phase.value).toBe('success')
    expect(wrapper.vm.orders.localNote.value).toBe('')
    wrapper.unmount()
  })

  it('五枚筛选都走服务端参数：布尔开关只在打开时下发', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminErrandOrders.mockClear()

    // completionMethod 不设筛选：它与 state 一一对应（COMPLETED_MANUAL/AUTO/ADMIN）
    wrapper.vm.stateFilter = 'DELIVERED_AWAITING_CONFIRMATION'
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      state: 'DELIVERED_AWAITING_CONFIRMATION',
    }))

    wrapper.vm.blockReasonFilter = 'EVIDENCE_INCOMPLETE'
    wrapper.vm.riskLevelFilter = 'HIGH'
    wrapper.vm.disputeOpenOnly = true
    wrapper.vm.pendingConfirmationOnly = true
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      blockReason: 'EVIDENCE_INCOMPLETE',
      riskLevel: 'HIGH',
      disputeOpen: true,
      pendingConfirmation: true,
    }))

    // closeKind 同样必须进 watcher：改它不重打服务端 = 筛选条件换了、表格还是旧条件
    wrapper.vm.closeKindFilter = 'COMPLETED_MANUAL'
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      closeKind: 'COMPLETED_MANUAL',
    }))
    wrapper.unmount()
  })

  it('跑腿状态下拉是 AdminOrderState 的真子集：不含二手机器的状态', () => {
    expect(ERRAND_STATE_DOMAIN).not.toContain('RESERVED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('SHIPPED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('CLOSED')
    expect(ERRAND_STATE_DOMAIN).toContain('COMPLETED_AUTO')
    // 值域钉住契约枚举：小写或旧词（DELIVERED/EXPIRED 已废止）都不在
    expect(ERRAND_STATE_DOMAIN).not.toContain('DELIVERED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('EXPIRED')
  })

  it('切到救援队列才第一次打服务端；blockReason 下拉不含必然空页的 NONE', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandRescueQueue).not.toHaveBeenCalled()

    wrapper.vm.activeTab = 'rescue'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenLastCalledWith({ blockReason: undefined, limit: 20 })

    // 再切回订单再切过来，不重复首翻
    wrapper.vm.activeTab = 'orders'
    await flushPromises()
    wrapper.vm.activeTab = 'rescue'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)

    expect(wrapper.vm.queueReasonOptions).toEqual(ERRAND_BLOCK_REASON_DOMAIN.filter((value) => value !== 'NONE'))
    wrapper.vm.queueReason = 'EVIDENCE_INCOMPLETE'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenLastCalledWith({ blockReason: 'EVIDENCE_INCOMPLETE', limit: 20 })
    wrapper.unmount()
  })

  it('倒计时与队列年龄：到期如实说已到期，时长按天/小时/分钟折算', () => {
    const now = Date.parse('2026-09-20T02:30:00Z')
    expect(remainingText('2026-09-20T05:30:00Z', now)).toBe('3小时0分')
    expect(remainingText('2026-09-23T02:30:00Z', now)).toBe('3天0小时')
    expect(remainingText('2026-09-20T02:29:00Z', now)).toBe('已到期')
    expect(remainingText(undefined, now)).toBe('—')
    expect(elapsedText('2026-09-20T02:00:00Z', now)).toBe('30分钟')
    expect(elapsedText('2026-09-18T02:30:00Z', now)).toBe('2天0小时')
    expect(elapsedText(undefined, now)).toBe('—')
  })

  it('保活订单页跳到任务历史时不会后台拉取订单详情', async () => {
    const { createRouter, createMemoryHistory, RouterView } = await import('vue-router')
    const router = createRouter({ history: createMemoryHistory(), routes: [
      { path: '/orders', name: 'V2Errand', component: (await import('./index.vue')).default },
      { path: '/tasks', name: 'V2ErrandSlaTasks', component: defineComponent({ template: '<div>tasks</div>' }) },
    ] })
    await router.push('/orders')
    const options = createGlobalConfig()
    const wrapper = mount(defineComponent({ components: { RouterView },
      template: '<RouterView v-slot="{ Component }"><KeepAlive><component :is="Component" /></KeepAlive></RouterView>',
    }), { global: { ...options.global, plugins: [...(options.global?.plugins ?? []), router],
      stubs: { ...options.global?.stubs, RouterView: false } } })
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalled()
    const orderId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0099'
    await router.push({ name: 'V2ErrandSlaTasks', query: { orderId } })
    await flushPromises()
    expect(mockAdminApi.getAdminErrandOrder).not.toHaveBeenCalled()
    await router.push({ name: 'V2Errand', query: { orderId } })
    await flushPromises()
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('已关闭任务的退款风险仍可见，回执状态准确且未知值受控', async () => {
    const wrapper = await mountPage(createGlobalConfig({ stubs: {
      ElTableColumn: defineComponent({
        data: () => ({ row: { ...row({}), openSlaTasks: [], riskSignals:
          ['APPLIED', 'REJECTED', 'INTERNAL_RAW'].map(factState => ({
            kind: 'REFUND_UNCONFIRMED', layer: 'WARN', factState, factUpdatedAt: '2026-09-19T02:30:00Z',
          })) } }),
        template: '<div><slot :row="row" :index="0" /></div>',
      }),
    } }))
    expect(wrapper.text()).toContain('资金命令已应用，等待订单状态回写')
    expect(wrapper.text()).toContain('资金命令被拒绝')
    expect(wrapper.text()).toContain('事实待核验')
    expect(wrapper.text()).toContain('最近处理活动')
    expect(wrapper.text()).not.toContain('INTERNAL_RAW')
    wrapper.unmount()
  })

  it('订单与救援表格保留时间字段并提示局部横向滚动', async () => {
    mockAdminApi.listErrandRescueQueue.mockResolvedValue(pageBody([row({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0099',
      blockReason: 'EVIDENCE_INCOMPLETE',
      nextStepReason: 'REVIEW_EVIDENCE',
    }) as unknown as ErrandRow]))
    // 通用列替身使用固定假行；此处用救援事实渲染 scoped slot。
    // 实际列裁切和滚动由 1280/1440 浏览器验收验证。
    const wrapper = await mountPage(createGlobalConfig({ stubs: {
      ElTableColumn: defineComponent({
        data: () => ({ row: { ...row({ blockReason: 'EVIDENCE_INCOMPLETE' }), nextStepReason: 'REVIEW_EVIDENCE' } }),
        template: '<div class="el-table-column"><slot :row="row" :index="0" /></div>',
      }),
    } }))
    const orderCreatedColumn = wrapper.findAll('.el-table-column')
      .find((column) => column.attributes('label') === '创建时间')
    expect(orderCreatedColumn?.attributes('min-width')).toBe('155')
    for (const instant of ['2026-09-18T02:30:00Z', '2026-09-18T23:30:00Z']) {
      const [date, time] = localWallClock(instant).split(' ')
      expect(wrapper.vm.timeParts(instant)).toEqual({ date, time })
    }
    expect(wrapper.find('.v2-errand__table-scroll-note').exists()).toBe(true)
    expect(wrapper.find('.v2-errand__table--orders').exists()).toBe(true)
    const sourceColumn = wrapper.findAll('.el-table-column')
      .find((column) => column.attributes('label') === '来源')
    expect(sourceColumn?.attributes('min-width')).toBe('90')
    wrapper.vm.activeTab = 'rescue'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)
    const deadlineColumn = wrapper.findAll('.el-table-column')
      .find((column) => column.attributes('label') === '最晚处理时间')
    expect(deadlineColumn?.attributes('min-width')).toBe('170')
    expect(wrapper.find('.v2-errand__table--rescue').exists()).toBe(true)
    expect(wrapper.find('.v2-errand__table-scroll-note').text()).toContain('横向滚动')
    expect(wrapper.find('.v2-errand__next-step').exists()).toBe(true)
    wrapper.unmount()
  })

  it('重置首响应丢失后重试沿用同一请求体和幂等键', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetReason = '重新核验'
    mockAdminApi.resetErrandReceiptCode.mockRejectedValueOnce(new Error('lost response'))
    await wrapper.vm.confirmReset()
    await wrapper.vm.confirmReset()
    const [first, second] = mockAdminApi.resetErrandReceiptCode.mock.calls
    expect(first![2]).toEqual({ idempotencyKey: expect.any(String) })
    expect(second).toEqual(first)
    wrapper.unmount()
  })

  it('切换订单后忽略旧单联系回执', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    let resolve!: (value: unknown) => void
    mockAdminApi.viewAdminErrandContact.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    wrapper.vm.openContact()
    wrapper.vm.contactReason = '履约核验'
    const pending = wrapper.vm.confirmContact()
    await flushPromises()
    const other = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c1'
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ id: other }))
    wrapper.vm.openDetail(row({ id: other }))
    await flushPromises()
    resolve({ phone: 'synthetic-contact', auditLogId: 'audit' })
    await pending
    expect(wrapper.vm.contactResult).toBeNull()
    wrapper.unmount()
  })

  it('基础详情刷新后可再次主动加载证据分区', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ capabilities: ['errand.sensitive.evidence'] }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    await wrapper.get('[data-test="load-evidence"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="load-evidence"]').exists()).toBe(false)
    wrapper.vm.openReset()
    wrapper.vm.resetReason = '重新核验'
    await wrapper.vm.confirmReset()
    await flushPromises()
    expect(wrapper.find('[data-test="load-evidence"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('确认框仍打开时切换订单不会向新订单提交旧联系人', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    let confirm!: () => void
    mockConfirm.mockImplementationOnce(() => new Promise<void>(done => { confirm = done }))
    wrapper.vm.openContact()
    wrapper.vm.contactReason = '履约核验'
    const pending = wrapper.vm.confirmContact()
    await flushPromises()
    const other = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c1'
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ id: other }))
    wrapper.vm.openDetail(row({ id: other }))
    await flushPromises()
    confirm()
    await pending
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('动作后的详情刷新迟到时保留用户当前选择的订单', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    let finish!: (value: ErrandDetail) => void
    mockAdminApi.getAdminErrandOrder.mockImplementationOnce(() => new Promise<ErrandDetail>(done => { finish = done }))
    wrapper.vm.openReset()
    wrapper.vm.resetReason = '重新核验'
    const pending = wrapper.vm.confirmReset()
    await flushPromises()
    const other = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c1'
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ id: other }))
    wrapper.vm.openDetail(row({ id: other }))
    await flushPromises()
    finish(detail())
    await pending
    expect(wrapper.vm.detail?.id).toBe(other)
    wrapper.unmount()
  })

  it('行点击打开详情抽屉：按行 id 拉详情，证据按阶段分组', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledWith(ORDER_ID)
    expect(wrapper.vm.drawerVisible).toBe(true)
    expect(wrapper.vm.detailPhase).toBe('success')
    const groups = wrapper.vm.evidenceGroups
    expect(groups).toHaveLength(2)
    expect(groups[0].stage).toBe('PICKUP')
    expect(groups[0].items[0].status).toBe('ACCEPTED')
    expect(groups[1].stage).toBe('DELIVERY')
    expect(groups[1].items[0].rejectReason).toContain('照片模糊')
    wrapper.unmount()
  })

  it('详情抽屉展示当前物品保管人和只读交接历史，不显示坐标', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ capabilities: ['errand.sensitive.location'] }))
    mockAdminApi.getAdminErrandHandoffHistory.mockResolvedValue({
      items: [{
        handoffId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0a01',
        fromRider: RIDER_ID,
        toRider: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b3',
        stage: 'PICKED_UP',
        handoffAt: '2026-09-19T03:00:00Z',
        fromConsentVersion: 1,
        fromConsentTextVersion: 'consent-v1',
        fromConsentedAt: '2026-09-18T02:45:00Z',
        fromFirstCapturedAt: '2026-09-18T02:45:00Z',
        fromLastCapturedAt: '2026-09-19T02:59:00Z',
        toConsentVersion: 2,
        toConsentTextVersion: 'consent-v2',
        toConsentedAt: '2026-09-19T02:59:30Z',
        toFirstCapturedAt: '2026-09-19T02:59:30Z',
        coordinatesExpiresAt: '2026-09-26T03:00:00Z',
      }],
      serverNow: '2026-09-20T02:30:00Z',
    })
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getAdminErrandHandoffHistory).not.toHaveBeenCalled()
    await wrapper.get('[data-test="load-handoff-history"]').trigger('click')
    await flushPromises()
    expect(mockAdminApi.getAdminErrandHandoffHistory).toHaveBeenCalledWith(ORDER_ID)
    expect(wrapper.text()).toContain(RIDER_ID)
    expect(wrapper.text()).toContain('consent-v2')
    expect(wrapper.text()).not.toContain('30.6586')
    wrapper.unmount()
  })

  it('详情抽屉渲染 V74 物品与路线事实（取送地点/物品类型/价值声明/要求送达）', async () => {
    // V74 事实随 getAdminErrandOrder 的 mock 响应进入 detail（openDetail 只用 row.id）
    const fixture = detail({
      pickupPoint: '一号宿舍楼菜鸟驿站',
      deliverToPoint: '图书馆二楼自习区',
      itemType: 'CATERING',
      itemDescription: '一杯热奶茶',
      itemValueMinor: 2500,
      serviceWindowEnd: '2026-09-19T04:00:00Z',
    })
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(fixture)
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    // el-drawer 传送门渲染挂 body：V74 字段经 detail 状态流入抽屉，按状态断言
    const d = wrapper.vm.detail as Record<string, unknown> | undefined
    expect(d?.pickupPoint).toBe('一号宿舍楼菜鸟驿站')
    expect(d?.deliverToPoint).toBe('图书馆二楼自习区')
    expect(d?.itemType).toBe('CATERING')
    expect(d?.itemDescription).toBe('一杯热奶茶')
    expect(d?.itemValueMinor).toBe(2500)
    expect(d?.serviceWindowEnd).toBe('2026-09-19T04:00:00Z')
    wrapper.unmount()
  })

  it('详情读取失败进错误相位并带 traceId，可重试', async () => {
    mockAdminApi.getAdminErrandOrder.mockRejectedValueOnce(failure('INTERNAL_ERROR', '服务内部错误', 500))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('error')
    expect(wrapper.vm.detailErrorText).toContain('tr-7')

    mockAdminApi.getAdminErrandOrder.mockResolvedValueOnce(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('success')
    wrapper.unmount()
  })

  it('重置收货码：approvalId 可选透传（D2），形状非法或理由过短都不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()

    // 缺审批单不再拦截：非资金动作 D2 后 approvalId 是可选审计备注，缺位按 undefined 透传
    wrapper.vm.resetApprovalId = '   '
    wrapper.vm.resetReason = '用户申请，仲裁成立'
    await wrapper.vm.confirmReset()
    await flushPromises()
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledWith(ORDER_ID, {
      reason: '用户申请，仲裁成立',
      approvalId: undefined,
    }, { idempotencyKey: expect.any(String) })

    // 填了但形状非法：服务端必 400，先拦下
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = 'not-a-uuid'
    wrapper.vm.resetReason = '用户申请，仲裁成立'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledTimes(1)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('格式不正确'))

    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '重'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('重置收货码：确认后按契约 body 提交，回执刷新详情与列表', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = ` ${APPROVAL} `
    wrapper.vm.resetReason = ' 用户申请，仲裁成立 '
    await wrapper.vm.confirmReset()
    await flushPromises()

    expect(mockConfirm).toHaveBeenCalledWith(expect.stringContaining('收货码'), '重置收货码', expect.anything())
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledWith(ORDER_ID, {
      reason: '用户申请，仲裁成立',
      approvalId: APPROVAL,
    }, { idempotencyKey: expect.any(String) })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('审计'))
    // 详情就地重拉 + 列表刷新
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('重置收货码：二次确认取消就不发请求', async () => {
    mockConfirm.mockRejectedValueOnce(new Error('cancelled'))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立，按工单处置'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('重置收货码：409 需审批时提示补审批单且对话框留在原位', async () => {
    mockAdminApi.resetErrandReceiptCode.mockRejectedValueOnce(failure('ADMIN_ACTION_REQUIRES_APPROVAL', '必须携带审批单'))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立，按工单处置'
    await wrapper.vm.confirmReset()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('审批单'))
    expect(wrapper.vm.resetDialogVisible).toBe(true)
    expect(wrapper.vm.resetReason).not.toBe('')
    wrapper.unmount()
  })

  it('receipt=null（未签发收货码）时按钮禁用；直连 confirmReset 不再加第二道客户端闸', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ receipt: null }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    // 模板按事实禁用重置按钮（:disabled="submitting || detail.receipt === null"）；
    // confirmReset 本身不做 receipt 判断——"这单能不能重置"的裁决权在服务端，客户端不重复裁决
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledWith(ORDER_ID, { reason: '仲裁成立', approvalId: APPROVAL }, { idempotencyKey: expect.any(String) })
    wrapper.unmount()
  })

  it('敏感查看联系方式：选骑手但未接单时拦截；正常路径带 publisherId 与理由', async () => {
    // 用户与理由都以**详情**为准（抽屉动作的事实源是详情，不是列表行）
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ riderId: undefined }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openContact()

    wrapper.vm.contactParty = 'rider'
    wrapper.vm.contactReason = '联系骑手核实送达争议'
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('没有骑手'))

    wrapper.vm.contactParty = 'publisher'
    await wrapper.vm.confirmContact()
    await flushPromises()
    expect(mockAdminApi.viewAdminErrandContact).toHaveBeenCalledWith(ORDER_ID, {
      userId: PUBLISHER_ID,
      reason: '联系骑手核实送达争议',
    })
    expect(wrapper.vm.contactResult?.auditLogId).toBeTruthy()
    wrapper.unmount()
  })

  it('敏感查看联系方式：approvalId 填了才带上；理由越界拦截', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openContact()

    wrapper.vm.contactReason = '查'
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()

    wrapper.vm.contactReason = 'x'.repeat(201)
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()

    wrapper.vm.contactReason = '用户来电核实送达地址'
    wrapper.vm.contactApprovalId = APPROVAL
    await wrapper.vm.confirmContact()
    await flushPromises()
    const body = mockAdminApi.viewAdminErrandContact.mock.calls[0][1]
    expect(body.approvalId).toBe(APPROVAL)
    wrapper.unmount()
  })

  it('联系方式回执：号码展示并注明脱敏；缺席按事实呈现并仍显示已审计', async () => {
    const wrapper = await mountPage()
    const shown = wrapper.vm.contactResultText({
      phone: '138****0001', masked: true, hidden: false,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(shown).toBe('138****0001')

    const policyHidden = wrapper.vm.contactResultText({
      phone: undefined, masked: false, hidden: true,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(policyHidden).toContain('策略隐藏')

    const missing = wrapper.vm.contactResultText({
      phone: undefined, masked: false, hidden: false,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(missing).toContain('事实缺失')
    wrapper.unmount()
  })

  it('回执文案：NO_OP 不是已执行，REJECTED 带服务端 message', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.receiptText({
      receiptId: 'r', action: 'RECEIPT_CODE_RESET', state: 'NO_OP',
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminActionReceipt'])).toContain('同键重放')
    expect(wrapper.vm.receiptText({
      receiptId: 'r', action: 'RECEIPT_CODE_RESET', state: 'REJECTED',
      auditLogId: 'au', message: '策略拒绝', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminActionReceipt'])).toContain('策略拒绝')
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listAdminErrandOrders.mockReset()
    mockAdminApi.listAdminErrandOrders
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-9', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002' })]))
    const wrapper = await mountPage()
    await wrapper.vm.orders.loadMore()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cursor-9' }))
    expect(wrapper.vm.orders.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('列表读取失败进错误相位并可重试', async () => {
    mockAdminApi.listAdminErrandOrders.mockRejectedValueOnce(failure('RATE_LIMITED', '请求过快', 429))
    const wrapper = await mountPage()
    expect(wrapper.vm.orders.phase.value).toBe('error')
    expect(wrapper.vm.orders.errorText.value).toContain('tr-7')

    mockAdminApi.listAdminErrandOrders.mockResolvedValueOnce(pageBody([row()]))
    wrapper.vm.refreshActive()
    await flushPromises()
    expect(wrapper.vm.orders.phase.value).toBe('success')
    wrapper.unmount()
  })

  // ------------------------------------------------------------------ P0-2 裁决 / 风险 / 违约回退

  it('裁决按钮只在争议 OPEN 时可用；未开争议时按钮禁用', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.disputeOpen).toBe(false)

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.disputeOpen).toBe(true)
    wrapper.unmount()
  })

  it('裁决争议：缺审批单或结论过短都不发请求', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDispute()

    wrapper.vm.disputeApprovalId = '   '
    wrapper.vm.disputeNote = '证据显示骑手超时'
    wrapper.vm.disputeReason = '核实后支持用户'
    await wrapper.vm.confirmDispute()
    expect(mockAdminApi.resolveErrandDispute).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('审批单'))

    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeNote = '短'
    await wrapper.vm.confirmDispute()
    expect(mockAdminApi.resolveErrandDispute).not.toHaveBeenCalled()
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('裁决争议：待确认期走 resolveErrandDispute，售后期走 resolvePostCompletionDispute（不互相串台）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDispute()
    wrapper.vm.disputeUpholdUser = true
    wrapper.vm.disputeNote = '证据显示骑手超时'
    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeReason = '核实后支持用户'
    await wrapper.vm.confirmDispute()
    expect(mockAdminApi.resolveErrandDispute).not.toHaveBeenCalled()
    wrapper.vm.disputeOtp = '123456'
    await wrapper.vm.confirmDispute()
    await flushPromises()

    expect(mockAdminApi.resolveErrandDispute).toHaveBeenCalledWith(ORDER_ID, {
      upholdUser: true,
      resolutionNote: '证据显示骑手超时',
      approvalId: APPROVAL,
      reason: '核实后支持用户',
    }, '123456', expect.objectContaining({ idempotencyKey: expect.any(String) }))
    expect(mockAdminApi.resolveErrandPostCompletionDispute).not.toHaveBeenCalled()

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'POST_SALE' } }))
    wrapper.vm.reopenDetail()
    await flushPromises()
    wrapper.vm.openDispute()
    wrapper.vm.disputeNote = '售后成立'
    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeReason = '客户举证成功'
    wrapper.vm.disputeOtp = '123456'
    await wrapper.vm.confirmDispute()
    await flushPromises()
    expect(mockAdminApi.resolveErrandPostCompletionDispute).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('登记风险：approvalId 可选透传（D2），形状非法拦下；确认后按契约 body 提交', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openRisk()

    wrapper.vm.riskTarget = 'HIGH'
    wrapper.vm.riskApprovalId = ''
    wrapper.vm.riskReason = '轨迹异常，疑似刷单'
    await wrapper.vm.confirmRisk()
    await flushPromises()
    // 非资金动作 D2 后缺审批单也放行：服务端 `approvalId() == null ? null` 透传
    expect(mockAdminApi.markErrandRisk).toHaveBeenCalledWith(ORDER_ID, {
      risk: 'HIGH',
      approvalId: undefined,
      reason: '轨迹异常，疑似刷单',
    })

    wrapper.vm.openRisk()
    wrapper.vm.riskTarget = 'HIGH'
    wrapper.vm.riskApprovalId = 'not-a-uuid'
    wrapper.vm.riskReason = '轨迹异常，疑似刷单'
    await wrapper.vm.confirmRisk()
    expect(mockAdminApi.markErrandRisk).toHaveBeenCalledTimes(1)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('格式不正确'))

    wrapper.vm.riskApprovalId = APPROVAL
    await wrapper.vm.confirmRisk()
    await flushPromises()
    expect(mockAdminApi.markErrandRisk).toHaveBeenLastCalledWith(ORDER_ID, {
      risk: 'HIGH',
      approvalId: APPROVAL,
      reason: '轨迹异常，疑似刷单',
    })
    wrapper.unmount()
  })

  it('违约回退超时后重新打开页面，保留原请求和原键', async () => {
    mockAdminApi.declareErrandRiderDefault.mockRejectedValueOnce(new Error('timeout'))
    const first = await mountPage()
    first.vm.openDetail(row())
    await flushPromises()
    first.vm.openDefault()
    first.vm.defaultApprovalId = APPROVAL
    first.vm.defaultReason = '核实骑手违约'
    first.vm.defaultOtp = '123456'
    await first.vm.confirmDefault()
    const original = mockAdminApi.declareErrandRiderDefault.mock.calls[0]!
    first.unmount()

    const second = await mountPage()
    second.vm.openDetail(row())
    await flushPromises()
    second.vm.openDefault()
    expect(second.vm.defaultReason).toBe('核实骑手违约')
    second.vm.defaultReason = '改写后的理由'
    await second.vm.confirmDefault()
    expect(mockAdminApi.declareErrandRiderDefault).toHaveBeenLastCalledWith(
      ORDER_ID, original[1], undefined, expect.objectContaining({ idempotencyKey: original[3].idempotencyKey }),
    )
    second.unmount()
  })

  it('违约回退：无骑手事实不发请求；有骑手且带审批单才提交', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ riderId: undefined }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDefault()
    wrapper.vm.defaultApprovalId = APPROVAL
    wrapper.vm.defaultReason = '骑手失联未送达'
    wrapper.vm.defaultOtp = '123456'
    await wrapper.vm.confirmDefault()
    expect(mockAdminApi.declareErrandRiderDefault).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('骑手'))

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    wrapper.vm.openDefault()
    wrapper.vm.defaultApprovalId = APPROVAL
    wrapper.vm.defaultReason = '骑手失联未送达'
    wrapper.vm.defaultOtp = '123456'
    await wrapper.vm.confirmDefault()
    await flushPromises()
    expect(mockAdminApi.declareErrandRiderDefault).toHaveBeenCalledWith(ORDER_ID, {
      approvalId: APPROVAL,
      reason: '骑手失联未送达',
    }, '123456', expect.objectContaining({ idempotencyKey: expect.any(String) }))
    wrapper.unmount()
  })

  it('定向邀约：只有"已付款且没人接"才挂入口；选了 6 小时档就按 360 分钟提交，名单就地插入不整表重拉', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.listErrandRiderCandidates.mockResolvedValue({
      items: [candidate],
      nextCursor: null, hasMore: false,
    })
    mockAdminApi.inviteErrandRider.mockResolvedValue({
      inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i1', riderId: RIDER_ID, state: 'PENDING',
      expired: false, expiresAt: '2026-09-18T12:00:00Z', updatedAt: '2026-09-18T06:00:00Z',
      events: [],
    })

    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('success')
    // 入口只在"待接单"出现；有骑手的那一刻就不该再出现
    expect(wrapper.vm.inviteOpenable).toBe(true)
    expect(mockAdminApi.listErrandRiderInvites).toHaveBeenCalledWith(ORDER_ID)
    expect(mockAdminApi.listAdminRiders).not.toHaveBeenCalled()
    expect(mockAdminApi.listErrandRiderCandidates).toHaveBeenCalledWith(ORDER_ID, { limit: 50 })

    wrapper.vm.inviteRiderId = RIDER_ID
    wrapper.vm.inviteTtlMinutes = 360
    await wrapper.vm.submitInvite()
    await flushPromises()
    expect(mockAdminApi.inviteErrandRider).toHaveBeenCalledWith(ORDER_ID, {
      riderId: RIDER_ID, ttlMinutes: 360,
    }, { idempotencyKey: expect.any(String) })
    expect(wrapper.vm.invites.map((invite) => invite.riderId)).toEqual([RIDER_ID])
    expect(wrapper.vm.inviteRiderId).toBe('')
    expect(mockElMessage.success).toHaveBeenCalled()

    // 有骑手 → 入口消失（请了也接不了）
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.inviteOpenable).toBe(false)
    wrapper.unmount()
  })

  it('定向邀约：缺省 2 小时不显式传 ttlMinutes（走服务端缺省，避免契约与默认值两处漂移）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.inviteErrandRider.mockResolvedValue({
      inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i2', riderId: RIDER_ID, state: 'PENDING',
      expired: false, expiresAt: '2026-09-18T10:00:00Z', updatedAt: '2026-09-18T08:00:00Z',
      events: [],
    })
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    await flushPromises()
    expect(mockAdminApi.inviteErrandRider).toHaveBeenCalledWith(ORDER_ID, {
      riderId: RIDER_ID, ttlMinutes: undefined,
    }, { idempotencyKey: expect.any(String) })
    wrapper.unmount()
  })

  it('订单不再可接单后仍展示邀约终态：接受、他人接走、订单关闭、拒绝和过期', async () => {
    const states: Schemas['AdminErrandRiderInviteRow']['state'][] = [
      'ACCEPTED', 'TAKEN', 'ORDER_CLOSED', 'DECLINED', 'EXPIRED', 'PENDING',
    ]
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'COMPLETED_ADMIN', riderId: RIDER_ID }))
    mockAdminApi.listErrandRiderInvites.mockResolvedValue({
      items: states.map((state, index) => ({
        inviteId: `0197ffff-7bbb-7ccc-8ddd-eeeeffff00${index}1`,
        riderId: `${RIDER_ID}-${index}`,
        state,
        expired: state === 'EXPIRED',
        expiresAt: '2026-09-18T12:00:00Z',
        updatedAt: '2026-09-18T06:00:00Z',
        events: [],
      })),
    })

    const wrapper = await mountPage()
    wrapper.vm.openDetail(row({ state: 'COMPLETED_ADMIN', riderId: RIDER_ID }))
    await flushPromises()

    expect(wrapper.vm.inviteOpenable).toBe(false)
    expect(wrapper.findAll('.v2-errand__invite-form')).toHaveLength(0)
    expect(wrapper.vm.invites).toHaveLength(6)
    expect(states.map((state) => wrapper.vm.inviteStateText({ state } as AdminErrandRiderInviteRow)))
      .toEqual(['已接受', '已被他人接走', '订单已关闭', '已拒绝', '已过期', '待回应'])
    wrapper.unmount()
  })

  it('逐条显示邀约轮次和通知入队失败事实，不把入队状态误称为外部渠道送达', async () => {
    mockAdminApi.listErrandRiderInvites.mockResolvedValue({
      items: [{
        inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i8', riderId: RIDER_ID, state: 'PENDING',
        expired: false, expiresAt: '2026-09-18T12:00:00Z', updatedAt: '2026-09-18T06:00:00Z',
        events: [
          { eventId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00e1', attemptId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00a1',
            type: 'INVITED', occurredAt: '2026-09-18T04:00:00Z', expiresAt: '2026-09-18T05:00:00Z' },
          { eventId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00e2', attemptId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00a2',
            type: 'REINVITED', occurredAt: '2026-09-18T06:00:00Z', expiresAt: '2026-09-18T12:00:00Z' },
          { eventId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00e3', attemptId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00a2',
            type: 'NOTIFICATION_PUBLISH_FAILED', occurredAt: '2026-09-18T06:00:00Z', expiresAt: '2026-09-18T12:00:00Z' },
        ],
      }],
    })

    const wrapper = await mountPage()
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()

    expect(wrapper.vm.invites[0].events.map((event) => wrapper.vm.inviteEventText(event.type)))
      .toEqual(['首次邀约', '重新邀约', '提醒事件入队失败'])
    expect(wrapper.text()).toContain('不代表微信等外部渠道已送达')
    expect(wrapper.vm.invites[0].events).toHaveLength(3)
    wrapper.unmount()
  })

  it('邀约历史读取失败时显示可重试错误，不伪装成空邀约列表', async () => {
    mockAdminApi.listErrandRiderInvites.mockRejectedValue(failure('SERVICE_UNAVAILABLE', '邀约历史暂不可用', 503))

    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()

    expect(wrapper.vm.invites).toEqual([])
    expect(wrapper.vm.inviteErrorText).not.toBe('')
    expect(wrapper.text()).not.toContain('这一单还没请过骑手')
    expect(wrapper.text()).toContain('邀约历史暂不可用')
    wrapper.unmount()
  })

  it('候选续页：第一页保留游标，无后页时清除游标', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))

    mockAdminApi.listErrandRiderCandidates.mockResolvedValue({
      items: [candidate],
      nextCursor: 'cursor-next', hasMore: true,
    })
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    expect(wrapper.vm.candidateCursor).toBe('cursor-next')

    // 重开后以服务端的新游标为准。
    mockAdminApi.listErrandRiderCandidates.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    expect(wrapper.vm.candidateCursor).toBeNull()
    wrapper.unmount()
  })

  it('详情代次守卫：快速连点两行，慢的旧响应不得覆盖新行事实', async () => {
    let resolveA: (value: ErrandDetail) => void = () => undefined
    const slowA = new Promise<ErrandDetail>((resolve) => { resolveA = resolve })
    mockAdminApi.getAdminErrandOrder
      .mockReturnValueOnce(slowA as never)
      .mockResolvedValue(detail({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', orderNo: 'E202609180002' }))

    const wrapper = await mountPage()
    wrapper.vm.openDetail(row()) // A：详情慢
    wrapper.vm.openDetail(row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', orderNo: 'E202609180002' })) // B：先回
    await flushPromises()
    expect(wrapper.vm.detail?.id).toBe('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002')
    expect(wrapper.vm.detailPhase).toBe('success')

    resolveA(detail()) // A 的旧响应后到：必须整批丢弃
    await flushPromises()
    expect(wrapper.vm.detail?.id).toBe('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002')
    expect(wrapper.vm.detailPhase).toBe('success')
    wrapper.unmount()
  })

  it('切单先清上一单的已邀名单；旧单邀约响应后到也不得闪回', async () => {
    const otherId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'
    let resolveInvitesA: (value: { items: AdminErrandRiderInviteRow[] }) => void = () => undefined
    const slowInvitesA = new Promise<{ items: AdminErrandRiderInviteRow[] }>((resolve) => { resolveInvitesA = resolve })
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.listErrandRiderInvites
      .mockReturnValueOnce(slowInvitesA as never)
      .mockResolvedValue({ items: [] })

    const wrapper = await mountPage()
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined })) // A：邀约名单慢
    await flushPromises()

    resolveInvitesA({
      items: [{
        inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i9', riderId: RIDER_ID, state: 'PENDING',
        expired: false, expiresAt: '2026-09-18T12:00:00Z', updatedAt: '2026-09-18T06:00:00Z',
        events: [],
      }],
    })
    await flushPromises()
    expect(wrapper.vm.invites).toHaveLength(1) // A 的名单已就位

    // 切到 B：A 的名单必须立刻消失，而不是等 B 的响应回来才换
    wrapper.vm.openDetail(row({ id: otherId, state: 'PAID', riderId: undefined }))
    expect(wrapper.vm.invites).toHaveLength(0)
    await flushPromises()
    expect(wrapper.vm.invites).toHaveLength(0)
    expect(mockAdminApi.listErrandRiderInvites).toHaveBeenLastCalledWith(otherId)
    wrapper.unmount()
  })
  it('邀约区域不是原生隐藏 template 的后代', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.get('.v2-errand__invite-form').element.closest('template')).toBeNull()
    wrapper.unmount()
  })

  it('失败后同请求保留键；成功后明确再邀才开启新轮', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.inviteErrandRider.mockRejectedValueOnce(new Error('timeout')).mockResolvedValue({ riderId: RIDER_ID, events: [] })
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    await wrapper.vm.submitInvite()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    const calls = mockAdminApi.inviteErrandRider.mock.calls
    expect(calls).toHaveLength(3)
    expect(calls[0]![2]?.idempotencyKey).toEqual(expect.any(String))
    expect(calls[1]).toEqual(calls[0])
    expect(calls[2]![2].idempotencyKey).not.toBe(calls[0]![2].idempotencyKey)
    wrapper.unmount()
  })

  it.each(['close', 'switch'])('候选与提交迟包不得越过 %s', async mode => {
    mockAdminApi.getAdminErrandOrder.mockImplementation(async id => detail({ id, state: 'PAID', riderId: undefined }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.inviteRiderId = RIDER_ID
    let finish!: (value: unknown) => void
    mockAdminApi.inviteErrandRider.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const sending = wrapper.vm.submitInvite()
    let finishPage!: (value: unknown) => void
    mockAdminApi.listErrandRiderCandidates.mockImplementationOnce(() => new Promise(resolve => { finishPage = resolve }))
    const searching = wrapper.vm.loadInviteRiders()
    if (mode === 'close') wrapper.vm.drawerVisible = false
    else wrapper.vm.openDetail(row({ id: 'order-b' }))
    await flushPromises()
    finish({ riderId: RIDER_ID, events: [] })
    await sending
    expect(wrapper.vm.invites).toEqual([])
    expect(mockElMessage.success).not.toHaveBeenCalled()
    finishPage({ items: [{ ...candidate, riderId: 'late' }], hasMore: false, nextCursor: null })
    await searching
    expect(wrapper.vm.inviteRiders.some(item => item.riderId === 'late')).toBe(false)
    wrapper.unmount()
  })

  it.each([403, 409])('%i 资格变化保留原因并重读订单与候选，不修改承接人', async status => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.inviteErrandRider.mockRejectedValueOnce(failure('ERRAND_RIDER_NOT_ELIGIBLE', '配额已满', status))
      .mockResolvedValueOnce({ riderId: RIDER_ID, events: [] })
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    await flushPromises()
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listErrandRiderCandidates).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('配额已满')
    expect(wrapper.vm.detail?.riderId).toBeUndefined()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    expect(mockAdminApi.inviteErrandRider.mock.calls[1]![2]).toEqual(mockAdminApi.inviteErrandRider.mock.calls[0]![2])
    wrapper.unmount()
  })

  it('第51名通过游标可达；续页失败可同游标重试，搜索结果保留已选且禁用满额者', async () => {
    const first = Array.from({ length: 50 }, (_, index) => ({ ...candidate, riderId: 'r' + index }))
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.listErrandRiderCandidates.mockResolvedValueOnce({ items: first, nextCursor: 'c50', hasMore: true })
      .mockRejectedValueOnce(new Error('page timeout')).mockResolvedValueOnce({ items: [candidate], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    await wrapper.vm.loadInviteRiders(true)
    expect(wrapper.vm.inviteRiders).toHaveLength(50)
    expect(wrapper.vm.inviteRidersError).toContain('page timeout')
    await wrapper.vm.loadInviteRiders(true)
    expect(mockAdminApi.listErrandRiderCandidates.mock.calls.slice(1)).toEqual(Array(2).fill([ORDER_ID, { limit: 50, cursor: 'c50' }]))
    expect(wrapper.vm.inviteRiders).toHaveLength(51)
    wrapper.vm.inviteRiderId = RIDER_ID
    let finish!: (value: unknown) => void
    const blocked = { ...candidate, riderId: 'blocked', displayName: '小林', invitable: false, eligibilityReason: 'DAILY_QUOTA_EXCEEDED' }
    mockAdminApi.listErrandRiderCandidates.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ items: [blocked], nextCursor: null, hasMore: false })
    wrapper.vm.candidateDraft = '旧词'
    wrapper.vm.searchCandidates()
    wrapper.vm.candidateDraft = '小林'
    wrapper.vm.searchCandidates()
    await flushPromises()
    finish({ items: first, nextCursor: 'obsolete', hasMore: true })
    await flushPromises()
    expect(mockAdminApi.listErrandRiderCandidates).toHaveBeenLastCalledWith(ORDER_ID, { q: '小林', limit: 50 })
    expect(wrapper.vm.inviteRiders).toEqual([blocked])
    expect(wrapper.vm.candidateCursor).toBeNull()
    expect(wrapper.vm.candidateOptions.map(item => item.displayName)).toEqual(['骑手小李', '小林'])
    const option = wrapper.get('option[value="blocked"]')
    expect(option.attributes('disabled')).toBeDefined()
    expect(option.attributes('label')).toContain('今日配额已满')
    wrapper.vm.inviteRiderId = 'blocked'
    await wrapper.vm.submitInvite()
    expect(mockAdminApi.inviteErrandRider).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
