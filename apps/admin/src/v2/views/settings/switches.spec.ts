/**
 * 功能开关总览：交易时限五枚输入框的落地钉子。
 *
 * 背景（2026-11-10 / V187）：`commerce.trade.shipDeadlineHours` / `buyerAutoConfirmHours` /
 * `paymentWindowMinutes` / `refundApproveWindowMinutes` 都已接进真实超时扫描，本页才有权放输入框；
 * 其余 6 个交易时序键在没有消费方之前不得出现在本页，避免"能设但不生效"。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = {
  getForumSettings: vi.fn(),
  updateForumSettings: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function settingsBody() {
  return {
    values: {
      'commerce.secondhandCommentCooldownSeconds': 30,
      'commerce.secondhandCommentDailyLimit': 50,
      'commerce.trade.shipDeadlineHours': 72,
      'commerce.trade.buyerAutoConfirmHours': 168,
    },
    version: 3,
    updatedAt: '2026-11-10T08:00:00Z',
  }
}

type NumberItem = { key: string; def: number; min: number; max: number }
type PageVm = {
  groups: Array<{ title: string; note?: string; numbers?: NumberItem[] }>
  draft: Record<string, number>
  reason: string
  save: () => Promise<void>
}

async function mountPage(): Promise<{ wrapper: ReturnType<typeof mount>; vm: PageVm }> {
  const mod = await import('./switches.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return { wrapper, vm: wrapper.vm as unknown as PageVm }
}

describe('功能开关总览：交易时限输入框', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getForumSettings.mockResolvedValue(settingsBody())
    mockAdminApi.updateForumSettings.mockResolvedValue({ ...settingsBody(), version: 4 })
  })

  it('commerce 组只放已接线的五枚时限，默认值来自注册表，已删的 6 个死键不得复活', async () => {
    const { vm } = await mountPage()
    const numbers = vm.groups.flatMap((g) => g.numbers ?? [])

    expect(numbers.find((n) => n.key === 'commerce.trade.paymentWindowMinutes')).toMatchObject({
      def: 30,
      min: 5,
      max: 1440,
    })
    expect(numbers.find((n) => n.key === 'commerce.trade.shipDeadlineHours')).toMatchObject({
      def: 72,
      min: 0,
      max: 720,
    })
    expect(numbers.find((n) => n.key === 'commerce.trade.buyerAutoConfirmHours')).toMatchObject({
      def: 240,
      min: 0,
      max: 8760,
    })
    // V187 拆键 + 2026-11-14 owner 拍板：默认 120 分钟（2 小时，给卖家处理时间）；下界 0 是真实的"不自动通过"
    expect(numbers.find((n) => n.key === 'commerce.trade.refundApproveWindowMinutes')).toMatchObject({
      def: 120,
      min: 0,
      max: 2880,
    })
    // 评价窗口（2026-11-14）：0 = 不设限（唯一一个 0 表示放开的时限键），默认 15 天、上限 90
    expect(numbers.find((n) => n.key === 'commerce.trade.ratingWindowDays')).toMatchObject({
      def: 15,
      min: 0,
      max: 90,
    })
    // 墓碑断言：六个死键已于 2026-11-14（§12.21）从注册表删除，这里继续钉住"不要在页面上复活它们"
    const keys = numbers.map((n) => n.key)
    for (const unwired of [
      'commerce.trade.confirmMode',
      'commerce.trade.sellerAutoConfirmHours',
      'commerce.trade.disputeWindowDays',
      'errand.trade.confirmMode',
      'errand.trade.autoCompleteHours',
      'money.payoutCycleDays',
    ]) {
      expect(keys).not.toContain(unwired)
    }
    expect(vm.draft['commerce.trade.shipDeadlineHours']).toBe(72)
    // 这一键在 mock 里已经存过值（168），输入框必须显示**已保存的值**而不是注册表默认 240
    expect(vm.draft['commerce.trade.buyerAutoConfirmHours']).toBe(168)
    // 设置中心没存过这一键时，输入框显示注册表默认 30（不是 undefined、也不是 0＝不关单）
    expect(vm.draft['commerce.trade.paymentWindowMinutes']).toBe(30)
    // 未存过的新键同样显示注册表默认 120（不是 undefined、也不是 0＝永不自动通过）
    expect(vm.draft['commerce.trade.refundApproveWindowMinutes']).toBe(120)

    // 运营最容易误判的一点：以为改时限只影响之后的新单。commerce 组必须挂这句提示
    const tradeGroup = vm.groups.find((g) =>
      (g.numbers ?? []).some((n) => n.key === 'commerce.trade.refundApproveWindowMinutes'))
    expect(tradeGroup?.note).toContain('已在途订单')
    expect(tradeGroup?.note).toContain('并非只影响之后的新单')
  })

  it('改动发货时限后保存请求带新值，不把未改键写成别的值', async () => {
    const { vm } = await mountPage()
    vm.draft['commerce.trade.shipDeadlineHours'] = 24
    vm.reason = '调整发货时限'
    await vm.save()
    await flushPromises()

    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledTimes(1)
    const payload = mockAdminApi.updateForumSettings.mock.calls[0][0] as {
      overrides: Record<string, number>
      reason: string
      expectedVersion: number
    }
    expect(payload.overrides['commerce.trade.shipDeadlineHours']).toBe(24)
    expect(payload.overrides['commerce.trade.buyerAutoConfirmHours']).toBe(168)
    expect(payload.reason).toBe('调整发货时限')
    expect(payload.expectedVersion).toBe(3)
  })

  it('保存撞 409：重拉最新基线并提示核对重试，不把 409 当普通失败上屏', async () => {
    const { wrapper, vm } = await mountPage()
    const { V2ApiError } = await import('../../api/client')
    mockAdminApi.updateForumSettings.mockRejectedValueOnce(new V2ApiError({
      code: 'VERSION_CONFLICT', number: 40_901, httpStatus: 409,
      message: '设置已被他人修改', traceId: 'tr-409', retryable: false, details: {}, envelope: true,
    }))
    // 他人已改：服务端基线前进到 version 7、时限变 48
    const latest = { ...settingsBody(), values: { ...settingsBody().values, 'commerce.trade.shipDeadlineHours': 48 }, version: 7 }
    mockAdminApi.getForumSettings.mockResolvedValueOnce(latest)

    vm.draft['commerce.trade.shipDeadlineHours'] = 24
    vm.reason = '调整发货时限'
    await vm.save()
    await flushPromises()

    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(2) // 挂载 1 次 + 冲突后重拉 1 次
    expect(vm.version).toBe(7)
    expect(vm.draft['commerce.trade.shipDeadlineHours']).toBe(48) // draft 已被最新版本覆盖
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('非 409 失败仍按普通失败原话上屏，不触发重拉', async () => {
    const { wrapper, vm } = await mountPage()
    mockAdminApi.updateForumSettings.mockRejectedValueOnce(new Error('网络断开'))
    vm.draft['commerce.trade.shipDeadlineHours'] = 24
    vm.reason = '调整发货时限'
    await vm.save()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(1) // 只有挂载那一次
    expect(vm.version).toBe(3)
    wrapper.unmount()
  })
})
