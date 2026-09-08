import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getComponentByType, createDefaultBlock,
} from '../registry'
import { pageBuilderApi, miniAppApi } from '@/api'
import type { BlockData } from '@/api'
import BlockRenderers from '../block-renderers.vue'
import { useEditorHistory } from './useEditorHistory'
import { useI18n } from 'vue-i18n'
import { parsePageSchema } from '@feige/page-renderer-schema'

/** 页面装修详情数据 — 对齐后端 PageTemplate 实体 */
interface PageBuilderDetail {
  id?: string
  pageName: string
  pageKey: string
  pageType: number
  status: number
  schema?: string
  schoolId?: number
  version?: number
  draftVersionId?: string
  publishedVersionId?: string
}

type EditorState = 'clean' | 'dirty' | 'saving' | 'save_failed' | 'conflict' | 'publishing' | 'publish_failed' | 'published'

/**
 * 页面搭建编辑器核心 composable
 * 从 editor.vue 提取，集中管理编辑器状态、区块操作、持久化与发布逻辑。
 */
export function usePageEditor() {
  const { t } = useI18n()
  const route = useRoute()
  const router = useRouter()

  // ============ 状态 ============
  const blocks = ref<BlockData[]>([])
  const selectedBlockId = ref<string | null>(null)
  const saving = ref(false)
  const publishing = ref(false)
  const applyingMini = ref(false)
  const applyingH5 = ref(false)
  const hasUnsavedChanges = ref(false)
  const previewVisible = ref(false)
  const showTemplates = ref(false)
  const dragType = ref('')
  const isDragOver = ref(false)
  const autoSaved = ref(false)
  const editorState = ref<EditorState>('clean')
  const lastError = ref('')
  const versions = ref<import('@/api/types').PageTemplateRevision[]>([])
  const versionsLoading = ref(false)
  const versionHistoryVisible = ref(false)
  const pageBgColor = ref('#f0f2f5')

  const deviceType = ref<'mobile' | 'tablet'>('mobile')
  const zoom = ref(1)

  const pageInfo = reactive({
    id: route.params.id as string || '',
    pageName: '',
    pageKey: '',
    pageType: 0,
    status: 0,
    version: 0,
    draftVersionId: '',
    publishedVersionId: '',
  })
  // BUG-1修复: 新建页面时消费 route query（decoration.vue 透传 ?pageType=mini&pageKey=xxx）。
  // 原先 query 被完全忽略，新页面保存时 pageType 恒为 0，导致"前端装修"列表（按 pageType=2 过滤）
  // 永远看不到刚创建的页面，预设页 isPageExists 判断也随之失真。
  if (!pageInfo.id) {
    const q = (route.query ?? {}) as Record<string, unknown>
    if (typeof q.pageType === 'string' && q.pageType) {
      pageInfo.pageType = q.pageType === 'mini' ? 2 : Number(q.pageType) || 0
    }
    if (typeof q.pageKey === 'string' && q.pageKey) {
      pageInfo.pageKey = q.pageKey
    }
  }
  // Server responses update pageInfo as part of a successful save/publish. The
  // deep watcher must not interpret those bookkeeping changes as user edits.
  let serverPageInfoUpdatePending = false

  // ============ 撤销/重做 ============
  const {
    history, historyIndex, isRestoring,
    pushHistory, undo, redo, initHistory, debouncePushHistory, clearPersistedHistory,
  } = useEditorHistory(blocks, () => pageInfo.id)

  // ============ 计算属性 ============
  const selectedBlock = computed(() => blocks.value.find(b => b.id === selectedBlockId.value) ?? null)
  const visibleBlocks = computed(() => blocks.value.filter(b => !b.props._hidden))

  // ============ 自动保存 ============
  let autoSaveTimer: ReturnType<typeof setTimeout> | null = null
  // BUG-7修复: 保存请求在途标志。手动保存与自动保存携带同一 expectedVersion 并发到达时
  // 乐观锁必拒绝其一，被拒方误报"页面已被其他管理员修改"。此处串行化所有保存请求。
  let saveInFlight = false

  /**
   * BUG-7修复: 等待在途保存完成（有界轮询，saveInFlight 在 finally 中必然复位）。
   * V2-4修复: 上限 400×50ms=20s，必须覆盖 request() 的 AbortController 超时
   * REQUEST_TIMEOUT(15s)——原 10s 上限短于请求超时，保存请求悬挂 10~15s 期间
   * 手动保存仍会与在途请求并发携带同一 expectedVersion，触发乐观锁互拒误报。
   */
  const waitForSaveIdle = async () => {
    for (let i = 0; saveInFlight && i < 400; i++) {
      await new Promise(resolve => setTimeout(resolve, 50))
    }
  }

  /** 自动保存回调：在途时顺延 3s 重试，避免与手动保存并发携带相同 expectedVersion */
  const autoSaveTick = async () => {
    if (saveInFlight) {
      autoSaveTimer = setTimeout(() => { void autoSaveTick() }, 3000)
      return
    }
    try {
      const result = await saveDraftRequest({
        id: pageInfo.id,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: JSON.stringify(blocks.value),
      })
      applySaveResult(result)
      autoSaved.value = true
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      lastError.value = ''
    } catch (e) { handleSaveError(e, true) }
  }

  watch(blocks, () => {
    if (!pageInfo.id || isRestoring.value) return
    hasUnsavedChanges.value = true
    if (editorState.value !== 'saving' && editorState.value !== 'publishing') editorState.value = 'dirty'
    if (autoSaveTimer) clearTimeout(autoSaveTimer)
    autoSaveTimer = setTimeout(() => { void autoSaveTick() }, 3000)
    debouncePushHistory()
  }, { deep: true })

  watch(pageInfo, () => {
    if (serverPageInfoUpdatePending) {
      serverPageInfoUpdatePending = false
      return
    }
    if (isRestoring.value) return
    hasUnsavedChanges.value = true
    if (editorState.value !== 'saving' && editorState.value !== 'publishing') editorState.value = 'dirty'
  }, { deep: true })

  // ============ 键盘快捷键 ============
  const handleKeydown = (e: KeyboardEvent) => {
    const ctrl = e.ctrlKey || e.metaKey
    if (!ctrl) return
    if (e.key === 'z' && !e.shiftKey) { e.preventDefault(); undo() }
    else if ((e.key === 'y') || (e.key === 'z' && e.shiftKey)) { e.preventDefault(); redo() }
    else if (e.key === 's') { e.preventDefault(); handleSave() }
  }

  onMounted(() => { window.addEventListener('keydown', handleKeydown) })
  onUnmounted(() => {
    window.removeEventListener('keydown', handleKeydown)
    // 修复: 组件卸载时清除自动保存定时器，防止回调在卸载后操作已销毁的响应式状态
    if (autoSaveTimer) { clearTimeout(autoSaveTimer); autoSaveTimer = null }
  })

  // ============ 缩放控制 ============
  const zoomIn = () => { zoom.value = Math.min(1.5, zoom.value + 0.1) }
  const zoomOut = () => { zoom.value = Math.max(0.5, zoom.value - 0.1) }

  // ============ 区块操作 ============
  const getCompName = (type: string) => getComponentByType(type)?.name || type
  const getBlockRenderer = (_type: string) => BlockRenderers

  const onDragStart = (_e: DragEvent, type: string) => { dragType.value = type }
  const onDragOver = (e: DragEvent) => { e.dataTransfer!.dropEffect = 'copy'; isDragOver.value = true }
  const onDragStartCanvas = () => { /* handled by onDragStart */ }
  const onDragEnd = () => { pushHistory() }

  const onDrop = () => {
    if (dragType.value) { addBlock(dragType.value); dragType.value = '' }
    isDragOver.value = false
  }

  function addBlock(type: string) {
    const block = createDefaultBlock(type)
    if (block) {
      block.props._hidden = false
      blocks.value.push(block)
      selectedBlockId.value = block.id
      pushHistory()
    }
  }

  const deleteBlock = (index: number) => {
    blocks.value.splice(index, 1)
    selectedBlockId.value = null
    pushHistory()
  }

  const moveUp = (index: number) => {
    if (index === 0) return
    const tmp = blocks.value[index - 1]
    blocks.value[index - 1] = blocks.value[index]
    blocks.value[index] = tmp
    pushHistory()
  }

  const moveDown = (index: number) => {
    if (index === blocks.value.length - 1) return
    const tmp = blocks.value[index + 1]
    blocks.value[index + 1] = blocks.value[index]
    blocks.value[index] = tmp
    pushHistory()
  }

  const duplicateBlock = () => {
    if (!selectedBlock.value) return
    const copy = JSON.parse(JSON.stringify(selectedBlock.value))
    copy.id = `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`
    const index = blocks.value.findIndex(b => b.id === selectedBlockId.value)
    blocks.value.splice(index + 1, 0, copy)
    selectedBlockId.value = copy.id
    pushHistory()
  }

  const toggleBlockVisibility = (element: BlockData) => {
    element.props._hidden = !element.props._hidden
    pushHistory()
  }

  const applyTemplate = (tpl: { name: string; blocks: () => (BlockData | null)[] }) => {
    const doApply = () => {
      const newBlocks = tpl.blocks().filter((b): b is BlockData => b !== null)
      newBlocks.forEach((b) => { b.props._hidden = false })
      blocks.value = newBlocks
      selectedBlockId.value = null
      showTemplates.value = false
      pushHistory()
      ElMessage.success(t('模板已应用'))
    }

    if (blocks.value.length > 0) {
      ElMessageBox.confirm(t('应用模板将清空当前内容，确定吗？'), t('提示'), { type: 'warning' })
        .then(doApply).catch(() => { /* user cancelled */ })
    } else {
      doApply()
    }
  }

  // ============ 持久化与发布 ============
  const goBack = () => router.push('/page-builder/list')

  const loadPage = async () => {
    if (!pageInfo.id) return
    try {
      const data = await pageBuilderApi.detail(pageInfo.id) as unknown as PageBuilderDetail
      isRestoring.value = true
      pageInfo.pageName = data.pageName
      pageInfo.pageKey = data.pageKey
      pageInfo.pageType = data.pageType
      pageInfo.status = data.status
      pageInfo.version = data.version ?? 0
      pageInfo.draftVersionId = data.draftVersionId ?? ''
      pageInfo.publishedVersionId = data.publishedVersionId ?? ''
      // 修复: JSON.parse 加 try-catch，防止 schema 无效 JSON 导致崩溃
      const parsed = parsePageSchema(data.schema || '[]')
      const loaded: BlockData[] = parsed.ok ? parsed.schema!.blocks : []
      if (!parsed.ok) ElMessage.warning(t('页面数据格式异常，已重置'))
      blocks.value = loaded
      initHistory(blocks.value)
      nextTick(() => {
        isRestoring.value = false
        hasUnsavedChanges.value = false
        autoSaved.value = false
        editorState.value = 'clean'
        lastError.value = ''
      })
    } catch { ElMessage.error(t('加载页面失败')) }
  }

  async function handleSave(): Promise<boolean> {
    // BUG-7修复: 手动保存进行中时忽略重复触发（双击/Ctrl+S 连按）
    if (saving.value) return false
    if (!pageInfo.pageName) { ElMessage.warning(t('请输入页面名称')); return false }
    if (!pageInfo.pageKey) { ElMessage.warning(t('请输入页面标识')); return false }
    saving.value = true
    editorState.value = 'saving'
    lastError.value = ''
    try {
      // Bug #14/BUG-7修复: 手动保存时清除自动保存定时器，并等待在途保存完成后再发起
      if (autoSaveTimer) { clearTimeout(autoSaveTimer); autoSaveTimer = null }
      await waitForSaveIdle()
      const data = await saveDraftRequest({
        id: pageInfo.id || undefined,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: JSON.stringify(blocks.value),
        expectedVersion: pageInfo.version,
      })
      applySaveResult(data)
      ElMessage.success(t('保存成功'))
      autoSaved.value = true
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      return true
    } catch (error) { handleSaveError(error); return false } finally { saving.value = false }
  }

  /** 确保页面已保存（存在未保存更改时先静默自动保存） */
  const ensureSaved = async (): Promise<boolean> => {
    if (!hasUnsavedChanges.value && pageInfo.id) return true
    if (!pageInfo.pageName || !pageInfo.pageKey) {
      ElMessage.warning(t('请先填写页面名称和页面标识'))
      return false
    }
    // Bug #14/BUG-7修复: 静默保存时也清除自动保存定时器，并等待在途保存完成
    if (autoSaveTimer) { clearTimeout(autoSaveTimer); autoSaveTimer = null }
    try {
      await waitForSaveIdle()
      editorState.value = 'saving'
      const data = await saveDraftRequest({
        id: pageInfo.id || undefined,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: JSON.stringify(blocks.value),
        expectedVersion: pageInfo.version,
      })
      applySaveResult(data)
      autoSaved.value = true
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      return true
    } catch (error) {
      handleSaveError(error)
      return false
    }
  }

  /** 应用到小程序 — 自动保存后发布 */
  const handleApplyMini = async () => {
    if (hasUnsavedChanges.value) {
      try {
        await ElMessageBox.confirm(
      t('检测到未保存的更改，将自动保存后应用到小程序。是否继续？'),
      t('应用到小程序'),
      { type: 'warning', confirmButtonText: t('继续'), cancelButtonText: t('取消') },
        )
      } catch { return }
    }
    const saved = await ensureSaved()
    if (!saved || !pageInfo.id) return
    applyingMini.value = true
    try {
      await publishRequest(pageInfo.id)
      await miniAppApi.publishPage(pageInfo.id)
      ElMessage.success(t('已成功应用到小程序！'))
    } catch { ElMessage.error(t('应用到小程序失败')) } finally { applyingMini.value = false }
  }

  /** 应用到 H5 — 自动保存后发布 */
  const handleApplyH5 = async () => {
    if (hasUnsavedChanges.value) {
      try {
        await ElMessageBox.confirm(
      t('检测到未保存的更改，将自动保存后应用到 H5。是否继续？'),
      t('应用到 H5'),
      { type: 'warning', confirmButtonText: t('继续'), cancelButtonText: t('取消') },
        )
      } catch { return }
    }
    const saved = await ensureSaved()
    if (!saved || !pageInfo.id) return
    applyingH5.value = true
    try {
      await publishRequest(pageInfo.id)
      ElMessage.success(t('已成功应用到 H5！'))
    } catch { ElMessage.error(t('应用到 H5 失败')) } finally { applyingH5.value = false }
  }

  const handlePublish = async () => {
    const saved = await handleSave()
    if (!saved || !pageInfo.id) return
    // BUG-6修复: 用户取消发布时 confirm 以 'cancel' reject，需捕获避免未处理的 Promise 拒绝
    try {
      await ElMessageBox.confirm(t('发布后小程序将立即生效，确定发布吗？'), t('发布确认'), { type: 'warning' })
    } catch { return }
    publishing.value = true
    editorState.value = 'publishing'
    lastError.value = ''
    try {
      const result = await publishRequest(pageInfo.id)
      serverPageInfoUpdatePending = true
      if (result && typeof result === 'object' && 'version' in result) {
        pageInfo.version = Number((result as { version: number }).version)
      }
      pageInfo.status = 1
      // P0修复: 发布成功后清除持久化历史
      clearPersistedHistory()
      ElMessage.success(t('发布成功！小程序已立即生效'))
      editorState.value = 'published'
    } catch (error) {
      editorState.value = isConflictError(error) ? 'conflict' : 'publish_failed'
      lastError.value = errorMessage(error)
      ElMessage.error(isConflictError(error) ? t('页面已被其他管理员修改，请刷新后重试') : t('发布失败'))
    } finally { publishing.value = false }
  }

  const loadVersions = async () => {
    if (!pageInfo.id || typeof pageBuilderApi.versions !== 'function') return
    versionsLoading.value = true
    try {
      const result = await pageBuilderApi.versions(pageInfo.id, { page: 1, pageSize: 50 })
      versions.value = result.list || []
    } catch {
      // BUG-9修复: 版本列表加载失败时清空并提示，避免未处理拒绝与"暂无版本记录"假象
      versions.value = []
      ElMessage.error(t('加载版本失败'))
    } finally {
      versionsLoading.value = false
    }
  }

  const openVersionHistory = async () => {
    versionHistoryVisible.value = true
    await loadVersions()
  }

  const rollbackToVersion = async (revisionId: string) => {
    if (!pageInfo.id || typeof pageBuilderApi.rollback !== 'function') return false
    try {
      const result = await pageBuilderApi.rollback(pageInfo.id, { targetRevisionId: revisionId, expectedVersion: pageInfo.version })
      applySaveResult(result)
      const parsed = parsePageSchema(result.revision?.schema || '[]')
      blocks.value = parsed.ok ? parsed.schema!.blocks : []
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      await loadVersions()
      ElMessage.success(t('已回滚为新草稿'))
      return true
    } catch (error) {
      handleSaveError(error)
      return false
    }
  }

  async function saveDraftRequest(data: Record<string, unknown>): Promise<unknown> {
    // BUG-7修复: 用在途标志包裹整个请求生命周期，供自动保存/手动保存互斥判断
    saveInFlight = true
    try {
      const versioned = pageBuilderApi.saveDraft
      if (typeof versioned === 'function') return await versioned(data as Parameters<typeof versioned>[0])
      return await pageBuilderApi.save(data)
    } finally { saveInFlight = false }
  }

  async function publishRequest(id: string): Promise<unknown> {
    const versioned = pageBuilderApi.publishVersion
    if (typeof versioned === 'function') {
      return versioned(id, { expectedVersion: pageInfo.version || undefined, revisionId: pageInfo.draftVersionId || undefined })
    }
    return pageBuilderApi.publish(id)
  }

  function applySaveResult(result: unknown) {
    if (!result || typeof result !== 'object') return
    const value = result as { id?: string | number; template?: PageBuilderDetail; revision?: { id?: string | number } }
    const template = value.template || (value as unknown as PageBuilderDetail)
    let changed = false
    if (template.id !== undefined && template.id !== null) {
      const id = String(template.id)
      if (pageInfo.id !== id) { pageInfo.id = id; changed = true }
    }
    if (template.version !== undefined && template.version !== null) {
      const version = Number(template.version)
      if (pageInfo.version !== version) { pageInfo.version = version; changed = true }
    }
    if (template.draftVersionId !== undefined && template.draftVersionId !== null) {
      const draftVersionId = String(template.draftVersionId)
      if (pageInfo.draftVersionId !== draftVersionId) { pageInfo.draftVersionId = draftVersionId; changed = true }
    }
    if (value.revision?.id !== undefined && value.revision.id !== null) {
      const draftVersionId = String(value.revision.id)
      if (pageInfo.draftVersionId !== draftVersionId) { pageInfo.draftVersionId = draftVersionId; changed = true }
    }
    if (changed) serverPageInfoUpdatePending = true
  }

  function handleSaveError(error: unknown, automatic = false) {
    const conflict = isConflictError(error)
    editorState.value = conflict ? 'conflict' : 'save_failed'
    lastError.value = errorMessage(error)
    if (!automatic) ElMessage.error(conflict ? t('页面已被其他管理员修改，请刷新后重试') : t('保存失败，请重试'))
  }

  function isConflictError(error: unknown): boolean {
    const value = error as { code?: number; response?: { data?: { code?: number } }; message?: string } | null
    return value?.code === 409 || value?.response?.data?.code === 409 || /冲突|conflict|concurrent/i.test(value?.message || '')
  }

  function errorMessage(error: unknown): string {
    const value = error as { message?: string } | null
    return value?.message || ''
  }

  const handlePreview = () => { previewVisible.value = true }

  loadPage()

  return {
    // 状态
    blocks, selectedBlockId, saving, publishing, applyingMini, applyingH5, hasUnsavedChanges,
    editorState, lastError, versions, versionsLoading, versionHistoryVisible,
    previewVisible, showTemplates, isDragOver, autoSaved, pageBgColor,
    deviceType, zoom, pageInfo, history, historyIndex,
    selectedBlock, visibleBlocks,
    // 方法
    goBack, undo, redo, zoomIn, zoomOut, handlePreview, handleSave, handlePublish,
    handleApplyMini, handleApplyH5, openVersionHistory, rollbackToVersion,
    onDragStart, onDragOver, onDragStartCanvas, onDragEnd, onDrop,
    addBlock, deleteBlock, moveUp, moveDown, duplicateBlock, toggleBlockVisibility,
    applyTemplate, getCompName, getBlockRenderer, pushHistory,
  }
}
