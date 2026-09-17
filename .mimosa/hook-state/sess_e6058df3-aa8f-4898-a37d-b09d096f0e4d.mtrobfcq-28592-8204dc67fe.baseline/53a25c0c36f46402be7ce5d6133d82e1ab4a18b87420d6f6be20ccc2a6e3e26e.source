/**
 * Business 视图交互测试
 * 覆盖 exam/ad-manage/course/infocard 的核心方法：handleSave, handleEdit, handleDelete, handleToggleState 等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// 使用 vi.hoisted 确保 mock 对象引用一致
const { mockApi, mockElMessage, mockElMessageBox } = vi.hoisted(() => {
  return {
    mockApi: {
      examineApi: {
        list: vi.fn(),
        create: vi.fn(),
        update: vi.fn(),
        delete: vi.fn(),
      },
      advertisementApi: {
        list: vi.fn(),
        create: vi.fn(),
        update: vi.fn(),
        delete: vi.fn(),
      },
      operationApi: {
        courseAdminList: vi.fn(),
        courseDelete: vi.fn(),
      },
      courseImportApi: {
        importExcel: vi.fn(),
      },
      infocardApi: {
        list: vi.fn(),
        create: vi.fn(),
        update: vi.fn(),
        delete: vi.fn(),
      },
      ossApi: {
        uploadImage: vi.fn(),
      },
    },
    mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
    mockElMessageBox: {
      confirm: vi.fn(),
      alert: vi.fn(),
    },
  }
})

vi.mock('@/api', () => mockApi)

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: mockElMessageBox,
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '' }, query: {}, path: '/' }),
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

describe('Exam 题库管理交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockApi.examineApi.list.mockResolvedValue({ list: [{ id: '1', question: '测试题', options: 'A.opt1\nB.opt2', correctAnswer: 'A', isActive: 1, createTime: '2024-01-01' }], total: 1 })
    mockApi.examineApi.create.mockResolvedValue({})
    mockApi.examineApi.update.mockResolvedValue({})
    mockApi.examineApi.delete.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountExam() {
    const mod = await import('./exam.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('formatOptions 应正确格式化 JSON 数组选项', async () => {
    const w = await mountExam()
    expect(w.vm.formatOptions('["选项A","选项B"]')).toBe('选项A | 选项B')
    expect(w.vm.formatOptions('')).toBe('无')
    expect(w.vm.formatOptions('纯文本')).toBe('纯文本')
    w.unmount()
  })

  it('openCreate 应重置表单并打开对话框', async () => {
    const w = await mountExam()
    w.vm.openCreate()
    expect(w.vm.editing).toBe(false)
    expect(w.vm.editDialog).toBe(true)
    expect(w.vm.form.question).toBe('')
    w.unmount()
  })

  it('handleEdit 应填充表单', async () => {
    const w = await mountExam()
    w.vm.handleEdit({ id: '1', question: '题目', options: 'opts', correctAnswer: 'B', isActive: 0 })
    expect(w.vm.editing).toBe(true)
    expect(w.vm.form.id).toBe('1')
    expect(w.vm.form.question).toBe('题目')
    expect(w.vm.editDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 缺少题目应警告', async () => {
    const w = await mountExam()
    w.vm.openCreate()
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入题目内容')
    expect(mockApi.examineApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave 新建应调用 create', async () => {
    const w = await mountExam()
    w.vm.openCreate()
    w.vm.form.question = '新题目'
    w.vm.form.options = 'A.opt1'
    w.vm.form.correctAnswer = 'A'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.examineApi.create).toHaveBeenCalledWith(expect.objectContaining({ question: '新题目' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 编辑应调用 update', async () => {
    const w = await mountExam()
    w.vm.handleEdit({ id: '1', question: '旧题', options: '', correctAnswer: '', isActive: 1 })
    w.vm.form.question = '更新题目'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.examineApi.update).toHaveBeenCalledWith('1', expect.objectContaining({ question: '更新题目' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 失败应显示错误', async () => {
    mockApi.examineApi.create.mockRejectedValueOnce(new Error('fail'))
    const w = await mountExam()
    w.vm.openCreate()
    w.vm.form.question = '新题目'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('handleDelete 应调用 delete', async () => {
    const w = await mountExam()
    await w.vm.handleDelete({ id: '1', question: '题' })
    await flushPromises()
    expect(mockApi.examineApi.delete).toHaveBeenCalledWith('1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 用户取消应不调用 delete', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    const w = await mountExam()
    await w.vm.handleDelete({ id: '1', question: '题' })
    await flushPromises()
    expect(mockApi.examineApi.delete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleFilter 应重置页码', async () => {
    const w = await mountExam()
    w.vm.page = 5
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockApi.examineApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountExam()
    // onMounted consumed first reject, set new reject
    mockApi.examineApi.list.mockRejectedValueOnce(new Error('fail'))
    await w.vm.loadData()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })
})

describe('Ad-Manage 广告管理交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockApi.advertisementApi.list.mockResolvedValue({ list: [{ id: '1', title: '广告1', imageUrl: 'url', linkUrl: 'link', showPosition: 'home', sort: 1, state: 1, startTime: '2024-01-01', endTime: '2024-12-31' }], total: 1 })
    mockApi.advertisementApi.create.mockResolvedValue({})
    mockApi.advertisementApi.update.mockResolvedValue({})
    mockApi.advertisementApi.delete.mockResolvedValue({})
    mockApi.ossApi.uploadImage.mockResolvedValue('https://cdn.test/img.png')
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountAd() {
    const mod = await import('./ad-manage.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('handleEdit 应填充表单', async () => {
    const w = await mountAd()
    w.vm.handleEdit({ id: '1', title: '广告', imageUrl: 'img', linkUrl: 'link', showPosition: 'home', sort: 5, startTime: '2024-01-01', endTime: '2024-12-31', state: 0 })
    expect(w.vm.editing).toBe(true)
    expect(w.vm.form.title).toBe('广告')
    expect(w.vm.form.sort).toBe(5)
    expect(w.vm.editDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 缺少标题应警告', async () => {
    const w = await mountAd()
    if (typeof w.vm.openCreate === 'function') { w.vm.openCreate() } else { w.vm.editing = false }
    w.vm.form.title = ''
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入广告标题')
    expect(mockApi.advertisementApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave 新建应调用 create', async () => {
    const w = await mountAd()
    w.vm.editing = false
    w.vm.form.id = ''
    w.vm.form.title = '新广告'
    w.vm.form.showPosition = 'home_banner'
    w.vm.form.state = 1
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.advertisementApi.create).toHaveBeenCalledWith(expect.objectContaining({ title: '新广告' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 编辑应调用 update', async () => {
    const w = await mountAd()
    w.vm.handleEdit({ id: '1', title: '旧广告', imageUrl: '', linkUrl: '', showPosition: '', sort: 0, startTime: '', endTime: '', state: 1 })
    w.vm.form.title = '更新广告'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.advertisementApi.update).toHaveBeenCalledWith('1', expect.objectContaining({ title: '更新广告' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 失败应显示错误', async () => {
    mockApi.advertisementApi.create.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAd()
    w.vm.editing = false
    w.vm.form.id = ''
    w.vm.form.title = '新广告'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('handleToggleState 应切换状态', async () => {
    const w = await mountAd()
    await w.vm.handleToggleState({ id: '1', state: 1 })
    await flushPromises()
    expect(mockApi.advertisementApi.update).toHaveBeenCalledWith('1', expect.objectContaining({ state: 0 }))
    expect(mockElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleToggleState 失败应显示错误', async () => {
    mockApi.advertisementApi.update.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAd()
    await w.vm.handleToggleState({ id: '1', state: 0 })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleDelete 应调用 delete', async () => {
    const w = await mountAd()
    await w.vm.handleDelete({ id: '1' })
    await flushPromises()
    expect(mockApi.advertisementApi.delete).toHaveBeenCalledWith('1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 用户取消应不调用 delete', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    const w = await mountAd()
    await w.vm.handleDelete({ id: '1' })
    await flushPromises()
    expect(mockApi.advertisementApi.delete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleUploadImage 上传成功应填充 imageUrl', async () => {
    const w = await mountAd()
    await w.vm.handleUploadImage(new File(['test'], 'test.png'))
    await flushPromises()
    expect(w.vm.form.imageUrl).toBe('https://cdn.test/img.png')
    expect(mockElMessage.success).toHaveBeenCalledWith('上传成功')
    w.unmount()
  })

  it('handleUploadImage 上传失败应显示错误', async () => {
    mockApi.ossApi.uploadImage.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAd()
    await w.vm.handleUploadImage(new File(['test'], 'test.png'))
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('上传失败')
    w.unmount()
  })

  it('handleFilter 应重置页码并加载', async () => {
    const w = await mountAd()
    w.vm.page = 5
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    w.unmount()
  })

  it('loadData 带 filterPosition 应前端过滤', async () => {
    const w = await mountAd()
    w.vm.filterPosition = 'home'
    await w.vm.loadData()
    await flushPromises()
    expect(w.vm.tableData).toHaveLength(1)
    w.unmount()
  })
})

describe('Course 课程管理交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockApi.operationApi.courseAdminList.mockResolvedValue({
      list: [{ id: '1', courseName: '数学', courseCode: 'M101', teacherName: '张老师', credits: 3, courseType: '必修', weekDay: 1, sectionStart: 1, sectionEnd: 2, location: 'A101' }],
      total: 1,
    })
    mockApi.operationApi.courseDelete.mockResolvedValue({})
    mockApi.courseImportApi.importExcel.mockResolvedValue([{ id: '1' }])
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountCourse() {
    const mod = await import('./course.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('weekDayText 应正确映射星期', async () => {
    const w = await mountCourse()
    expect(w.vm.weekDayText(1)).toBe('周一')
    expect(w.vm.weekDayText(7)).toBe('周日')
    expect(w.vm.weekDayText(99)).toBe('-')
    w.unmount()
  })

  it('handleFilter 应重置页码', async () => {
    const w = await mountCourse()
    w.vm.page = 5
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    w.unmount()
  })

  it('filteredData 应根据关键词过滤', async () => {
    const w = await mountCourse()
    w.vm.keyword = '数学'
    expect(w.vm.filteredData).toHaveLength(1)
    w.vm.keyword = '不存在'
    expect(w.vm.filteredData).toHaveLength(0)
    w.unmount()
  })

  it('handleDelete 无ID应警告', async () => {
    const w = await mountCourse()
    w.vm.handleDelete({ id: '', courseId: '' })
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('无法获取课程ID')
    w.unmount()
  })

  it('handleDelete 有ID应调用删除', async () => {
    const w = await mountCourse()
    w.vm.handleDelete({ id: '1', courseName: '数学' })
    await flushPromises()
    expect(mockApi.operationApi.courseDelete).toHaveBeenCalledWith('1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 删除失败应显示错误', async () => {
    mockApi.operationApi.courseDelete.mockRejectedValueOnce(new Error('fail'))
    const w = await mountCourse()
    w.vm.handleDelete({ id: '1', courseName: '数学' })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('删除失败')
    w.unmount()
  })

  it('handleBeforeUpload 非Excel文件应拒绝', async () => {
    const w = await mountCourse()
    const result = await w.vm.handleBeforeUpload(new File(['test'], 'test.txt'))
    expect(result).toBe(false)
    expect(mockElMessage.error).toHaveBeenCalledWith('仅支持 Excel 文件 (.xls, .xlsx)')
    w.unmount()
  })

  it('handleBeforeUpload 文件过大应拒绝', async () => {
    const w = await mountCourse()
    const largeFile = new File([new ArrayBuffer(11 * 1024 * 1024)], 'large.xlsx')
    const result = await w.vm.handleBeforeUpload(largeFile)
    expect(result).toBe(false)
    expect(mockElMessage.error).toHaveBeenCalledWith('文件大小不能超过 10MB')
    w.unmount()
  })

  it('handleBeforeUpload Excel文件应导入', async () => {
    const w = await mountCourse()
    const file = new File(['test'], 'courses.xlsx')
    await w.vm.handleBeforeUpload(file)
    await flushPromises()
    expect(mockApi.courseImportApi.importExcel).toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalled()
    w.unmount()
  })

  it('handleBeforeUpload 导入失败应显示错误', async () => {
    mockApi.courseImportApi.importExcel.mockRejectedValueOnce(new Error('导入失败'))
    const w = await mountCourse()
    const file = new File(['test'], 'courses.xlsx')
    await w.vm.handleBeforeUpload(file)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('导入失败')
    w.unmount()
  })

  it('handleUploadError 应显示错误', async () => {
    const w = await mountCourse()
    w.vm.handleUploadError(new Error('网络错误'))
    expect(mockElMessage.error).toHaveBeenCalledWith('上传失败: 网络错误')
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockApi.operationApi.courseAdminList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountCourse()
    // onMounted consumed first reject, set new reject
    mockApi.operationApi.courseAdminList.mockRejectedValueOnce(new Error('fail'))
    await w.vm.loadData()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })
})

describe('Infocard 信息卡片管理交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockApi.infocardApi.list.mockResolvedValue([{ id: '1', title: '卡片1', content: '内容1', kind: 0, imageUrl: '', linkUrl: '', sort: 1, state: 1 }])
    mockApi.infocardApi.create.mockResolvedValue({})
    mockApi.infocardApi.update.mockResolvedValue({})
    mockApi.infocardApi.delete.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountInfocard() {
    const mod = await import('./infocard.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('kindText 应正确映射类型', async () => {
    const w = await mountInfocard()
    expect(w.vm.kindText(0)).toBe('普通')
    expect(w.vm.kindText(1)).toBe('通知')
    expect(w.vm.kindText(2)).toBe('活动')
    expect(w.vm.kindText(99)).toBe('其他')
    w.unmount()
  })

  it('kindTagType 应正确映射标签类型', async () => {
    const w = await mountInfocard()
    expect(w.vm.kindTagType(0)).toBe('primary')
    expect(w.vm.kindTagType(1)).toBe('warning')
    expect(w.vm.kindTagType(2)).toBe('success')
    expect(w.vm.kindTagType(99)).toBe('info')
    w.unmount()
  })

  it('handleEdit 应填充表单', async () => {
    const w = await mountInfocard()
    w.vm.handleEdit({ id: '1', title: '卡片', content: '内容', kind: 1, imageUrl: 'url', linkUrl: 'link', sort: 3, state: 0 })
    expect(w.vm.editing).toBe(true)
    expect(w.vm.form.title).toBe('卡片')
    expect(w.vm.form.kind).toBe(1)
    expect(w.vm.editDialog).toBe(true)
    w.unmount()
  })

  it('handleSave 缺少标题应警告', async () => {
    const w = await mountInfocard()
    w.vm.editing = false
    w.vm.form.title = ''
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入卡片标题')
    expect(mockApi.infocardApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSave 新建应调用 create', async () => {
    const w = await mountInfocard()
    w.vm.editing = false
    w.vm.form.title = '新卡片'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.infocardApi.create).toHaveBeenCalledWith(expect.objectContaining({ title: '新卡片' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 编辑应调用 update', async () => {
    const w = await mountInfocard()
    w.vm.handleEdit({ id: '1', title: '旧', content: '', kind: 0, imageUrl: '', linkUrl: '', sort: 0, state: 1 })
    w.vm.form.title = '更新卡片'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockApi.infocardApi.update).toHaveBeenCalledWith('1', expect.objectContaining({ title: '更新卡片' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('保存成功')
    w.unmount()
  })

  it('handleSave 失败应显示错误', async () => {
    mockApi.infocardApi.create.mockRejectedValueOnce(new Error('fail'))
    const w = await mountInfocard()
    w.vm.editing = false
    w.vm.form.title = '新卡片'
    await w.vm.handleSave()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    w.unmount()
  })

  it('handleDelete 应调用 delete', async () => {
    const w = await mountInfocard()
    await w.vm.handleDelete({ id: '1' })
    await flushPromises()
    expect(mockApi.infocardApi.delete).toHaveBeenCalledWith('1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 用户取消应不调用 delete', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    const w = await mountInfocard()
    await w.vm.handleDelete({ id: '1' })
    await flushPromises()
    expect(mockApi.infocardApi.delete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleFilter 应重置页码并加载', async () => {
    const w = await mountInfocard()
    w.vm.page = 5
    w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    w.unmount()
  })

  it('loadData 带 filterKeyword 应过滤', async () => {
    const w = await mountInfocard()
    w.vm.filterKeyword = '卡片1'
    await w.vm.loadData()
    await flushPromises()
    expect(w.vm.tableData).toHaveLength(1)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockApi.infocardApi.list.mockRejectedValueOnce(new Error('fail'))
    const w = await mountInfocard()
    mockApi.infocardApi.list.mockRejectedValueOnce(new Error('fail'))
    await w.vm.loadData()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })
})
