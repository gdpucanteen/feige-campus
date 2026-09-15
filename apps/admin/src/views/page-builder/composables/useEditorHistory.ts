import { ref, computed, nextTick, onUnmounted, type Ref } from 'vue'
import type { BlockData } from '@/api'
import type { PageSettings } from '@feige/page-renderer-schema'

/**
 * 编辑器撤销/重做 composable
 * 从 editor.vue 提取，管理 blocks 历史栈
 * A7修复: 历史栈持久化到 sessionStorage，页面刷新后不丢失
 * P0修复: 历史栈 key 包含 pageId，避免跨页面污染；
 *         initHistory 不从 sessionStorage 恢复，防止旧快照覆盖服务端最新数据；
 *         clearPersistedHistory 在保存/发布后调用
 * BUG-4修复: pushHistory 与栈顶快照去重，杜绝"立即 push + 防抖 push"产生两条相同快照
 * BUG-8修复: storageKey 改为 computed 并支持 getter 入参，新建页面保存获得真实 id 后持久化立即生效
 */
const HISTORY_STORAGE_PREFIX = 'pb-editor-history-'
const MAX_HISTORY = 50

export function useEditorHistory(
  blocks: Ref<BlockData[]>,
  pageId?: string | (() => string | undefined),
  pageSettings?: Ref<PageSettings>,
) {
  const history = ref<BlockData[][]>([[]])
  const historyIndex = ref(0)
  const isRestoring = ref(false)
  const settingsHistory: Array<PageSettings | undefined> = [cloneSettings(pageSettings?.value)]

  function cloneSettings(settings: PageSettings | undefined): PageSettings | undefined {
    return settings ? JSON.parse(JSON.stringify(settings)) as PageSettings : undefined
  }

  // BUG-8修复: storageKey 跟随 pageId 变化（传入响应式 getter），不再在 setup 时固化为空串
  const pageIdGetter = typeof pageId === 'function' ? pageId : () => pageId
  const storageKey = computed(() => {
    const id = pageIdGetter()
    return id ? `${HISTORY_STORAGE_PREFIX}${id}` : ''
  })

  /** P0修复: 持久化历史到 sessionStorage（key 含 pageId） */
  const persistHistory = () => {
    if (!storageKey.value) return
    try {
      sessionStorage.setItem(storageKey.value, JSON.stringify({
        history: history.value,
        historyIndex: historyIndex.value,
        settingsHistory,
      }))
    } catch {
      // sessionStorage 可能超出限制，忽略
    }
  }

  /** P0修复: 清除持久化的历史（保存/发布后调用） */
  const clearPersistedHistory = () => {
    if (!storageKey.value) return
    sessionStorage.removeItem(storageKey.value)
  }

  const pushHistory = () => {
    if (isRestoring.value) return
    const snapshot = JSON.stringify(blocks.value)
    const settingsSnapshot = cloneSettings(pageSettings?.value)
    // BUG-4修复: 与栈顶快照相同则不推入，避免同一状态产生两条历史（撤销一次"无效"）
    const top = history.value[historyIndex.value]
    const topSettings = settingsHistory[historyIndex.value]
    if (top && JSON.stringify(top) === snapshot && JSON.stringify(topSettings) === JSON.stringify(settingsSnapshot)) return
    history.value = history.value.slice(0, historyIndex.value + 1)
    settingsHistory.splice(historyIndex.value + 1)
    history.value.push(JSON.parse(snapshot) as BlockData[])
    settingsHistory.push(settingsSnapshot)
    historyIndex.value = history.value.length - 1
    if (history.value.length > MAX_HISTORY) {
      history.value.shift()
      settingsHistory.shift()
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
    if (pageSettings) {
      pageSettings.value = cloneSettings(settingsHistory[historyIndex.value]) || {}
    }
    nextTick(() => { isRestoring.value = false })
  }

  const redo = () => {
    if (historyIndex.value >= history.value.length - 1) return
    historyIndex.value++
    isRestoring.value = true
    const snapshot = JSON.parse(JSON.stringify(history.value[historyIndex.value]))
    blocks.value.splice(0, blocks.value.length, ...snapshot)
    if (pageSettings) {
      pageSettings.value = cloneSettings(settingsHistory[historyIndex.value]) || {}
    }
    nextTick(() => { isRestoring.value = false })
  }

  /**
   * 初始化历史（加载页面后调用）
   * P0修复: 不从 sessionStorage 恢复历史，防止旧快照覆盖服务端最新数据
   * 每次加载页面都用服务端返回的 blocks 作为初始快照
   */
  const initHistory = (initialBlocks: BlockData[], initialSettings = pageSettings?.value) => {
    // P0修复: 不再从 sessionStorage 恢复历史，避免旧快照覆盖服务端最新数据
    // 用服务端返回的 blocks 初始化历史栈
    history.value = [JSON.parse(JSON.stringify(initialBlocks))]
    settingsHistory.splice(0, settingsHistory.length, cloneSettings(initialSettings))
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
