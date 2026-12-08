import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import { V2ApiError } from '../../api/client'
import ErrandPricingCard from './ErrandPricingCard.vue'

const { api, alert } = vi.hoisted(() => ({
  api: { get: vi.fn(), save: vi.fn() },
  alert: vi.fn(),
}))

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert } }
})

vi.mock('@/v2/api/admin', () => ({
  getSecondhandErrandPricing: api.get,
  saveSecondhandErrandPricing: api.save,
}))

const defaultPricing = {
  tiers: [
    { tierNo: 1, maxWeightGrams: 1000, feeMinor: 300 },
    { tierNo: 2, maxWeightGrams: 3000, feeMinor: 500 },
    { tierNo: 3, maxWeightGrams: 5000, feeMinor: 800 },
  ],
  enabled: true,
  defaultFeeBearer: 'SELLER',
  revision: 0,
}

async function mountCard() {
  const wrapper = mount(ErrandPricingCard, createGlobalConfig())
  await flushPromises()
  return wrapper
}

describe('二手设置中的跑腿重量价目', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.get.mockResolvedValue(defaultPricing)
  })

  it('从 secondhand settings 价目端点加载缺省快照，金额分转元，版本为 0 仍可编辑', async () => {
    const wrapper = await mountCard()
    expect(api.get).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.pricing.revision).toBe(0)
    expect(wrapper.vm.form.defaultFeeBearer).toBe('SELLER')
    expect(wrapper.vm.form.tiers[0].feeYuan).toBe(3)
    expect(wrapper.find('[data-test="secondhand-errand-pricing"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存按分提交并携带当前 expectedRevision，成功后重读服务端事实', async () => {
    const wrapper = await mountCard()
    wrapper.vm.form.defaultFeeBearer = 'BUYER'
    wrapper.vm.form.tiers[2].feeYuan = 9
    api.save.mockResolvedValue({ ...defaultPricing, revision: 4, defaultFeeBearer: 'BUYER' })
    api.get.mockResolvedValueOnce({
      ...defaultPricing, revision: 4, defaultFeeBearer: 'BUYER',
      tiers: [...defaultPricing.tiers.slice(0, 2), { tierNo: 3, maxWeightGrams: 5000, feeMinor: 900 }],
    })

    await wrapper.vm.save()

    expect(api.save).toHaveBeenCalledWith({
      tiers: [
        { maxWeightGrams: 1000, feeMinor: 300 },
        { maxWeightGrams: 3000, feeMinor: 500 },
        { maxWeightGrams: 5000, feeMinor: 900 },
      ],
      enabled: true,
      expectedRevision: 0,
      defaultFeeBearer: 'BUYER',
    })
    expect(wrapper.vm.pricing.revision).toBe(4)
    expect(wrapper.vm.form.tiers[2].feeYuan).toBe(9)
    wrapper.unmount()
  })

  it('revision 冲突后重读最新价目，不用旧版本重试', async () => {
    const wrapper = await mountCard()
    api.save.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409,
      message: '价目表已被并发修改', traceId: 'trace-price-revision', retryable: false,
      details: {}, envelope: true, retryAfterSeconds: null,
    }))
    api.get.mockResolvedValueOnce({ ...defaultPricing, revision: 5 })

    await wrapper.vm.save()

    expect(api.get).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.pricing.revision).toBe(5)
    expect(api.save).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.saving).toBe(false)
    expect(alert).toHaveBeenCalledWith(expect.stringContaining('价目表已被并发修改'), expect.anything())
    wrapper.unmount()
  })

  it('读取失败时关闭写入，避免用 revision 0 覆盖未知价目', async () => {
    api.get.mockRejectedValueOnce(new Error('price read unavailable'))
    const wrapper = await mountCard()
    expect(wrapper.vm.pricing).toBeNull()
    expect(wrapper.vm.error).toContain('price read unavailable')
    await wrapper.vm.save()
    expect(api.save).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
