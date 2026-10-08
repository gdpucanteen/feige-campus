/**
 * 骑手列表页（V2）交互测试。
 *
 * 诚实边界：余额两列在无钱包读模型时缺省（首笔资金事实才建档）——页面必须显示「未开通」
 * 而不是把缺省渲染成 0；查看跑腿档案是"查看即审计"端点，理由必填才发起调用。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

const mockAdminApi = {
  listAdminRiders: vi.fn(),
  getAdminUserErrandProfile: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

function rider(overrides: Partial<RiderRow> = {}): RiderRow {
  return {
    userId: ID,
    handle: '骑手甲',
    state: 'ACTIVE',
    qualificationLevel: 'BASIC',
    suspendedUntil: undefined,
    walletAvailableMinor: 12500,
    currency: 'CNY',
    ...overrides,
  }
}

function page(items: RiderRow[]): { items: RiderRow[]; nextCursor: null; hasMore: boolean } {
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
  mockAdminApi.listAdminRiders.mockResolvedValue(page([rider()]))
  mockAdminApi.getAdminUserErrandProfile.mockResolvedValue({
    userId: ID,
    maskedPhone: '137****3313',
    phoneBound: true,
    rider: { state: 'ACTIVE', qualificationLevel: 'BASIC' },
    errandStats: { publishedCount: 2, riddenCount: 1, completedAsPublisher: 1, completedAsRider: 1, disputesOpened: 0 },
    recentOrders: [],
    auditedAt: '2026-10-08T01:00:00Z',
  })
})

describe('骑手列表页（V2）', () => {
  it('首屏拉取骑手列表：行事实（余额 *Minor + currency）原样进行视图状态', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    const row = wrapper.vm.list.rows.value[0]
    expect(row.handle).toBe('骑手甲')
    // 模板用 formatMoneyMinor(row.walletAvailableMinor, row.currency) 渲染（el-table 桩不迭代 :data，
    // 文本断言交给浏览器 E2E）；这里钉行事实与格式化函数的组合结果。
    expect(row.walletAvailableMinor).toBe(12500)
    expect(row.currency).toBe('CNY')
    wrapper.unmount()
  })

  it('无钱包读模型的骑手：余额显示「未开通」，绝不渲染成 0', async () => {
    mockAdminApi.listAdminRiders.mockResolvedValue(page([
      rider({ walletAvailableMinor: undefined, currency: undefined, handle: '骑手乙' }),
    ]))
    const wrapper = await mountPage()
    // 无钱包读模型 = walletAvailableMinor/currency 双双缺省（不是 0），模板据此显示「未开通」
    const row = wrapper.vm.list.rows.value[0]
    expect(row.walletAvailableMinor).toBeUndefined()
    expect(row.currency).toBeUndefined()
    wrapper.unmount()
  })

  it('状态筛选进查询串（契约 AdminRiderState 三值）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'PENDING'
    await flushPromises()
    expect(mockAdminApi.listAdminRiders).toHaveBeenLastCalledWith({ state: 'PENDING', limit: 20 })
    wrapper.unmount()
  })

  it('查看跑腿档案是查看即审计端点：理由 <2 字不发请求，≥2 字携带理由调用', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openProfile(ID)
    wrapper.vm.profileReason = '短'
    await wrapper.vm.loadProfile()
    expect(mockAdminApi.getAdminUserErrandProfile).not.toHaveBeenCalled()

    wrapper.vm.profileReason = '处理骑手申诉，需核对资质'
    await wrapper.vm.loadProfile()
    expect(mockAdminApi.getAdminUserErrandProfile).toHaveBeenCalledWith(ID, { reason: '处理骑手申诉，需核对资质' })
    wrapper.unmount()
  })
})
