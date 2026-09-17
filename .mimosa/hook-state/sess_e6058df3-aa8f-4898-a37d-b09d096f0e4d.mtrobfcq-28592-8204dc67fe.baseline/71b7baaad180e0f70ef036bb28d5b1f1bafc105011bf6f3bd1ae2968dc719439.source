/**
 * hot-posts.vue 热帖库管理视图测试
 * 覆盖: 加载成功/失败、空态渲染、移出热帖（确认/取消/失败）全流程
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockGetHotPostLibrary = vi.fn()
const mockSetHotPostActive = vi.fn()
const mockConfirm = vi.fn()
const mockSuccess = vi.fn()
const mockError = vi.fn()

vi.mock('@/api', () => ({
  adminApi: {
    getHotPostLibrary: (...args: unknown[]) => mockGetHotPostLibrary(...args),
    setHotPostActive: (...args: unknown[]) => mockSetHotPostActive(...args),
  },
}))
vi.mock('element-plus', () => ({
  ElMessage: { success: (...a: unknown[]) => mockSuccess(...a), error: (...a: unknown[]) => mockError(...a), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: (...a: unknown[]) => mockConfirm(...a) },
}))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => new Proxy({}, { get: () => ({ render: () => null }) }))

beforeEach(() => {
  vi.clearAllMocks()
  mockConfirm.mockResolvedValue('confirm')
  mockSetHotPostActive.mockResolvedValue({})
})

const sampleRows = [
  { id: '1', title: '优质帖子A', contentId: 'c001', weight: 3, upNum: 120, createTime: '2026-09-01 10:00:00' },
  { id: '2', title: '', contentId: 'c002', weight: 1, upNum: 20, createTime: '2026-09-02 11:00:00' },
]

describe('hot-posts.vue 热帖库管理', () => {
  it('应成功加载并渲染热帖列表', async () => {
    mockGetHotPostLibrary.mockResolvedValue(sampleRows)
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockGetHotPostLibrary).toHaveBeenCalledTimes(1)
    const vm = w.vm as unknown as { tableData: Record<string, unknown>[] }
    expect(vm.tableData).toHaveLength(2)
    expect(vm.tableData[0].title).toBe('优质帖子A')
    // 模板对缺省标题展示占位文案（stub row 无 title 字段时走 fallback 分支）
    expect(w.text()).toContain('帖子已删除')
    w.unmount()
  })

  it('加载失败时应提示错误且不崩溃', async () => {
    mockGetHotPostLibrary.mockRejectedValue(new Error('network'))
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(mockError).toHaveBeenCalled()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('列表为空时应渲染空态', async () => {
    mockGetHotPostLibrary.mockResolvedValue([])
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { tableData: unknown[]; loading: boolean }
    expect(vm.tableData).toHaveLength(0)
    expect(vm.loading).toBe(false)
    expect(w.find('.el-empty').exists()).toBe(true)
    w.unmount()
  })

  it('加载中 loading 状态应先置真后置假', async () => {
    let resolveFn!: (v: unknown) => void
    mockGetHotPostLibrary.mockImplementation(() => new Promise((r) => { resolveFn = r }))
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    expect(w.vm.loading).toBe(true)
    resolveFn(sampleRows)
    await flushPromises()
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleRemove 确认后应调用 setHotPostActive 并刷新列表', async () => {
    mockGetHotPostLibrary.mockResolvedValue(sampleRows)
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleRemove: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleRemove({ id: '1' })
    expect(mockConfirm).toHaveBeenCalled()
    expect(mockSetHotPostActive).toHaveBeenCalledWith('1', false)
    expect(mockSuccess).toHaveBeenCalled()
    expect(mockGetHotPostLibrary).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  it('handleRemove 用户取消时不应调用接口', async () => {
    mockConfirm.mockRejectedValue('cancel')
    mockGetHotPostLibrary.mockResolvedValue(sampleRows)
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleRemove: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleRemove({ id: '2' })
    expect(mockSetHotPostActive).not.toHaveBeenCalled()
    expect(mockError).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleRemove 接口失败时应提示操作失败', async () => {
    mockConfirm.mockResolvedValue('confirm')
    mockSetHotPostActive.mockRejectedValue(new Error('server'))
    mockGetHotPostLibrary.mockResolvedValue(sampleRows)
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleRemove: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleRemove({ id: '1' })
    expect(mockSetHotPostActive).toHaveBeenCalled()
    expect(mockError).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })

  it('handleRemove 非 cancel 异常也应提示失败', async () => {
    mockConfirm.mockRejectedValue(new Error('unexpected'))
    mockGetHotPostLibrary.mockResolvedValue(sampleRows)
    const mod = await import('./hot-posts.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const vm = w.vm as unknown as { handleRemove: (row: Record<string, unknown>) => Promise<void> }
    await vm.handleRemove({ id: '1' })
    expect(mockSetHotPostActive).not.toHaveBeenCalled()
    expect(mockError).toHaveBeenCalledWith('操作失败')
    w.unmount()
  })
})
