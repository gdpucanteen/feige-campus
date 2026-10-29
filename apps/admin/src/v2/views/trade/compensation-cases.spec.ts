import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import CompensationCases from './compensation-cases.vue'

const { prompt } = vi.hoisted(() => ({ prompt: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return {
    ...mod,
    ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
    ElMessageBox: { prompt, confirm: vi.fn(() => Promise.resolve()) },
  }
})

vi.mock('../../api/admin', () => ({
  listAdminCompensationCases: vi.fn(),
  getAdminCompensationCase: vi.fn(),
  resolveAdminCompensationCase: vi.fn(),
  reverseAdminCompensationCase: vi.fn(),
  retryAdminRefund: vi.fn(),
  releaseAdminRefundReservation: vi.fn(),
}))

const api = vi.mocked(await import('../../api/admin'), true)

type AdminCompensationCase = Awaited<ReturnType<typeof api.listAdminCompensationCases>>['items'][number]

const row: AdminCompensationCase = {
  id: '01JTEST0000000000000000001',
  kind: 'REFUND_RETRIES_EXHAUSTED',
  subjectType: 'refund_order',
  subjectId: '01JTEST0000000000000000002',
  amountMinor: 3500,
  currency: 'CNY',
  detail: '退款重试 8 次仍失败，资金仍挂在待退科目',
  state: 'OPEN',
  openedAt: '2026-10-29T00:00:00Z',
  updatedAt: '2026-10-29T00:00:00Z',
  version: 0,
} as AdminCompensationCase

async function mountPage() {
  const wrapper = mount(CompensationCases, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  api.listAdminCompensationCases.mockResolvedValue({ items: [row], nextCursor: null, hasMore: false } as never)
})

describe('资金补偿工单页', () => {
  it('首屏加载：OPEN 工单进入列表，退款类工单提供重试/释放入口', async () => {
    const wrapper = await mountPage()
    expect(api.listAdminCompensationCases).toHaveBeenCalledWith({ state: 'OPEN', limit: 20 })
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    expect(wrapper.vm.isOpen(row)).toBe(true)
  })

  it('裁决通过：带 expectedVersion 调 resolve，成功后刷新', async () => {
    prompt.mockResolvedValue({ value: '已与渠道核对，确认赔付' })
    api.resolveAdminCompensationCase.mockResolvedValue({ ...row, state: 'RESOLVED', version: 1 } as never)
    const wrapper = await mountPage()
    await wrapper.vm.resolve(row, true)
    await flushPromises()
    expect(api.resolveAdminCompensationCase).toHaveBeenCalledWith(row.id, {
      approved: true,
      note: '已与渠道核对，确认赔付',
      expectedVersion: 0,
    })
    expect(api.listAdminCompensationCases).toHaveBeenCalledTimes(2)
  })
})