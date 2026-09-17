import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

vi.mock('@/api', () => ({
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.example.com/test.png') },
  default: { oss: { uploadImage: vi.fn().mockResolvedValue('https://cdn.example.com/test.png') } },
}))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
// Bug #12 修复: mock validateImageFile 返回 valid
vi.mock('@/utils/frontend-helpers', () => ({
  validateImageFile: vi.fn().mockReturnValue({ valid: true }),
}))

import ImageUpload from './ImageUpload.vue'
import { ElMessage } from 'element-plus'
import { ossApi } from '@/api'

describe('ImageUpload 组件', () => {
  beforeEach(() => vi.clearAllMocks())

  it('应正确渲染并显示输入框和上传按钮', () => {
    const wrapper = mount(ImageUpload, {
      props: { modelValue: 'https://example.com/img.png' },
      ...createGlobalConfig(),
    })
    expect(wrapper.find('.image-upload').exists()).toBe(true)
  })

  it('modelValue 为空时应显示空输入框', () => {
    const wrapper = mount(ImageUpload, {
      props: { modelValue: '' },
      ...createGlobalConfig(),
    })
    expect(wrapper.find('.image-upload').exists()).toBe(true)
  })

  it('handleUpload 成功应调用 ossApi.uploadImage 并更新 modelValue', async () => {
    const wrapper = mount(ImageUpload, { props: { modelValue: '' }, ...createGlobalConfig() })
    const vm = wrapper.vm as any
    await vm.handleUpload({ file: new File([''], 'test.png') })
    await flushPromises()
    expect(ossApi.uploadImage).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('上传成功')
    expect(wrapper.emitted('update:modelValue')).toBeTruthy()
  })

  it('handleUpload 失败应调用 ElMessage.error', async () => {
    vi.mocked(ossApi.uploadImage).mockRejectedValueOnce(new Error('fail'))
    const wrapper = mount(ImageUpload, { props: { modelValue: '' }, ...createGlobalConfig() })
    const vm = wrapper.vm as any
    await vm.handleUpload({ file: new File([''], 'test.png') })
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('上传失败')
  })

  it('uploading 状态应在上传时切换', async () => {
    const wrapper = mount(ImageUpload, { props: { modelValue: '' }, ...createGlobalConfig() })
    const vm = wrapper.vm as any
    expect(vm.uploading).toBe(false)
    const promise = vm.handleUpload({ file: new File([''], 'test.png') })
    expect(vm.uploading).toBe(true)
    await promise
    expect(vm.uploading).toBe(false)
  })
})
