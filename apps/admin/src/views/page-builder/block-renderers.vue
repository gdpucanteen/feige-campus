<template>
  <div
    class="block-renderer"
    :style="wrapperStyle"
  >
    <div
      v-if="isSampleBusinessData"
      class="block-renderer__sample-data"
      data-testid="preview-sample-data"
      role="status"
    >
      {{ t('示例数据，仅用于编辑器预览') }}
    </div>

    <!-- P0-8: 画布 ErrorBoundary —— 单个渲染器抛错不再白屏整个画布 -->
    <ErrorBoundary :key="type">
      <component
        :is="renderer"
        v-if="renderer"
        :data="data"
        :preview="preview"
      />
      <div
        v-else
        style="padding:12px;color:#ccc;text-align:center;font-size:13px"
      >
        {{ t('未知组件') }}: {{ type }}
      </div>
    </ErrorBoundary>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ErrorBoundary } from '@feige/ui'
import { computeWrapperStyle } from '@feige/page-renderer-schema'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { getBlockRenderer } from './renderers/rendererMap'

const { t } = useI18n()
const { type, data, preview = false } = defineProps<{
  type: string
  data: TableRecord
  preview?: boolean
}>()

// P0-8: wrapper 样式统一走 schema 包 SSOT（admin 平台参数），不再手写字面量
const wrapperStyle = computed(() => computeWrapperStyle(data, 'admin'))
const renderer = computed(() => getBlockRenderer(type))

// Business blocks are rendered without user-scoped API calls in the admin editor.
// Keep that distinction visible so operators never mistake placeholders for live data.
const SAMPLE_BUSINESS_TYPES = new Set([
  'post-list', 'errand-list', 'lottery-wheel', 'clock-in-calendar', 'rating-card',
  'reward-list', 'exchange-grid', 'wallet-card', 'sign-calendar', 'seven-day-entry',
  'vip-card', 'invite-poster', 'schedule-table', 'plate-grid', 'chat-entry',
  'ai-chat-entry', 'rider-ranking', 'secondhand-list', 'party-list', 'activity-signup-list',
])
const isSampleBusinessData = computed(() => SAMPLE_BUSINESS_TYPES.has(type))
</script>

<style>
.block-renderer__sample-data {
  display: inline-flex;
  align-items: center;
  min-height: 20px;
  margin: 0 0 6px;
  padding: 2px 8px;
  border: 1px solid #f3d19e;
  border-radius: 4px;
  color: #8a5a00;
  background: #fdf6ec;
  font-size: 11px;
  line-height: 16px;
}
</style>
