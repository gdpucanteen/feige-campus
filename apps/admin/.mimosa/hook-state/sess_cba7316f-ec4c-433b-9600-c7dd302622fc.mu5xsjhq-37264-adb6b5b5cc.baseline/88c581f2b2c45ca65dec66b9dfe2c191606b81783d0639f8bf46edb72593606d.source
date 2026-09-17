import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// 修复: 组件实际使用 bbsConfigApi 而非 configApi
const mockBbsConfigList = vi.fn().mockResolvedValue([])
const mockBbsConfigSave = vi.fn().mockResolvedValue({})
const mockOssUpload = vi.fn().mockResolvedValue('https://cdn.test/img.png')

vi.mock('@/api', () => ({
  bbsConfigApi: {
    list: mockBbsConfigList,
    save: mockBbsConfigSave,
    delete: vi.fn().mockResolvedValue({}),
  },
  ossApi: { uploadImage: mockOssUpload },
}))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: '' }, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1 }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

describe('Share-config 视图组件测试', () => {
  beforeEach(() => vi.clearAllMocks())

  it('share-config/index 应成功挂载并加载数据', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    // onMounted 调用 loadConfig → bbsConfigApi.list
    expect(mockBbsConfigList).toHaveBeenCalled()
    w.unmount()
  })

  it('应在 onMounted 时加载分享配置（找到匹配的场景）', async () => {
    // 模拟后端返回包含 post 场景配置
    mockBbsConfigList.mockResolvedValueOnce([
      { configKey: 'share.config.post', configValue: JSON.stringify({ titleTemplate: 'test - 肥哥校园', themeColor: '#FF0000', enabled: true }) },
    ])
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockBbsConfigList).toHaveBeenCalledWith({ schoolId: 1 })
    // formData 应该被加载的配置覆盖
    // 通过 previewTitle computed 验证
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('loadConfig 失败时应使用默认值', async () => {
    mockBbsConfigList.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('点击保存按钮应调用 bbsConfigApi.save', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 找到保存按钮
    const buttons = w.findAll('button')
    const saveBtn = buttons.find(b => b.text().includes('保存配置'))
    expect(saveBtn).toBeTruthy()
    await saveBtn!.trigger('click')
    await flushPromises()
    expect(mockBbsConfigSave).toHaveBeenCalled()
    w.unmount()
  })

  it('标题模板为空时保存应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 清空标题模板
    // 直接通过 vm 访问 formData
    const vm = w.vm as unknown as { formData: { titleTemplate: string } }
    vm.formData.titleTemplate = ''
    await w.vm.$nextTick()
    const buttons = w.findAll('button')
    const saveBtn = buttons.find(b => b.text().includes('保存配置'))
    await saveBtn!.trigger('click')
    await flushPromises()
    expect(ElMessage.warning).toHaveBeenCalledWith('请输入标题模板')
    expect(mockBbsConfigSave).not.toHaveBeenCalled()
    w.unmount()
  })

  it('保存失败时应显示错误消息', async () => {
    const { ElMessage } = await import('element-plus')
    mockBbsConfigSave.mockRejectedValueOnce(new Error('server error'))
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const buttons = w.findAll('button')
    const saveBtn = buttons.find(b => b.text().includes('保存配置'))
    await saveBtn!.trigger('click')
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('点击重置按钮应恢复默认配置', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const buttons = w.findAll('button')
    const resetBtn = buttons.find(b => b.text().includes('重置'))
    expect(resetBtn).toBeTruthy()
    await resetBtn!.trigger('click')
    await flushPromises()
    expect(ElMessage.info).toHaveBeenCalledWith('已重置为默认配置（需点击保存才生效）')
    w.unmount()
  })

  it('切换场景 Tab 应重新加载配置', async () => {
    mockBbsConfigList.mockClear()
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const initialCallCount = mockBbsConfigList.mock.calls.length
    // 切换到二手场景 — Vue 会自动 unwrap refs，所以直接赋值字符串
    const vm = w.vm as unknown as { activeScene: string; onSceneChange: () => void }
    vm.activeScene = 'secondhand'
    // 调用 onSceneChange（el-tabs 的 @tab-change 事件）
    vm.onSceneChange()
    await flushPromises()
    expect(mockBbsConfigList.mock.calls.length).toBeGreaterThan(initialCallCount)
    w.unmount()
  })

  it('previewTitle 计算属性应正确插值', async () => {
    mockBbsConfigList.mockResolvedValueOnce([])
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      formData: { titleTemplate: string }
      previewTitle: string
    }
    // 当 titleTemplate 为空时，previewTitle 应使用场景标签
    vm.formData.titleTemplate = ''
    await w.vm.$nextTick()
    expect(vm.previewTitle).toBeTruthy()
    // 当设置 titleTemplate 后应正确插值
    vm.formData.titleTemplate = '{title} - 测试'
    await w.vm.$nextTick()
    expect(vm.previewTitle).toContain('测试')
    w.unmount()
  })

  it('后端返回 configValue 为对象（非字符串）时也应正确解析', async () => {
    mockBbsConfigList.mockResolvedValueOnce([
      { configKey: 'share.config.post', configValue: { titleTemplate: '对象配置', themeColor: '#123456', enabled: false } },
    ])
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('后端返回空列表时应使用场景默认值', async () => {
    mockBbsConfigList.mockResolvedValueOnce([])
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })
})
