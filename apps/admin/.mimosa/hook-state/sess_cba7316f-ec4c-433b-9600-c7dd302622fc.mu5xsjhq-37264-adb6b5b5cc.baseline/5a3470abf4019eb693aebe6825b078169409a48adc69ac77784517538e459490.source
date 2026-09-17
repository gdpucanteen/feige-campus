/**
 * content/index.vue 覆盖补齐测试
 * 覆盖: 折叠(成功/取消/失败)、状态切换(下架/恢复/失败)、加精/置顶(两种方向)、
 *       加入热帖库(成功/取消/错误消息)、fetchContents 空响应、状态文案/样式兜底
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockGetContents = vi.fn()
const mockUpdateContentState = vi.fn()
const mockFoldContent = vi.fn()
const mockToggleTop = vi.fn()
const mockToggleSpecial = vi.fn()
const mockAddHotPost = vi.fn()
vi.mock('@/api', () => ({
  adminApi: {
    getContents: mockGetContents,
    updateContentState: mockUpdateContentState,
    foldContent: mockFoldContent,
    toggleTop: mockToggleTop,
    toggleSpecial: mockToggleSpecial,
    addHotPost: mockAddHotPost,
  },
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { prompt: vi.fn(), confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

type IndexVm = {
  handleFold: (row: Record<string, unknown>) => Promise<void>
  handleState: (row: Record<string, unknown>, state: number) => Promise<void>
  handleAddHotPost: (row: Record<string, unknown>) => Promise<void>
  handleToggleTop: (row: Record<string, unknown>) => Promise<void>
  handleToggleSpecial: (row: Record<string, unknown>) => Promise<void>
  fetchContents: (params: { page: number; pageSize: number }) => Promise<{ list: unknown[]; total: number }>
  stateText: (s: number) => string
  stateType: (s: number) => string
}

async function mountIndex() {
  const mod = await import('./index.vue')
  const w = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return w
}

describe('content/index.vue 覆盖补齐', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetContents.mockResolvedValue({ list: [{ contentId: '1', title: 'post', contentState: 0 }], total: 1 })
    mockUpdateContentState.mockResolvedValue({})
    mockFoldContent.mockResolvedValue({})
    mockToggleTop.mockResolvedValue({})
    mockToggleSpecial.mockResolvedValue({})
    mockAddHotPost.mockResolvedValue({})
    mockElMessageBox.prompt.mockResolvedValue({ value: '违规内容' })
    mockElMessageBox.confirm.mockResolvedValue('confirm')
  })

  it('handleFold 成功应提交折叠原因并刷新', async () => {
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleFold({ contentId: 'c1' })
    expect(mockElMessageBox.prompt).toHaveBeenCalled()
    expect(mockFoldContent).toHaveBeenCalledWith('c1', '违规内容')
    expect(mockElMessage.success).toHaveBeenCalledWith('已折叠')
    w.unmount()
  })

  it('handleFold 取消不应提示错误', async () => {
    mockElMessageBox.prompt.mockRejectedValue('cancel')
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleFold({ contentId: 'c1' })
    expect(mockFoldContent).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleFold 非取消异常应提示操作失败', async () => {
    mockElMessageBox.prompt.mockRejectedValue(new Error('boom'))
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleFold({ contentId: 'c1' })
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleState 下架与恢复均调用接口并提示成功', async () => {
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleState({ contentId: 'c1' }, 3)
    expect(mockUpdateContentState).toHaveBeenCalledWith('c1', 3)
    await vm.handleState({ contentId: 'c1' }, 0)
    expect(mockUpdateContentState).toHaveBeenCalledWith('c1', 0)
    expect(mockElMessage.success).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  it('handleState 失败应提示操作失败', async () => {
    mockUpdateContentState.mockRejectedValueOnce(new Error('server'))
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleState({ contentId: 'c1' }, 3)
    expect(mockElMessage.error).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleAddHotPost 成功应按输入权重加入热帖库', async () => {
    mockElMessageBox.prompt.mockResolvedValue({ value: '50' })
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleAddHotPost({ contentId: 'c1' })
    expect(mockAddHotPost).toHaveBeenCalledWith('c1', 50)
    expect(mockElMessage.success).toHaveBeenCalledWith('已加入热帖库')
    w.unmount()
  })

  it('handleAddHotPost 输入空值应使用默认权重1', async () => {
    mockElMessageBox.prompt.mockResolvedValue({ value: '' })
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleAddHotPost({ contentId: 'c1' })
    expect(mockAddHotPost).toHaveBeenCalledWith('c1', 1)
    w.unmount()
  })

  it('handleAddHotPost 取消不应报错', async () => {
    mockElMessageBox.prompt.mockRejectedValue('cancel')
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleAddHotPost({ contentId: 'c1' })
    expect(mockAddHotPost).not.toHaveBeenCalled()
    expect(mockElMessage.error).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleAddHotPost 非取消异常应展示错误消息', async () => {
    mockElMessageBox.prompt.mockRejectedValue(new Error('服务不可用'))
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleAddHotPost({ contentId: 'c1' })
    expect(mockElMessage.error).toHaveBeenCalledWith('服务不可用')
    w.unmount()
  })

  it('handleToggleTop 应正确转换 isTop 并调用接口', async () => {
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleToggleTop({ contentId: 'c1', isTop: 0 })
    expect(mockToggleTop).toHaveBeenCalledWith('c1', true)
    expect(mockElMessage.success).toHaveBeenCalledWith('已置顶')
    await vm.handleToggleTop({ contentId: 'c1', isTop: 1 })
    expect(mockToggleTop).toHaveBeenCalledWith('c1', false)
    expect(mockElMessage.success).toHaveBeenCalledWith('已取消置顶')
    w.unmount()
  })

  it('handleToggleSpecial 应正确转换 isSpecial 并调用接口', async () => {
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    await vm.handleToggleSpecial({ contentId: 'c1', isSpecial: 0 })
    expect(mockToggleSpecial).toHaveBeenCalledWith('c1', true)
    expect(mockElMessage.success).toHaveBeenCalledWith('已加精')
    await vm.handleToggleSpecial({ contentId: 'c1', isSpecial: 1 })
    expect(mockToggleSpecial).toHaveBeenCalledWith('c1', false)
    expect(mockElMessage.success).toHaveBeenCalledWith('已取消加精')
    w.unmount()
  })

  it('fetchContents 空响应应返回空列表', async () => {
    mockGetContents.mockResolvedValue(undefined)
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    const res = await vm.fetchContents({ page: 1, pageSize: 10 })
    expect(res).toEqual({ list: [], total: 0 })
    w.unmount()
  })

  it('stateText/stateType 未知状态应兜底', async () => {
    const w = await mountIndex()
    const vm = w.vm as unknown as IndexVm
    expect(vm.stateText(99)).toBe('未知')
    expect(vm.stateType(99)).toBe('info')
    expect(vm.stateText(0)).toBe('正常')
    expect(vm.stateType(3)).toBe('danger')
    w.unmount()
  })
})
