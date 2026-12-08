import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Approval = Schemas['SecondhandLegacyPolicyApproval']
type Audit = Schemas['SecondhandLegacyOverdueAudit']

const api = {
  decideSecondhandLegacyPolicyApproval: vi.fn(),
  listSecondhandLegacyOverdueAudits: vi.fn(),
  getSecondhandLegacyNoticePolicy: vi.fn(),
  listSecondhandLegacyPolicyApprovals: vi.fn(),
  requestSecondhandLegacyPolicyApproval: vi.fn(),
}
vi.mock('@/v2/api/admin', () => api)
const access = vi.hoisted(() => ({ keys: new Set<string>() }))
vi.mock('@/v2/shared/permissions', () => ({
  usePermissions: () => ({ loaded: { value: true }, has: (key: string) => access.keys.has(key) }),
}))

function approval(overrides: Partial<Approval> = {}): Approval {
  return {
    id: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0001',
    policyRevision: 3,
    requestedBy: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0002',
    requestReason: '申请历史匿名内容策略审批',
    requestedAt: '2026-12-01T00:00:00Z',
    expiresAt: '2026-12-02T00:00:00Z',
    state: 'PENDING',
    decidedBy: null,
    decisionReason: null,
    decidedAt: null,
    validUntil: null,
    version: 0,
    ...overrides,
  } as Approval
}

function audit(overrides: Partial<Audit> = {}): Audit {
  return {
    id: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0003',
    contentFamily: 'FORUM_COMMENT',
    contentId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0004',
    action: 'SOFT_DELETE',
    sourceState: 'POLICY_HIDDEN',
    firstNoticeAt: '2026-11-01T00:00:00Z',
    responseDeadline: '2026-12-01T00:00:00Z',
    actedAt: '2026-12-02T00:00:00Z',
    operatorId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0005',
    policyRevision: 3,
    ...overrides,
  } as Audit
}

async function mountPage() {
  const mod = (await import('./legacy-retention.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElCard: true,
    ElAlert: true,
    ElForm: true,
    ElFormItem: true,
    ElButton: true,
    ElInput: true,
    ElInputNumber: true,
    ElSelect: true,
    ElOption: true,
    ElDatePicker: true,
    ElEmpty: true,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: true,
  }
  config.directives = { ...config.directives, loading: () => undefined }
  return mount(mod, { global: config })
}

describe('匿名内容保留审批与审计页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    access.keys = new Set(['secondhand.settings', 'secondhand.retention.approve', 'secondhand.retention.audit'])
    api.listSecondhandLegacyPolicyApprovals.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    api.listSecondhandLegacyOverdueAudits.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    api.getSecondhandLegacyNoticePolicy.mockResolvedValue({ overdueAction: 'KEEP_PRIVATE', revision: 1 })
  })

  it('过期申请显示过期状态且不可再审批', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      displayedApprovalState: (row: Approval) => string
      isApprovalActionable: (row: Approval) => boolean
    }
    const expired = approval()
    expect(vm.displayedApprovalState(expired)).toBe('已过期')
    expect(vm.isApprovalActionable(expired)).toBe(false)
    expect(vm.isApprovalActionable(approval({ expiresAt: '2999-12-31T00:00:00Z' }))).toBe(true)
    wrapper.unmount()
  })

  it('审计查询强制理由，筛选续页保留理由並只追加脱敏审计行', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      auditReason: string
      family: string
      from: Date
      to: Date
      audits: Audit[]
      loadAudits: (more: boolean) => Promise<void>
      auditCursor: string | null
    }
    await flushPromises()
    expect(api.listSecondhandLegacyOverdueAudits).not.toHaveBeenCalled()
    await vm.loadAudits(false)
    expect(api.listSecondhandLegacyOverdueAudits).not.toHaveBeenCalled()

    vm.auditReason = '核查匿名内容处置记录'
    vm.family = 'FORUM_COMMENT'
    vm.from = new Date('2026-12-01T08:00:00+08:00')
    vm.to = new Date('2026-12-31T08:00:00+08:00')
    api.listSecondhandLegacyOverdueAudits.mockResolvedValueOnce({
      items: [audit()], nextCursor: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0006', hasMore: true,
    }).mockResolvedValueOnce({ items: [audit({ contentId: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0007' })],
      nextCursor: null, hasMore: false })

    await vm.loadAudits(false)
    vm.family = 'SECONDHAND_LISTING'
    await vm.loadAudits(true)
    expect(api.listSecondhandLegacyOverdueAudits).toHaveBeenNthCalledWith(1, {
      limit: 50,
      reason: vm.auditReason,
      contentFamily: 'FORUM_COMMENT',
      from: '2026-12-01T00:00:00.000Z',
      to: '2026-12-31T00:00:00.000Z',
    }, { skipCache: true })
    expect(api.listSecondhandLegacyOverdueAudits).toHaveBeenNthCalledWith(2, {
      limit: 50,
      reason: vm.auditReason,
      contentFamily: 'FORUM_COMMENT',
      from: '2026-12-01T00:00:00.000Z',
      to: '2026-12-31T00:00:00.000Z',
      cursor: '0198dddd-7aaa-7ccc-8ddd-eeeeffff0006',
    }, { skipCache: true })
    expect(vm.audits).toHaveLength(2)
    expect(vm.audits[0].contentId).toBeTruthy()
    wrapper.unmount()
  })

  it('仅有审计权限时不加载审批清单或策略设置', async () => {
    access.keys = new Set(['secondhand.retention.audit'])
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-legacy-retention__audit').exists()).toBe(true)
    expect(wrapper.find('.v2-legacy-retention__request').exists()).toBe(false)
    expect(api.listSecondhandLegacyPolicyApprovals).not.toHaveBeenCalled()
    expect(api.getSecondhandLegacyNoticePolicy).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
