<template>
  <div class="page-builder">
    <!-- ==================== 顶部工具栏 ==================== -->
    <EditorToolbar
      :page-info="pageInfo"
      :history-index="historyIndex"
      :history-length="history.length"
      :device-type="deviceType"
      :zoom="zoom"
      :block-count="blocks.length"
      :auto-saved="autoSaved"
      :saving="saving"
      :publishing="publishing"
      @back="goBack"
      @undo="undo"
      @redo="redo"
      @zoom-in="zoomIn"
      @zoom-out="zoomOut"
      @reset-zoom="zoom = 1"
      @preview="handlePreview"
      @save="handleSave"
      @publish="handlePublish"
      @show-templates="showTemplates = true"
      @update:page-info="(v) => Object.assign(pageInfo, v)"
      @update:device-type="(v) => deviceType = v"
    />

    <div class="builder-body">
      <!-- ==================== 左侧组件库 ==================== -->
      <ComponentSidebar
        @drag-start="onDragStart"
        @add-block="addBlock"
      />

      <!-- ==================== 中间画布 ==================== -->
      <div
        class="builder-canvas-wrapper"
        :style="{ background: pageBgColor }"
      >
        <div
          class="canvas-phone-frame"
          :style="{
            width: deviceType === 'mobile' ? 375 * zoom + 'px' : 768 * zoom + 'px',
            transform: `scale(${zoom})`,
            transformOrigin: 'top center'
          }"
        >
          <div class="phone-statusbar">
            <span>9:41</span>
            <span class="phone-statusbar-icons">📶 🔋</span>
          </div>

          <div
            class="canvas-drop-zone"
            :class="{ 'drag-over': isDragOver }"
            @dragover.prevent="onDragOver"
            @dragleave="isDragOver = false"
            @drop.prevent="onDrop"
            @click.self="selectedBlockId = null"
          >
            <draggable
              v-model="blocks"
              item-key="id"
              handle=".block-handle"
              animation="200"
              ghost-class="block-ghost"
              chosen-class="block-chosen"
              drag-class="block-dragging"
              class="canvas-blocks"
              @end="onDragEnd"
              @start="onDragStartCanvas"
            >
              <template #item="{ element, index }">
                <div
                  class="canvas-block"
                  :class="{
                    'canvas-block--active': selectedBlockId === element.id,
                    'canvas-block--hidden': element.props._hidden
                  }"
                  @click.stop="selectedBlockId = element.id"
                >
                  <div
                    v-if="selectedBlockId === element.id"
                    class="block-toolbar"
                  >
                    <span
                      class="block-handle"
                      :title="t('拖拽排序')"
                    >⠿</span>
                    <span class="block-type">{{ getCompName(element.type) }}</span>
                    <span class="block-actions">
                      <el-icon
                        class="block-action"
                        :title="element.props._hidden ? t('显示') : t('隐藏')"
                        @click.stop="toggleBlockVisibility(element)"
                      >
                        <View v-if="element.props._hidden" />
                        <Hide v-else />
                      </el-icon>
                      <el-icon
                        class="block-action"
                        :title="t('上移')"
                        @click.stop="moveUp(index)"
                      ><Top /></el-icon>
                      <el-icon
                        class="block-action"
                        :title="t('下移')"
                        @click.stop="moveDown(index)"
                      ><Bottom /></el-icon>
                      <el-icon
                        class="block-action"
                        :title="t('复制')"
                        @click.stop="duplicateBlock"
                      ><CopyDocument /></el-icon>
                      <el-icon
                        class="block-action block-delete"
                        :title="t('删除')"
                        @click.stop="deleteBlock(index)"
                      ><Close /></el-icon>
                    </span>
                  </div>

                  <div
                    v-else
                    class="block-mini-handle"
                  >
                    <span>⠿</span>
                  </div>

                  <div
                    v-if="selectedBlockId === element.id"
                    class="block-type-badge"
                  >
                    {{ element.type }}
                  </div>

                  <div
                    v-if="element.props._hidden"
                    class="block-hidden-badge"
                  >
                    <el-icon><Hide /></el-icon>{{ t('已隐藏') }}</div>

                  <component
                    :is="getBlockRenderer(element.type)"
                    :type="element.type"
                    :data="element.props"
                    :preview="true"
                  />
                </div>
              </template>
            </draggable>

            <div
              v-if="blocks.length === 0"
              class="canvas-empty"
            >
              <div class="canvas-empty-icon">
                <el-icon size="48">
                  <Plus />
                </el-icon>
              </div>
              <p class="canvas-empty-title">{{ t('从左侧拖拽组件到这里') }}</p>
              <p class="canvas-empty-desc">{{ t('或点击组件快速添加') }}</p>
              <el-button
                type="primary"
                text
                @click="showTemplates = true"
              >
                选择模板快速开始 →
              </el-button>
            </div>
          </div>
        </div>
      </div>

      <!-- ==================== 右侧属性面板 ==================== -->
      <PropsPanel
        :selected-block="selectedBlock"
        :page-bg-color="pageBgColor"
        @close="selectedBlockId = null"
        @change="pushHistory"
        @update:page-bg-color="(v) => pageBgColor = v"
      />
    </div>

    <!-- 预览弹窗 -->
    <el-dialog
      v-model="previewVisible"
      :title="t('页面预览')"
      width="400px"
      class="preview-dialog"
      :close-on-click-modal="true"
    >
      <div class="preview-phone">
        <div class="preview-phone-screen">
          <component
            :is="getBlockRenderer(block.type)"
            v-for="block in visibleBlocks"
            :key="block.id"
            :type="block.type"
            :data="block.props"
            :preview="false"
          />
        </div>
      </div>
    </el-dialog>

    <!-- 模板选择弹窗 -->
    <el-dialog
      v-model="showTemplates"
      :title="t('选择模板')"
      width="560px"
    >
      <div class="template-grid">
        <div
          v-for="tpl in pageTemplates"
          :key="tpl.name"
          class="template-card"
          @click="applyTemplate(tpl)"
        >
          <el-icon size="32">
            <component :is="tpl.icon" />
          </el-icon>
          <span>{{ tpl.name }}</span>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import draggable from 'vuedraggable'
import {
  Plus, Close, View, Top, Bottom, CopyDocument, Hide,
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getComponentByType, createDefaultBlock,
  pageTemplates,
} from './registry'
import { pageBuilderApi } from '@/api'
import type { BlockData, TableRecord } from '@/api'
import BlockRenderers from './block-renderers.vue'
import EditorToolbar from './components/EditorToolbar.vue'
import ComponentSidebar from './components/ComponentSidebar.vue'
import PropsPanel from './components/PropsPanel.vue'
import { useEditorHistory } from './composables/useEditorHistory'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()

// ============ 状态 ============
const blocks = ref<BlockData[]>([])
const selectedBlockId = ref<string | null>(null)
const saving = ref(false)
const publishing = ref(false)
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

// ============ 撤销/重做（使用提取的 composable） ============
// P0修复: 传入 pageId 避免跨页面历史污染
const {
  history, historyIndex, isRestoring,
  pushHistory, undo, redo, initHistory, debouncePushHistory, clearPersistedHistory,
} = useEditorHistory(blocks, pageInfo.id)

// ============ 计算属性 ============
const selectedBlock = computed(() => blocks.value.find(b => b.id === selectedBlockId.value) ?? null)
const visibleBlocks = computed(() => blocks.value.filter(b => !b.props._hidden))

// ============ 自动保存 ============
let autoSaveTimer: ReturnType<typeof setTimeout> | null = null
watch(blocks, () => {
  if (!pageInfo.id || isRestoring.value) return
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
    } catch (e) { console.warn('自动保存失败', e) }
  }, 3000)
  debouncePushHistory()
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
// 修复: 组件卸载时清理自动保存定时器，防止内存泄漏
onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
  if (autoSaveTimer) { clearTimeout(autoSaveTimer); autoSaveTimer = null }
})

// ============ 缩放控制 ============
const zoomIn = () => { zoom.value = Math.min(1.5, zoom.value + 0.1) }
const zoomOut = () => { zoom.value = Math.max(0.5, zoom.value - 0.1) }

// ============ 方法 ============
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

const goBack = () => router.push('/page-builder/list')

const loadPage = async () => {
  if (!pageInfo.id) return
  try {
    const data = await pageBuilderApi.detail(pageInfo.id) as TableRecord
    pageInfo.pageName = data.pageName as string || ''
    pageInfo.pageKey = data.pageKey as string || ''
    pageInfo.pageType = Number(data.pageType) || 0
    pageInfo.status = Number(data.status) || 0
    // 修复: JSON.parse 加 try-catch，防止 schema 无效 JSON 导致崩溃
    let loaded: BlockData[] = []
    try {
      loaded = data.schema ? JSON.parse(data.schema as string) : []
    } catch {
      loaded = []
      ElMessage.warning(t('页面数据格式异常，已重置'))
    }
    loaded.forEach((b: BlockData) => { if (b.props && b.props._hidden === undefined) b.props._hidden = false })
    blocks.value = loaded
    initHistory(blocks.value)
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
    if (!pageInfo.id && (data as TableRecord)?.id) pageInfo.id = (data as TableRecord).id as string
    // P0修复: 保存成功后清除持久化历史，避免旧历史残留
    clearPersistedHistory()
    ElMessage.success(t('保存成功'))
    autoSaved.value = true
    return true
  } catch { ElMessage.error(t('保存失败')); return false } finally { saving.value = false }
}

const handlePublish = async () => {
  const saved = await handleSave()
  if (!saved || !pageInfo.id) return
  await ElMessageBox.confirm(t('发布后小程序将立即生效，确定发布吗？'), t('发布确认'), { type: 'warning' })
  publishing.value = true
  try {
    await pageBuilderApi.publish(pageInfo.id)
    // P0修复: 发布成功后清除持久化历史
    clearPersistedHistory()
    ElMessage.success(t('发布成功！小程序已立即生效'))
  } catch { ElMessage.error(t('发布失败')) } finally { publishing.value = false }
}

const handlePreview = () => { previewVisible.value = true }

loadPage()
</script>

<style scoped>
.page-builder { height: 100vh; display: flex; flex-direction: column; background: #f0f2f5; }

/* ==================== 主体布局 ==================== */
.builder-body { flex: 1; display: flex; overflow: hidden; }
.builder-sidebar--right { width: 260px; background: #fff; border-right: none; border-left: 1px solid #e8e8e8; display: flex; flex-direction: column; flex-shrink: 0; }

/* ==================== 画布 ==================== */
.builder-canvas-wrapper {
  flex: 1; display: flex; justify-content: center; align-items: flex-start;
  padding: 24px; overflow: auto; transition: background 0.2s;
}
.canvas-phone-frame {
  background: #fff; border-radius: 24px;
  box-shadow: 0 8px 40px rgba(0,0,0,0.12); overflow: hidden; min-height: 600px;
  flex-shrink: 0;
}
.phone-statusbar {
  height: 36px; display: flex; align-items: center; justify-content: space-between;
  padding: 0 16px; font-size: 12px; background: #fff; border-bottom: 1px solid #f5f5f5;
}
.phone-statusbar-icons { font-size: 10px; }
.canvas-drop-zone { min-height: 560px; padding: 0; transition: background 0.15s; }
.canvas-drop-zone.drag-over { background: rgba(79, 70, 229, 0.04); outline: 2px dashed #4f46e5; outline-offset: -4px; }
.canvas-blocks { min-height: 560px; }

.canvas-block { position: relative; border: 2px solid transparent; transition: all 0.15s; }
.canvas-block:hover { border-color: #c7d2fe; }
.canvas-block--active { border-color: #4f46e5; box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.12); }
.canvas-block--hidden { opacity: 0.4; }

.block-ghost { opacity: 0.3; background: #e0e7ff !important; border: 2px dashed #6366f1 !important; border-radius: 8px; }
.block-chosen { cursor: grabbing; }
.block-dragging { opacity: 0.8; box-shadow: 0 8px 24px rgba(79, 70, 229, 0.2); }

.block-toolbar {
  position: absolute; top: -28px; left: 0; right: 0;
  background: #1f2937; color: #fff; padding: 3px 8px;
  display: flex; align-items: center; justify-content: space-between;
  font-size: 11px; z-index: 100; border-radius: 6px 6px 0 0;
  box-shadow: 0 4px 12px rgba(0,0,0,0.15);
}
.block-handle { cursor: grab; font-size: 14px; line-height: 1; padding: 0 4px; }
.block-handle:active { cursor: grabbing; }
.block-type { flex: 1; text-align: center; font-size: 11px; opacity: 0.8; }
.block-actions { display: flex; gap: 8px; align-items: center; }
.block-action { cursor: pointer; font-size: 13px; transition: opacity 0.15s; }
.block-action:hover { opacity: 0.7; }
.block-delete:hover { color: #f87171; }

.block-mini-handle {
  position: absolute; top: 2px; left: 2px;
  width: 20px; height: 20px; border-radius: 4px; background: rgba(0,0,0,0.3); color: #fff;
  display: flex; align-items: center; justify-content: center; cursor: grab; font-size: 12px;
  opacity: 0; transition: opacity 0.15s; z-index: 15;
}
.canvas-block:hover .block-mini-handle { opacity: 0.7; }
.block-mini-handle:hover { opacity: 1 !important; }

.block-type-badge {
  position: absolute; bottom: -1px; right: -1px;
  background: linear-gradient(135deg, #4f46e5, #6366f1); color: #fff;
  font-size: 9px; padding: 2px 8px; border-radius: 0 0 8px 0;
  z-index: 10; font-family: 'SF Mono', Consolas, monospace; font-weight: 600;
  box-shadow: 0 2px 8px rgba(79, 70, 229, 0.3);
}

.block-hidden-badge {
  position: absolute; top: 4px; right: 4px;
  background: rgba(0,0,0,0.5); color: #fbbf24;
  font-size: 10px; padding: 2px 8px; border-radius: 4px; z-index: 10;
  display: flex; align-items: center; gap: 4px;
}

.canvas-empty {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 80px 0; color: #c0c4cc;
}
.canvas-empty-icon {
  width: 80px; height: 80px; border-radius: 50%; background: #f5f7fa;
  display: flex; align-items: center; justify-content: center; margin-bottom: 16px;
}
.canvas-empty-title { font-size: 15px; font-weight: 600; color: #606266; margin-bottom: 4px; }
.canvas-empty-desc { font-size: 13px; color: #c0c4cc; margin-bottom: 12px; }

/* ==================== 预览 ==================== */
.preview-dialog :deep(.el-dialog__body) { padding: 0; }
.preview-phone { width: 375px; height: 667px; margin: 0 auto; background: #fff; overflow-y: auto; }
.preview-phone-screen { min-height: 100%; }

/* ==================== 模板 ==================== */
.template-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; }
.template-card {
  display: flex; flex-direction: column; align-items: center; gap: 8px;
  padding: 24px 16px; border: 2px solid #ebeef5; border-radius: 12px;
  cursor: pointer; transition: all 0.2s;
}
.template-card:hover { border-color: #4f46e5; background: #f5f3ff; transform: translateY(-2px); box-shadow: 0 4px 12px rgba(79, 70, 229, 0.15); }
.template-card span { font-size: 14px; font-weight: 500; }

:deep(.el-segmented) { --el-border-radius-base: 6px; }
</style>
