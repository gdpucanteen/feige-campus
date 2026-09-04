/**
 * announcements.vue 深度交互测试
 * 覆盖公告 CRUD、表单验证、富文本编辑器等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockAnnouncementApi = {
  list: vi.fn(),
  adminList: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  delete: vi.fn(),
}
vi.mock('@/api', () => ({
  announcementApi: mockAnnouncementApi,
  ossApi: { uploadImage: vi.fn() },
}))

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
vi.mock('@/utils/frontend-helpers', () => ({ escapeHtml: (s: string) => s }))
// Mock RichTextEditor
vi.mock('@/views/page-builder/rich-text-editor.vue', () => ({
  default: defineComponent({
    name: 'RichTextEditor',
    props: ['modelValue', 'placeholder'],
    emits: ['update:modelValue'],
    template: '<textarea class="rich-text-editor" />',
  }),
}))

// Mock document.execCommand for rich text editor
Object.defineProperty(document, 'execCommand', {
  value: vi.fn(),
  writable: true,
})

describe('announcements.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAnnouncementApi.adminList.mockResolvedValue({
      list: [
        { id: '1', title: '公告1', type: 1, state: 0, content: '内容1', createTime: '2026-01-01' },
        { id: '2', title: '公告2', type: 2, state: 1, content: '内容2', createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockAnnouncementApi.create.mockResolvedValue({ id: '3' })
    mockAnnouncementApi.update.mockResolvedValue({})
    mockAnnouncementApi.delete.mockResolvedValue({})
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  async function mountAnnouncements() {
    const mod = await import('./announcements.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载公告列表', async () => {
    const w = await mountAnnouncements()
    expect(mockAnnouncementApi.adminList).toHaveBeenCalled()
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    mockAnnouncementApi.adminList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAnnouncements()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  // ============ openDialog ============

  it('openDialog 无参数时应重置表单为新建模式', async () => {
    const w = await mountAnnouncements()
    w.vm.openDialog()
    expect(w.vm.editingId).toBe('')
    expect(w.vm.form.title).toBe('')
    expect(w.vm.form.type).toBe(1)
    expect(w.vm.form.state).toBe(0)
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  it('openDialog 有参数时应填充表单为编辑模式', async () => {
    const w = await mountAnnouncements()
    const row = { id: '1', title: '公告1', type: 1, state: 0, content: '内容1' }
    w.vm.openDialog(row)
    expect(w.vm.editingId).toBe('1')
    expect(w.vm.form.title).toBe('公告1')
    expect(w.vm.form.content).toBe('内容1')
    expect(w.vm.showDialog).toBe(true)
    w.unmount()
  })

  // ============ handleSubmit ============

  it('handleSubmit 标题为空应显示警告', async () => {
    const w = await mountAnnouncements()
    w.vm.openDialog()
    w.vm.form.title = ''
    w.vm.form.content = '内容'
    await w.vm.handleSubmit()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入标题')
    expect(mockAnnouncementApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSubmit 内容为空应显示警告', async () => {
    const w = await mountAnnouncements()
    w.vm.openDialog()
    w.vm.form.title = '标题'
    w.vm.form.content = ''
    await w.vm.handleSubmit()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请输入内容')
    expect(mockAnnouncementApi.create).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSubmit 新建成功应调用 create', async () => {
    const w = await mountAnnouncements()
    w.vm.openDialog()
    w.vm.form.title = '新公告'
    w.vm.form.content = '新内容'
    await w.vm.handleSubmit()
    await flushPromises()
    expect(mockAnnouncementApi.create).toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalledWith('发布成功')
    expect(w.vm.showDialog).toBe(false)
    w.unmount()
  })

  it('handleSubmit 编辑成功应调用 update', async () => {
    const w = await mountAnnouncements()
    w.vm.openDialog({ id: '1', title: '旧标题', type: 1, state: 0, content: '旧内容' })
    w.vm.form.title = '新标题'
    await w.vm.handleSubmit()
    await flushPromises()
    expect(mockAnnouncementApi.update).toHaveBeenCalledWith('1', expect.objectContaining({ title: '新标题' }))
    expect(mockElMessage.success).toHaveBeenCalledWith('更新成功')
    w.unmount()
  })

  it('handleSubmit create 失败应显示错误', async () => {
    mockAnnouncementApi.create.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAnnouncements()
    w.vm.openDialog()
    w.vm.form.title = '标题'
    w.vm.form.content = '内容'
    await w.vm.handleSubmit()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    expect(w.vm.submitting).toBe(false)
    w.unmount()
  })

  it('handleSubmit update 失败应显示错误', async () => {
    mockAnnouncementApi.update.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAnnouncements()
    w.vm.openDialog({ id: '1', title: '标题', type: 1, state: 0, content: '内容' })
    await w.vm.handleSubmit()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  // ============ handleDelete ============

  it('handleDelete 确认应调用 delete', async () => {
    const w = await mountAnnouncements()
    await w.vm.handleDelete({ id: '1', title: '公告1' })
    await flushPromises()
    expect(mockAnnouncementApi.delete).toHaveBeenCalledWith('1')
    expect(mockElMessage.success).toHaveBeenCalledWith('删除成功')
    w.unmount()
  })

  it('handleDelete 取消不应调用 API', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const w = await mountAnnouncements()
    await w.vm.handleDelete({ id: '1', title: '公告1' })
    expect(mockAnnouncementApi.delete).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleDelete API 失败应显示错误', async () => {
    mockAnnouncementApi.delete.mockRejectedValueOnce(new Error('fail'))
    const w = await mountAnnouncements()
    await w.vm.handleDelete({ id: '1', title: '公告1' })
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('删除失败')
    w.unmount()
  })

  it('handleDelete id 为空时应传空字符串', async () => {
    const w = await mountAnnouncements()
    await w.vm.handleDelete({ title: '无ID公告' } as any)
    await flushPromises()
    expect(mockAnnouncementApi.delete).toHaveBeenCalledWith('')
    w.unmount()
  })
})
