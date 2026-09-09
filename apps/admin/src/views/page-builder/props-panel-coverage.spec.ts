/**
 * PropsPanel.vue 覆盖补齐测试
 * 覆盖: 空状态、组件名/描述、分组属性渲染、各类型控件更新、可见性开关、
 *       图片上传成功/失败、页面背景色 v-model、选择组件关闭按钮
 */
import { defineComponent } from 'vue'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'
import PropsPanel from './components/PropsPanel.vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { ElMessage } from 'element-plus'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('@/api', async (importOriginal) => {
  const mod = await importOriginal<typeof import('@/api')>()
  return { ...mod, ossApi: { ...mod.ossApi, uploadImage: vi.fn() } }
})

import { ossApi } from '@/api'

/** 可交互 stub：显式声明 emits，允许测试通过 $emit 触发父组件处理器 */
const interactableStubs = {
  ElSwitch: defineComponent({
    name: 'ElSwitch', emits: ['change', 'update:modelValue'],
    template: '<div class="mock-switch" />',
  }),
  ElSlider: defineComponent({
    name: 'ElSlider', emits: ['change', 'update:modelValue'],
    template: '<div class="mock-slider" />',
  }),
  ElColorPicker: defineComponent({
    name: 'ElColorPicker', emits: ['change', 'update:modelValue'],
    template: '<div class="mock-color" />',
  }),
  ElSelect: defineComponent({
    name: 'ElSelect', emits: ['change', 'update:modelValue'],
    template: '<div class="mock-select"><slot /></div>',
  }),
  ElInput: defineComponent({
    name: 'ElInput', emits: ['update:modelValue', 'input', 'change'],
    template: '<input class="mock-input" />',
  }),
  ElInputNumber: defineComponent({
    name: 'ElInputNumber', emits: ['update:modelValue', 'change'],
    template: '<div class="mock-input-number" />',
  }),
  ElFormItem: defineComponent({
    name: 'ElFormItem', props: ['label'], emits: [],
    template: '<div class="mock-form-item"><span class="mock-label">{{ label }}</span><slot /></div>',
  }),
  ElCollapseItem: defineComponent({
    name: 'ElCollapseItem', props: ['name', 'title'], emits: [],
    template: '<div class="mock-collapse-item"><span class="mock-collapse-title">{{ title }}</span><slot /></div>',
  }),
  ElUpload: defineComponent({
    name: 'ElUpload', props: ['showFileList', 'accept'], emits: [],
    template: '<div class="mock-upload"><slot /></div>',
  }),
}

const mountPanel = (selectedBlock: unknown, pageSettings: Record<string, string> = {}) =>
  mount(PropsPanel, {
    ...createGlobalConfig({ stubs: interactableStubs }),
    props: { selectedBlock, pageSettings },
  })

const block = (type: string, props: Record<string, unknown> = {}) => ({
  id: 'b1', type, props: { _hidden: false, ...props },
})

describe('PropsPanel 覆盖补齐', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({}) as never)
    vi.spyOn(ElMessage, 'error').mockImplementation(() => ({}) as never)
  })

  it('未选中组件时显示空状态', () => {
    const w = mountPanel(null)
    expect(w.text()).toContain('选择组件以编辑')
    w.unmount()
  })

  it('选中标题组件时渲染组件名、描述与分组标签', () => {
    const w = mountPanel(block('title', { content: '标题', subTitle: '' }))
    expect(w.text()).toContain('标题') // 组件名
    expect(w.text()).toContain('带样式的标题文字') // 描述
    expect(w.text()).toContain('副标题') // 分组内 label
    expect(w.text()).toContain('高级设置') // advanced 字段消费后归入高级设置组
    w.unmount()
  })

  it('文本框更新应写入 props 并触发 change', async () => {
    const selected = block('title', { content: '旧标题', subTitle: '' })
    const w = mountPanel(selected)
    const inputs = w.findAllComponents({ name: 'ElInput' })
    // inputs[0] 是 P1-5 属性搜索框，组件内容输入框在其后
    await inputs[1].vm.$emit('update:modelValue', '新标题')
    await inputs[1].vm.$emit('input', '新标题')
    expect(selected.props.content).toBe('新标题')
    expect(w.emitted('change')).toBeTruthy()
    w.unmount()
  })

  it('可见性开关切换应更新 _hidden', async () => {
    const selected = block('title', { content: '标题', subTitle: '' })
    const w = mountPanel(selected)
    await w.findAllComponents({ name: 'ElSwitch' })[0].vm.$emit('change', false)
    expect(selected.props._hidden).toBe(true)
    w.unmount()
  })

  it('数字滑块更新应写入 props', async () => {
    const selected = block('title', { content: '标题', subTitle: '', fontSize: 20 })
    const w = mountPanel(selected)
    await w.findAllComponents({ name: 'ElSlider' })[0].vm.$emit('update:modelValue', 24)
    expect(selected.props.fontSize).toBe(24)
    w.unmount()
  })

  it('颜色选择器更新应写入 props 并触发 change', async () => {
    const selected = block('title', { content: '标题', subTitle: '', color: '#1a1a1a' })
    const w = mountPanel(selected)
    await w.findAllComponents({ name: 'ElColorPicker' })[0].vm.$emit('update:modelValue', '#ff0000')
    expect(selected.props.color).toBe('#ff0000')
    w.unmount()
  })

  it('下拉选择更新应写入 props', async () => {
    const selected = block('title', { content: '标题', subTitle: '', textAlign: 'left' })
    const w = mountPanel(selected)
    await w.findAllComponents({ name: 'ElSelect' })[0].vm.$emit('update:modelValue', 'center')
    expect(selected.props.textAlign).toBe('center')
    w.unmount()
  })

  it('页面背景色应触发 update:pageSettings（P0-4 落库）', async () => {
    const w = mountPanel(block('title', { content: '标题', subTitle: '' }), { bgColor: '#ffffff' })
    // 页面设置分组位于属性分组之后，取其 ElColorPicker
    const pickers = w.findAllComponents({ name: 'ElColorPicker' })
    await pickers[pickers.length - 1].vm.$emit('update:modelValue', '#000000')
    expect(w.emitted('update:pageSettings')?.[0]).toEqual([{ bgColor: '#000000' }])
    w.unmount()
  })

  it('图片上传成功应写入 URL 并提示成功', async () => {
    ;(ossApi.uploadImage as ReturnType<typeof vi.fn>).mockResolvedValue('https://oss/x.png')
    const selected = block('image', { src: '' })
    const w = mountPanel(selected)
    const vm = w.vm as unknown as { handleImageUpload: (o: { file: File }, k: string) => Promise<void> }
    await vm.handleImageUpload({ file: new File(['a'], 'a.png') }, 'src')
    expect(selected.props.src).toBe('https://oss/x.png')
    expect(ElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('图片上传失败应提示错误', async () => {
    ;(ossApi.uploadImage as ReturnType<typeof vi.fn>).mockRejectedValue(new Error('fail'))
    const selected = block('image', { src: '' })
    const w = mountPanel(selected)
    const vm = w.vm as unknown as { handleImageUpload: (o: { file: File }, k: string) => Promise<void> }
    await vm.handleImageUpload({ file: new File(['a'], 'a.png') }, 'src')
    expect(ElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  it('关闭按钮应触发 close 事件', async () => {
    const w = mountPanel(block('title', { content: '标题', subTitle: '' }))
    await w.findAll('button').find((b) => b.text().includes('关闭'))!.trigger('click')
    expect(w.emitted('close')).toBeTruthy()
    w.unmount()
  })
})
