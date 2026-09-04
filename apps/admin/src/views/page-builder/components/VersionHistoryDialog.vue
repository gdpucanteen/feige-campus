<template>
  <el-dialog
    :model-value="visible"
    :title="t('版本历史')"
    width="620px"
    @close="$emit('close')"
  >
    <div v-loading="loading" class="version-list">
      <div v-if="!loading && versions.length === 0" class="version-empty">
        {{ t('暂无版本记录') }}
      </div>
      <div
        v-for="version in versions"
        :key="version.id"
        class="version-row"
      >
        <div class="version-main">
          <span class="version-number">v{{ version.revisionNo }}</span>
          <el-tag v-if="String(version.id) === String(draftVersionId)" size="small">{{ t('草稿') }}</el-tag>
          <el-tag v-if="String(version.id) === String(publishedVersionId)" size="small" type="success">{{ t('已发布') }}</el-tag>
          <span class="version-source">{{ version.source }}</span>
        </div>
        <div class="version-meta">
          <span>{{ version.createdBy || t('系统') }}</span>
          <span>{{ formatTime(version.createdAt) }}</span>
        </div>
        <el-button
          size="small"
          :disabled="String(version.id) === String(draftVersionId)"
          @click="$emit('rollback', String(version.id))"
        >{{ t('回滚为草稿') }}</el-button>
      </div>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { PageTemplateRevision } from '@/api/types'

defineProps<{
  visible: boolean
  loading: boolean
  versions: PageTemplateRevision[]
  draftVersionId?: string
  publishedVersionId?: string
}>()

defineEmits<{
  close: []
  rollback: [revisionId: string]
}>()

const { t } = useI18n()
const formatTime = (value?: string) => value ? new Date(value).toLocaleString() : '-'
</script>

<style scoped>
.version-list { min-height: 120px; }
.version-empty { padding: 48px 0; color: #909399; text-align: center; }
.version-row { display: flex; align-items: center; gap: 12px; padding: 12px 0; border-bottom: 1px solid #ebeef5; }
.version-row:last-child { border-bottom: 0; }
.version-main { display: flex; align-items: center; gap: 8px; min-width: 190px; }
.version-number { font-weight: 600; color: #303133; }
.version-source { color: #909399; font-size: 12px; }
.version-meta { display: flex; flex: 1; flex-direction: column; gap: 3px; color: #909399; font-size: 12px; }
</style>
