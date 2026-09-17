import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ============ Mocks ============
const mockConfigGet = vi.fn().mockResolvedValue({ configValue: JSON.stringify({ systemName: '测试校园', qq: '12345' }) })
const mockConfigSave = vi.fn().mockResolvedValue({})
const mockBbsConfigList = vi.fn().mockResolvedValue([])
const mockBbsConfigSave = vi.fn().mockResolvedValue({})
const mockBbsConfigDelete = vi.fn().mockResolvedValue({})
const mockGetSystemMonitor = vi.fn().mockResolvedValue({ cpuUsage: 50, memUsage: 60, diskUsage: 70, onlineUsers: 10, alerts: { cpu: 'normal', memory: 'warning', disk: 'normal', overall: 'normal' } })
const mockGetAllSchools = vi.fn().mockResolvedValue([{ id: 1, schoolName: '测试大学' }])
const mockGetSchools = vi.fn().mockResolvedValue([{ id: 1, name: '测试大学', domain: 'test.edu.cn' }])
const mockOperationGet = vi.fn().mockResolvedValue({})
const mockAdminGetSchools = vi.fn().mockResolvedValue({ list: [{ schoolId: 1, schoolName: '测试大学', appId: 'wx-test', state: 0 }], total: 1, page: 1, pageSize: 20 })
const mockCreateSchool = vi.fn().mockResolvedValue({ schoolId: 2, schoolName: '新学校', state: 0 })
const mockUpdateSchool = vi.fn().mockResolvedValue(undefined)
const mockDeleteSchool = vi.fn().mockResolvedValue(undefined)
const mockOperationSave = vi.fn().mockResolvedValue({})
const mockAnnouncementList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: '公告', content: '内容' }], total: 1 })
const mockAnnouncementCreate = vi.fn().mockResolvedValue({})
const mockAnnouncementUpdate = vi.fn().mockResolvedValue({})
const mockAnnouncementDelete = vi.fn().mockResolvedValue({})
const mockLogList = vi.fn().mockResolvedValue([{ id: '1', action: 'login', userId: '1', createTime: '2024-01-01' }])

vi.mock('@/api', () => ({
  configApi: { get: mockConfigGet, save: mockConfigSave },
  bbsConfigApi: { list: mockBbsConfigList, save: mockBbsConfigSave, delete: mockBbsConfigDelete },
  adminApi: {
    getSystemMonitor: mockGetSystemMonitor,
    getSchools: mockAdminGetSchools,
    getAllSchools: mockGetAllSchools,
    createSchool: mockCreateSchool,
    updateSchool: mockUpdateSchool,
    deleteSchool: mockDeleteSchool,
  },
  operationApi: { getOperationConfig: mockOperationGet, saveOperationConfig: mockOperationSave },
  announcementApi: {
    adminList: mockAnnouncementList,
    create: mockAnnouncementCreate,
    update: mockAnnouncementUpdate,
    publish: vi.fn().mockResolvedValue({}),
    unpublish: vi.fn().mockResolvedValue({}),
    delete: mockAnnouncementDelete,
  },
  logApi: { list: mockLogList },
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
  contentApi: { getSchools: mockGetSchools },
}))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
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

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminGetSchools.mockResolvedValue({ list: [{ schoolId: 1, schoolName: '测试大学', appId: 'wx-test', state: 0 }], total: 1, page: 1, pageSize: 20 })
  mockCreateSchool.mockResolvedValue({ schoolId: 2, schoolName: '新学校', state: 0 })
  mockUpdateSchool.mockResolvedValue(undefined)
  mockDeleteSchool.mockResolvedValue(undefined)
  // 重置默认返回值
  mockConfigGet.mockResolvedValue({ configValue: JSON.stringify({ systemName: '测试校园', qq: '12345' }) })
  mockGetSystemMonitor.mockResolvedValue({ cpuUsage: 50, memUsage: 60, diskUsage: 70, onlineUsers: 10, alerts: { cpu: 'normal', memory: 'warning', disk: 'normal', overall: 'normal' } })
  mockBbsConfigList.mockResolvedValue([])
  mockGetAllSchools.mockResolvedValue([{ id: 1, schoolName: '测试大学' }])
  mockGetSchools.mockResolvedValue([{ id: 1, name: '测试大学', domain: 'test.edu.cn' }])
  mockAnnouncementList.mockResolvedValue({ list: [{ id: '1', title: '公告', content: '内容' }], total: 1 })
  mockLogList.mockResolvedValue([{ id: '1', action: 'login', userId: '1', createTime: '2024-01-01' }])
})

// ============ config.vue 测试 ============
describe('Settings > config.vue 测试', () => {
  it('应成功挂载并加载配置和监控数据', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockConfigGet).toHaveBeenCalled()
    expect(mockGetSystemMonitor).toHaveBeenCalled()
    w.unmount()
  })

  it('点击保存按钮应调用 configApi.save', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const buttons = w.findAll('button')
    const saveBtn = buttons.find(b => b.text().includes('保存配置'))
    expect(saveBtn).toBeTruthy()
    await saveBtn!.trigger('click')
    await flushPromises()
    expect(mockConfigSave).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('配置保存成功')
    w.unmount()
  })

  it('保存时应加密 API Key（enc: 前缀）', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 设置 API Key
    const vm = w.vm as unknown as { config: { aiApiKey: string }; handleSave: () => Promise<void> }
    vm.config.aiApiKey = 'sk-' + ['test', 'key', '123'].join('-')
    await w.vm.$nextTick()
    await vm.handleSave()
    await flushPromises()
    const callArg = mockConfigSave.mock.calls[0][0] as Record<string, unknown>
    expect(callArg.aiApiKey).toMatch(/^enc:/)
    w.unmount()
  })

  it('空 API Key 不应发送到后端', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { config: { aiApiKey: string }; handleSave: () => Promise<void> }
    vm.config.aiApiKey = ''
    await w.vm.$nextTick()
    await vm.handleSave()
    await flushPromises()
    const callArg = mockConfigSave.mock.calls[0][0] as Record<string, unknown>
    expect(callArg.aiApiKey).toBeUndefined()
    w.unmount()
  })

  it('保存失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockConfigSave.mockRejectedValueOnce(new Error('server error'))
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const buttons = w.findAll('button')
    const saveBtn = buttons.find(b => b.text().includes('保存配置'))
    await saveBtn!.trigger('click')
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('loadConfig 失败应使用默认值', async () => {
    mockConfigGet.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('loadMonitor 应解析告警状态并填充 metrics', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      monitor: Record<string, number>
      configAlerts: Record<string, string>
      loadMonitor: () => Promise<void>
    }
    // 手动再调用一次确保覆盖
    await vm.loadMonitor()
    expect(vm.configAlerts.memory).toBe('warning')
    expect(vm.monitor.cpuUsage).toBe(50)
    w.unmount()
  })

  it('loadMonitor 失败应被捕获不崩溃', async () => {
    mockGetSystemMonitor.mockRejectedValueOnce(new Error('timeout'))
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('getMonitorAlertColor 应返回正确颜色', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { getMonitorAlertColor: (level: string) => string }
    expect(vm.getMonitorAlertColor('critical')).toBe('#ef4444')
    expect(vm.getMonitorAlertColor('warning')).toBe('#f59e0b')
    expect(vm.getMonitorAlertColor('normal')).toBe('#10b981')
    w.unmount()
  })

  it('切换到 BBS 配置 Tab 并加载列表', async () => {
    mockBbsConfigList.mockResolvedValueOnce([{ configKey: 'test.key', configValue: 'test-value' }])
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 切换 Tab
    const vm = w.vm as unknown as { activeTab: string; loadBbsConfigs: () => Promise<void> }
    vm.activeTab = 'bbsconfig'
    await vm.loadBbsConfigs()
    await flushPromises()
    expect(mockBbsConfigList).toHaveBeenCalled()
    w.unmount()
  })

  it('新增 BBS 配置对话框应打开', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { openAddBbsConfig: () => void; showAddBbsConfig: boolean }
    vm.openAddBbsConfig()
    await w.vm.$nextTick()
    expect(vm.showAddBbsConfig).toBe(true)
    w.unmount()
  })

  it('保存 BBS 配置（无 configKey 应警告）', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { saveBbsConfig: () => Promise<void>; editingBbsConfig: { configKey: string } }
    vm.editingBbsConfig.configKey = ''
    await vm.saveBbsConfig()
    expect(ElMessage.warning).toHaveBeenCalledWith('请输入配置键')
    w.unmount()
  })

  it('保存 BBS 配置成功应关闭对话框并刷新列表', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      saveBbsConfig: () => Promise<void>
      editingBbsConfig: { configKey: string; configValue: string; schoolId: string; description: string }
      showAddBbsConfig: boolean
    }
    vm.editingBbsConfig.configKey = 'test.key'
    vm.editingBbsConfig.configValue = 'test-value'
    vm.editingBbsConfig.schoolId = '1'
    vm.editingBbsConfig.description = '测试'
    await vm.saveBbsConfig()
    await flushPromises()
    expect(mockBbsConfigSave).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('保存成功')
    expect(vm.showAddBbsConfig).toBe(false)
    w.unmount()
  })

  it('编辑 BBS 配置应填充表单', async () => {
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      editBbsConfig: (row: Record<string, unknown>) => void
      editingBbsConfig: { configKey: string }
      showAddBbsConfig: boolean
    }
    vm.editBbsConfig({ id: '1', configKey: 'edit.key', configValue: 'edit-value' })
    await w.vm.$nextTick()
    expect(vm.editingBbsConfig.configKey).toBe('edit.key')
    expect(vm.showAddBbsConfig).toBe(true)
    w.unmount()
  })

  it('删除 BBS 配置应调用 delete API', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { deleteBbsConfig: (row: Record<string, unknown>) => Promise<void> }
    await vm.deleteBbsConfig({ configKey: 'delete.key', schoolId: 1 })
    await flushPromises()
    expect(mockBbsConfigDelete).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('删除 BBS 配置取消时不应调用 delete API', async () => {
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce(new Error('cancel'))
    const mod = await import('./config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { deleteBbsConfig: (row: Record<string, unknown>) => Promise<void> }
    await vm.deleteBbsConfig({ configKey: 'cancel.key' })
    await flushPromises()
    expect(mockBbsConfigDelete).not.toHaveBeenCalled()
    w.unmount()
  })
})

// ============ operation-config.vue 测试 ============
describe('Settings > operation-config.vue 测试', () => {
  it('应成功挂载并加载数据和学校列表', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockBbsConfigList).toHaveBeenCalled()
    expect(mockGetAllSchools).toHaveBeenCalled()
    w.unmount()
  })

  it('loadData 失败应显示错误并置空列表', async () => {
    const { ElMessage } = await import('element-plus')
    mockBbsConfigList.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载配置失败')
    w.unmount()
  })

  it('isJson 应正确识别 JSON 字符串', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { isJson: (val: unknown) => boolean }
    expect(vm.isJson('{"a":1}')).toBe(true)
    expect(vm.isJson('[1,2]')).toBe(true)
    expect(vm.isJson('plain text')).toBe(false)
    expect(vm.isJson(null)).toBe(false)
    w.unmount()
  })

  it('truncate 应正确截断字符串', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { truncate: (val: unknown, max: number) => string }
    expect(vm.truncate('short', 10)).toBe('short')
    expect(vm.truncate('this is a very long string', 5)).toBe('this ...')
    expect(vm.truncate(null, 10)).toBe('')
    w.unmount()
  })

  it('filteredData 应根据关键词过滤', async () => {
    mockBbsConfigList.mockResolvedValueOnce([
      { configKey: 'site_name', description: '站点名' },
      { configKey: 'other_key', description: '其他' },
    ])
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      filterKeyword: string
      filteredData: { configKey: string; description: string }[]
    }
    vm.filterKeyword = 'site'
    await w.vm.$nextTick()
    expect(vm.filteredData).toHaveLength(1)
    expect(vm.filteredData[0].configKey).toBe('site_name')
    w.unmount()
  })

  it('openCreate 应重置表单并打开对话框', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      openCreate: () => void
      editing: { id: string; configKey: string }
      showDialog: boolean
    }
    vm.openCreate()
    await w.vm.$nextTick()
    expect(vm.editing.id).toBe('')
    expect(vm.editing.configKey).toBe('')
    expect(vm.showDialog).toBe(true)
    w.unmount()
  })

  it('openEdit 应填充编辑数据', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      openEdit: (row: Record<string, unknown>) => void
      editing: { id: string; configKey: string }
      showDialog: boolean
    }
    vm.openEdit({ id: '1', configKey: 'edit.key' })
    await w.vm.$nextTick()
    expect(vm.editing.id).toBe('1')
    expect(vm.editing.configKey).toBe('edit.key')
    expect(vm.showDialog).toBe(true)
    w.unmount()
  })

  it('validateJson 应检测无效 JSON', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { validateJson: (val: string) => boolean; jsonError: string }
    expect(vm.validateJson('{"valid":true}')).toBe(true)
    expect(vm.jsonError).toBe('')
    expect(vm.validateJson('{invalid json}')).toBe(false)
    expect(vm.jsonError).toContain('JSON 格式错误')
    w.unmount()
  })

  it('handleDelete 应调用 delete API', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleDelete: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleDelete({ configKey: 'del.key', schoolId: 1 })
    await flushPromises()
    expect(mockBbsConfigDelete).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleFilter 应重新加载数据', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    mockBbsConfigList.mockClear()
    const vm = w.vm as unknown as { handleFilter: () => void }
    vm.handleFilter()
    await flushPromises()
    expect(mockBbsConfigList).toHaveBeenCalled()
    w.unmount()
  })

  it('resetForm 应清空编辑表单', async () => {
    const mod = await import('./operation-config.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      editing: { id: string; configKey: string; configValue: string }
      resetForm: () => void
      jsonError: string
    }
    vm.editing.id = '1'
    vm.editing.configKey = 'test'
    vm.editing.configValue = 'value'
    vm.resetForm()
    expect(vm.editing.id).toBe('')
    expect(vm.editing.configKey).toBe('')
    expect(vm.jsonError).toBe('')
    w.unmount()
  })
})

// ============ schools.vue 测试 ============
describe('Settings > schools.vue 测试', () => {
  it('应成功挂载并加载学校列表', async () => {
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockAdminGetSchools).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockAdminGetSchools.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })

  it('后端返回非数组时应安全降级', async () => {
    mockAdminGetSchools.mockResolvedValueOnce(null)
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { tableData: unknown[] }
    expect(Array.isArray(vm.tableData)).toBe(true)
    expect(vm.tableData).toHaveLength(0)
    w.unmount()
  })

  it('handleSave 无学校名应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSave: () => Promise<void>
      form: { schoolName: string }
      showDialog: boolean
    }
    vm.form.schoolName = ''
    await vm.handleSave()
    expect(ElMessage.warning).toHaveBeenCalledWith('请输入学校名称')
    w.unmount()
  })

  it('handleSave 有学校名应调用创建 API', async () => {
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSave: () => Promise<void>
      form: { schoolName: string }
      showDialog: boolean
    }
    vm.form.schoolName = '新学校'
    await vm.handleSave()
    expect(mockCreateSchool).toHaveBeenCalledWith({ schoolName: '新学校', appId: '', state: 0 })
    expect(vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleEdit 应使用后端字段填充表单', async () => {
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleEdit: (row: Record<string, unknown>) => void
      form: { schoolName: string; appId: string; state: number }
      editingId: number | null
      showDialog: boolean
    }
    vm.handleEdit({ schoolId: 7, schoolName: '编辑学校', appId: 'wx-7', state: 1 })
    expect(vm.editingId).toBe(7)
    expect(vm.form).toMatchObject({ schoolName: '编辑学校', appId: 'wx-7', state: 1 })
    expect(vm.showDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 编辑时应调用更新 API', async () => {
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleEdit: (row: Record<string, unknown>) => void
      handleSave: () => Promise<void>
      form: { schoolName: string; appId: string; state: number }
    }
    vm.handleEdit({ schoolId: 7, schoolName: '旧', appId: '', state: 0 })
    vm.form.schoolName = '新名称'
    await vm.handleSave()
    expect(mockUpdateSchool).toHaveBeenCalledWith(7, { schoolName: '新名称', appId: '', state: 0 })
    w.unmount()
  })

  it('handleDelete 确认后应调用删除 API 并刷新列表', async () => {
    const mod = await import('./schools.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleDelete: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleDelete({ schoolId: 1, schoolName: '测试大学' })
    expect(mockDeleteSchool).toHaveBeenCalledWith(1)
    expect(mockAdminGetSchools).toHaveBeenCalledTimes(2)
    w.unmount()
  })
})

// ============ announcements.vue 测试 ============
describe('Settings > announcements.vue 测试', () => {
  it('应成功挂载并加载公告列表', async () => {
    const mod = await import('./announcements.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockAnnouncementList).toHaveBeenCalled()
    w.unmount()
  })
})

// ============ logs.vue 测试 ============
describe('Settings > logs.vue 测试', () => {
  it('应成功挂载并加载日志列表', async () => {
    const mod = await import('./logs.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockLogList).toHaveBeenCalled()
    w.unmount()
  })
})
