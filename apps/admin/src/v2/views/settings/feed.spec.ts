/**
 * Feed 推荐设置页（settings/feed.vue）。
 *
 * 此前整页无 spec（settings 目录里唯一缺测试的页面）。钉四件事：
 *  1. load 把服务端档位填进草稿（0/1/2 三档如实映射，缺省 1=ON）；
 *  2. 变更说明（reason）短于 2 字不发请求；
 *  3. 保存 payload 带 expectedVersion + overrides{feed.recommendMode}；
 *  4. 保存撞 409：重拉最新基线 + 提示核对重试（不再一直失败到手动刷新）。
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

function settingsBody(mode: number, version = 5) {
  return { values: { 'feed.recommendMode': mode }, version, updatedAt: '2026-11-19T08:00:00Z' }
}

type PageVm = {
  values: { 'feed.recommendMode'?: number } | null
  modeDraft: number
  version: number
  reason: string
  dirty: boolean
  load: () => Promise<void>
  save: () => Promise<void>
}

async function mountPage(): Promise<{ wrapper: ReturnType<typeof mount>; vm: PageVm }> {
  const mod = await import('./feed.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return { wrapper, vm: wrapper.vm as unknown as PageVm }
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getForumSettings.mockResolvedValue(settingsBody(1))
  mockAdminApi.updateForumSettings.mockResolvedValue(settingsBody(2, 6))
})

describe('Feed 推荐设置页', () => {
  it('load 把服务端档位填进草稿：0/1/2 如实映射，未存的键落默认 1（ON）', async () => {
    const { wrapper, vm } = await mountPage()
    expect(vm.modeDraft).toBe(1)

    mockAdminApi.getForumSettings.mockResolvedValue(settingsBody(0))
    await vm.load()
    expect(vm.modeDraft).toBe(0)
    expect(vm.version).toBe(5)

    mockAdminApi.getForumSettings.mockResolvedValue(settingsBody(2))
    await vm.load()
    expect(vm.modeDraft).toBe(2)
    wrapper.unmount()
  })

  it('变更说明短于 2 字不发请求；齐全则 payload 带 expectedVersion + overrides 档位', async () => {
    const { wrapper, vm } = await mountPage()
    vm.modeDraft = 2
    vm.reason = '冷'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()

    vm.reason = '切冷启动，观察一周'
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: 5,
      reason: '切冷启动，观察一周',
      overrides: { 'feed.recommendMode': 2 },
    })
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('保存撞 409：重拉最新基线并提示核对重试，不把 409 当普通失败上屏', async () => {
    const { V2ApiError } = await import('../../api/client')
    const { wrapper, vm } = await mountPage()
    mockAdminApi.updateForumSettings.mockRejectedValueOnce(new V2ApiError({
      code: 'VERSION_CONFLICT', number: 40_901, httpStatus: 409,
      message: '设置已被他人修改', traceId: 'tr-409', retryable: false, details: {}, envelope: true,
    }))
    // 他人已改：基线前进到 version 9、模式被切成 0（OFF）
    mockAdminApi.getForumSettings.mockResolvedValueOnce(settingsBody(0, 9))

    vm.modeDraft = 2
    vm.reason = '切冷启动'
    await vm.save()
    await flushPromises()

    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(2) // 挂载 1 次 + 冲突后重拉 1 次
    expect(vm.version).toBe(9)
    expect(vm.modeDraft).toBe(0) // 草稿已被服务端最新档位覆盖
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('非 409 失败仍按普通失败原话上屏，不触发重拉', async () => {
    const { wrapper, vm } = await mountPage()
    mockAdminApi.updateForumSettings.mockRejectedValueOnce(new Error('服务端 500'))
    vm.modeDraft = 0
    vm.reason = '临时关闭推荐'
    await vm.save()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(1) // 只有挂载那一次
    expect(vm.version).toBe(5)
    wrapper.unmount()
  })
})
