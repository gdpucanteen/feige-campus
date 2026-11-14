/**
 * 原生页皮肤管理端用例（V160）。
 *
 * 钉子：读取回填 / 保存携带 expectedVersion+reason / 理由不足不发请求 /
 * 非法 token 本地拦截 / 409 冲突弹窗并回源。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = {
  getPageSkins: vi.fn(),
  updatePageSkins: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { alert: vi.fn(() => Promise.resolve()), confirm: vi.fn(() => Promise.resolve()) }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

function catalog(version = 2) {
  return {
    skins: { feed: { bg: '#ffffff' } },
    version,
    updatedAt: '2026-11-09T02:00:00Z',
    reason: '首次配置',
    updatedBy: 'admin-1',
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PageVm = {
  version: number
  reason: string
  skins: Record<string, Record<string, string>>
  dirty: boolean
  load: () => Promise<void>
  save: () => Promise<void>
  selectPage: (key: string) => void
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getPageSkins.mockResolvedValue(catalog())
  mockAdminApi.updatePageSkins.mockResolvedValue(catalog(3))
})

describe('原生页皮肤管理端', () => {
  it('挂载即拉目录：版本回填，已配置页面进入 skins', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(mockAdminApi.getPageSkins).toHaveBeenCalledTimes(1)
    expect(vm.version).toBe(2)
    expect(vm.skins.feed?.bg).toBe('#ffffff')
    wrapper.unmount()
  })

  it('理由不足 2 字：本地警告，不发保存请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '短'
    await vm.save()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockAdminApi.updatePageSkins).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('保存：携带 expectedVersion/reason/skins，成功后版本刷新', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { ...(vm.skins.feed ?? {}), bg: '#101010' }
    vm.reason = '统一深色底'
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updatePageSkins).toHaveBeenCalledWith(expect.objectContaining({
      expectedVersion: 2,
      reason: '统一深色底',
      skins: expect.objectContaining({ feed: expect.objectContaining({ bg: '#101010' }) }),
    }))
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(vm.version).toBe(3)
    wrapper.unmount()
  })

  it('非法 token 值：本地拦截，不发保存请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { ...(vm.skins.feed ?? {}), bg: 'not-a-color' }
    vm.reason = '试图写入非法色'
    await vm.save()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockAdminApi.updatePageSkins).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('409 冲突：弹窗提示并回源刷新', async () => {
    mockAdminApi.updatePageSkins.mockRejectedValueOnce(new Error('409 CONFLICT'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { ...(vm.skins.feed ?? {}), bg: '#101010' }
    vm.reason = '并发保存'
    await vm.save()
    await flushPromises()
    expect(mockElMessageBox.alert).toHaveBeenCalled()
    // 挂载 1 次 + 冲突后回源 1 次
    expect(mockAdminApi.getPageSkins).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})
