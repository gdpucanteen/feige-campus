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

import { V2ApiError } from '../../api/client'

function conflictError(message = '版本已过期，请刷新后重试'): V2ApiError {
  return new V2ApiError({
    code: 'OPTIMISTIC_LOCK_CONFLICT',
    number: 409,
    httpStatus: 409,
    message,
    traceId: 'tr-conflict',
    retryable: true,
    details: {},
    envelope: true,
  })
}

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { alert: vi.fn(() => Promise.resolve()), confirm: vi.fn(() => Promise.resolve()) }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

const mockWriteText = vi.fn()
function stubClipboard(available: boolean) {
  Object.defineProperty(navigator, 'clipboard', {
    configurable: true,
    value: available ? { writeText: mockWriteText } : undefined,
  })
}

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
  loadError: string
  load: () => Promise<void>
  save: () => Promise<void>
  selectPage: (key: string) => void
  resetPage: () => Promise<void>
  copyFrom: (sourceKey: string) => Promise<void>
  copyPath: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  mockWriteText.mockReset()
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

  it('保存：携带 expectedVersion/reason/skins，长度令牌按契约发 number，颜色保持 string', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { ...(vm.skins.feed ?? {}), bg: '#101010', inputRadius: '20', dividerWidth: '1' }
    vm.reason = '统一深色底'
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updatePageSkins).toHaveBeenCalledWith(expect.objectContaining({
      expectedVersion: 2,
      reason: '统一深色底',
      skins: expect.objectContaining({
        feed: expect.objectContaining({
          bg: '#101010',
          inputRadius: 20,   // 契约 PageSkinTokens：长度令牌是 integer，不再是 JSON 字符串 "20"
          dividerWidth: 1,
        }),
      }),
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

  it('409 冲突（契约码 OPTIMISTIC_LOCK_CONFLICT）：弹窗提示并回源刷新', async () => {
    mockAdminApi.updatePageSkins.mockRejectedValueOnce(conflictError())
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

  it('非冲突码：message 文案含“冲突”字样也不按冲突弹窗、不回源', async () => {
    // 回归：冲突判定只按契约码 kind，不按 message 正则；普通 Error/未知码文案里出现“冲突”不得误触发冲突弹窗
    mockAdminApi.updatePageSkins.mockRejectedValueOnce(new Error('所选条目与他人设置冲突，请稍后再试'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { ...(vm.skins.feed ?? {}), bg: '#101010' }
    vm.reason = '并发保存'
    await vm.save()
    await flushPromises()
    expect(mockElMessageBox.alert).not.toHaveBeenCalled()
    expect(mockElMessage.error).toHaveBeenCalled()
    // 仅挂载 1 次，未走冲突回源
    expect(mockAdminApi.getPageSkins).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('初次加载失败 fail-visible：错误条 + 重试在场，保存/恢复/复制被按住；重试成功后恢复', async () => {
    mockAdminApi.getPageSkins.mockRejectedValueOnce(new Error('目录不可读'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.loadError).toContain('目录不可读')
    const errorBlock = wrapper.find('[data-test="page-skin-load-error"]')
    expect(errorBlock.exists()).toBe(true)
    expect(errorBlock.text()).toContain('目录不可读')
    // 保存/恢复/复制三处按钮都禁用（空目录上"保存"还谎报"没有需要保存的改动"的旧病）
    const saveButton = wrapper.findAll('button').find((b) => b.text().includes('保存并生效'))
    expect(saveButton?.attributes('disabled')).toBeDefined()
    const resetButton = wrapper.findAll('button').find((b) => b.text().includes('恢复本页缺省'))
    expect(resetButton?.attributes('disabled')).toBeDefined()
    const copyButton = wrapper.findAll('button').find((b) => b.text().includes('从其他页复制'))
    expect(copyButton?.attributes('disabled')).toBeDefined()

    // 重试成功：错误条退场，按钮恢复可用
    mockAdminApi.getPageSkins.mockResolvedValueOnce(catalog())
    const retryButton = wrapper.find('[data-test="page-skin-reload"]')
    await retryButton.trigger('click')
    await flushPromises()
    expect(vm.loadError).toBe('')
    expect(wrapper.find('[data-test="page-skin-load-error"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('恢复本页缺省：已有覆盖先确认，取消不丢覆盖；确认后才删除', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed') // catalog 里 feed 已有 1 项覆盖
    expect(Object.keys(vm.skins.feed ?? {}).length).toBe(1)

    // 取消（真实 ElMessageBox 取消走 reject 分支）：覆盖原样保留
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await vm.resetPage()
    expect(Object.keys(vm.skins.feed ?? {}).length).toBe(1)
    expect(mockElMessage.success).not.toHaveBeenCalled()

    // 确认：删除并提示
    await vm.resetPage()
    expect(vm.skins.feed).toBeUndefined()
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('从其他页复制：目标页已有覆盖先确认，取消不替换；确认后才整页替换', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    vm.skins.feed = { bg: '#101010' }
    vm.skins.chat = { bg: '#222222' }

    // 目标页有覆盖：先确认（取消走 reject 分支），取消则不替换
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await vm.copyFrom('chat')
    expect(vm.skins.feed).toEqual({ bg: '#101010' })

    await vm.copyFrom('chat')
    expect(vm.skins.feed).toEqual({ bg: '#222222' })
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('目标页没有覆盖时恢复/复制不打扰：直接执行', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('chat') // catalog 里 chat 无覆盖
    expect(vm.skins.chat).toEqual({}) // selectPage 会建空槽位
    await vm.resetPage()
    expect(mockElMessageBox.confirm).not.toHaveBeenCalled()

    await vm.copyFrom('feed')
    expect(mockElMessageBox.confirm).not.toHaveBeenCalled()
    expect(vm.skins.chat).toEqual({ bg: '#ffffff' })
    wrapper.unmount()
  })

  it('复制页面路径：剪贴板可用且写入成功 → 提示已复制', async () => {
    stubClipboard(true)
    mockWriteText.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    await vm.copyPath()
    expect(mockWriteText).toHaveBeenCalledTimes(1)
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('复制页面路径：浏览器无剪贴板 → 提示不可用，不写剪贴板、不报成功', async () => {
    stubClipboard(false)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    await vm.copyPath()
    expect(mockWriteText).not.toHaveBeenCalled()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockElMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('复制页面路径：写入被拒绝/失败 → 提示复制失败，不报成功', async () => {
    stubClipboard(true)
    mockWriteText.mockRejectedValue(new Error('denied'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.selectPage('feed')
    await vm.copyPath()
    expect(mockWriteText).toHaveBeenCalledTimes(1)
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockElMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
