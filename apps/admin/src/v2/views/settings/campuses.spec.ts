/**
 * 校区管理交互测试——钉子钉在三类契约/事实上：
 * 首屏全量一页（非游标）、新建/更新请求体形状（坐标 [number,'null']，未提供=保持现值）、
 * 更新带 expectedVersion 乐观锁与必填 reason；409 的处置是**刷新列表 + 关闭编辑弹窗**：
 * 本页 expectedVersion 是实打实发出去的（不像跑腿 zones 那样服务端自读 rowVersion），
 * 把陈旧版本留在弹窗里，管理员按提示再点一次保存必然再吃一个 409。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type CampusRecord = Schemas['CampusRecord']

const mockAdminApi = {
  listCampuses: vi.fn(),
  createCampus: vi.fn(),
  updateCampus: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockPrompt = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn(), prompt: mockPrompt },
}))

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const TENANT = '1'

function campus(overrides: Partial<CampusRecord> = {}): CampusRecord {
  return {
    tenantId: TENANT,
    code: 'S1',
    name: '中山校区',
    status: 'ACTIVE',
    memberSwitchPolicy: 'LOCKED',
    memberCount: 3,
    version: 7,
    createdAt: '2026-09-01T00:00:00Z',
    latitude: null,
    longitude: null,
    ...overrides,
  }
}

function conflictError(message: string): V2ApiError {
  return new V2ApiError({
    code: 'CONFLICT', number: 10_000, httpStatus: 409, message,
    traceId: 'tr-campus', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./campuses.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listCampuses.mockResolvedValue({ items: [campus()] })
})

describe('校区管理（V2）', () => {
  it('首屏拉全量一页（非游标）并渲染行', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listCampuses).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })

  it('新建成功：名称/策略/坐标原样发出，成功后关弹窗并刷新列表', async () => {
    mockAdminApi.createCampus.mockResolvedValue(campus({ name: '广州校区' }))
    const wrapper = await mountPage()

    wrapper.vm.openCreateDialog()
    wrapper.vm.createName = '广州校区'
    wrapper.vm.createLat = 23.1
    wrapper.vm.createLng = 113.3
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createCampus).toHaveBeenCalledWith({
      name: '广州校区',
      memberSwitchPolicy: 'LOCKED',
      latitude: 23.1,
      longitude: 113.3,
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已创建'))
    expect(wrapper.vm.createVisible).toBe(false)
    expect(mockAdminApi.listCampuses).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('新建弹窗每次打开都是干净状态：坐标不跨弹窗残留', async () => {
    const wrapper = await mountPage()
    wrapper.vm.createLat = 22.5
    wrapper.vm.createLng = 113.4
    wrapper.vm.openCreateDialog()
    expect(wrapper.vm.createLat).toBeUndefined()
    expect(wrapper.vm.createLng).toBeUndefined()
    wrapper.unmount()
  })

  it('编辑成功：只发改动字段 + expectedVersion，成功后刷新并关弹窗', async () => {
    mockAdminApi.updateCampus.mockResolvedValue(campus({ status: 'DISABLED', version: 8 }))
    const wrapper = await mountPage()

    wrapper.vm.openEditDialog(campus())
    wrapper.vm.editStatus = 'DISABLED'
    wrapper.vm.editReason = '毕业季后停用'
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(mockAdminApi.updateCampus).toHaveBeenCalledWith(TENANT, {
      expectedVersion: 7,
      reason: '毕业季后停用',
      status: 'DISABLED',
    })
    expect(wrapper.vm.editVisible).toBe(false)
    expect(mockAdminApi.listCampuses).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('编辑 409（乐观锁冲突）：就地刷新列表并**关闭编辑弹窗**——不把陈旧 expectedVersion 留给下一次保存', async () => {
    mockAdminApi.updateCampus.mockRejectedValueOnce(conflictError('校区已被他人修改'))
    const wrapper = await mountPage()

    wrapper.vm.openEditDialog(campus())
    wrapper.vm.editStatus = 'DISABLED'
    wrapper.vm.editReason = '毕业季后停用'
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('已被他人修改'))
    // 弹窗必须关：否则 editVersion 还是 7，按提示再点一次保存必然再吃 409
    expect(wrapper.vm.editVisible).toBe(false)
    expect(mockAdminApi.listCampuses).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('409 刷新后重新打开编辑：带到的是刷新后的新版本号', async () => {
    mockAdminApi.updateCampus.mockRejectedValueOnce(conflictError('校区已被他人修改'))
    mockAdminApi.listCampuses.mockResolvedValue({ items: [campus({ version: 9, name: '中山校区（新）' })] })
    const wrapper = await mountPage()

    wrapper.vm.openEditDialog(campus())
    wrapper.vm.editStatus = 'DISABLED'
    wrapper.vm.editReason = '改名同步'
    await wrapper.vm.submitEdit()
    await flushPromises()
    expect(wrapper.vm.editVisible).toBe(false)

    wrapper.vm.openEditDialog(wrapper.vm.rows[0])
    expect(wrapper.vm.editVersion).toBe(9)
    expect(wrapper.vm.editName).toBe('中山校区（新）')
    wrapper.unmount()
  })

  it('启停 409：明说已被他人修改并刷新列表（无弹窗可陈旧）', async () => {
    mockAdminApi.updateCampus.mockRejectedValueOnce(conflictError('校区已被他人修改'))
    mockPrompt.mockResolvedValue({ value: '毕业季调整' })
    const wrapper = await mountPage()

    await wrapper.vm.toggleStatus(wrapper.vm.rows[0])
    await flushPromises()

    expect(mockAdminApi.updateCampus).toHaveBeenCalledWith(TENANT, {
      status: 'DISABLED',
      expectedVersion: 7,
      reason: '毕业季调整',
    })
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('已被他人修改'))
    expect(mockAdminApi.listCampuses).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('启停：理由不足 2 字不发请求（prompt 的 inputPattern 之外的第二道闸）', async () => {
    mockPrompt.mockResolvedValue({ value: '  ' })
    const wrapper = await mountPage()

    await wrapper.vm.toggleStatus(wrapper.vm.rows[0])
    await flushPromises()

    expect(mockAdminApi.updateCampus).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('理由'))
    wrapper.unmount()
  })

  it('清单读取失败：错误原话透出，不伪装成空列表', async () => {
    mockAdminApi.listCampuses.mockRejectedValueOnce(new V2ApiError({
      code: 'RATE_LIMITED', number: 10_000, httpStatus: 429, message: '请求过快',
      traceId: 'tr-campus2', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('请求过快'))
    expect(wrapper.vm.loading).toBe(false)
    wrapper.unmount()
  })
})
