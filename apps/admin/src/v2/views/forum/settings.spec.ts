/**
 * 论坛设置中心用例（论坛执行计划 B5）。
 *
 * 钉子：
 *  - 读取：getForumSettings 拉全量键，draft 按 ALL_KEYS 初始化（服务端新键不炸）；
 *  - 保存：理由 <2 字不发请求；dirty 检查只提交变更键；成功后版本/视图刷新；
 *  - 冲突：409 走 describeActionFailure 展示服务端文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { AdminForumSettings } from '../../api/admin'

const ID_VERSION = 3

const mockAdminApi = {
  getForumSettings: vi.fn(),
  updateForumSettings: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function settingsBody(): AdminForumSettings {
  return {
    values: {
      'social.commentPageSize': 20,
      'social.replyPageSize': 10,
      'social.reportFoldThreshold': 5,
      'social.revokeWindowMinutes': 2,
      'social.undeliveredFlushBatch': 50,
      'social.maxFoldersPerUser': 20,
      'content.defaultPageSize': 20,
      'content.maxPageSize': 50,
      'content.cacheTtlMinutes': 5,
      'content.listCacheTtlMinutes': 2,
      'content.searchExcerptCodePoints': 120,
      'content.defaultShareTtlDays': 7,
      'content.commentPageSize': 20,
    },
    version: ID_VERSION,
    updatedAt: '2026-10-02T08:00:00Z',
  }
}

async function mountPage() {
  const mod = await import('./settings.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PageVm = {
  values: Record<string, number> | null
  draft: Record<string, number>
  version: number
  reason: string
  dirty: boolean
  load: () => Promise<void>
  save: () => Promise<void>
}

describe('v2 论坛设置中心', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getForumSettings.mockResolvedValue(settingsBody())
  })

  it('读取：全量键进 draft，版本与视图就位', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.version).toBe(ID_VERSION)
    expect(vm.values?.['social.reportFoldThreshold']).toBe(5)
    expect(vm.draft['social.reportFoldThreshold']).toBe(5)
    expect(vm.draft['content.commentPageSize']).toBe(20)
    wrapper.unmount()
  })

  it('允许匿名发布（匿名功能 D11）：注册表未下发该键时按默认开（1）展示、不算脏；关掉它才进 overrides 提交', async () => {
    const wrapper = await mountPage()
    // settingsBody() 不含 content.anonymousPostingEnabled：服务端注册表（WP-B4）落地前的形状
    const vm = wrapper.vm as unknown as PageVm & { binaryDraft: Record<string, boolean> }
    expect(vm.binaryDraft['content.anonymousPostingEnabled']).toBe(true)

    vm.reason = '关闭本校匿名发布'
    vm.binaryDraft['content.anonymousPostingEnabled'] = false
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'content.anonymousPostingEnabled': 0 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '关闭本校匿名发布',
      overrides: { 'content.anonymousPostingEnabled': 0 },
    })
    expect(vm.binaryDraft['content.anonymousPostingEnabled']).toBe(false)
    wrapper.unmount()
  })

  it('保存：理由 <2 字不发请求；只提交变更键，成功后版本刷新', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = ' '
    vm.draft['social.reportFoldThreshold'] = 6
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()

    vm.reason = '开学季提高折叠阈值'
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'social.reportFoldThreshold': 6 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith(
      { expectedVersion: ID_VERSION, reason: '开学季提高折叠阈值', overrides: { 'social.reportFoldThreshold': 6 } },
    )
    expect(vm.version).toBe(ID_VERSION + 1)
    wrapper.unmount()
  })

  it('无变更保存：提示且不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '没有实际改动'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('乐观锁冲突：409 后刷新基线（保留草稿）并提示重试', async () => {
    mockAdminApi.updateForumSettings.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 10_005, httpStatus:  409,
      message: '并发保存冲突', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '调整阈值'
    vm.draft['social.reportFoldThreshold'] = 8
    await vm.save()
    await flushPromises()
    // 基线刷新：mount 一次 + 冲突刷新一次；草稿保留（8 仍是待提交值）
    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(2)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('基线已刷新'))
    expect(vm.draft['social.reportFoldThreshold']).toBe(8)
    wrapper.unmount()
  })
})
