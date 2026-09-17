/**
 * ListEditor 组件交互测试
 * 覆盖 add, remove, moveUp, moveDown, handleUpload 方法
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const { mockOssApi, mockElMessage } = vi.hoisted(() => ({
  mockOssApi: { uploadImage: vi.fn() },
  mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

vi.mock('@/api', () => ({
  ossApi: mockOssApi,
}))

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn(), alert: vi.fn() },
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {}, query: {} }),
  useRouter: () => ({ push: vi.fn() }),
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (s: string) => s, locale: { value: 'zh-CN' } }),
}))

vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, username: 'admin', logout: vi.fn() }),
}))

vi.mock('@element-plus/icons-vue', () => createIconMock())

vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

describe('ListEditor 组件交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockOssApi.uploadImage.mockResolvedValue('https://cdn.test/uploaded.png')
  })

  const testFields = [
    { key: 'title', label: '标题', type: 'text' as const },
    { key: 'count', label: '数量', type: 'number' as const },
    { key: 'image', label: '图片', type: 'image' as const },
    { key: 'icon', label: '图标', type: 'icon-picker' as const },
    { key: 'link', label: '链接', type: 'link-picker' as const },
    { key: 'color', label: '颜色', type: 'color' as const },
    { key: 'enabled', label: '启用', type: 'switch' as const },
    { key: 'category', label: '分类', type: 'select' as const, options: [{ label: 'A', value: 'a' }, { label: 'B', value: 'b' }] },
  ]

  const testItems = [
    { title: '项1', count: 10, image: 'img1.png', icon: 'home', link: '/page1', color: '#ff0000', enabled: true, category: 'a' },
    { title: '项2', count: 20, image: 'img2.png', icon: 'user', link: '/page2', color: '#00ff00', enabled: false, category: 'b' },
    { title: '项3', count: 30, image: '', icon: '', link: '', color: '', enabled: true, category: 'a' },
  ]

  async function mountListEditor(overrides: { modelValue?: typeof testItems; fields?: typeof testFields; defaultItem?: Record<string, unknown> } = {}) {
    const mod = await import('./list-editor.vue')
    const w = mount(mod.default, {
      ...createGlobalConfig({
        stubs: {
          IconPicker: { template: '<div class="icon-picker-stub" />' },
          LinkPicker: { template: '<div class="link-picker-stub" />' },
        },
      }),
      props: {
        modelValue: overrides.modelValue || testItems,
        fields: overrides.fields || testFields,
        defaultItem: overrides.defaultItem || { title: '', count: 0, image: '', icon: '', link: '', color: '', enabled: false, category: '' },
      },
    })
    await flushPromises()
    return w
  }

  it('应正确渲染列表项', async () => {
    const w = await mountListEditor()
    expect(w.vm.modelValue).toHaveLength(3)
    w.unmount()
  })

  it('add 应添加新项并触发 emit', async () => {
    const w = await mountListEditor()
    w.vm.add()
    expect(w.emitted('update:modelValue')).toBeTruthy()
    expect(w.emitted('change')).toBeTruthy()
    // 新项应为 defaultItem 的副本
    const emitted = w.emitted('update:modelValue')!
    expect(emitted[0][0]).toHaveLength(4)
    w.unmount()
  })

  it('remove 应删除指定项', async () => {
    const w = await mountListEditor()
    w.vm.remove(1)
    const emitted = w.emitted('update:modelValue')!
    expect(emitted[0][0]).toHaveLength(2)
    expect(emitted[0][0][0].title).toBe('项1')
    expect(emitted[0][0][1].title).toBe('项3')
    w.unmount()
  })

  it('moveUp 应上移项', async () => {
    const w = await mountListEditor()
    w.vm.moveUp(1)
    const emitted = w.emitted('update:modelValue')!
    expect(emitted[0][0][0].title).toBe('项2')
    expect(emitted[0][0][1].title).toBe('项1')
    w.unmount()
  })

  it('moveUp 在第一位应不操作', async () => {
    const w = await mountListEditor()
    w.vm.moveUp(0)
    expect(w.emitted('update:modelValue')).toBeFalsy()
    w.unmount()
  })

  it('moveDown 应下移项', async () => {
    const w = await mountListEditor()
    w.vm.moveDown(0)
    const emitted = w.emitted('update:modelValue')!
    expect(emitted[0][0][0].title).toBe('项2')
    expect(emitted[0][0][1].title).toBe('项1')
    w.unmount()
  })

  it('moveDown 在最后一位应不操作', async () => {
    const w = await mountListEditor()
    w.vm.moveDown(2)
    expect(w.emitted('update:modelValue')).toBeFalsy()
    w.unmount()
  })

  it('handleUpload 上传成功应设置 URL', async () => {
    const w = await mountListEditor()
    const item = { title: 'test', image: '' }
    await w.vm.handleUpload({ file: new File(['test'], 'test.png') }, item, 'image')
    await flushPromises()
    expect(item.image).toBe('https://cdn.test/uploaded.png')
    expect(mockElMessage.success).toHaveBeenCalledWith('上传成功')
    w.unmount()
  })

  it('handleUpload 上传失败应显示错误', async () => {
    mockOssApi.uploadImage.mockRejectedValueOnce(new Error('fail'))
    const w = await mountListEditor()
    const item = { title: 'test', image: '' }
    await w.vm.handleUpload({ file: new File(['test'], 'test.png') }, item, 'image')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('上传失败')
    w.unmount()
  })

  it('add 使用 defaultItem 深拷贝', async () => {
    const defaultItem = { title: 'default', nested: { val: 1 } }
    const w = await mountListEditor({ modelValue: [], defaultItem })
    w.vm.add()
    const emitted = w.emitted('update:modelValue')!
    const newItem = emitted[0][0][0]
    expect(newItem.title).toBe('default')
    // 确保是深拷贝
    newItem.nested.val = 999
    expect(defaultItem.nested.val).toBe(1)
    w.unmount()
  })
})
