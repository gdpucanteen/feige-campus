import { ref, nextTick, type Ref } from 'vue'
import type { BlockData } from '@/api'

/**
 * 编辑器撤销/重做 composable
 * 从 editor.vue 提取，管理 blocks 历史栈
 */
export function useEditorHistory(blocks: Ref<BlockData[]>) {
  const history = ref<BlockData[][]>([[]])
  const historyIndex = ref(0)
  const isRestoring = ref(false)

  const pushHistory = () => {
    if (isRestoring.value) return
    const snapshot = JSON.parse(JSON.stringify(blocks.value))
    history.value = history.value.slice(0, historyIndex.value + 1)
    history.value.push(snapshot)
    historyIndex.value = history.value.length - 1
    if (history.value.length > 50) {
      history.value.shift()
      historyIndex.value--
    }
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
    history.value = [JSON.parse(JSON.stringify(initialBlocks))]
    historyIndex.value = 0
  }

  /** 防抖推入历史 */
  let historyTimer: ReturnType<typeof setTimeout> | null = null
  const debouncePushHistory = () => {
    if (isRestoring.value) return
    if (historyTimer) clearTimeout(historyTimer)
    historyTimer = setTimeout(pushHistory, 500)
  }

  return {
    history,
    historyIndex,
    isRestoring,
    pushHistory,
    undo,
    redo,
    initHistory,
    debouncePushHistory,
  }
}
