/**
 * plates.vue 深度交互测试
 * 覆盖板块 CRUD、学校加载、分页、表单验证等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockPlateApi = {
  page: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  delete: vi.fn(),
}
const mockContentApi = {
  getSchools: vi.fn(),
}
vi.mock('@/api', () => ({
  plateApi: mockPlateApi,
  contentApi: mockContentApi,
  ossApi: { uploadImage: vi.fn() },
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin', username: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))
vi.mock('@/utils/frontend-helpers', () => ({ escapeHtml: (s: string) => s }))

describe('plates.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockContentApi.getSchools.mockResolvedValue([
      { schoolId: 1, schoolName: '学校A' },
      { schoolId: 2, schoolName: '学校B' },
    ])
    mockPlateApi.page.mockResolvedValue({
      list: [
        { plateId: 'p1', plateName: '板块1', schoolId: 1, cateId: 1, createTime: '2026-01-01' },
        { plateId: 'p2', plateName: '板块2', schoolId: 1, cateId: 2, createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockPlateApi.create.mockResolvedValue({ plateId: 'p3' })
    mockPlateApi.update.mockResolvedValue({})
    mockPlateApi.delete.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountPlates() {
    const mod = await import('./plates.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 学校加载 ============

  it('应成功挂载并加载学校列表', async () => {
    const w = await mountPlates()
    expect(mockContentApi.getSchools).toHaveBeenCalled()
    expect(w.vm.schools.length).toBe(2)
    expect(w.vm.schoolId).toBe(1) // 从 authStore 获取
    w.unmount()
  })

  it('学校列表为空时不应加载数据', async () => {
    mockContentApi.getSchools.mockResolvedValueOnce([])
    const w = await mountPlates()
    expect(w.vm.schools.length).toBe(0)
    expect(mockPlateApi.page).not.toHaveBeenCalled()
    w.unmount()
  })

  it('学校列表加载失败应显示错误', async () => {
    mockContentApi.getSchools.mockRejectedValueOnce(new Error('fail'))
    const w = await mountPlates()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载学校列表失败')
    w.unmount()
  })

  it('authStore.schoolId 为 0 时应使用第一个学校', async () => {
    vi.doMock('@/stores', () => ({
      useAuthStore: () => ({ schoolId: 0, isLoggedIn: true, role: 'admin' }),
      useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
    }))
    vi.resetModules()
    const mod = await import('./plates.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm.schoolId).toBe(1) // schools[0].schoolId
    w.unmount()
    vi.doUnmock('@/stores')
  })

  // ============ 数据加载 ============

  it('loadData 应调用 plateApi.page', async () => {
    const w = await mountPlates()
    expect(mockPlateApi.page).toHaveBeenCalledWith({ schoolId: 1, page: 1, pageSize: 10 })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    w.unmount()
  })

  it('loadData schoolId 为 0 时应直接返回', async () => {
    const w = await mountPlates()
    w.vm.schoolId = 0
    mockPlateApi.page.mockClear()
    await w.vm.loadData()
    expect(mockPlateApi.page).not.toHaveBeenCalled()
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockPlateApi.page.mockRejectedValueOnce(new Error('fail'))
    const w = await mountPlates()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  // ============ 筛选与分页 ============

  it('handleFilter 应重置到第一页', async () => {
    const w = await mountPlates()
    w.vm.page = 3
    mockPlateApi.page.mockClear()
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockPlateApi.page).toHaveBeenCalled()
    w.unmount()
  })

  // ============ 新建板块 ============

  it('openCreate 应重置表单并打开对话框', async () => {
    const w = await mountPlates()
    w.vm.openCreate()
    expect(w.vm.editingId).toBe('')
    expect(w.vm.form.plateName).toBe('')
    expect(w.vm.form.schoolId).toBe(1)
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 新建成功应调用 plateApi.create', async () => {
    const w = await mountPlates()
    w.vm.openCreate()
    w.vm.form.plateName = '新板块'
    w.vm.form.cateId = 1
    await w.vm.handleSave()
    await flushPromises()
    expect(mockPlateApi.create).toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalledWith('创建成功')
    expect(w.vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleSave 板块名称为空应显示警告', async () => {
    const w = await mountPlates()
    w.vm.openCreate()
    w.vm.form.plateName = ''
    await w.vm.handleSave()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入板块名称')
    expect(mockPlateApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave create 失败应显示错误', async () => {
    mockPlateApi.create.mockRejectedValueOnce(new Error('fail'))
    const w = await mountPlates()
    w.vm.openCreate()
    w.vm.form.plateName = '新板块'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    expect(w.vm.saving).toBe(false)
    w.unmount()
  })

  // ============ 编辑板块 ============

  it('handleEdit 应填充表单并打开对话框', async () => {
    const w = await mountPlates()
    const row = { plateId: 'p1', plateName: '板块1', schoolId: 1, cateId: 1 }
    w.vm.handleEdit(row)
    expect(w.vm.editingId).toBe('p1')
    expect(w.vm.form.plateName).toBe('板块1')
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('handleEdit cateId 为空时应默认为 0', async () => {
    const w = await mountPlates()
    const row = { plateId: 'p1', plateName: '板块1', schoolId: 1, cateId: undefined }
    w.vm.handleEdit(row)
    expect(w.vm.form.cateId).toBe(0)
    w.unmount()
  })

  it('handleSave 编辑成功应调用 plateApi.update', async () => {
    const w = await mountPlates()
    w.vm.handleEdit({ plateId: 'p1', plateName: '板块1', schoolId: 1, cateId: 1 })
    w.vm.form.plateName = '板块1修改'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockPlateApi.update).toHaveBeenCalledWith('p1', expect.objectContaining({ plateName: '板块1修改' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('更新成功')
    w.unmount()
  })

  it('handleSave update 失败应显示错误', async () => {
    mockPlateApi.update.mockRejectedValueOnce(new Error('fail'))
    const w = await mountPlates()
    w.vm.handleEdit({ plateId: 'p1', plateName: '板块1', schoolId: 1, cateId: 1 })
    w.vm.form.plateName = '板块1修改'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  // ============ 删除板块 ============

  it('handleDelete 确认删除应调用 plateApi.delete', async () => {
    const w = await mountPlates()
    const row = { plateId: 'p1', plateName: '板块1', schoolId: 1 }
    await w.vm.handleDelete(row)
    await flushPromises()
    expect(mockPlateApi.delete).toHaveBeenCalledWith('p1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 取消删除不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountPlates()
    const row = { plateId: 'p1', plateName: '板块1', schoolId: 1 }
    await w.vm.handleDelete(row)
    await flushPromises()
    expect(mockPlateApi.delete).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDelete 删除 API 失败应显示错误', async () => {
    mockElMessageBox.confirm.mockResolvedValueOnce('confirm')
    mockPlateApi.delete.mockRejectedValueOnce(new Error('fail'))
    const w = await mountPlates()
    const row = { plateId: 'p1', plateName: '板块1', schoolId: 1 }
    await w.vm.handleDelete(row)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('删除失败')
    w.unmount()
  })
})
