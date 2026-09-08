import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ============ Mock API ============
const mockGetContents = vi.fn().mockResolvedValue({ list: [{ contentId: '1', title: 'post', nickName: 'user', contentState: 0, isTop: 0, isSpecial: 0, createTime: '2024-01-01' }], total: 1 })
const mockUpdateContentState = vi.fn().mockResolvedValue({})
const mockFoldContent = vi.fn().mockResolvedValue({})
const mockToggleTop = vi.fn().mockResolvedValue({})
const mockToggleSpecial = vi.fn().mockResolvedValue({})
const mockGetComments = vi.fn().mockResolvedValue({ list: [{ commentId: '1', commentText: 'comment', userId: 'user', commentState: 0, createTime: '2024-01-01' }], total: 1 })
const mockUpdateCommentState = vi.fn().mockResolvedValue({})
const mockDeleteComment = vi.fn().mockResolvedValue({})
const mockGetSensitiveWords = vi.fn().mockResolvedValue({ list: [{ id: '1', word: 'bad', category: 'spam', state: 0, createTime: '2024-01-01', updateTime: '2024-01-01' }], total: 1 })
const mockAddSensitiveWord = vi.fn().mockResolvedValue({})
const mockUpdateSensitiveWord = vi.fn().mockResolvedValue({})
const mockDeleteSensitiveWord = vi.fn().mockResolvedValue({})
const mockBatchImportSensitiveWords = vi.fn().mockResolvedValue(5)
const mockGetPostList = vi.fn().mockResolvedValue({ list: [{ id: '1', title: 'post', author: 'user', status: 1, createTime: '2024-01-01' }], total: 1 })
const mockGetPlates = vi.fn().mockResolvedValue([{ id: '1', name: 'plate', postCount: 10, sort: 1 }])
const mockGetReports = vi.fn().mockResolvedValue({ list: [{ id: '1', type: 'spam', reporter: 'user', status: 0 }], total: 1 })
const mockGetUsers = vi.fn().mockResolvedValue({ list: [{ id: '1', nickname: 'user', phone: '13800138000', status: 1, createTime: '2024-01-01' }], total: 1 })

vi.mock('@/api', () => ({
  adminApi: {
    getContents: mockGetContents,
    updateContentState: mockUpdateContentState,
    foldContent: mockFoldContent,
    toggleTop: mockToggleTop,
    toggleSpecial: mockToggleSpecial,
    getComments: mockGetComments,
    updateCommentState: mockUpdateCommentState,
    deleteComment: mockDeleteComment,
    getSensitiveWords: mockGetSensitiveWords,
    addSensitiveWord: mockAddSensitiveWord,
    updateSensitiveWord: mockUpdateSensitiveWord,
    deleteSensitiveWord: mockDeleteSensitiveWord,
    batchImportSensitiveWords: mockBatchImportSensitiveWords,
    getUsers: mockGetUsers,
  },
  contentApi: {
    getPostList: mockGetPostList,
    getPlates: mockGetPlates,
    getReports: mockGetReports,
  },
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: {
    confirm: vi.fn().mockResolvedValue('confirm'),
    alert: vi.fn().mockResolvedValue('ok'),
    prompt: vi.fn().mockResolvedValue({ value: '违规内容' }),
  },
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
  mockGetContents.mockResolvedValue({ list: [{ contentId: '1', title: 'post', nickName: 'user', contentState: 0, isTop: 0, isSpecial: 0, createTime: '2024-01-01' }], total: 1 })
  mockGetComments.mockResolvedValue({ list: [{ commentId: '1', commentText: 'comment', userId: 'user', commentState: 0, createTime: '2024-01-01' }], total: 1 })
  mockGetSensitiveWords.mockResolvedValue({ list: [{ id: '1', word: 'bad', category: 'spam', state: 0, createTime: '2024-01-01', updateTime: '2024-01-01' }], total: 1 })
  mockGetPostList.mockResolvedValue({ list: [{ id: '1', title: 'post', author: 'user', status: 1, createTime: '2024-01-01' }], total: 1 })
  mockGetPlates.mockResolvedValue([{ id: '1', name: 'plate', postCount: 10, sort: 1 }])
  mockGetReports.mockResolvedValue({ list: [{ id: '1', type: 'spam', reporter: 'user', status: 0 }], total: 1 })
})

// ============ index.vue 测试 ============
describe('Content > index.vue 测试', () => {
  it('应成功挂载', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('stateType 应返回正确的 tag 类型', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateType: (s: number) => string }
    expect(vm.stateType(0)).toBe('success')
    expect(vm.stateType(1)).toBe('warning')
    expect(vm.stateType(2)).toBe('warning')
    expect(vm.stateType(3)).toBe('danger')
    w.unmount()
  })

  it('stateText 应返回正确的状态文本', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateText: (s: number) => string }
    expect(vm.stateText(0)).toBe('正常')
    expect(vm.stateText(1)).toBe('折叠')
    expect(vm.stateText(2)).toBe('待审核')
    expect(vm.stateText(3)).toBe('已下架')
    w.unmount()
  })

  it('handleState 应调用 updateContentState', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleState: (row: Record<string, unknown>, state: number) => Promise<void> }
    await vm.handleState({ contentId: '1' }, 2)
    expect(mockUpdateContentState).toHaveBeenCalledWith('1', 2)
    expect(ElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleToggleTop 应调用 toggleTop', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleToggleTop: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleToggleTop({ contentId: '1', isTop: 0 })
    expect(mockToggleTop).toHaveBeenCalledWith('1', true)
    expect(ElMessage.success).toHaveBeenCalledWith('已置顶')
    w.unmount()
  })

  it('handleToggleSpecial 应调用 toggleSpecial', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleToggleSpecial: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleToggleSpecial({ contentId: '1', isSpecial: 0 })
    expect(mockToggleSpecial).toHaveBeenCalledWith('1', true)
    expect(ElMessage.success).toHaveBeenCalledWith('已加精')
    w.unmount()
  })

  it('handleFold 应调用 foldContent', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleFold: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleFold({ contentId: '1' })
    expect(mockFoldContent).toHaveBeenCalledWith('1', '违规内容')
    expect(ElMessage.success).toHaveBeenCalledWith('已折叠')
    w.unmount()
  })
})

// ============ comments.vue 测试 ============
describe('Content > comments.vue 测试', () => {
  it('应成功挂载', async () => {
    const mod = await import('./comments.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('stateType 应返回正确的 tag 类型', async () => {
    const mod = await import('./comments.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateType: (s: number) => string }
    expect(vm.stateType(0)).toBe('success')
    expect(vm.stateType(3)).toBe('danger')
    w.unmount()
  })

  it('stateText 应返回正确的状态文本', async () => {
    const mod = await import('./comments.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { stateText: (s: number) => string }
    expect(vm.stateText(0)).toBe('正常')
    expect(vm.stateText(3)).toBe('已下架')
    w.unmount()
  })

  it('handleUpdateState 应调用 updateCommentState', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./comments.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleUpdateState: (row: Record<string, unknown>, state: number) => Promise<void> }
    await vm.handleUpdateState({ commentId: '1' }, 3)
    expect(mockUpdateCommentState).toHaveBeenCalledWith('1', 3)
    expect(ElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleDelete 应调用 deleteComment', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./comments.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleDelete: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleDelete({ commentId: '1' })
    expect(mockDeleteComment).toHaveBeenCalledWith('1')
    expect(ElMessage.success).toHaveBeenCalledWith('已删除')
    w.unmount()
  })
})

// ============ sensitive-words.vue 测试 ============
describe('Content > sensitive-words.vue 测试', () => {
  it('应成功挂载并加载数据', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetSensitiveWords).toHaveBeenCalled()
    w.unmount()
  })

  it('loadData 失败应显示错误', async () => {
    const { ElMessage } = await import('element-plus')
    mockGetSensitiveWords.mockRejectedValueOnce(new Error('network'))
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载失败')
    w.unmount()
  })

  it('categoryLabel 应返回正确的分类标签', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { categoryLabel: (cat: string) => string }
    expect(vm.categoryLabel('political')).toBe('政治')
    expect(vm.categoryLabel('adult')).toBe('色情')
    expect(vm.categoryLabel('unknown')).toBe('其他')
    w.unmount()
  })

  it('categoryTagType 应返回正确的 tag 类型', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { categoryTagType: (cat: string) => string }
    expect(vm.categoryTagType('political')).toBe('danger')
    expect(vm.categoryTagType('spam')).toBe('info')
    expect(vm.categoryTagType('unknown')).toBe('primary')
    w.unmount()
  })

  it('showAddDialog 应打开新增对话框', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { showAddDialog: () => void; dialogVisible: boolean; editingId: string }
    vm.showAddDialog()
    await w.vm.$nextTick()
    expect(vm.dialogVisible).toBe(true)
    expect(vm.editingId).toBe('')
    w.unmount()
  })

  it('handleSubmit 新增应调用 addSensitiveWord', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSubmit: () => Promise<void>
      form: { word: string; category: string; state: number }
      editingId: string
    }
    vm.form.word = '测试词'
    vm.form.category = 'spam'
    vm.editingId = ''
    await vm.handleSubmit()
    expect(mockAddSensitiveWord).toHaveBeenCalled()
    expect(ElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleSubmit 编辑应调用 updateSensitiveWord', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSubmit: () => Promise<void>
      form: { word: string; category: string; state: number }
      editingId: string
    }
    vm.form.word = '编辑词'
    vm.editingId = 'edit-1'
    await vm.handleSubmit()
    expect(mockUpdateSensitiveWord).toHaveBeenCalledWith('edit-1', expect.objectContaining({ word: '编辑词' }))
    expect(ElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleSubmit 空词应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleSubmit: () => Promise<void>
      form: { word: string }
    }
    vm.form.word = '   '
    await vm.handleSubmit()
    expect(ElMessage.warning).toHaveBeenCalledWith('敏感词不能为空')
    expect(mockAddSensitiveWord).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleToggleState 应调用 updateSensitiveWord', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleToggleState: (row: { id: string }, state: number) => Promise<void> }
    await vm.handleToggleState({ id: '1' }, 1)
    expect(mockUpdateSensitiveWord).toHaveBeenCalledWith('1', { state: 1 })
    expect(ElMessage.success).toHaveBeenCalledWith('操作成功')
    w.unmount()
  })

  it('handleDelete 应调用 deleteSensitiveWord', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleDelete: (row: { id: string }) => Promise<void> }
    await vm.handleDelete({ id: '1' })
    expect(mockDeleteSensitiveWord).toHaveBeenCalledWith('1')
    expect(ElMessage.success).toHaveBeenCalledWith('已删除')
    w.unmount()
  })

  it('showBatchDialog 应打开批量导入对话框', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { showBatchDialog: () => void; batchDialogVisible: boolean }
    vm.showBatchDialog()
    await w.vm.$nextTick()
    expect(vm.batchDialogVisible).toBe(true)
    w.unmount()
  })

  it('handleBatchSubmit 应调用 batchImportSensitiveWords', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleBatchSubmit: () => Promise<void>
      batchForm: { category: string; wordsText: string }
      batchDialogVisible: boolean
    }
    vm.batchForm.category = 'spam'
    vm.batchForm.wordsText = '词1\n词2\n词3'
    await vm.handleBatchSubmit()
    expect(mockBatchImportSensitiveWords).toHaveBeenCalledWith({ words: ['词1', '词2', '词3'], category: 'spam' })
    expect(ElMessage.success).toHaveBeenCalled()
    expect(vm.batchDialogVisible).toBe(false)
    w.unmount()
  })

  it('handleBatchSubmit 空列表应警告', async () => {
    const { ElMessage } = await import('element-plus')
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as {
      handleBatchSubmit: () => Promise<void>
      batchForm: { category: string; wordsText: string }
    }
    vm.batchForm.wordsText = '\n  \n'
    await vm.handleBatchSubmit()
    expect(ElMessage.warning).toHaveBeenCalledWith('请输入至少一个敏感词')
    expect(mockBatchImportSensitiveWords).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleSearch 应重置页码并重新加载', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    mockGetSensitiveWords.mockClear()
    const vm = w.vm as unknown as { handleSearch: () => void; page: number }
    vm.page = 3
    vm.handleSearch()
    await flushPromises()
    expect(vm.page).toBe(1)
    expect(mockGetSensitiveWords).toHaveBeenCalled()
    w.unmount()
  })

  it('handleSizeChange 应重置页码并重新加载', async () => {
    const mod = await import('./sensitive-words.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    mockGetSensitiveWords.mockClear()
    const vm = w.vm as unknown as { handleSizeChange: () => void; page: number }
    vm.page = 5
    vm.handleSizeChange()
    await flushPromises()
    expect(vm.page).toBe(1)
    expect(mockGetSensitiveWords).toHaveBeenCalled()
    w.unmount()
  })
})

// ============ plates.vue 和 reports.vue 基础测试 ============
describe('Content > plates.vue 测试', () => {
  it('应成功挂载', async () => {
    const mod = await import('./plates.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })
})

describe('Content > reports.vue 测试', () => {
  it('应成功挂载', async () => {
    const mod = await import('./reports.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })
})

describe('Content > review.vue 测试', () => {
  it('应成功挂载', async () => {
    const mod = await import('./review.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })
})
