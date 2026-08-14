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

/** 页面装修详情数据 — 对齐后端 PageTemplate 实体 */
interface PageBuilderDetail {
  id?: string
  pageName: string
  pageKey: string
  pageType: number
  status: number
  schema?: string
  schoolId?: number
}
import { useI18n } from 'vue-i18n'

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
  const applyingMini = ref(false)
  const applyingH5 = ref(false)
  const hasUnsavedChanges = ref(false)
  const previewVisible = ref(false)
  const showTemplates = ref(false)
  const dragType = ref('')
  const isDragOver = ref(false)
  const autoSaved = ref(false)
  const pageBgColor = ref('#f0f2f5')

  const deviceType = ref<'mobile' | 'tablet'>('mobile')
  const zoom = ref(1)

  const pageInfo = reactive({
    id: route.params.id as string || '',
    pageName: '',
    pageKey: '',
    pageType: 0,
    status: 0,
  })

  // ============ 撤销/重做 ============
  const {
    history, historyIndex, isRestoring,
    pushHistory, undo, redo, initHistory, debouncePushHistory,
  } = useEditorHistory(blocks)

  // ============ 计算属性 ============
  const selectedBlock = computed(() => blocks.value.find(b => b.id === selectedBlockId.value) ?? null)
  const visibleBlocks = computed(() => blocks.value.filter(b => !b.props._hidden))

  // ============ 自动保存 ============
  let autoSaveTimer: ReturnType<typeof setTimeout> | null = null
  watch(blocks, () => {
    if (!pageInfo.id || isRestoring.value) return
    hasUnsavedChanges.value = true
    if (autoSaveTimer) clearTimeout(autoSaveTimer)
    autoSaveTimer = setTimeout(async () => {
      try {
        await pageBuilderApi.save({
          id: pageInfo.id,
          pageName: pageInfo.pageName,
          pageKey: pageInfo.pageKey,
          pageType: pageInfo.pageType,
          schema: JSON.stringify(blocks.value),
        })
        autoSaved.value = true
        hasUnsavedChanges.value = false
      } catch (e) { console.warn('自动保存失败', e) }
    }, 3000)
    debouncePushHistory()
  }, { deep: true })

  watch(pageInfo, () => {
    if (isRestoring.value) return
    hasUnsavedChanges.value = true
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

  const addBlock = (type: string) => {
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
      const data = await pageBuilderApi.detail(pageInfo.id) as PageBuilderDetail
      isRestoring.value = true
      pageInfo.pageName = data.pageName
      pageInfo.pageKey = data.pageKey
      pageInfo.pageType = data.pageType
      pageInfo.status = data.status
      const loaded = data.schema ? JSON.parse(data.schema) : []
      loaded.forEach((b: BlockData) => { if (b.props && b.props._hidden === undefined) b.props._hidden = false })
      blocks.value = loaded
      initHistory(blocks.value)
      nextTick(() => {
        isRestoring.value = false
        hasUnsavedChanges.value = false
        autoSaved.value = false
      })
    } catch { ElMessage.error(t('加载页面失败')) }
  }

  const handleSave = async (): Promise<boolean> => {
if (!pageInfo.pageName) { ElMessage.warning(t('请输入页面名称')); return false }
if (!pageInfo.pageKey) { ElMessage.warning(t('请输入页面标识')); return false }
    saving.value = true
    try {
      const data = await pageBuilderApi.save({
        id: pageInfo.id || undefined,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: JSON.stringify(blocks.value),
      })
      if (!pageInfo.id && (data as { id?: string })?.id) pageInfo.id = (data as { id?: string }).id as string
      ElMessage.success(t('保存成功'))
      autoSaved.value = true
      hasUnsavedChanges.value = false
      return true
    } catch { ElMessage.error(t('保存失败')); return false } finally { saving.value = false }
  }

  /** 确保页面已保存（存在未保存更改时先静默自动保存） */
  const ensureSaved = async (): Promise<boolean> => {
    if (!hasUnsavedChanges.value && pageInfo.id) return true
    if (!pageInfo.pageName || !pageInfo.pageKey) {
      ElMessage.warning(t('请先填写页面名称和页面标识'))
      return false
    }
    try {
      const data = await pageBuilderApi.save({
        id: pageInfo.id || undefined,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: JSON.stringify(blocks.value),
      })
      if (!pageInfo.id && (data as { id?: string })?.id) pageInfo.id = (data as { id?: string }).id as string
      autoSaved.value = true
      hasUnsavedChanges.value = false
      return true
    } catch {
      ElMessage.error(t('保存失败，请重试'))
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
      await pageBuilderApi.publish(pageInfo.id)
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
      await pageBuilderApi.publish(pageInfo.id)
      ElMessage.success(t('已成功应用到 H5！'))
    } catch { ElMessage.error(t('应用到 H5 失败')) } finally { applyingH5.value = false }
  }

  const handlePreview = () => { previewVisible.value = true }

  loadPage()

  return {
    // 状态
    blocks, selectedBlockId, saving, applyingMini, applyingH5, hasUnsavedChanges,
    previewVisible, showTemplates, isDragOver, autoSaved, pageBgColor,
    deviceType, zoom, pageInfo, history, historyIndex,
    selectedBlock, visibleBlocks,
    // 方法
    goBack, undo, redo, zoomIn, zoomOut, handlePreview, handleSave,
    handleApplyMini, handleApplyH5,
    onDragStart, onDragOver, onDragStartCanvas, onDragEnd, onDrop,
    addBlock, deleteBlock, moveUp, moveDown, duplicateBlock, toggleBlockVisibility,
    applyTemplate, getCompName, getBlockRenderer, pushHistory,
  }
}
