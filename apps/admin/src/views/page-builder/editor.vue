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
      :editor-state="editorState"
      :auto-saved="autoSaved"
      :saving="saving"
      :publishing="publishing"
      @back="goBack"
      @undo="undo"
      @redo="redo"
      @zoom-in="zoomIn"
      @zoom-out="zoomOut"
      @reset-zoom="resetZoom"
      @preview="handlePreview"
      @pc-preview="handlePcPreview"
      @save="handleSave"
      @publish="handlePublish"
      @show-templates="showTemplates = true"
      @show-shortcuts="showShortcutsHelp = true"
      @version-history="openVersionHistory"
      @update:page-info="(v) => Object.assign(pageInfo, v)"
      @update:device-type="(v) => deviceType = v"
    />

    <!-- P0-7: 冲突解决告警条（非模态，用户三选一） -->
    <el-alert
      v-if="editorState === 'conflict'"
      class="conflict-alert"
      type="error"
      :title="t('页面已被其他管理员修改，自动保存已暂停')"
      :closable="false"
    >
      <div class="conflict-actions">
        <el-button
          size="small"
          type="primary"
          @click="reloadFromServer"
        >{{ t('加载服务端最新版本（丢弃本地修改）') }}</el-button>
        <el-button
          size="small"
          @click="resumeEditing"
        >{{ t('以我的版本继续编辑') }}</el-button>
      </div>
    </el-alert>

    <div class="builder-body">
      <!-- ==================== 左侧组件库 ==================== -->
      <ComponentSidebar
        @drag-start="onDragStart"
        @add-block="addBlock"
      />

      <!-- ==================== 中间画布 ==================== -->
      <div
        class="builder-canvas-wrapper"
        @wheel="onCanvasWheel"
      >
        <!-- P0-1 修复双重缩放：外层 viewport 承担布局宽度（基准宽×zoom），内层 frame 固定宽度仅做 scale -->
        <div
          class="canvas-viewport"
          :style="{ width: canvasViewportWidth }"
        >
          <div
            class="canvas-phone-frame"
            :style="canvasFrameStyle"
          >
            <div class="phone-statusbar">
              <span>9:41</span>
              <span class="phone-statusbar-icons">📶 🔋</span>
            </div>

            <div
              class="canvas-drop-zone"
              :class="{ 'drag-over': isDragOver }"
              :style="{ background: pageSettings.bgColor || '#f5f5f5' }"
              @dragover.prevent="onDragOver"
              @dragleave="isDragOver = false; dropIndex = null"
              @drop.prevent="onDrop($event)"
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
                      'canvas-block--hidden': element.props._hidden,
                      'canvas-block--invalid': invalidBlockIds.includes(element.id),
                      'drop-before': dropIndex === index,
                      'drop-after': dropIndex === blocks.length && index === blocks.length - 1,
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
      </div>

      <!-- ==================== 右侧属性面板 ==================== -->
      <PropsPanel
        :selected-block="selectedBlock"
        :page-settings="pageSettings"
        @close="selectedBlockId = null"
        @change="pushHistory"
        @update:page-settings="(v) => pageSettings = v"
      />
    </div>

    <!-- 预览弹窗 -->
    <el-dialog
      v-model="previewVisible"
      :title="t('页面预览')"
      width="375px"
      class="preview-dialog"
      :close-on-click-modal="true"
    >
      <div class="preview-phone">
        <div
          class="preview-phone-screen"
          :style="{ background: pageSettings.bgColor || '#f5f5f5' }"
        >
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

    <!-- 模板库弹窗（系统模板 / 我的模板 / 云端模板 / 导入导出） -->
    <TemplateLibraryDialog
      :visible="showTemplates"
      :blocks="blocks"
      :user-templates="userTemplates"
      :cloud-templates="cloudTemplates"
      :cloud-loading="cloudLoading"
      :cloud-saving="cloudSaving"
      :is-mine="isMine"
      @close="showTemplates = false"
      @apply-system-template="applyTemplate"
      @apply-user-template="applyUserTemplate"
      @remove-user-template="removeTemplate"
      @save-as-template="handleSaveAsTemplate"
      @apply-cloud-template="applyCloudTemplate"
      @remove-cloud-template="handleRemoveCloudTemplate"
      @save-as-cloud-template="handleSaveAsCloudTemplate"
      @refresh-cloud-templates="handleRefreshCloudTemplates"
      @search-cloud-templates="handleRefreshCloudTemplates"
      @export-json="handleExportJson"
      @import-json="handleImportJson"
    />

    <!-- P0-3: 快捷键帮助浮层（按 ? 切换） -->
    <el-dialog
      v-model="showShortcutsHelp"
      :title="t('快捷键')"
      width="420px"
    >
      <table class="shortcut-table">
        <thead>
          <tr>
            <th>{{ t('按键') }}</th>
            <th>{{ t('行为') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr><td>Delete / Backspace</td><td>{{ t('删除选中组件') }}</td></tr>
          <tr><td>Esc</td><td>{{ t('取消选中') }}</td></tr>
          <tr><td>Ctrl/Cmd + D</td><td>{{ t('复制选中组件') }}</td></tr>
          <tr><td>Ctrl/Cmd + C / V</td><td>{{ t('内部剪贴板复制 / 粘贴组件') }}</td></tr>
          <tr><td>↑ / ↓</td><td>{{ t('选中组件上移 / 下移一位') }}</td></tr>
          <tr><td>Alt + ↑ / ↓</td><td>{{ t('移到顶部 / 底部') }}</td></tr>
          <tr><td>Ctrl/Cmd + Z / Shift+Z / Y</td><td>{{ t('撤销 / 重做') }}</td></tr>
          <tr><td>Ctrl/Cmd + S</td><td>{{ t('保存') }}</td></tr>
          <tr><td>+ / -</td><td>{{ t('画布缩放') }}</td></tr>
          <tr><td>Ctrl+0</td><td>{{ t('重置缩放') }}</td></tr>
          <tr><td>?</td><td>{{ t('显示 / 隐藏本帮助') }}</td></tr>
        </tbody>
      </table>
    </el-dialog>

    <VersionHistoryDialog
      :visible="versionHistoryVisible"
      :loading="versionsLoading"
      :versions="versions"
      :draft-version-id="pageInfo.draftVersionId"
      :published-version-id="pageInfo.publishedVersionId"
      @close="versionHistoryVisible = false"
      @rollback="rollbackToVersion"
    />
  </div>
</template>

<script setup lang="ts">
import draggable from 'vuedraggable'
import {
  Plus, Close, View, Top, Bottom, CopyDocument, Hide,
} from '@element-plus/icons-vue'
import EditorToolbar from './components/EditorToolbar.vue'
import ComponentSidebar from './components/ComponentSidebar.vue'
import PropsPanel from './components/PropsPanel.vue'
import VersionHistoryDialog from './components/VersionHistoryDialog.vue'
import TemplateLibraryDialog from './components/TemplateLibraryDialog.vue'
import { usePageEditor, ZOOM_MAX, ZOOM_MIN } from './composables/usePageEditor'
import { usePageTemplates, validateSchemaText, type UserPageTemplate } from './composables/usePageTemplates'
import { useCloudTemplates } from './composables/useCloudTemplates'
import { useAuthStore } from '@/stores/auth'
import type { PageBuilderTemplate } from '@/api/types'
import { watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'

const { t } = useI18n()

// PB-EDITOR-02修复: editor.vue 现在使用 usePageEditor composable，消除重复逻辑
const {
  // 状态
  blocks, selectedBlockId, saving, publishing, previewVisible, showTemplates,
  isDragOver, autoSaved, pageSettings, invalidBlockIds, dropIndex, showShortcutsHelp,
  deviceType, zoom, pageInfo, history, historyIndex,
  editorState, versions, versionsLoading, versionHistoryVisible,
  selectedBlock, visibleBlocks,
  // P0-1 缩放
  canvasViewportWidth, canvasFrameStyle, zoomIn, zoomOut, resetZoom,
  // 方法
  goBack, undo, redo, handlePreview, handleSave, handlePublish,
  onDragStart, onDragOver, onDragStartCanvas, onDragEnd, onDrop,
  addBlock, deleteBlock, moveUp, moveDown, duplicateBlock, toggleBlockVisibility,
  applyTemplate, getCompName, getBlockRenderer, pushHistory, openVersionHistory, rollbackToVersion,
  checkBlockCapacity,
  reloadFromServer, resumeEditing,
} = usePageEditor()

// ============ P1-6: 模板库 / JSON 导入导出 ============
const { userTemplates, saveAsTemplate, removeTemplate, importSchemaText, exportSchemaJson } = usePageTemplates()

// ============ P1-6 云端模板库 ============
const {
  cloudTemplates, cloudLoading, cloudLoaded, cloudSaving, currentActor,
  loadCloudTemplates, saveAsCloudTemplate, removeCloudTemplate, isMine,
} = useCloudTemplates()
// v8-r2 F-1: 注入当前管理员账号标识——"我的模板"标记与删除按钮的体验性预判（权限以后端为准）
currentActor.value = useAuthStore().userId || ''

/** V58 工程三: PC 端全屏渲染 — 打开 /page-builder/preview/:id（需先保存） */
const handlePcPreview = () => {
  if (!pageInfo.id) {
    ElMessage.warning(t('admin.pageBuilder.saveFirst'))
    return
  }
  window.open(`/page-builder/preview/${pageInfo.id}`, '_blank')
}

/** 应用云端模板：与本地模板同一条校验 + 载入链路（确认 → parsePageSchema 校验 → 100 块预检 → 整页替换） */
const applyCloudTemplate = async (tpl: PageBuilderTemplate) => {
  try {
    await ElMessageBox.confirm(
      t(`应用云端模板「${tpl.name}」将替换当前页面内容，确定吗？`),
      t('应用模板'),
      { type: 'warning' },
    )
  } catch { return }
  const result = validateSchemaText(tpl.schema)
  if (!result.ok) {
    ElMessage.error(t('模板数据校验失败，已取消应用'))
    return
  }
  if (!checkBlockCapacity(result.blocks.length, true)) return
  result.blocks.forEach((b) => { b.props._hidden = false })
  blocks.value = result.blocks
  pageSettings.value = result.settings
  selectedBlockId.value = null
  showTemplates.value = false
  pushHistory()
  ElMessage.success(t('模板已应用'))
}

const handleSaveAsCloudTemplate = async (payload: { name: string; description?: string }) => {
  await saveAsCloudTemplate(payload.name, blocks.value, pageSettings.value, payload.description)
}

const handleRemoveCloudTemplate = async (id: string) => {
  await removeCloudTemplate(id)
}

const handleRefreshCloudTemplates = (keyword?: string) => {
  loadCloudTemplates(keyword)
}

// 首次打开模板库时拉取云端列表（本地模板本就同步可用）
watch(showTemplates, (visible) => {
  if (visible && !cloudLoaded.value && !cloudLoading.value) {
    loadCloudTemplates()
  }
})


const handleSaveAsTemplate = (name: string) => {
  saveAsTemplate(name, blocks.value, pageSettings.value)
}

/** 应用用户模板：先整体确认，再校验 schema 后整页替换 */
const applyUserTemplate = async (tpl: UserPageTemplate) => {
  try {
    await ElMessageBox.confirm(
      t(`应用模板「${tpl.name}」将替换当前页面内容，确定吗？`),
      t('应用模板'),
      { type: 'warning' },
    )
  } catch { return }
  const result = validateSchemaText(tpl.schema)
  if (!result.ok) {
    ElMessage.error(t('模板数据校验失败，已取消应用'))
    return
  }
  // V3-R3-4: 整页替换前预检 100 块上限（与 addBlock/保存校验同口径）
  if (!checkBlockCapacity(result.blocks.length, true)) return
  result.blocks.forEach((b) => { b.props._hidden = false })
  blocks.value = result.blocks
  pageSettings.value = result.settings
  selectedBlockId.value = null
  showTemplates.value = false
  pushHistory()
  ElMessage.success(t('模板已应用'))
}

const handleExportJson = () => {
  exportSchemaJson(blocks.value, pageSettings.value, `${pageInfo.pageKey || 'page'}-schema.json`)
}

const handleImportJson = (text: string) => {
  if (!text) { ElMessage.error(t('导入失败：无法读取文件')); return }
  const result = importSchemaText(text)
  if (!result.ok) return
  // V3-R3-4: 整页替换前预检 100 块上限，超限提示与模板应用/addBlock 同一口径
  if (!checkBlockCapacity(result.blocks.length, true)) return
  blocks.value = result.blocks
  pageSettings.value = result.settings
  selectedBlockId.value = null
  showTemplates.value = false
  pushHistory()
  ElMessage.success(t('导入成功'))
}

// ============ P0-1: Ctrl+滚轮缩放画布 ============
const onCanvasWheel = (e: WheelEvent) => {
  if (!e.ctrlKey && !e.metaKey) return
  e.preventDefault()
  const step = e.deltaY < 0 ? 0.1 : -0.1
  zoom.value = Math.min(ZOOM_MAX, Math.max(ZOOM_MIN, Math.round((zoom.value + step) * 10) / 10))
}
</script>

<style scoped>
.page-builder { height: 100vh; display: flex; flex-direction: column; background: var(--feige-main-bg); }

.conflict-alert { border-radius: 0; }
.conflict-actions { display: flex; gap: 8px; margin-top: 8px; }

/* ==================== 主体布局 ==================== */
.builder-body { flex: 1; display: flex; overflow: hidden; }
.builder-sidebar--right { width: 260px; background: var(--feige-header-bg); border-right: none; border-left: 1px solid var(--feige-border-color); display: flex; flex-direction: column; flex-shrink: 0; }

/* ==================== 画布 ==================== */
.builder-canvas-wrapper {
  flex: 1; display: flex; justify-content: center; align-items: flex-start;
  padding: 24px; overflow: auto; transition: background 0.2s;
}
/* P0-1: viewport 是唯一承担布局尺寸的层，宽度 = 基准宽 × zoom */
.canvas-viewport { flex-shrink: 0; }
.canvas-phone-frame {
  background: var(--feige-header-bg); border-radius: 24px;
  box-shadow: var(--feige-shadow-xl); overflow: hidden; min-height: 600px;
}
.phone-statusbar {
  height: 36px; display: flex; align-items: center; justify-content: space-between;
  padding: 0 16px; font-size: 12px; background: var(--feige-header-bg); border-bottom: 1px solid #f5f5f5;
}
.phone-statusbar-icons { font-size: 10px; }
.canvas-drop-zone { min-height: 560px; padding: 0; transition: background 0.15s; }
.canvas-drop-zone.drag-over { background: rgba(79, 70, 229, 0.04); outline: 2px dashed #4f46e5; outline-offset: -4px; }
.canvas-blocks { min-height: 560px; }

.canvas-block { position: relative; border: 2px solid transparent; transition: all 0.15s var(--feige-ease-default), box-shadow 0.15s var(--feige-ease-default); }
.canvas-block:hover { border-color: #c7d2fe; }
.canvas-block--active { border-color: #4f46e5; box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.12); }
.canvas-block--hidden { opacity: 0.4; }
/* P0-2: 校验失败块红框高亮 */
.canvas-block--invalid { border-color: #f56c6c !important; box-shadow: 0 0 0 3px rgba(245, 108, 108, 0.15) !important; }

/* P0-5: 拖拽落点插入指示线 */
.canvas-block.drop-before::after {
  content: ''; position: absolute; top: -3px; left: 0; right: 0; height: 3px;
  background: #4f46e5; border-radius: 2px; z-index: 60; pointer-events: none;
}
.canvas-block.drop-before::before {
  content: ''; position: absolute; top: -6px; left: -2px; width: 9px; height: 9px;
  border-radius: 50%; background: #4f46e5; z-index: 60; pointer-events: none;
}
.canvas-block.drop-after::after {
  content: ''; position: absolute; bottom: -3px; left: 0; right: 0; height: 3px;
  background: #4f46e5; border-radius: 2px; z-index: 60; pointer-events: none;
}
.canvas-block.drop-after::before {
  content: ''; position: absolute; bottom: -6px; left: -2px; width: 9px; height: 9px;
  border-radius: 50%; background: #4f46e5; z-index: 60; pointer-events: none;
}

.block-ghost { opacity: 0.3; background: #e0e7ff !important; border: 2px dashed #6366f1 !important; border-radius: 8px; }
.block-chosen { cursor: grabbing; }
.block-dragging { opacity: 0.85; box-shadow: var(--feige-shadow-lg); transform: scale(0.99); }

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

/* ==================== 快捷键帮助 ==================== */
.shortcut-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.shortcut-table th, .shortcut-table td { text-align: left; padding: 6px 10px; border-bottom: 1px solid var(--feige-divider-color); }
.shortcut-table th { color: var(--feige-text-secondary); font-weight: 600; font-size: 12px; }
.shortcut-table td:first-child { font-family: 'SF Mono', Consolas, monospace; color: #4f46e5; white-space: nowrap; }

/* ==================== 预览 ==================== */
.preview-dialog :deep(.el-dialog__body) { padding: 0; }
.preview-phone { width: 375px; max-height: 70vh; margin: 0 auto; background: var(--feige-header-bg); overflow-y: auto; -webkit-overflow-scrolling: touch; }
.preview-phone-screen { min-height: 100%; }

:deep(.el-segmented) { --el-border-radius-base: 6px; }
</style>
