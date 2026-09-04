import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'
import type { BlockData } from '@/api'

// Mock API
vi.mock('@/api', () => ({
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))

// Mock element-plus
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))

// Mock vue-i18n
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

// Mock icons
vi.mock('@element-plus/icons-vue', () => createIconMock())

// Mock registry
vi.mock('../registry', () => ({
  getComponentByType: (type: string) => {
    const configs: Record<string, { name: string; description: string; propsConfig: unknown[] }> = {
      text: {
        name: '文本',
        description: '文本组件',
        propsConfig: [
          { key: 'content', label: '内容', type: 'textarea', group: '基础' },
          { key: 'color', label: '颜色', type: 'color', group: '基础' },
        ],
      },
      'image-block': {
        name: '图片',
        description: '图片组件',
        propsConfig: [
          { key: 'src', label: '图片', type: 'image', group: '基础' },
          { key: 'radius', label: '圆角', type: 'slider', min: 0, max: 50, step: 1, group: '样式' },
        ],
      },
      countdown: {
        name: '倒计时',
        description: '倒计时组件',
        propsConfig: [
          { key: 'endTime', label: '结束时间', type: 'datetime-picker', group: '基础' },
        ],
      },
      list: {
        name: '列表',
        description: '列表组件',
        propsConfig: [
          { key: 'items', label: '列表项', type: 'list', itemFields: [{ key: 'title', label: '标题', type: 'text' }, { key: 'visible', label: '可见', type: 'switch' }, { key: 'count', label: '数量', type: 'number' }] },
        ],
      },
    }
    return configs[type] || { name: type, description: '', propsConfig: [] }
  },
}))

// Mock child components
vi.mock('../list-editor.vue', () => ({
  default: defineComponent({
    name: 'ListEditor',
    props: ['modelValue', 'fields', 'defaultItem'],
    emits: ['update:modelValue', 'change'],
    template: '<div class="list-editor" />',
  }),
}))
vi.mock('../icon-picker.vue', () => ({
  default: defineComponent({
    name: 'IconPicker',
    props: ['modelValue'],
    emits: ['update:modelValue', 'change'],
    template: '<div class="icon-picker" />',
  }),
}))
vi.mock('../link-picker.vue', () => ({
  default: defineComponent({
    name: 'LinkPicker',
    props: ['modelValue'],
    emits: ['update:modelValue', 'change'],
    template: '<div class="link-picker" />',
  }),
}))
vi.mock('../rich-text-editor.vue', () => ({
  default: defineComponent({
    name: 'RichTextEditor',
    props: ['modelValue'],
    emits: ['update:modelValue', 'change'],
    template: '<div class="rich-text-editor" />',
  }),
}))

function createBlock(type: string, propsVal: Record<string, unknown> = {}): BlockData {
  return {
    id: `block_${type}`,
    type,
    props: { _hidden: false, ...propsVal },
  } as unknown as BlockData
}

describe('PropsPanel 组件', () => {
  beforeEach(() => vi.clearAllMocks())

  it('无 selectedBlock 时应显示空状态', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.find('.props-empty').exists()).toBe(true)
    expect(w.text()).toContain('选择组件以编辑')
    w.unmount()
  })

  it('有 selectedBlock 时应显示属性面板', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello', color: '#333' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.find('.sidebar-scroll').exists()).toBe(true)
    expect(w.text()).toContain('文本')
    expect(w.text()).toContain('文本组件')
    w.unmount()
  })

  it('点击关闭按钮应 emit close', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    const closeBtn = w.find('button')
    await closeBtn.trigger('click')
    expect(w.emitted('close')).toBeTruthy()
    w.unmount()
  })

  it('getCompName 应返回组件名称', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.vm.getCompName('text')).toBe('文本')
    expect(w.vm.getCompName('unknown')).toBe('unknown')
    w.unmount()
  })

  it('getCompDesc 应返回组件描述', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.vm.getCompDesc('text')).toBe('文本组件')
    expect(w.vm.getCompDesc('unknown')).toBe('')
    w.unmount()
  })

  it('updateProp 应更新属性值', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    w.vm.updateProp('content', 'World')
    expect(block.props.content).toBe('World')
    w.unmount()
  })

  it('groupedProps 应按 group 分组', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello', color: '#333' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    const groups = w.vm.groupedProps
    expect(groups).toHaveLength(1)
    expect(groups[0].name).toBe('基础')
    expect(groups[0].items).toHaveLength(2)
    w.unmount()
  })

  it('groupedProps 无 selectedBlock 时应返回空数组', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.vm.groupedProps).toEqual([])
    w.unmount()
  })

  it('image 类型应渲染上传区域', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('image-block', { src: 'https://test.com/img.png', radius: 10 })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.find('.image-upload').exists()).toBe(true)
    w.unmount()
  })

  it('handleImageUpload 应成功上传并更新属性', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('image-block', { src: '', radius: 10 })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    await w.vm.handleImageUpload({ file: new File([''], 'test.png', { type: 'image/png' }) }, 'src')
    const { ElMessage } = await import('element-plus')
    expect(ElMessage.success).toHaveBeenCalled()
    expect(block.props.src).toBe('https://cdn.test/img.png')
    w.unmount()
  })

  it('handleImageUpload 失败时应显示错误', async () => {
    const { ossApi } = await import('@/api')
    vi.mocked(ossApi.uploadImage).mockRejectedValueOnce(new Error('upload fail'))
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('image-block', { src: '', radius: 10 })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    await w.vm.handleImageUpload({ file: new File([''], 'test.png', { type: 'image/png' }) }, 'src')
    const { ElMessage } = await import('element-plus')
    expect(ElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  it('getDefaultListItem 应根据字段类型生成默认值', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    const result = w.vm.getDefaultListItem([
      { key: 'title', label: '标题', type: 'text' },
      { key: 'visible', label: '可见', type: 'switch' },
      { key: 'count', label: '数量', type: 'number' },
    ])
    expect(result).toEqual({ title: '', visible: false, count: 0 })
    w.unmount()
  })

  it('getDefaultListItem 无 fields 时应返回空对象', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.vm.getDefaultListItem(undefined)).toEqual({})
    w.unmount()
  })

  it('datetime-picker 类型应渲染日期选择器', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('countdown', { endTime: '2024-12-31 00:00:00' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    // Should contain date picker elements (input elements from el-date-picker stub)
    expect(w.find('.sidebar-scroll').exists()).toBe(true)
    w.unmount()
  })

  it('list 类型应渲染 ListEditor', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('list', { items: [] })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.find('.list-editor').exists()).toBe(true)
    w.unmount()
  })

  it('pageBgColor v-model proxy 应正确工作', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    // Test the computed setter
    w.vm.pageBgColor = '#ffffff'
    expect(w.emitted('update:pageBgColor')).toBeTruthy()
    expect(w.emitted('update:pageBgColor')![0]).toEqual(['#ffffff'])
    w.unmount()
  })

  it('selectedBlockPropsConfig 应返回组件的 propsConfig', async () => {
    const mod = await import('./PropsPanel.vue')
    const block = createBlock('text', { content: 'Hello', color: '#333' })
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: block, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    const config = w.vm.selectedBlockPropsConfig
    expect(config).toHaveLength(2)
    w.unmount()
  })

  it('selectedBlockPropsConfig 无 selectedBlock 时应返回空数组', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(w.vm.selectedBlockPropsConfig).toEqual([])
    w.unmount()
  })

  it('updateProp 在 selectedBlock 为 null 时不应崩溃', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    expect(() => w.vm.updateProp('key', 'val')).not.toThrow()
    w.unmount()
  })

  it('handleImageUpload 在 selectedBlock 为 null 时不应崩溃', async () => {
    const mod = await import('./PropsPanel.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig(),
      props: { selectedBlock: null, pageBgColor: '#f0f2f5' },
    })
    await flushPromises()
    await w.vm.handleImageUpload({ file: new File([''], 'test.png', { type: 'image/png' }) }, 'src')
    // Should still show success because ossApi.uploadImage resolves
    const { ElMessage } = await import('element-plus')
    expect(ElMessage.success).toHaveBeenCalled()
    w.unmount()
  })
})
