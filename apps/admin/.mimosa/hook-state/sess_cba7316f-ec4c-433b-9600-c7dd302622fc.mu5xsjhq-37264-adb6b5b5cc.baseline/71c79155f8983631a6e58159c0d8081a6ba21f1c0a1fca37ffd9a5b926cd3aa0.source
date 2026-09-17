/**
 * operation-config.vue 深度交互测试
 * 覆盖配置加载、创建/编辑、删除、JSON 校验、筛选等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockBbsConfigApi = {
  list: vi.fn(),
  save: vi.fn(),
  delete: vi.fn(),
}
const mockAdminApi = {
  getAllSchools: vi.fn(),
}
vi.mock('@/api', () => ({ bbsConfigApi: mockBbsConfigApi, adminApi: mockAdminApi }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: mockElMessageBox,
  ElForm: { name: 'ElForm', template: '<form><slot /></form>', methods: { validate: vi.fn() } },
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

describe('operation-config.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockBbsConfigApi.list.mockResolvedValue([
      { id: '1', configKey: 'site_name', configValue: '肥哥校园', schoolId: undefined, description: '站点名称' },
      { id: '2', configKey: 'theme_config', configValue: '{"dark":true}', schoolId: 1, description: '主题配置' },
    ])
    mockBbsConfigApi.save.mockResolvedValue({})
    mockBbsConfigApi.delete.mockResolvedValue({})
    mockAdminApi.getAllSchools.mockResolvedValue([{ id: 1, schoolName: '测试学校' }])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountConfig() {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载配置和学校', async () => {
    const w = await mountConfig()
    expect(mockBbsConfigApi.list).toHaveBeenCalled()
    expect(mockAdminApi.getAllSchools).toHaveBeenCalled()
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.schools.length).toBe(1)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockBbsConfigApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountConfig()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载配置失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadSchools 失败应静默处理', async () => {
    mockAdminApi.getAllSchools.mockRejectedValueOnce(new Error('fail'))
    const w = await mountConfig()
    expect(w.vm.schools.length).toBe(0)
    w.unmount()
  })

  // ============ 筛选 ============

  it('filteredData 应按关键词过滤', async () => {
    const w = await mountConfig()
    w.vm.filterKeyword = 'theme'
    expect(w.vm.filteredData.length).toBe(1)
    expect(w.vm.filteredData[0].configKey).toBe('theme_config')
    w.unmount()
  })

  it('filteredData 无关键词应返回全部', async () => {
    const w = await mountConfig()
    expect(w.vm.filteredData.length).toBe(2)
    w.unmount()
  })

  it('handleFilter 应重新加载数据', async () => {
    const w = await mountConfig()
    vi.clearAllMocks()
    mockBbsConfigApi.list.mockResolvedValue([])
    await w.vm.handleFilter()
    expect(mockBbsConfigApi.list).toHaveBeenCalled()
    w.unmount()
  })

  // ============ 工具函数 ============

  it('isJson 应正确判断 JSON 字符串', async () => {
    const w = await mountConfig()
    expect(w.vm.isJson('{"a":1}')).toBe(true)
    expect(w.vm.isJson('[1,2]')).toBe(true)
    expect(w.vm.isJson('hello')).toBe(false)
    expect(w.vm.isJson(123)).toBe(false)
    w.unmount()
  })

  it('truncate 应截断长字符串', async () => {
    const w = await mountConfig()
    expect(w.vm.truncate('hello', 3)).toBe('hel...')
    expect(w.vm.truncate('hi', 10)).toBe('hi')
    expect(w.vm.truncate(null, 10)).toBe('')
    w.unmount()
  })

  it('validateJson 非 JSON 应返回 true', async () => {
    const w = await mountConfig()
    expect(w.vm.validateJson('hello')).toBe(true)
    expect(w.vm.jsonError).toBe('')
    w.unmount()
  })

  it('validateJson 有效 JSON 应返回 true', async () => {
    const w = await mountConfig()
    expect(w.vm.validateJson('{"a":1}')).toBe(true)
    expect(w.vm.jsonError).toBe('')
    w.unmount()
  })

  it('validateJson 无效 JSON 应设置错误并返回 false', async () => {
    const w = await mountConfig()
    expect(w.vm.validateJson('{invalid}')).toBe(false)
    expect(w.vm.jsonError).toContain('JSON 格式错误')
    w.unmount()
  })

  // ============ 创建/编辑 ============

  it('openCreate 应重置表单并打开弹窗', async () => {
    const w = await mountConfig()
    w.vm.openCreate()
    expect(w.vm.editing.configKey).toBe('')
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('openEdit 应填充表单并打开弹窗', async () => {
    const w = await mountConfig()
    w.vm.openEdit({ id: '1', configKey: 'site_name', configValue: '值', description: '描述' })
    expect(w.vm.editing.configKey).toBe('site_name')
    expect(w.vm.editing.configValue).toBe('值')
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('resetForm 应清空表单', async () => {
    const w = await mountConfig()
    w.vm.editing.configKey = 'test'
    w.vm.editing.configValue = 'val'
    w.vm.jsonError = 'err'
    w.vm.resetForm()
    expect(w.vm.editing.configKey).toBe('')
    expect(w.vm.editing.configValue).toBe('')
    expect(w.vm.jsonError).toBe('')
    w.unmount()
  })

  // ============ 删除 ============

  it('handleDelete 确认后应调用 API', async () => {
    const w = await mountConfig()
    vi.clearAllMocks()
    mockBbsConfigApi.delete.mockResolvedValue({})
    mockBbsConfigApi.list.mockResolvedValue([])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDelete({ configKey: 'site_name', schoolId: undefined })
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalled()
    expect(mockBbsConfigApi.delete).toHaveBeenCalledWith('site_name', undefined)
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 有 schoolId 应传递参数', async () => {
    const w = await mountConfig()
    vi.clearAllMocks()
    mockBbsConfigApi.delete.mockResolvedValue({})
    mockBbsConfigApi.list.mockResolvedValue([])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDelete({ configKey: 'theme', schoolId: 1 })
    await flushPromises()
    expect(mockBbsConfigApi.delete).toHaveBeenCalledWith('theme', { schoolId: 1 })
    w.unmount()
  })

  it('handleDelete 用户取消不应调用 API', async () => {
    const w = await mountConfig()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleDelete({ configKey: 'site_name' })
    expect(mockBbsConfigApi.delete).not.toHaveBeenCalled()
    w.unmount()
  })
})
