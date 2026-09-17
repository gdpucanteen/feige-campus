import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getComponentByType, createDefaultBlock,
} from '../registry'
import { pageBuilderApi, miniAppApi } from '@/api'
import type { BlockData } from '@/api'
import BlockRenderers from '../block-renderers.vue'
import { useEditorHistory } from './useEditorHistory'
import { useI18n } from 'vue-i18n'
import {
  parsePageSchema,
  CURRENT_SCHEMA_VERSION,
  MAX_BLOCKS,
  type SchemaIssue,
  type PageSettings,
} from '@feige/page-renderer-schema'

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

/** 画布设备基准宽度（P0-1：布局宽度只由外层 viewport 承担，内层 frame 固定宽度做 transform 缩放） */
export const CANVAS_BASE_WIDTH: Record<'mobile' | 'tablet', number> = { mobile: 375, tablet: 768 }
export const ZOOM_MIN = 0.5
export const ZOOM_MAX = 2.0

/** P0-3: 内部块剪贴板（Ctrl+C/V），sessionStorage 持久化跨页粘贴 */
const CLIPBOARD_STORAGE_KEY = 'pb_block_clipboard'

/** 生成块 id */
const genBlockId = () => `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`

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
  // P0-4: 页面级设置（背景色/导航标题）落库到 schema.settings
  const pageSettings = ref<PageSettings>({})
  // P0-2: 校验失败时对应块 id 列表，画布红框高亮
  const invalidBlockIds = ref<string[]>([])
  // P0-3: 快捷键帮助浮层
  const showShortcutsHelp = ref(false)
  // P0-5: 拖拽落点插入位置（null = 无指示）
  const dropIndex = ref<number | null>(null)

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
  } = useEditorHistory(blocks, () => pageInfo.id, pageSettings)

  // ============ 计算属性 ============
  const selectedBlock = computed(() => blocks.value.find(b => b.id === selectedBlockId.value) ?? null)
  const visibleBlocks = computed(() => blocks.value.filter(b => !b.props._hidden))

  // ============ P0-1: 缩放（单次缩放，外层承担布局尺寸） ============
  const canvasBaseWidth = computed(() => CANVAS_BASE_WIDTH[deviceType.value])
  /** 外层 viewport 布局宽度 = 基准宽 × zoom（唯一承担布局占位的一层） */
  const canvasViewportWidth = computed(() => `${Math.round(canvasBaseWidth.value * zoom.value * 100) / 100}px`)
  /** 内层 frame 固定基准宽，仅做 transform 缩放（修复 width 与 scale 双重缩放 bug） */
  const canvasFrameStyle = computed(() => ({
    width: `${canvasBaseWidth.value}px`,
    transform: `scale(${zoom.value})`,
    transformOrigin: 'top left',
  }))
  const zoomIn = () => { zoom.value = Math.min(ZOOM_MAX, Math.round((zoom.value + 0.1) * 10) / 10) }
  const zoomOut = () => { zoom.value = Math.max(ZOOM_MIN, Math.round((zoom.value - 0.1) * 10) / 10) }
  const resetZoom = () => { zoom.value = 1 }

  // ============ 组件名 / 渲染器 ============
  const getCompName = (type: string) => getComponentByType(type)?.name || type
  const getBlockRenderer = (_type: string) => BlockRenderers
  const selectedIndex = () => blocks.value.findIndex(b => b.id === selectedBlockId.value)
  // ============ P0-2: 保存前 schema 序列化校验闭环 ============
  /**
   * 序列化当前页面并走 parsePageSchema 全量校验（版本号/块数/字节上限/未知类型/URL 安全）。
   * ok=false 时阻断保存，杜绝坏 schema 入库后小程序端整页不可用。
   */
  const buildSchemaPayload = (): { ok: true; schema: string } | { ok: false; issues: SchemaIssue[] } => {
    const settings = (pageSettings.value.bgColor || pageSettings.value.navTitle || pageSettings.value.accentColor)
      ? { ...pageSettings.value }
      : undefined
    const raw = JSON.stringify({
      schemaVersion: CURRENT_SCHEMA_VERSION,
      settings,
      blocks: blocks.value,
    })
    const parsed = parsePageSchema(raw)
    if (!parsed.ok) return { ok: false, issues: parsed.issues }
    return { ok: true, schema: JSON.stringify(parsed.schema) }
  }

  /** 把 issue 路径映射为画布块红框高亮 */
  const markInvalidBlocks = (issues: SchemaIssue[]) => {
    const ids = new Set<string>()
    issues.forEach((issue) => {
      const match = issue.path.match(/^\$\.blocks\[(\d+)\]/)
      if (match) {
        const block = blocks.value[Number(match[1])]
        if (block) ids.add(block.id)
      }
    })
    invalidBlockIds.value = [...ids]
  }

  /** issue 列表 → "第 N 个块「类型」：原因" 文案 */
  const describeIssues = (issues: SchemaIssue[]): string[] =>
    issues.map((issue) => {
      const match = issue.path.match(/^\$\.blocks\[(\d+)\]/)
      if (match) {
        const index = Number(match[1])
        const block = blocks.value[index]
        const label = block ? `${getCompName(block.type)}(${block.id})` : `#${index + 1}`
        return `${t('第')} ${index + 1} ${t('个块')}「${label}」：${issue.message}`
      }
      return issue.message
    })

  const showValidationErrors = (issues: SchemaIssue[]) => {
    markInvalidBlocks(issues)
    describeIssues(issues).slice(0, 5).forEach(msg => ElMessage.error(msg))
    if (issues.length > 5) ElMessage.warning(t(`还有 ${issues.length - 5} 个校验问题未展示`))
  }

  /** 校验不通过时的统一提示头 */
  const warnValidationBlocked = (issues: SchemaIssue[]) => {
    ElMessage.warning(t('页面数据未通过校验，已阻止保存以避免发布后页面不可用'))
    showValidationErrors(issues)
  }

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
    // P0-7: 冲突态暂停自动保存，等待用户在冲突面板做出选择，不再无限 3s 重试打服务端
    if (editorState.value === 'conflict') return
    if (saveInFlight) {
      autoSaveTimer = setTimeout(() => { void autoSaveTick() }, 3000)
      return
    }
    // P0-2: 自动保存前同样走校验；不通过时静默跳过（保持 dirty），避免坏数据入库
    const payload = buildSchemaPayload()
    if (!payload.ok) { markInvalidBlocks(payload.issues); return }
    try {
      const result = await saveDraftRequest({
        id: pageInfo.id,
        pageName: pageInfo.pageName,
        pageKey: pageInfo.pageKey,
        pageType: pageInfo.pageType,
        schema: payload.schema,
      })
      applySaveResult(result)
      autoSaved.value = true
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      invalidBlockIds.value = []
      lastError.value = ''
    } catch (e) { handleSaveError(e, true) }
  }

  watch(blocks, () => {
    if (!pageInfo.id || isRestoring.value) return
    hasUnsavedChanges.value = true
    invalidBlockIds.value = []
    if (editorState.value !== 'saving' && editorState.value !== 'publishing') editorState.value = 'dirty'
    if (autoSaveTimer) clearTimeout(autoSaveTimer)
    autoSaveTimer = setTimeout(() => { void autoSaveTick() }, 3000)
    debouncePushHistory()
  }, { deep: true })

  // Page-level settings are persisted inside the same schema as blocks. Keep
  // their edit lifecycle identical so a background/title change cannot bypass
  // dirty state, autosave, history, or the navigation guard.
  watch(pageSettings, () => {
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

  // ============ 区块操作 ============

  const onDragStart = (_e: DragEvent, type: string) => { dragType.value = type }

  /**
   * P0-5: 根据指针落点计算插入 index（以各块中点为界）。
   * 独立成纯函数便于测试；container 为空或无块时回退为 append。
   */
  const computeDropIndex = (container: HTMLElement | null | undefined, clientY: number): number => {
    if (!container) return blocks.value.length
    const items = Array.from(container.querySelectorAll<HTMLElement>('.canvas-blocks > .canvas-block'))
    for (let i = 0; i < items.length; i++) {
      const rect = items[i].getBoundingClientRect()
      if (clientY < rect.top + rect.height / 2) return i
    }
    return items.length
  }

  const onDragOver = (e: DragEvent) => {
    if (e.dataTransfer) e.dataTransfer.dropEffect = 'copy'
    isDragOver.value = true
    const target = e.currentTarget
    dropIndex.value = computeDropIndex(
      target instanceof HTMLElement ? target : null,
      typeof e.clientY === 'number' ? e.clientY : 0,
    )
  }
  const onDragStartCanvas = () => { /* handled by onDragStart */ }
  const onDragEnd = () => { pushHistory() }

  const onDrop = (e?: DragEvent) => {
    if (dragType.value) {
      let index = dropIndex.value
      if (e) {
        const target = e.currentTarget
        index = computeDropIndex(
          target instanceof HTMLElement ? target : null,
          typeof e.clientY === 'number' ? e.clientY : 0,
        )
      }
      addBlock(dragType.value, index ?? blocks.value.length)
      dragType.value = ''
    }
    isDragOver.value = false
    dropIndex.value = null
  }

  /**
   * V3-R3-4: 统一容量守卫（与 addBlock / parsePageSchema 的 MAX_BLOCKS 同口径：顶层块计数）。
   * - 追加类入口（duplicate/paste）：count 为新增块数，校验 blocks.length + count；
   * - 整页替换类入口（preset 模板应用/用户模板/JSON 导入）：replacing=true，count 为新页面块数。
   * 超限时给出与 addBlock 同风格的提示并返回 false，调用方须中止操作。
   */
  const checkBlockCapacity = (count: number, replacing = false): boolean => {
    const total = replacing ? count : blocks.value.length + count
    if (total > MAX_BLOCKS) {
      ElMessage.warning(replacing
        ? t(`内容包含 ${count} 个组件，超出上限（${MAX_BLOCKS} 个），已取消导入`)
        : t(`组件数量已达上限（${MAX_BLOCKS} 个），无法继续添加`))
      return false
    }
    return true
  }

  function addBlock(type: string, index?: number) {
    if (!checkBlockCapacity(1)) return
    const block = createDefaultBlock(type)
    if (block) {
      block.props._hidden = false
      if (typeof index === 'number' && index >= 0 && index < blocks.value.length) {
        blocks.value.splice(index, 0, block)
      } else {
        blocks.value.push(block)
      }
      selectedBlockId.value = block.id
      pushHistory()
    }
  }

  const deleteBlock = (index: number) => {
    blocks.value.splice(index, 1)
    selectedBlockId.value = null
    pushHistory()
  }

  /** 统一移动实现：把 from 位置的块移动到 to 位置（P0-3 方向键复用） */
  const moveTo = (from: number, to: number) => {
    if (from < 0 || from >= blocks.value.length) return
    const target = Math.max(0, Math.min(blocks.value.length - 1, to))
    if (from === target) return
    const [block] = blocks.value.splice(from, 1)
    blocks.value.splice(target, 0, block)
    pushHistory()
  }

  const moveUp = (index: number) => moveTo(index, index - 1)
  const moveDown = (index: number) => moveTo(index, index + 1)
  const moveToTop = (index: number) => moveTo(index, 0)
  const moveToBottom = (index: number) => moveTo(index, blocks.value.length - 1)

  const duplicateBlock = () => {
    if (!selectedBlock.value) return
    if (!checkBlockCapacity(1)) return
    const copy = JSON.parse(JSON.stringify(selectedBlock.value)) as BlockData
    copy.id = genBlockId()
    const index = selectedIndex()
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
      // V3-R3-4: 预置模板整页替换同样受 100 块上限约束（此前不预检，直到保存才被阻断）
      if (!checkBlockCapacity(newBlocks.length, true)) return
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

  // ============ P0-3: 键盘快捷键 ============
  const isEditableTarget = (target: EventTarget | null): boolean => {
    if (!(target instanceof HTMLElement)) return false
    const tag = target.tagName
    return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target.isContentEditable
  }


  /** P0-3: 内部剪贴板复制（含样式），深拷贝 */
  const copyBlock = () => {
    const block = selectedBlock.value
    if (!block) return
    try { sessionStorage.setItem(CLIPBOARD_STORAGE_KEY, JSON.stringify(block)) } catch { /* 存储不可用时仅内存态 */ }
    ElMessage.success(t('已复制组件，Ctrl+V 粘贴'))
  }

  const pasteBlock = () => {
    let source: BlockData | null = null
    try {
      const raw = sessionStorage.getItem(CLIPBOARD_STORAGE_KEY)
      if (raw) source = JSON.parse(raw) as BlockData
    } catch { source = null }
    if (!source) return
    if (!checkBlockCapacity(1)) return
    const copy = JSON.parse(JSON.stringify(source)) as BlockData
    copy.id = genBlockId()
    const index = selectedIndex()
    blocks.value.splice(index + 1, 0, copy)
    selectedBlockId.value = copy.id
    pushHistory()
  }

  const handleKeydown = (e: KeyboardEvent) => {
    const ctrl = e.ctrlKey || e.metaKey
    // V3-R3-5修复: 输入守卫移到 Esc 分支之前——输入框/textarea/contenteditable（含输入法组合键）
    // 内按 Esc 不再触发"清除画布选中"，也不与弹层自身的 Esc 关闭语义叠加
    if (isEditableTarget(e.target)) return
    // Esc 取消画布选中
    if (e.key === 'Escape') {
      if (selectedBlockId.value) { e.preventDefault(); selectedBlockId.value = null }
      return
    }
    if (ctrl) {
      const key = e.key.toLowerCase()
      if (key === 'z') { e.preventDefault(); if (e.shiftKey) redo(); else undo() }
      else if (key === 'y') { e.preventDefault(); redo() }
      else if (key === 's') { e.preventDefault(); void handleSave() }
      else if (key === 'd') { e.preventDefault(); duplicateBlock() }
      else if (key === 'c') { copyBlock() }
      else if (key === 'v') { pasteBlock() }
      else if (key === '0') { e.preventDefault(); resetZoom() }
      return
    }
    if ((e.key === 'Delete' || e.key === 'Backspace')) {
      const index = selectedIndex()
      if (index < 0) return
      e.preventDefault()
      deleteBlock(index)
      return
    }
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
      const index = selectedIndex()
      if (index < 0) return
      e.preventDefault()
      if (e.altKey) moveTo(index, e.key === 'ArrowUp' ? 0 : blocks.value.length - 1)
      else if (e.key === 'ArrowUp') moveUp(index)
      else moveDown(index)
      return
    }
    if (e.key === '+' || e.key === '=') { zoomIn(); return }
    if (e.key === '-') { zoomOut(); return }
    if (e.key === '?') { showShortcutsHelp.value = !showShortcutsHelp.value }
  }

  // ============ P0-6: 脏数据离开守卫 ============
  const handleBeforeUnload = (e: BeforeUnloadEvent) => {
    if (!hasUnsavedChanges.value) return
    e.preventDefault()
    e.returnValue = ''
  }

  onMounted(() => {
    window.addEventListener('keydown', handleKeydown)
    window.addEventListener('beforeunload', handleBeforeUnload)
  })
  onUnmounted(() => {
    window.removeEventListener('keydown', handleKeydown)
    window.removeEventListener('beforeunload', handleBeforeUnload)
    // 修复: 组件卸载时清除自动保存定时器，防止回调在卸载后操作已销毁的响应式状态
    if (autoSaveTimer) { clearTimeout(autoSaveTimer); autoSaveTimer = null }
  })

  if (typeof onBeforeRouteLeave === 'function') {
    onBeforeRouteLeave(async () => {
      if (!hasUnsavedChanges.value) return true
      try {
        await ElMessageBox.confirm(
          t('当前页面有未保存的更改，离开将丢失这些修改。'),
          t('未保存更改'),
          { type: 'warning', confirmButtonText: t('直接离开'), cancelButtonText: t('留在此页') },
        )
        return true
      } catch { return false }
    })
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
      // P0-4: 读取页面级设置；旧数据无 settings 字段 → 空对象 → 渲染端走默认值
      pageSettings.value = parsed.ok && parsed.schema?.settings ? { ...parsed.schema.settings } : {}
      if (!parsed.ok) ElMessage.warning(t('页面数据格式异常，已重置'))
      blocks.value = loaded
      invalidBlockIds.value = []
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

  /** 统一的校验+保存载荷（手动保存/静默保存共用） */
  const prepareSavePayload = (): { id?: string; pageName: string; pageKey: string; pageType: number; schema: string; expectedVersion?: number } | null => {
    const payload = buildSchemaPayload()
    if (!payload.ok) {
      warnValidationBlocked(payload.issues)
      return null
    }
    return {
      id: pageInfo.id || undefined,
      pageName: pageInfo.pageName,
      pageKey: pageInfo.pageKey,
      pageType: pageInfo.pageType,
      schema: payload.schema,
      expectedVersion: pageInfo.version,
    }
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
      const data = prepareSavePayload()
      if (!data) { editorState.value = 'dirty'; return false }
      const result = await saveDraftRequest(data)
      applySaveResult(result)
      ElMessage.success(t('保存成功'))
      autoSaved.value = true
      hasUnsavedChanges.value = false
      invalidBlockIds.value = []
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
      const data = prepareSavePayload()
      if (!data) return false
      editorState.value = 'saving'
      const result = await saveDraftRequest(data)
      applySaveResult(result)
      autoSaved.value = true
      hasUnsavedChanges.value = false
      invalidBlockIds.value = []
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
      isRestoring.value = true
      blocks.value = parsed.ok ? parsed.schema!.blocks : []
      pageSettings.value = parsed.ok && parsed.schema?.settings ? { ...parsed.schema.settings } : {}
      initHistory(blocks.value, pageSettings.value)
      hasUnsavedChanges.value = false
      editorState.value = 'clean'
      invalidBlockIds.value = []
      nextTick(() => { isRestoring.value = false })
      await loadVersions()
      ElMessage.success(t('已回滚为新草稿'))
      return true
    } catch (error) {
      handleSaveError(error)
      return false
    }
  }

  // ============ P0-7: 冲突解决 ============
  /** 放弃本地修改，重新加载服务端最新版本 */
  const reloadFromServer = async () => {
    await loadPage()
    ElMessage.success(t('已加载服务端最新版本'))
  }

  /** 以本地版本继续编辑（退出冲突态，恢复自动保存） */
  const resumeEditing = () => {
    editorState.value = 'dirty'
    ElMessage.info(t('已继续编辑，保存时如仍冲突请先加载服务端版本'))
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
    previewVisible, showTemplates, isDragOver, autoSaved,
    pageSettings, invalidBlockIds, dropIndex, showShortcutsHelp,
    deviceType, zoom, pageInfo, history, historyIndex,
    selectedBlock, visibleBlocks,
    // P0-1 缩放
    canvasBaseWidth, canvasViewportWidth, canvasFrameStyle, zoomIn, zoomOut, resetZoom,
    // 方法
    goBack, undo, redo, handlePreview, handleSave, handlePublish,
    handleApplyMini, handleApplyH5, openVersionHistory, rollbackToVersion,
    onDragStart, onDragOver, onDragStartCanvas, onDragEnd, onDrop, computeDropIndex,
    addBlock, deleteBlock, moveUp, moveDown, moveToTop, moveToBottom,
    duplicateBlock, toggleBlockVisibility, copyBlock, pasteBlock,
    applyTemplate, getCompName, getBlockRenderer, pushHistory,
    checkBlockCapacity,
    reloadFromServer, resumeEditing,
  }
}
