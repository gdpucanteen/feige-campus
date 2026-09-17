<template>
  <div class="builder-toolbar">
    <div class="toolbar-left">
      <el-button
        :icon="ArrowLeft"
        circle
        size="small"
        :title="t('返回列表')"
        @click="$emit('back')"
      />
      <el-tag
        size="small"
        type="primary"
        effect="plain"
      >
        {{ pageInfo.pageType === 0 ? t('首页') : pageInfo.pageType === 1 ? t('自定义页') : t('活动页') }}
      </el-tag>
      <el-input
        :model-value="pageInfo.pageName"
        :placeholder="t('页面名称')"
        style="width: 160px"
        size="small"
        @update:model-value="(v: string) => $emit('update:pageInfo', { ...pageInfo, pageName: v })"
      />
      <el-input
        :model-value="pageInfo.pageKey"
        :placeholder="t('页面标识')"
        style="width: 130px"
        size="small"
        @update:model-value="(v: string) => $emit('update:pageInfo', { ...pageInfo, pageKey: v })"
      />
      <el-select
        :model-value="pageInfo.pageType"
        style="width: 110px"
        size="small"
        :placeholder="t('类型')"
        @update:model-value="(v: number) => $emit('update:pageInfo', { ...pageInfo, pageType: v })"
      >
        <el-option
          :label="t('首页')"
          :value="0"
        />
        <el-option
          :label="t('自定义页')"
          :value="1"
        />
        <el-option
          :label="t('活动页')"
          :value="2"
        />
      </el-select>
    </div>

    <div class="toolbar-center">
      <el-button-group>
        <el-button
          :icon="RefreshLeft"
          :disabled="historyIndex <= 0"
          size="small"
          :title="t('撤销 (Ctrl+Z)')"
          @click="$emit('undo')"
        >{{ t('撤销') }}</el-button>
        <el-button
          :icon="RefreshRight"
          :disabled="historyIndex >= historyLength - 1"
          size="small"
          :title="t('重做 (Ctrl+Y)')"
          @click="$emit('redo')"
        >{{ t('重做') }}</el-button>
      </el-button-group>

      <el-divider direction="vertical" />

      <el-segmented
        :model-value="deviceType"
        :options="deviceOptions"
        size="small"
        @update:model-value="(v: 'mobile' | 'tablet') => $emit('update:deviceType', v)"
      />

      <div class="zoom-control">
        <el-button
          text
          size="small"
          :disabled="zoom <= 0.5"
          :title="t('缩小')"
          @click="$emit('zoomOut')"
        >
          <el-icon><ZoomOut /></el-icon>
        </el-button>
        <span class="zoom-value">{{ Math.round(zoom * 100) }}%</span>
        <el-button
          text
          size="small"
          :disabled="zoom >= 2"
          :title="t('放大')"
          @click="$emit('zoomIn')"
        >
          <el-icon><ZoomIn /></el-icon>
        </el-button>
        <el-button
          text
          size="small"
          :title="t('重置缩放')"
          @click="$emit('resetZoom')"
        >
          1:1
        </el-button>
      </div>

      <el-divider direction="vertical" />

      <span
        class="toolbar-info"
        :class="{ 'toolbar-info--warn': blockCount >= BLOCK_WARN, 'toolbar-info--danger': blockCount >= BLOCK_LIMIT }"
        :title="blockCount >= BLOCK_WARN ? t(`组件数接近上限（${BLOCK_LIMIT} 个），保存时将校验`) : ''"
      >{{ t('组件') }}: {{ blockCount }}/{{ BLOCK_LIMIT }}</span>
      <el-tag v-if="editorState && editorState !== 'clean'" size="small" :type="editorState === 'conflict' ? 'danger' : 'warning'">
        {{ editorStateText }}
      </el-tag>
      <span
        v-if="autoSaved"
        class="toolbar-auto-saved"
      >✓ {{ t('已自动保存') }}</span>
    </div>

    <div class="toolbar-right">
      <el-button
        :icon="QuestionFilled"
        size="small"
        circle
        :title="t('快捷键（按 ? 查看）')"
        @click="$emit('showShortcuts')"
      />
      <el-button
        :icon="Files"
        size="small"
        @click="$emit('showTemplates')"
      >{{ t('模板') }}</el-button>
      <el-button
        :icon="Files"
        size="small"
        :title="t('版本历史')"
        @click="$emit('versionHistory')"
      >{{ t('版本') }}</el-button>
      <el-button
        :icon="View"
        size="small"
        @click="$emit('preview')"
      >{{ t('预览') }}</el-button>
      <el-button
        :icon="Monitor"
        size="small"
        :title="t('admin.pageBuilder.pcFullscreen')"
        @click="$emit('pcPreview')"
      >{{ t('admin.pageBuilder.pcFullscreen') }}</el-button>
      <el-button
        type="success"
        :icon="Check"
        :loading="saving"
        size="small"
        @click="$emit('save')"
      >{{ t('保存') }}</el-button>
      <el-button
        type="primary"
        :icon="Promotion"
        :loading="publishing"
        size="small"
        @click="$emit('publish')"
      >{{ t('发布') }}</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import {
  ArrowLeft, RefreshLeft, RefreshRight, Files, View, Check, Promotion,
  ZoomIn, ZoomOut, QuestionFilled, Monitor,
} from '@element-plus/icons-vue'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { MAX_BLOCKS } from '@feige/page-renderer-schema'
const { t } = useI18n()

/** 组件数预警阈值：>=90 变黄，>=100 变红并拒绝新增 */
const BLOCK_LIMIT = MAX_BLOCKS
const BLOCK_WARN = Math.floor(MAX_BLOCKS * 0.9)

interface PageInfo {
  id: string
  pageName: string
  pageKey: string
  pageType: number
  status: number
}

const props = defineProps<{
  pageInfo: PageInfo
  historyIndex: number
  historyLength: number
  deviceType: 'mobile' | 'tablet'
  zoom: number
  blockCount: number
  autoSaved: boolean
  saving: boolean
  publishing: boolean
  editorState?: string
}>()

const editorStateText = computed(() => ({
  dirty: t('有未保存修改'),
  saving: t('保存中'),
  save_failed: t('保存失败'),
  conflict: t('存在并发冲突'),
  publishing: t('发布中'),
  publish_failed: t('发布失败'),
  published: t('已发布'),
}[props.editorState || ''] || ''))

defineEmits<{
  back: []
  undo: []
  redo: []
  zoomIn: []
  zoomOut: []
  resetZoom: []
  preview: []
  save: []
  publish: []
  showTemplates: []
  versionHistory: []
  showShortcuts: []
  pcPreview: []
  'update:pageInfo': [PageInfo]
  'update:deviceType': ['mobile' | 'tablet']
}>()

const deviceOptions = [
  { label: t('📱 手机'), value: 'mobile' },
  { label: t('📋 平板'), value: 'tablet' },
]
</script>

<style scoped>
.builder-toolbar {
  display: flex; justify-content: space-between; align-items: center;
  padding: 6px 16px; background: var(--feige-header-bg); box-shadow: var(--feige-shadow-sm);
  z-index: 10; flex-wrap: nowrap; gap: 8px; min-height: 48px;
}
.toolbar-left, .toolbar-right { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.toolbar-center { display: flex; align-items: center; gap: 8px; flex: 1; justify-content: center; }
.zoom-control { display: flex; align-items: center; gap: 2px; }
.zoom-value { font-size: 11px; color: var(--feige-text-secondary); min-width: 36px; text-align: center; font-family: 'SF Mono', Consolas, monospace; }
.toolbar-info { font-size: 11px; color: var(--feige-text-secondary); white-space: nowrap; }
.toolbar-info--warn { color: #e6a23c; font-weight: 600; }
.toolbar-info--danger { color: #f56c6c; font-weight: 700; }
.toolbar-auto-saved { font-size: 10px; color: #67c23a; white-space: nowrap; }
</style>
