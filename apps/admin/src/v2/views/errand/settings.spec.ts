import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import { V2ApiError } from '../../api/client'
import zhCnAdmin from '../../../../../../packages/i18n/src/locales/zh-CN/admin.json'
import zhTwAdmin from '../../../../../../packages/i18n/src/locales/zh-TW/admin.json'
import enUsAdmin from '../../../../../../packages/i18n/src/locales/en-US/admin.json'
import jaJpAdmin from '../../../../../../packages/i18n/src/locales/ja-JP/admin.json'
import Settings from './settings.vue'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn(), prompt: vi.fn() } }
})

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

vi.mock('../../api/admin', () => ({
  getErrandConfig: vi.fn(),
  createErrandConfigDraft: vi.fn(),
  publishErrandConfig: vi.fn(),
  rollbackErrandConfig: vi.fn(),
  cancelScheduledErrandConfig: vi.fn(),
  getSecondhandErrandPricing: vi.fn(),
  saveSecondhandErrandPricing: vi.fn(),
  resetErrandReceiptCode: vi.fn(),
  viewAdminErrandContact: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const publishedView = {
  id: '018f0000-0000-7000-8000-0000000000a1',
  version: 2,
  status: 'PUBLISHED' as const,
  payload: {
    pickupEvidenceReq: 'REQUIRED' as const, pickupEvidenceMin: 1, pickupEvidenceMax: 3,
    deliveryEvidenceReq: 'REQUIRED' as const, deliveryEvidenceMin: 1, deliveryEvidenceMax: 3,
    phoneVisibleMinutes: 30, autoCompleteHours: 48, receiptCodeMaxAttempts: 5,
    evidenceRetentionDays: 180, postSaleWindowDays: 7, riskExempt: false,
    minFeeMinor: 200, maxFeeMinor: 10000000, currency: 'CNY' as const,
    quoteBaseFeeMinor: 300, quotePerKmFeeMinor: 100, urgeCooldownMinutes: 30,
    // V147 运营参数十四格（看板展示 + 新建草稿的底稿）
    acceptWindowMinutes: 90, pickupWindowMinutes: 120, deliveryWindowMinutes: 240,
    platformCommissionBps: 500, riderDefaultBps: 100, riderDefaultEnabled: false,
    riderDailyQuota: 8, riderMaxDistanceMeters: 3000,
    receiptCodeLockMinutes: 15, receiptRegenerateCooldownSeconds: 60,
    locationStaleMinutes: 5, locationJumpMeters: 300,
    urgeMaxPerOrder: 3, itemValueCeilingMinor: 200000,
  },
  changeReason: 'v2 发布', createdBy: '018f0000-0000-7000-8000-0000000000b1',
  approvedBy: '018f0000-0000-7000-8000-0000000000b2', checksum: 'ab'.repeat(32),
  createdAt: '2026-09-29T08:00:00Z', publishedAt: '2026-09-29T09:00:00Z', effectiveAt: null,
}

const scheduledView = {
  ...publishedView,
  id: '018f0000-0000-7000-8000-0000000000a3',
  version: 3,
  status: 'SCHEDULED' as const,
  changeReason: 'v3 定时生效',
  publishedAt: null,
  effectiveAt: '2099-01-01T00:00:00Z',
}

function board(overrides: Partial<Record<'published' | 'scheduled' | 'drafts' | 'history', unknown>> = {}) {
  return {
    published: overrides.published === undefined ? publishedView : overrides.published,
    scheduled: (overrides.scheduled as unknown[]) ?? [],
    drafts: (overrides.drafts as unknown[]) ?? [],
    history: (overrides.history as unknown[]) ?? [publishedView],
  }
}

async function mountPage() {
  const wrapper = mount(Settings, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getErrandConfig.mockResolvedValue(board() as never)
  // V164：缺行 = 缺省价目表（≤1kg ¥3 / ≤3kg ¥5 / ≤5kg ¥8、默认卖家承担、超重转人工、revision 0）
  mockAdminApi.getSecondhandErrandPricing.mockResolvedValue({
    tiers: [
      { tierNo: 1, maxWeightGrams: 1000, feeMinor: 300 },
      { tierNo: 2, maxWeightGrams: 3000, feeMinor: 500 },
      { tierNo: 3, maxWeightGrams: 5000, feeMinor: 800 },
    ],
    enabled: true,
    defaultFeeBearer: 'SELLER',
    revision: 0,
  } as never)
})

describe('跑腿配置中心（V2）', () => {
  it.each([
    { locale: 'zh-CN', messages: zhCnAdmin, existingOrders: '存量订单', commission: '平台抽成', penalty: '骑手违约扣款', stale: '失联', cooldown: '催单冷却', ceiling: '价值声明上限', newQuote: '新报价', creation: '下单校验' },
    { locale: 'zh-TW', messages: zhTwAdmin, existingOrders: '既有訂單', commission: '平臺抽成', penalty: '騎手違約扣款', stale: '失聯', cooldown: '催單冷卻', ceiling: '價值聲明上限', newQuote: '新報價', creation: '下單驗證' },
    { locale: 'en-US', messages: enUsAdmin, existingOrders: 'existing orders', commission: 'platform commission', penalty: 'rider default penalty', stale: 'stale-location', cooldown: 'urge cooldown', ceiling: 'declared item-value ceiling', newQuote: 'new quotes', creation: 'order-creation validation' },
    { locale: 'ja-JP', messages: jaJpAdmin, existingOrders: '既存の注文', commission: 'プラットフォーム手数料', penalty: '配達員の違約金', stale: '位置情報の失効', cooldown: '催促のクールダウン', ceiling: '申告品物価額の上限', newQuote: '新しい見積', creation: '注文作成時の検証' },
  ])('$locale 配置说明区分快照、存量动作闸门与新报价/下单校验', async ({ messages, existingOrders, commission, penalty, stale, cooldown, ceiling, newQuote, creation }) => {
    const text = messages.admin.v2.errandConfig
    expect(text.note).toContain(existingOrders)
    // 三句话分别描述快照、存量动作、新报价/下单；不能只断言词项存在而漏掉错误分组。
    const groups = text.effectTimingNote.split(/[。.]\s*/).filter(Boolean)
    expect(groups).toHaveLength(3)
    const [snapshot, existingOrderActions, newOrderValidation] = groups
    for (const term of [commission, penalty]) expect(snapshot).toContain(term)
    for (const term of [existingOrders, stale, cooldown]) expect(existingOrderActions).toContain(term)
    expect(existingOrderActions).not.toContain(ceiling)
    for (const term of [ceiling, newQuote, creation]) expect(newOrderValidation).toContain(term)
    expect(newOrderValidation).not.toContain(existingOrders)
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-errand-config__note')).toHaveLength(2)
    wrapper.unmount()
  })

  it('跑腿设置权限页不加载或保存二手独立价目', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.getSecondhandErrandPricing).not.toHaveBeenCalled()
    expect(mockAdminApi.saveSecondhandErrandPricing).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('首屏读取看板：发布/草稿/历史三段就位', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.published?.version).toBe(2)
    expect(wrapper.vm.drafts).toEqual([])
    expect(wrapper.vm.history).toHaveLength(1)
  })

  it('无发布版本时明确未发布状态，新订单由服务端拒绝', async () => {
    mockAdminApi.getErrandConfig.mockResolvedValue(board({ published: null }) as never)
    const empty = await mountPage()
    expect(empty.vm.phase).toBe('ready')
    expect(empty.vm.published).toBeNull()
    expect(empty.vm.history).toHaveLength(1)
    expect(empty.find('.el-empty').exists()).toBe(true)
    expect(zhCnAdmin.admin.v2.errandConfig.noPublished)
      .toContain('发布前系统将拒绝新订单')
  })

  it('加载失败进错误相位并可重试；错误原文走 describeLoadFailure（带 code 与 traceId，不甩裸 message）', async () => {
    mockAdminApi.getErrandConfig.mockRejectedValue(new Error('网络断开'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('网络断开')
    mockAdminApi.getErrandConfig.mockResolvedValue(board() as never)
    await wrapper.vm.reload()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('审批单必须是 UUIDv7 形状（P2-21）：长度够但形状非法的串不许发出去', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(wrapper.vm.drafts[0] ?? publishedView)
    wrapper.vm.approvalIdInput = 'not-a-uuid-but-long' // 20 字符，老规则 length<8 放行
    mockAdminApi.publishErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).not.toHaveBeenCalled()
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('UUIDv7'), expect.anything(),
    )

    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenCalledWith(
      publishedView.id, { approvalId: '018f0000-0000-7000-8000-0000000000c1' },
    )
  })

  it('动作失败弹契约化错误（P2-19）：describeActionFailure 的文案，不是 Error.message 原文', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(wrapper.vm.drafts[0] ?? publishedView)
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    mockAdminApi.publishErrandConfig.mockRejectedValue(
      new V2ApiError({
        code: 'VALIDATION_FAILED', number: 400, httpStatus: 400,
        message: '审批单不存在', traceId: 'trace-cfg-1', retryable: false,
        details: {}, envelope: true, retryAfterSeconds: null,
      }),
    )
    await wrapper.vm.submitApproval()
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('审批单不存在'), '操作未完成',
    )
    // code 与 traceId 必须出现在给管理员的文案里（否则日志对不上）
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('VALIDATION_FAILED'), expect.anything(),
    )
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('trace-cfg-1'), expect.anything(),
    )
  })

  it('发布遇到并发版本冲突后重读服务端看板，不用旧视图继续操作', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(publishedView)
    mockAdminApi.publishErrandConfig.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409,
      message: '配置版本已变化，请重载', traceId: 'trace-errand-config-409',
      retryable: false, details: {}, envelope: true, retryAfterSeconds: null,
    }))

    await wrapper.vm.submitApproval()

    expect(mockAdminApi.getErrandConfig).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.published?.version).toBe(2)
  })

  it('新建草稿：理由过短不发请求；成功后重载看板', async () => {
    const wrapper = await mountPage()
    wrapper.vm.draftForm.changeReason = 'x'
    await wrapper.vm.submitDraft()
    expect(mockAdminApi.createErrandConfigDraft).not.toHaveBeenCalled()

    wrapper.vm.draftForm.changeReason = '调整自动完结为 24 小时'
    mockAdminApi.createErrandConfigDraft.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitDraft()
    // 费用区间（V98）+ 建议价系数（V100）按表单缺省值随 payload 整存整取；币种标注恒 CNY
    expect(mockAdminApi.createErrandConfigDraft).toHaveBeenCalledWith(
      expect.objectContaining({ autoCompleteHours: 48, changeReason: '调整自动完结为 24 小时',
        minFeeMinor: 200, maxFeeMinor: 10000000, currency: 'CNY',
        quoteBaseFeeMinor: 300, quotePerKmFeeMinor: 100 }),
    )
  })

  it('V147 新建草稿以当前生效版本为底稿：十四格继承发布行，不被打回内置缺省', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDraft()
    expect(wrapper.vm.draftBaseVersion).toBe(2)
    // 抽成/违约/催单/价值声明等全部继承 v2 发布行，而不是 draftForm 的内置缺省
    expect(wrapper.vm.draftForm.platformCommissionBps).toBe(500)
    expect(wrapper.vm.draftForm.riderDefaultEnabled).toBe(false)
    expect(wrapper.vm.draftForm.riderDailyQuota).toBe(8)
    expect(wrapper.vm.draftForm.urgeMaxPerOrder).toBe(3)
    expect(wrapper.vm.draftForm.itemValueCeilingMinor).toBe(200000)
    expect(wrapper.vm.draftForm.changeReason).toBe('')
    // 换算格：万分点 ↔ 百分比、分 ↔ 元
    expect(wrapper.vm.commissionPercent).toBe(5)
    expect(wrapper.vm.riderDefaultPercent).toBe(1)
    expect(wrapper.vm.itemValueCeilingYuan).toBe(2000)
    // 无发布行时退回内置缺省底稿
    mockAdminApi.getErrandConfig.mockResolvedValue(board({ published: null }) as never)
    await wrapper.vm.reload()
    wrapper.vm.openDraft()
    expect(wrapper.vm.draftBaseVersion).toBeNull()
    expect(wrapper.vm.draftForm.platformCommissionBps).toBe(300)
  })

  it('V147 运营参数随草稿请求整存整取：改一格、其余继承', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDraft()
    wrapper.vm.draftForm.locationStaleMinutes = 10
    wrapper.vm.draftForm.changeReason = '失联阈值放宽到 10 分钟'
    mockAdminApi.createErrandConfigDraft.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitDraft()
    expect(mockAdminApi.createErrandConfigDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        locationStaleMinutes: 10,
        acceptWindowMinutes: 90,
        pickupWindowMinutes: 120,
        deliveryWindowMinutes: 240,
        platformCommissionBps: 500,
        riderDefaultBps: 100,
        riderDefaultEnabled: false,
        riderDailyQuota: 8,
        riderMaxDistanceMeters: 3000,
        receiptCodeLockMinutes: 15,
        receiptRegenerateCooldownSeconds: 60,
        locationJumpMeters: 300,
        urgeMaxPerOrder: 3,
        itemValueCeilingMinor: 200000,
      }),
    )
  })

  it('V147 看板展示运营参数：bpsPercent 把万分点折成百分比文本', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.bpsPercent(300)).toBe('3')
    expect(wrapper.vm.bpsPercent(250)).toBe('2.5')
    expect(wrapper.vm.bpsPercent(1000)).toBe('10')
  })

  it('定时生效（V98）：选择未来时刻 → 发布请求携带 effectiveAt；未选时刻拦在前端', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(publishedView)
    wrapper.vm.effectMode = 'scheduled'
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'

    // 未选时刻：不发请求
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).not.toHaveBeenCalled()

    wrapper.vm.effectiveAtDate = new Date('2099-01-01T08:00:00Z')
    mockAdminApi.publishErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenCalledWith(
      publishedView.id,
      { approvalId: '018f0000-0000-7000-8000-0000000000c1', effectiveAt: '2099-01-01T08:00:00.000Z' },
    )
  })

  it('撤销待生效（V98）：确认后调端点并重载；确认取消则不动', async () => {
    mockAdminApi.getErrandConfig.mockResolvedValue(board({ scheduled: [scheduledView] }) as never)
    const wrapper = await mountPage()
    const { ElMessageBox } = await import('element-plus')

    // 管理员在确认框点了取消：不发请求
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
    await wrapper.vm.cancelScheduled(scheduledView as never)
    expect(mockAdminApi.cancelScheduledErrandConfig).not.toHaveBeenCalled()

    vi.mocked(ElMessageBox.confirm).mockResolvedValueOnce('confirm')
    vi.mocked(ElMessageBox.prompt).mockRejectedValueOnce('cancel')
    await wrapper.vm.cancelScheduled(scheduledView as never)
    expect(mockAdminApi.cancelScheduledErrandConfig).not.toHaveBeenCalled()

    vi.mocked(ElMessageBox.confirm).mockResolvedValueOnce('confirm')
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '校历调整，取消本次变更' } as never)
    mockAdminApi.cancelScheduledErrandConfig.mockResolvedValue(undefined as never)
    await wrapper.vm.cancelScheduled(scheduledView as never)
    expect(mockAdminApi.cancelScheduledErrandConfig).toHaveBeenCalledWith(scheduledView.id,
      { changeReason: '校历调整，取消本次变更' })
    expect(vi.mocked(ElMessageBox.prompt)).toHaveBeenLastCalledWith(
      '请填写撤销定时配置的理由', '撤销定时',
      expect.objectContaining({
        inputType: 'textarea',
        inputValidator: expect.any(Function),
        inputErrorMessage: '撤销理由须为 2–500 字',
      }),
    )
  })

  it('新建草稿：依赖违规 422 的服务端 message 原样展示，不吞错误', async () => {
    const wrapper = await mountPage()
    wrapper.vm.draftForm.changeReason = 'DISABLED 还要 1 张（必然被拒）'
    mockAdminApi.createErrandConfigDraft.mockRejectedValue(new Error('证据不符合订单策略要求'))
    await wrapper.vm.submitDraft()
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('证据不符合订单策略要求'),
      expect.anything(),
    )
  })

  it('发布：approvalId 可选透传（D2）按契约 body 提交并重载；回滚 = 以历史版本发布新版本', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(wrapper.vm.drafts[0] ?? publishedView)
    expect(wrapper.vm.approvalOpen).toBe(true)

    // D2 后发布/回滚的 approvalId 是可选审计备注：缺位不再拦，按 undefined 透传
    wrapper.vm.approvalIdInput = ''
    mockAdminApi.publishErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenCalledWith(
      publishedView.id, { approvalId: undefined },
    )

    wrapper.vm.openPublish(wrapper.vm.drafts[0] ?? publishedView)
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenLastCalledWith(
      publishedView.id, { approvalId: '018f0000-0000-7000-8000-0000000000c1' },
    )

    wrapper.vm.openRollback(publishedView)
    // 打开回滚对话框会清空上次的审批单输入：重填后再提交（真实流程同样如此）
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    wrapper.vm.approvalReasonInput = '线上投诉退单率升高，先退回 v2 口径'
    mockAdminApi.rollbackErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.rollbackErrandConfig).toHaveBeenCalledWith(
      expect.objectContaining({ toVersion: 2, approvalId: '018f0000-0000-7000-8000-0000000000c1' }),
    )
  })

  it('回滚理由独立必填：草稿弹窗的理由不被挪用，也不伪造「回滚到 vN」兜底', async () => {
    const wrapper = await mountPage()
    // 先在新建草稿弹窗里留一条理由，再走回滚——审计字段必须是回滚自己的输入
    wrapper.vm.draftForm.changeReason = '给草稿写的动机，和回滚无关'
    wrapper.vm.openRollback(publishedView)
    expect(wrapper.vm.approvalReasonInput).toBe('')

    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    await wrapper.vm.submitApproval()
    // 理由空缺直接拦在前端：不发请求，不落一条伪造的回滚流水
    expect(mockAdminApi.rollbackErrandConfig).not.toHaveBeenCalled()
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('回滚理由'), expect.anything(),
    )

    wrapper.vm.approvalReasonInput = 'x' // 1 个字符仍不足服务端 @Size(min=2)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.rollbackErrandConfig).not.toHaveBeenCalled()

    wrapper.vm.approvalReasonInput = '  按审批单 RB-2026-014 退回 v2  '
    mockAdminApi.rollbackErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.rollbackErrandConfig).toHaveBeenCalledWith({
      toVersion: 2,
      changeReason: '按审批单 RB-2026-014 退回 v2',
      approvalId: '018f0000-0000-7000-8000-0000000000c1',
    })
  })

  it('发布不要求回滚理由：发布弹窗无理由位，也不把理由塞进发布请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(publishedView)
    expect(wrapper.vm.rollbackMode).toBe(false)
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    mockAdminApi.publishErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenCalledWith(
      publishedView.id, { approvalId: '018f0000-0000-7000-8000-0000000000c1' },
    )
    expect(mockAdminApi.rollbackErrandConfig).not.toHaveBeenCalled()
  })

  it('回滚后再开发布：rollbackMode 归位、理由输入被清空（不跨弹窗残留）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openRollback(publishedView)
    wrapper.vm.approvalReasonInput = '残留理由'
    wrapper.vm.openPublish(publishedView)
    expect(wrapper.vm.rollbackMode).toBe(false)
    expect(wrapper.vm.approvalReasonInput).toBe('')
  })

})
