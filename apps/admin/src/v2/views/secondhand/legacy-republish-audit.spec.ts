import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ConsentRow = Schemas['AdminSecondhandLegacyRepublishConsent']
let stubRow: ConsentRow

const alertMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessageBox: { alert: (...args: unknown[]) => alertMock(...args) },
}))

const api = { listSecondhandLegacyRepublishConsents: vi.fn() }
vi.mock('@/v2/api/admin', () => api)

function row(overrides: Partial<ConsentRow> = {}): ConsentRow {
  return {
    sourceListingId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0001',
    republishedListingId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0002',
    sellerId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0003',
    sourceVersion: 7,
    consentVersion: 'SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1',
    consentedAt: '2026-12-01T03:04:05Z',
    ...overrides,
  } as ConsentRow
}

async function mountPage() {
  const mod = (await import('./legacy-republish-audit.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElCard: true,
    ElAlert: true,
    ElForm: true,
    ElFormItem: true,
    ElButton: true,
    ElInput: true,
    ElEmpty: true,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  config.directives = { ...config.directives, loading: () => undefined }
  return mount(mod, { global: config })
}

describe('历史匿名商品实名重发审计页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
    api.listSecondhandLegacyRepublishConsents.mockResolvedValue({
      items: [row()], nextCursor: null, hasMore: false,
    })
  })

  it('不自动读取敏感记录；理由无效时阻止查询', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { reason: string; errorText: string; reload: () => Promise<void> }
    expect(api.listSecondhandLegacyRepublishConsents).not.toHaveBeenCalled()
    vm.reason = '短'
    await vm.reload()
    expect(api.listSecondhandLegacyRepublishConsents).not.toHaveBeenCalled()
    expect(vm.errorText).toBeTruthy()
    wrapper.unmount()
  })

  it('查询附带理由和学校内筛选；续页保留同一筛选并追加结果', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      reason: string
      sellerId: string
      rows: ConsentRow[]
      loadMore: () => Promise<void>
      reload: () => Promise<void>
    }
    vm.reason = '客服核查作者同意记录'
    vm.sellerId = row().sellerId
    api.listSecondhandLegacyRepublishConsents.mockResolvedValueOnce({
      items: [row()], nextCursor: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0004', hasMore: true,
    }).mockResolvedValueOnce({
      items: [row({ sourceListingId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0005' })],
      nextCursor: null, hasMore: false,
    })

    await vm.reload()
    await flushPromises()
    expect(api.listSecondhandLegacyRepublishConsents).toHaveBeenNthCalledWith(1,
      { limit: 50, reason: vm.reason, sellerId: vm.sellerId }, { skipCache: true })
    await vm.loadMore()
    expect(api.listSecondhandLegacyRepublishConsents).toHaveBeenNthCalledWith(2,
      { limit: 50, cursor: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0004', reason: vm.reason, sellerId: vm.sellerId },
      { skipCache: true })
    expect(vm.rows).toHaveLength(2)
    expect(vm.rows[0].consentVersion).toBe('SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1')
    wrapper.unmount()
  })
})
