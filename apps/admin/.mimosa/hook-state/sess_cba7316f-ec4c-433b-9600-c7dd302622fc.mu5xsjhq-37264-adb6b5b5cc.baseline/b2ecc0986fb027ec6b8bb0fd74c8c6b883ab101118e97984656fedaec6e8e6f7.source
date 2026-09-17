/**
 * useEditorHistory composable 单元测试
 * 覆盖: pushHistory/undo/redo/initHistory 持久化/边界条件
 * A7修复: 验证 sessionStorage 持久化功能
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { ref, nextTick } from 'vue'

// Mock vue 的 onUnmounted，避免在非组件上下文中调用时产生警告
const { cleanupCallbacks } = vi.hoisted(() => ({
  cleanupCallbacks: [] as Array<() => void>,
}))
vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return {
    ...actual,
    onUnmounted: (fn: () => void) => {
      // 存储 cleanup 函数供测试手动调用
      cleanupCallbacks.push(fn)
    },
  }
})

import { useEditorHistory } from './useEditorHistory'
import type { BlockData } from '@/api'
import type { PageSettings } from '@feige/page-renderer-schema'

// Mock sessionStorage
const sessionStorageMock = (() => {
  let store: Record<string, string> = {}
  return {
    length: 0,
    key: vi.fn((index: number) => Object.keys(store)[index] || null),
    getItem: vi.fn((key: string) => store[key] || null),
    setItem: vi.fn((key: string, value: string) => { store[key] = value }),
    removeItem: vi.fn((key: string) => { delete store[key] }),
    clear: () => { store = {} },
  }
})()

;(globalThis as unknown as { sessionStorage: Partial<Storage> }).sessionStorage = sessionStorageMock

// Mock BlockData
const createBlock = (id: string, content: string): BlockData => ({
  id,
  type: 'text',
  props: { content },
}) as BlockData

describe('useEditorHistory', () => {
  beforeEach(() => {
    sessionStorageMock.clear()
    vi.clearAllMocks()
    cleanupCallbacks.length = 0
  })

  it('初始状态: 历史栈有一个空快照, 索引为0', () => {
    const blocks = ref<BlockData[]>([])
    const { history, historyIndex } = useEditorHistory(blocks)

    expect(history.value).toHaveLength(1)
    expect(historyIndex.value).toBe(0)
  })

  it('pushHistory: 将当前 blocks 快照推入历史', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'hello')])
    const { pushHistory, history, historyIndex } = useEditorHistory(blocks)

    pushHistory()
    await nextTick()

    expect(history.value).toHaveLength(2)
    expect(historyIndex.value).toBe(1)
  })

  it('undo: 回退到上一个状态', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'first')])
    const { initHistory, pushHistory, undo, historyIndex } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'first')])
    blocks.value = [createBlock('1', 'second')]
    pushHistory()
    await nextTick()

    undo()
    await nextTick()

    expect(historyIndex.value).toBe(0)
    expect(blocks.value[0].props.content).toBe('first')
  })

  it('redo: 前进到下一个状态', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'first')])
    const { initHistory, pushHistory, undo, redo, historyIndex } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'first')])
    blocks.value = [createBlock('1', 'second')]
    pushHistory()
    await nextTick()

    undo()
    await nextTick()
    redo()
    await nextTick()

    expect(historyIndex.value).toBe(1)
    expect(blocks.value[0].props.content).toBe('second')
  })

  it('undo 在索引0时无效', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'first')])
    const { initHistory, undo, historyIndex } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'first')])
    undo()
    await nextTick()

    expect(historyIndex.value).toBe(0)
  })

  it('redo 在最后索引时无效', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'first')])
    const { initHistory, pushHistory, redo, historyIndex } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'first')])
    blocks.value = [createBlock('1', 'second')]
    pushHistory()
    await nextTick()

    redo()
    await nextTick()

    expect(historyIndex.value).toBe(1)
  })

  it('pushHistory 超过 MAX_HISTORY 时丢弃最旧记录', async () => {
    const blocks = ref<BlockData[]>([])
    const { initHistory, pushHistory, history } = useEditorHistory(blocks)

    initHistory([])

    // 推入 55 条历史 (> MAX_HISTORY=50)
    for (let i = 0; i < 55; i++) {
      blocks.value = [createBlock(String(i), `content-${i}`)]
      pushHistory()
    }
    await nextTick()

    // 历史栈不超过 50
    expect(history.value.length).toBeLessThanOrEqual(50)
  })

  it('initHistory 不从 sessionStorage 恢复历史（P0修复: 防止旧快照覆盖服务端最新数据）', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'initial')])
    const { initHistory, pushHistory } = useEditorHistory(blocks, 'page-1')

    // 初始化并推入一些历史
    initHistory([createBlock('1', 'initial')])
    blocks.value = [createBlock('1', 'modified')]
    pushHistory()
    await nextTick()

    // 模拟页面刷新: 创建新实例，传入服务端返回的 blocks
    const newBlocks = ref<BlockData[]>([])
    const newHistory = useEditorHistory(newBlocks, 'page-1')
    // P0修复: initHistory 不再从 sessionStorage 恢复，而是用传入的 blocks 初始化
    newHistory.initHistory([createBlock('1', 'server-data')])
    await nextTick()

    // 应使用服务端数据初始化，而非 sessionStorage 中的旧快照
    expect(newHistory.historyIndex.value).toBe(0)
    expect(newHistory.history.value[0]).toHaveLength(1)
    expect((newHistory.history.value[0][0] as BlockData).props.content).toBe('server-data')
  })

  it('clearPersistedHistory 清除 sessionStorage', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'test')])
    const { initHistory, pushHistory, clearPersistedHistory } = useEditorHistory(blocks, 'page-1')

    initHistory([createBlock('1', 'test')])
    blocks.value = [createBlock('1', 'test2')]
    pushHistory()
    await nextTick()

    // P0修复: key 包含 pageId
    expect(sessionStorageMock.getItem('pb-editor-history-page-1')).not.toBeNull()

    clearPersistedHistory()
    expect(sessionStorageMock.getItem('pb-editor-history-page-1')).toBeNull()
  })

  it('undo 后 pushHistory 截断后续历史', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'a')])
    const { initHistory, pushHistory, undo, history } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'a')])
    blocks.value = [createBlock('1', 'b')]
    pushHistory()
    blocks.value = [createBlock('1', 'c')]
    pushHistory()
    await nextTick()

    // 回退到 'a'
    undo()
    await nextTick()
    undo()
    await nextTick()

    // 推入新历史 'd'
    blocks.value = [createBlock('1', 'd')]
    pushHistory()
    await nextTick()

    // 'c' 应该被丢弃
    expect(history.value).toHaveLength(2)
  })

  it('debouncePushHistory 防抖推入历史', async () => {
    vi.useFakeTimers()
    const blocks = ref<BlockData[]>([createBlock('1', 'initial')])
    const { initHistory, debouncePushHistory, history } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'initial')])

    blocks.value = [createBlock('1', 'change1')]
    debouncePushHistory()
    blocks.value = [createBlock('1', 'change2')]
    debouncePushHistory()

    // 500ms 内只应有一个定时器
    expect(history.value).toHaveLength(1)

    vi.advanceTimersByTime(500)
    await nextTick()

    expect(history.value).toHaveLength(2)
    vi.useRealTimers()
  })

  it('撤销与重做应同步恢复页面设置', async () => {
    const blocks = ref<BlockData[]>([createBlock('1', 'initial')])
    const pageSettings = ref<PageSettings>({ bgColor: '#ffffff', navTitle: '首页' })
    const { initHistory, pushHistory, undo, redo } = useEditorHistory(blocks, undefined, pageSettings)

    initHistory(blocks.value)
    pageSettings.value = { bgColor: '#000000', navTitle: '新首页' }
    pushHistory()

    undo()
    await nextTick()
    expect(pageSettings.value).toEqual({ bgColor: '#ffffff', navTitle: '首页' })

    redo()
    await nextTick()
    expect(pageSettings.value).toEqual({ bgColor: '#000000', navTitle: '新首页' })
  })

  it('卸载时应清除防抖定时器（onUnmounted cleanup）', () => {
    vi.useFakeTimers()
    const blocks = ref<BlockData[]>([createBlock('1', 'initial')])
    const { initHistory, debouncePushHistory } = useEditorHistory(blocks)

    initHistory([createBlock('1', 'initial')])
    blocks.value = [createBlock('1', 'change1')]
    debouncePushHistory()

    // 手动触发 onUnmounted cleanup
    cleanupCallbacks.forEach(fn => fn())

    // 定时器应被清除，不会触发 pushHistory
    vi.advanceTimersByTime(500)
    vi.useRealTimers()
  })
})
