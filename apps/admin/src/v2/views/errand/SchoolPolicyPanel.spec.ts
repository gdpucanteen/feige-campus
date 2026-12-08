import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Policy = Schemas['ErrandSchoolPolicyView']
type Preview = Schemas['ErrandTimeZoneMigrationPreview']

const mockAdminApi = {
  getErrandSchoolPolicy: vi.fn(),
  previewErrandTimeZone: vi.fn(),
  updateErrandSchoolPolicy: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function policy(overrides: Partial<Policy> = {}): Policy {
  return {
    publishEnabled: true,
    acceptEnabled: true,
    timeZoneId: 'UTC',
    version: 3,
    updatedAt: null,
    changeReason: null,
    unpaidPendingCount: 2,
    awaitingAcceptanceCount: 4,
    inProgressCount: 6,
    ...overrides,
  }
}

function timeZonePreview(overrides: Partial<Preview> = {}): Preview {
  return {
    currentTimeZoneId: 'UTC',
    targetTimeZoneId: 'Asia/Shanghai',
    policyVersion: 3,
    zoneCount: 1,
    checksum: 'a'.repeat(64),
    zones: [{
      id: '0198cccc-7bbb-7ccc-8ddd-eeeeffff0001',
      campusId: '0198cccc-7bbb-7ccc-8ddd-eeeeffff0002',
      name: '东区',
      openMinute: 480,
      closeMinute: 1320,
      beforeInterpretation: 'UTC 08:00 → 22:00',
      afterInterpretation: 'Asia/Shanghai 08:00 → 22:00',
      serviceable: true,
      version: 2,
    }],
    semantics: '分钟原值保留',
    ...overrides,
  }
}

type PanelVm = {
  policy: Policy | null
  publishEnabled: boolean
  acceptEnabled: boolean
  timeZoneId: string
  reason: string
  preview: Preview | null
  previewConfirmed: boolean
  canSave: boolean
  createPreview: () => Promise<void>
  confirmPreview: () => void
  save: () => Promise<void>
}

async function mountPanel() {
  const component = await import('./SchoolPolicyPanel.vue')
  const wrapper = mount(component.default, createGlobalConfig())
  await flushPromises()
  return { wrapper, vm: wrapper.vm as unknown as PanelVm }
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.getErrandSchoolPolicy.mockResolvedValue(policy())
  mockAdminApi.previewErrandTimeZone.mockResolvedValue(timeZonePreview())
  mockAdminApi.updateErrandSchoolPolicy.mockResolvedValue(policy({ version: 4 }))
})

describe('本校跑腿营业策略面板', () => {
  it('读取本校版本和暂停影响量，独立保存学校开关', async () => {
    const { wrapper, vm } = await mountPanel()
    expect(vm.policy?.awaitingAcceptanceCount).toBe(4)

    vm.publishEnabled = false
    vm.reason = '晚间暂停发单'
    await vm.save()

    expect(mockAdminApi.updateErrandSchoolPolicy).toHaveBeenCalledWith(expect.objectContaining({
      publishEnabled: false,
      acceptEnabled: true,
      timeZoneId: 'UTC',
      expectedVersion: 3,
      reason: '晚间暂停发单',
      timeZonePreviewChecksum: undefined,
    }))
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('时区变化未确认前不保存；预览确认后提交 checksum，分钟值仅用于显示', async () => {
    const { wrapper, vm } = await mountPanel()
    vm.timeZoneId = 'Asia/Shanghai'
    vm.reason = '按学校当地营业时间运行'

    expect(vm.canSave).toBe(false)
    await vm.save()
    expect(mockAdminApi.updateErrandSchoolPolicy).not.toHaveBeenCalled()

    await vm.createPreview()
    expect(mockAdminApi.previewErrandTimeZone).toHaveBeenCalledWith('Asia/Shanghai')
    expect(vm.preview?.zones[0]?.openMinute).toBe(480)
    vm.confirmPreview()
    expect(vm.canSave).toBe(true)
    await vm.save()

    expect(mockAdminApi.updateErrandSchoolPolicy).toHaveBeenCalledWith(expect.objectContaining({
      timeZoneId: 'Asia/Shanghai',
      timeZonePreviewChecksum: 'a'.repeat(64),
    }))
    wrapper.unmount()
  })

  it('版本冲突后刷新服务端版本并保留用户草稿，要求人工重试', async () => {
    mockAdminApi.getErrandSchoolPolicy
      .mockResolvedValueOnce(policy())
      .mockResolvedValueOnce(policy({ version: 5, acceptEnabled: false }))
    mockAdminApi.updateErrandSchoolPolicy.mockRejectedValueOnce(new V2ApiError({
      code: 'VERSION_CONFLICT', number: 40_901, httpStatus: 409, message: '设置已被他人修改',
      traceId: 'tr-school-policy-409', retryable: false, details: {}, envelope: true,
    }))
    const { wrapper, vm } = await mountPanel()
    vm.publishEnabled = false
    vm.reason = '调整营业安排'
    await vm.save()
    await flushPromises()

    expect(vm.policy?.version).toBe(5)
    expect(vm.publishEnabled).toBe(false)
    expect(vm.acceptEnabled).toBe(true)
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })
})
