/**
 * schools.vue 覆盖补齐测试
 * 覆盖: 数据解析分支(records/数组/过滤)、关键字搜索、分页、创建/编辑/删除全流程及异常分支
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockAdminApi = { getSchools: vi.fn(), createSchool: vi.fn(), updateSchool: vi.fn(), deleteSchool: vi.fn() }
vi.mock('@/api', () => ({ adminApi: mockAdminApi }))
const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

async function mountSchools() {
  const mod = await import('./schools.vue')
  const w = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return w
}

type SchoolsVm = {
  loadData: () => Promise<void>
  handleSearch: () => void
  handlePageChange: (p: number) => void
  handleSizeChange: (s: number) => void
  handleSave: () => Promise<void>
  handleDelete: (row: Record<string, unknown>) => Promise<void>
  handleEdit: (row: Record<string, unknown>) => void
  openCreate: () => void
  resetForm: () => void
  keyword: string
  page: number
  pageSize: number
  total: number
  tableData: Record<string, unknown>[]
  editingId: number | null
  form: { schoolName: string; appId: string; state: number }
}

describe('schools.vue 覆盖补齐', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getSchools.mockResolvedValue({
      list: [{ schoolId: '1', schoolName: '测试大学', appId: 'wx-test', state: 0 }],
      total: 1,
    })
    mockAdminApi.createSchool.mockResolvedValue({})
    mockAdminApi.updateSchool.mockResolvedValue({})
    mockAdminApi.deleteSchool.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  it('loadData 应透传关键字并解析 records 数据', async () => {
    mockAdminApi.getSchools.mockResolvedValue({ records: [{ schoolId: 2, schoolName: '二校', state: 1 }], total: 3 })
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.keyword = '  大学  '
    await vm.loadData()
    expect(mockAdminApi.getSchools).toHaveBeenLastCalledWith({ page: 1, pageSize: 20, keyword: '大学' })
    expect(vm.tableData[0].schoolName).toBe('二校')
    expect(vm.total).toBe(3)
    w.unmount()
  })

  it('loadData 应兼容数组返回并过滤非法行', async () => {
    mockAdminApi.getSchools.mockResolvedValue([
      { schoolId: 3, schoolName: '三校' },
      { schoolId: 'bad', schoolName: '无效行' },
      null,
      { schoolName: '缺ID' },
    ])
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.loadData()
    expect(vm.tableData).toHaveLength(1)
    expect(vm.tableData[0].schoolId).toBe(3)
    w.unmount()
  })

  it('loadData 失败应提示并清空', async () => {
    mockAdminApi.getSchools.mockRejectedValue(new Error('net'))
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.loadData()
    expect(vm.tableData).toHaveLength(0)
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })

  it('handleSearch 应重置页码并加载', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.page = 5
    vm.handleSearch()
    expect(vm.page).toBe(1)
    expect(mockAdminApi.getSchools).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  it('handlePageChange/handleSizeChange 应更新分页并加载', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.handlePageChange(3)
    expect(vm.page).toBe(3)
    vm.handleSizeChange(50)
    expect(vm.pageSize).toBe(50)
    expect(vm.page).toBe(1)
    expect(mockAdminApi.getSchools).toHaveBeenCalledTimes(3)
    w.unmount()
  })

  it('handleSave 空名称应警告', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.openCreate()
    vm.form.schoolName = '   '
    await vm.handleSave()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入学校名称')
    expect(mockAdminApi.createSchool).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave 创建成功应提示并刷新', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.openCreate()
    vm.form.schoolName = '新学校'
    vm.form.appId = 'wx-new'
    await vm.handleSave()
    expect(mockAdminApi.createSchool).toHaveBeenCalledWith({ schoolName: '新学校', appId: 'wx-new', state: 0 })
    expect(mockElMessage.success).toHaveBeenCalledWith('创建成功')
    expect(mockAdminApi.getSchools).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  it('handleEdit 后保存应走更新分支', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.handleEdit({ schoolId: 1, schoolName: '老学校', appId: 'wx-old', state: 1 })
    expect(vm.editingId).toBe(1)
    vm.form.schoolName = '改名'
    await vm.handleSave()
    expect(mockAdminApi.updateSchool).toHaveBeenCalledWith(1, { schoolName: '改名', appId: 'wx-old', state: 1 })
    expect(mockElMessage.success).toHaveBeenCalledWith('更新成功')
    w.unmount()
  })

  it('handleSave 接口失败应提示保存失败', async () => {
    mockAdminApi.createSchool.mockRejectedValueOnce(new Error('server'))
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.openCreate()
    vm.form.schoolName = '会失败'
    await vm.handleSave()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('handleDelete 确认后应删除并处理最后一页回退', async () => {
    mockAdminApi.getSchools.mockResolvedValue({ list: [{ schoolId: 1, schoolName: '唯一' }], total: 1 })
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    vm.page = 2
    await vm.handleDelete({ schoolId: 1, schoolName: '唯一' })
    expect(mockAdminApi.deleteSchool).toHaveBeenCalledWith(1)
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    expect(vm.page).toBe(1)
    w.unmount()
  })

  it('handleDelete 取消不应提示错误', async () => {
    mockElMessageBox.confirm.mockRejectedValue('cancel')
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.handleDelete({ schoolId: 1, schoolName: '校' })
    expect(mockAdminApi.deleteSchool).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDelete 非取消异常应提示删除失败', async () => {
    mockElMessageBox.confirm.mockRejectedValue('close')
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.handleDelete({ schoolId: 1, schoolName: '校' })
    expect(mockElMessage.error).not.toHaveBeenCalled()
    mockElMessageBox.confirm.mockRejectedValue(new Error('boom'))
    await vm.handleDelete({ schoolId: 1, schoolName: '校' })
    expect(mockElMessage.error).toHaveBeenCalledWith('删除失败')
    w.unmount()
  })

  it('handleDelete 接口失败应提示删除失败', async () => {
    mockAdminApi.deleteSchool.mockRejectedValueOnce(new Error('server'))
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.handleDelete({ schoolId: 1, schoolName: '校' })
    expect(mockElMessage.error).toHaveBeenCalledWith('删除失败')
    w.unmount()
  })

  it('handleDelete/handleEdit 非法 ID 应直接返回', async () => {
    const w = await mountSchools()
    const vm = w.vm as unknown as SchoolsVm
    await vm.handleDelete({ schoolId: -1 })
    await vm.handleDelete({ schoolId: 'abc' })
    vm.handleEdit({ schoolId: 0 })
    expect(mockAdminApi.deleteSchool).not.toHaveBeenCalled()
    expect(vm.editingId).toBeNull()
    w.unmount()
  })
})
