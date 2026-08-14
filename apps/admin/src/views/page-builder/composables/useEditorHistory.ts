import { ref, nextTick, onUnmounted, type Ref } from 'vue'
import type { BlockData } from '@/api'

/**
 * 编辑器撤销/重做 composable
 * 从 editor.vue 提取，管理 blocks 历史栈
 * A7修复: 历史栈持久化到 sessionStorage，页面刷新后不丢失
 */
const HISTORY_STORAGE_KEY = 'pb-editor-history'
const MAX_HISTORY = 50

export function useEditorHistory(blocks: Ref<BlockData[]>) {
  const history = ref<BlockData[][]>([[]])
  const historyIndex = ref(0)
  const isRestoring = ref(false)

  /** A7修复: 持久化历史到 sessionStorage */
  const persistHistory = () => {
    try {
      sessionStorage.setItem(HISTORY_STORAGE_KEY, JSON.stringify({
        history: history.value,
        historyIndex: historyIndex.value,
      }))
    } catch {
      // sessionStorage 可能超出限制，忽略
    }
  }

  /** A7修复: 从 sessionStorage 恢复历史 */
  const restoreHistory = (): boolean => {
    try {
      const saved = sessionStorage.getItem(HISTORY_STORAGE_KEY)
      if (saved) {
        const data = JSON.parse(saved)
        if (data.history && Array.isArray(data.history) && data.history.length > 0) {
          history.value = data.history
          historyIndex.value = data.historyIndex || 0
          return true
        }
      }
    } catch {
      // 数据损坏，清除
      sessionStorage.removeItem(HISTORY_STORAGE_KEY)
    }
    return false
  }

  /** A7修复: 清除持久化的历史（保存/发布后调用） */
  const clearPersistedHistory = () => {
    sessionStorage.removeItem(HISTORY_STORAGE_KEY)
  }

  const pushHistory = () => {
    if (isRestoring.value) return
    const snapshot = JSON.parse(JSON.stringify(blocks.value))
    history.value = history.value.slice(0, historyIndex.value + 1)
    history.value.push(snapshot)
    historyIndex.value = history.value.length - 1
    if (history.value.length > MAX_HISTORY) {
      history.value.shift()
      historyIndex.value--
    }
    persistHistory()
  }

  const undo = () => {
    if (historyIndex.value <= 0) return
    historyIndex.value--
    isRestoring.value = true
    const snapshot = JSON.parse(JSON.stringify(history.value[historyIndex.value]))
    blocks.value.splice(0, blocks.value.length, ...snapshot)
    nextTick(() => { isRestoring.value = false })
  }

  const redo = () => {
    if (historyIndex.value >= history.value.length - 1) return
    historyIndex.value++
    isRestoring.value = true
    const snapshot = JSON.parse(JSON.stringify(history.value[historyIndex.value]))
    blocks.value.splice(0, blocks.value.length, ...snapshot)
    nextTick(() => { isRestoring.value = false })
  }

  /** 初始化历史（加载页面后调用） */
  const initHistory = (initialBlocks: BlockData[]) => {
    // A7修复: 优先从 sessionStorage 恢复历史，实现刷新后不丢失
    if (restoreHistory()) {
      const snapshot = history.value[historyIndex.value]
      if (snapshot) {
        isRestoring.value = true
        blocks.value.splice(0, blocks.value.length, ...JSON.parse(JSON.stringify(snapshot)))
        nextTick(() => { isRestoring.value = false })
      }
      return
    }
    history.value = [JSON.parse(JSON.stringify(initialBlocks))]
    historyIndex.value = 0
    persistHistory()
  }

  /** 防抖推入历史 */
  let historyTimer: ReturnType<typeof setTimeout> | null = null
  const debouncePushHistory = () => {
    if (isRestoring.value) return
    if (historyTimer) clearTimeout(historyTimer)
    historyTimer = setTimeout(pushHistory, 500)
  }

  // 修复: 组件卸载时清除防抖定时器，防止回调在卸载后操作已销毁的响应式状态
  onUnmounted(() => {
    if (historyTimer) { clearTimeout(historyTimer); historyTimer = null }
  })

  return {
    history,
    historyIndex,
    isRestoring,
    pushHistory,
    undo,
    redo,
    initHistory,
    debouncePushHistory,
    clearPersistedHistory,
  }
}
