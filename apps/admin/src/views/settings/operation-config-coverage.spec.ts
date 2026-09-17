/**
 * operation-config.vue 覆盖补齐测试
 * 覆盖: 校区筛选 loadData、handleSave 全流程（校验通过/不通过、JSON 非法、保存失败）
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const { formValidateMock } = vi.hoisted(() => ({ formValidateMock: vi.fn() }))

const mockBbsConfigApi = { list: vi.fn(), save: vi.fn(), delete: vi.fn() }
const mockAdminApi = { getAllSchools: vi.fn() }
vi.mock('@/api', () => ({ bbsConfigApi: mockBbsConfigApi, adminApi: mockAdminApi }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: mockElMessageBox,
  ElForm: { name: 'ElForm', template: '<form><slot /></form>', methods: { validate: formValidateMock } },
}))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

async function mountConfig() {
  const mod = await import('./operation-config.vue')
  const w = mount(mod.default, createGlobalConfig({
    stubs: {
      ElForm: { name: 'ElForm', template: '<form><slot /></form>', methods: { validate: formValidateMock } },
    },
  }))
  await flushPromises()
  return w
}

describe('operation-config.vue 覆盖补齐', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    formValidateMock.mockReset()
    mockBbsConfigApi.list.mockResolvedValue([
      { id: '1', configKey: 'site_name', configValue: '肥哥校园', schoolId: undefined, description: '站点名称' },
      { id: '2', configKey: 'theme_config', configValue: '{"dark":true}', schoolId: 1, description: '主题配置' },
    ])
    mockBbsConfigApi.save.mockResolvedValue({})
    mockBbsConfigApi.delete.mockResolvedValue({})
    mockAdminApi.getAllSchools.mockResolvedValue([{ id: 1, schoolName: '测试学校' }])
  })

  it('带校区筛选时 loadData 应携带 schoolId', async () => {
    const w = await mountConfig()
    const vm = w.vm as unknown as { filterSchoolId: number | undefined; loadData: () => Promise<void> }
    vm.filterSchoolId = 1
    await vm.loadData()
    expect(mockBbsConfigApi.list).toHaveBeenLastCalledWith({ schoolId: 1 })
    w.unmount()
  })

  it('handleSave 校验通过应保存并刷新', async () => {
    formValidateMock.mockImplementation((cb: (valid: boolean) => void) => { cb(true); return Promise.resolve() })
    const w = await mountConfig()
    const vm = w.vm as unknown as {
      openCreate: () => void
      handleSave: () => Promise<void>
      editing: { configKey: string; configValue: string; schoolId?: number; description?: string }
    }
    vm.openCreate()
    await flushPromises()
    vm.editing.configKey = 'new_key'
    vm.editing.configValue = 'hello'
    vm.editing.schoolId = 1
    vm.editing.description = 'desc'
    await vm.handleSave()
    expect(mockBbsConfigApi.save).toHaveBeenCalledWith({
      configKey: 'new_key',
      configValue: 'hello',
      schoolId: 1,
      description: 'desc',
    })
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    expect(mockBbsConfigApi.list).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  it('handleSave 校验不通过时应直接返回', async () => {
    formValidateMock.mockImplementation((cb: (valid: boolean) => void) => { cb(false); return Promise.resolve() })
    const w = await mountConfig()
    const vm = w.vm as unknown as { openCreate: () => void; handleSave: () => Promise<void> }
    vm.openCreate()
    await flushPromises()
    await vm.handleSave()
    expect(mockBbsConfigApi.save).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave JSON 非法应提示错误并不保存', async () => {
    formValidateMock.mockImplementation((cb: (valid: boolean) => void) => { cb(true); return Promise.resolve() })
    const w = await mountConfig()
    const vm = w.vm as unknown as { openCreate: () => void; handleSave: () => Promise<void>; editing: { configValue: string } }
    vm.openCreate()
    await flushPromises()
    vm.editing.configValue = '{bad json'
    await vm.handleSave()
    expect(mockBbsConfigApi.save).not.toHaveBeenCalled()
    expect(String(w.vm.jsonError)).toContain('JSON 格式错误')
    w.unmount()
  })

  it('handleSave 保存接口失败应提示保存失败', async () => {
    formValidateMock.mockImplementation((cb: (valid: boolean) => void) => { cb(true); return Promise.resolve() })
    mockBbsConfigApi.save.mockRejectedValueOnce(new Error('server'))
    const w = await mountConfig()
    const vm = w.vm as unknown as { openCreate: () => void; handleSave: () => Promise<void>; editing: { configValue: string } }
    vm.openCreate()
    await flushPromises()
    vm.editing.configValue = '{"ok":true}'
    await vm.handleSave()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('handleSave formRef 为空时应直接返回', async () => {
    formValidateMock.mockImplementation((cb: (valid: boolean) => void) => { cb(true); return Promise.resolve() })
    const w = await mountConfig()
    const vm = w.vm as unknown as { handleSave: () => Promise<void> }
    // 对话框未打开时 formRef 未挂载 → 直接返回
    await vm.handleSave()
    expect(mockBbsConfigApi.save).not.toHaveBeenCalled()
    w.unmount()
  })
})
