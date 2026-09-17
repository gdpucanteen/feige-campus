import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockFeedbackApi = {
  list: vi.fn(),
  update: vi.fn(),
}
const mockMessage = { success: vi.fn(), error: vi.fn() }

vi.mock('@/api', () => ({ feedbackApi: mockFeedbackApi }))
vi.mock('element-plus', () => ({ ElMessage: mockMessage }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))

describe('settings/feedback.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockFeedbackApi.list.mockResolvedValue({
      list: [{ id: 'f-1', userId: 'u-1', type: 'bug', content: '页面打不开', status: 'pending', contact: 'x' }],
      total: 1,
    })
    mockFeedbackApi.update.mockResolvedValue(undefined)
  })

  it('加载反馈并支持打开处理对话框', async () => {
    const mod = await import('./feedback.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockFeedbackApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 20, status: undefined })
    expect(wrapper.vm.tableData).toHaveLength(1)
    wrapper.vm.openReply(wrapper.vm.tableData[0])
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.replyForm.status).toBe('pending')
    wrapper.unmount()
  })

  it('保存处理结果后刷新列表', async () => {
    const mod = await import('./feedback.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    wrapper.vm.openReply(wrapper.vm.tableData[0])
    wrapper.vm.replyForm.status = 'resolved'
    wrapper.vm.replyForm.reply = '已修复'
    await wrapper.vm.saveReply()
    await flushPromises()
    expect(mockFeedbackApi.update).toHaveBeenCalledWith('f-1', { status: 'resolved', reply: '已修复' })
    expect(mockFeedbackApi.list).toHaveBeenCalledTimes(2)
    expect(mockMessage.success).toHaveBeenCalledWith('保存成功')
    wrapper.unmount()
  })

  it('加载失败时清空列表并提示', async () => {
    mockFeedbackApi.list.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./feedback.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(wrapper.vm.tableData).toEqual([])
    expect(mockMessage.error).toHaveBeenCalledWith('加载失败')
    wrapper.unmount()
  })
})
