/**
 * signup.vue 深度交互测试
 * 覆盖报名活动加载、创建、详情、报名名单、删除、分页等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockOperationApi = {
  signupList: vi.fn(),
  signupCreate: vi.fn(),
  signupDetail: vi.fn(),
  signupDelete: vi.fn(),
}
vi.mock('@/api', () => ({ operationApi: mockOperationApi }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

describe('signup.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockOperationApi.signupList.mockResolvedValue({
      list: [
        { id: 's1', title: '活动1', kind: 0, ownerName: '发起人1', signupCount: 10, startTime: '2026-01-01', endTime: '2026-01-02', state: 0 },
        { id: 's2', title: '公告1', kind: 99, ownerName: '发起人2', signupCount: 0, startTime: '', endTime: '', state: 1 },
      ],
      total: 2,
    })
    mockOperationApi.signupCreate.mockResolvedValue({})
    mockOperationApi.signupDetail.mockResolvedValue({
      signups: [{ nickName: '用户1', phone: '12345678901', signupTime: '2026-01-01', state: 1 }],
    })
    mockOperationApi.signupDelete.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    mockElMessageBox.alert.mockResolvedValue('ok')
  })

  async function mountSignup() {
    const mod = await import('./signup.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载活动列表', async () => {
    const w = await mountSignup()
    expect(mockOperationApi.signupList).toHaveBeenCalledWith({
      kind: undefined, state: undefined, schoolId: 1, pageNum: 1, pageSize: 10,
    })
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockOperationApi.signupList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountSignup()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 返回无 list 应正确处理', async () => {
    mockOperationApi.signupList.mockResolvedValueOnce({})
    const w = await mountSignup()
    // Bug #15 修复: res.list 为 undefined 且 res 非 array 时，tableData 应为 []
    expect(w.vm.tableData).toEqual([])
    w.unmount()
  })

  // ============ 创建活动 ============

  it('openCreateDialog 应重置表单并打开弹窗', async () => {
    const w = await mountSignup()
    w.vm.openCreateDialog()
    expect(w.vm.form.title).toBe('')
    expect(w.vm.form.kind).toBe(0)
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('handleCreate 无标题应警告', async () => {
    const w = await mountSignup()
    await w.vm.handleCreate()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入活动名称')
    expect(mockOperationApi.signupCreate).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleCreate 成功应调用 API 并关闭弹窗', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupCreate.mockResolvedValue({})
    mockOperationApi.signupList.mockResolvedValue({ list: [], total: 0 })
    w.vm.form.title = '新活动'
    w.vm.form.kind = 0
    w.vm.form.dateRange = ['2026-01-01', '2026-01-02']
    w.vm.form.location = '操场'
    w.vm.form.maxCount = 50
    w.vm.form.alumniOnly = true
    w.vm.form.content = '描述'
    w.vm.showDialog = true
    await w.vm.handleCreate()
    await flushPromises()
    expect(mockOperationApi.signupCreate).toHaveBeenCalledWith(expect.objectContaining({
      title: '新活动',
      kind: 0,
      schoolId: 1,
      startTime: '2026-01-01',
      endTime: '2026-01-02',
      location: '操场',
      maxCount: 50,
      alumniOnly: 1,
      content: '描述',
    }))
    expect(mockElMessage.success).toHaveBeenCalledWith('创建成功')
    expect(w.vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleCreate 失败应显示错误', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupCreate.mockRejectedValueOnce(new Error('创建失败'))
    w.vm.form.title = '新活动'
    await w.vm.handleCreate()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('创建失败')
    expect(w.vm.creating).toBe(false)
    w.unmount()
  })

  // ============ 查看详情 ============

  it('viewDetail 应弹出 alert 显示内容', async () => {
    const w = await mountSignup()
    w.vm.viewDetail({ title: '活动1', content: '这是内容' })
    expect(mockElMessageBox.alert).toHaveBeenCalledWith('这是内容', '活动1')
    w.unmount()
  })

  it('viewDetail 无内容应显示无描述', async () => {
    const w = await mountSignup()
    w.vm.viewDetail({ title: '活动1', content: '' })
    expect(mockElMessageBox.alert).toHaveBeenCalledWith('无描述', '活动1')
    w.unmount()
  })

  // ============ 报名名单 ============

  it('viewSignups 应加载报名名单并打开弹窗', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupDetail.mockResolvedValue({
      signups: [{ nickName: '用户1', phone: '123', signupTime: '2026-01-01', state: 1 }],
    })
    await w.vm.viewSignups({ id: 's1' })
    await flushPromises()
    expect(mockOperationApi.signupDetail).toHaveBeenCalledWith('s1')
    expect(w.vm.signupList.length).toBe(1)
    expect(w.vm.showSignups).toBe(true)
    w.unmount()
  })

  it('viewSignups 返回 signupList 字段应正确处理', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupDetail.mockResolvedValue({
      signupList: [{ nickName: '用户2', phone: '456', signupTime: '', state: 0 }],
    })
    await w.vm.viewSignups({ id: 's1' })
    await flushPromises()
    expect(w.vm.signupList.length).toBe(1)
    w.unmount()
  })

  it('viewSignups 失败应显示提示', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupDetail.mockRejectedValueOnce(new Error('fail'))
    await w.vm.viewSignups({ id: 's1' })
    await flushPromises()
    expect(mockElMessage.info).toHaveBeenCalledWith('暂无报名数据')
    w.unmount()
  })

  // ============ 删除 ============

  it('handleDelete 确认后应调用 API 并刷新', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupDelete.mockResolvedValue({})
    mockOperationApi.signupList.mockResolvedValue({ list: [], total: 0 })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    await w.vm.handleDelete({ id: 's1' })
    await flushPromises()
    expect(mockElMessageBox.confirm).toHaveBeenCalledWith('确定删除该活动？', '提示', { type: 'warning' })
    expect(mockOperationApi.signupDelete).toHaveBeenCalledWith('s1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 用户取消不应调用 API', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await w.vm.handleDelete({ id: 's1' })
    expect(mockOperationApi.signupDelete).not.toHaveBeenCalled()
    w.unmount()
  })

  // ============ 筛选与分页 ============

  it('handleFilter 应重置页码', async () => {
    const w = await mountSignup()
    vi.clearAllMocks()
    mockOperationApi.signupList.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    w.vm.filterKind = 99
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockOperationApi.signupList).toHaveBeenCalledWith({
      kind: 99, state: undefined, schoolId: 1, pageNum: 1, pageSize: 10,
    })
    w.unmount()
  })
})
