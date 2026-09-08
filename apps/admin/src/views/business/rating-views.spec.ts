/**
 * rating.vue 深度交互测试
 * 覆盖评分对象加载、分类加载、查看评分详情、分页、筛选等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockRatingApi = {
  objectList: vi.fn(),
  categoryList: vi.fn(),
  scoreList: vi.fn(),
}
// BUG-14修复同步: 前端改用 getCurrentSchoolId()（JWT 对齐），不再硬编码 schoolId:0
const mockGetCurrentSchoolId = vi.fn(() => 1)
vi.mock('@/api', () => ({ ratingApi: mockRatingApi, getCurrentSchoolId: mockGetCurrentSchoolId }))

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

describe('rating.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockRatingApi.objectList.mockResolvedValue({
      list: [
        { objectId: 1, objectName: '对象1', categoryName: '分类A', averageScore: 4.5, ratingCount: 10, likeCount: 5, createTime: '2026-01-01' },
        { objectId: 2, objectName: '对象2', categoryName: '分类B', averageScore: 2.5, ratingCount: 3, likeCount: 1, createTime: '2026-01-02' },
      ],
      total: 2,
    })
    mockRatingApi.categoryList.mockResolvedValue([
      { categoryId: 1, name: '分类A' },
      { categoryId: 2, name: '分类B' },
    ])
    mockRatingApi.scoreList.mockResolvedValue([
      { userId: 'u1', score: 5, comment: '很好', likeCount: 2, createTime: '2026-01-01' },
      { userId: 'u2', score: 3, comment: '一般', likeCount: 0, createTime: '2026-01-02' },
    ])
  })

  async function mountRating() {
    const mod = await import('./rating.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 数据加载 ============

  it('应成功挂载并加载分类和评分列表', async () => {
    const w = await mountRating()
    expect(mockRatingApi.categoryList).toHaveBeenCalledWith(1)
    expect(mockRatingApi.objectList).toHaveBeenCalledWith({
      schoolId: 1, categoryId: undefined, keyword: undefined, page: 1, pageSize: 20,
    })
    expect(w.vm.categories.length).toBe(2)
    expect(w.vm.tableData.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadData 失败应显示错误并清空列表', async () => {
    mockRatingApi.objectList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountRating()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.tableData.length).toBe(0)
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('loadCategories 失败应静默处理', async () => {
    mockRatingApi.categoryList.mockRejectedValueOnce(new Error('fail'))
    const w = await mountRating()
    expect(w.vm.categories.length).toBe(0)
    w.unmount()
  })

  it('loadData 返回非数组 list 应设为空数组', async () => {
    mockRatingApi.objectList.mockResolvedValueOnce({ list: null, total: 0 })
    const w = await mountRating()
    expect(w.vm.tableData.length).toBe(0)
    w.unmount()
  })

  it('loadData 返回无 total 应使用 list 长度', async () => {
    mockRatingApi.objectList.mockResolvedValueOnce({ list: [{ objectId: 1 }] })
    const w = await mountRating()
    expect(w.vm.total).toBe(1)
    w.unmount()
  })

  // ============ 筛选与分页 ============

  it('handleFilter 应重置页码并重新加载', async () => {
    const w = await mountRating()
    vi.clearAllMocks()
    mockRatingApi.objectList.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    w.vm.categoryId = 2
    w.vm.keyword = '测试'
    await w.vm.handleFilter()
    expect(w.vm.page).toBe(1)
    expect(mockRatingApi.objectList).toHaveBeenCalledWith({
      schoolId: 1, categoryId: 2, keyword: '测试', page: 1, pageSize: 20,
    })
    w.unmount()
  })

  // ============ 评分详情 ============

  it('viewScores 应设置 currentObjectId 并打开弹窗', async () => {
    const w = await mountRating()
    w.vm.viewScores({ objectId: 42, objectName: '测试' })
    expect(w.vm.currentObjectId).toBe('42')
    expect(w.vm.scoreDialogVisible).toBe(true)
    w.unmount()
  })

  it('loadScores 应加载评分列表', async () => {
    const w = await mountRating()
    vi.clearAllMocks()
    mockRatingApi.scoreList.mockResolvedValue([
      { userId: 'u1', score: 5, comment: '很好' },
    ])
    w.vm.currentObjectId = '42'
    await w.vm.loadScores()
    await flushPromises()
    expect(mockRatingApi.scoreList).toHaveBeenCalledWith(42)
    expect(w.vm.scoreList.length).toBe(1)
    expect(w.vm.scoreLoading).toBe(false)
    w.unmount()
  })

  it('loadScores 无 currentObjectId 应直接返回', async () => {
    const w = await mountRating()
    w.vm.currentObjectId = ''
    await w.vm.loadScores()
    expect(mockRatingApi.scoreList).not.toHaveBeenCalled()
    w.unmount()
  })

  it('loadScores 失败应显示错误', async () => {
    const w = await mountRating()
    vi.clearAllMocks()
    mockRatingApi.scoreList.mockRejectedValueOnce(new Error('fail'))
    w.vm.currentObjectId = '42'
    await w.vm.loadScores()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载评分详情失败')
    expect(w.vm.scoreList.length).toBe(0)
    expect(w.vm.scoreLoading).toBe(false)
    w.unmount()
  })

  it('loadScores 返回非数组应设为空数组', async () => {
    const w = await mountRating()
    vi.clearAllMocks()
    mockRatingApi.scoreList.mockResolvedValueOnce(null)
    w.vm.currentObjectId = '42'
    await w.vm.loadScores()
    await flushPromises()
    expect(w.vm.scoreList.length).toBe(0)
    w.unmount()
  })

  // ============ 工具函数 ============

  it('formatScore 应正确格式化分数', async () => {
    const w = await mountRating()
    expect(w.vm.formatScore(4.5)).toBe('4.5')
    expect(w.vm.formatScore(0)).toBe('0.0')
    expect(w.vm.formatScore('abc')).toBe('-')
    expect(w.vm.formatScore(undefined)).toBe('-')
    w.unmount()
  })

  it('scoreTagType 应返回正确的标签类型', async () => {
    const w = await mountRating()
    expect(w.vm.scoreTagType(4.5)).toBe('success')
    expect(w.vm.scoreTagType(3)).toBe('warning')
    expect(w.vm.scoreTagType(1)).toBe('danger')
    expect(w.vm.scoreTagType(0)).toBe('info')
    expect(w.vm.scoreTagType('abc')).toBe('info')
    w.unmount()
  })

  // ============ viewScores 用 id 回退 ============

  it('viewScores 应使用 id 作为回退 objectId', async () => {
    const w = await mountRating()
    w.vm.viewScores({ id: 'obj99', objectName: '测试' })
    expect(w.vm.currentObjectId).toBe('obj99')
    w.unmount()
  })

  it('viewScores 无 objectId 和 id 应设为空字符串', async () => {
    const w = await mountRating()
    w.vm.viewScores({ objectName: '测试' })
    expect(w.vm.currentObjectId).toBe('')
    w.unmount()
  })
})
