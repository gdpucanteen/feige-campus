<template>
  <div class="v2-forum-settings">
    <el-card>
      <template #header>
        <div class="v2-forum-settings__bar">
          <span class="v2-forum-settings__title">{{ t('admin.v2.forumSettings.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.forumSettings.version') }} {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" class="v2-forum-settings__note"
                :title="t('admin.v2.forumSettings.restartNote')" />

      <el-form v-if="values" label-width="220px">
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupSocial') }}</h4>
        <el-form-item v-for="meta in SOCIAL_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-input-number v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupContent') }}</h4>
        <el-form-item v-for="meta in CONTENT_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-input-number v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.forumSettings.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    :placeholder="t('admin.v2.forumSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="saving" @click="load">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="loading || saving" @click="save">
          {{ saving ? t('admin.v2.common.loading') : t('admin.v2.forumSettings.save') }}
        </el-button>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 论坛设置中心（论坛执行计划 B5）。
 *
 * 服务端事实：values 键集 = 服务端注册表（13 键，整数语义）；expectedVersion 乐观锁 +
 * 变更理由必填（落 forum_setting.reason 行内审计）；保存后重启生效（compose-once 如实提示）。
 * 键的分组/文案在前端维护一份展示元数据——键名与取值域的真源仍是服务端注册表，
 * 前端只负责把 13 个整数框摆好看。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

type KeyMeta = { key: string; label: string; min: number; max: number; hint: string }

const SOCIAL_KEYS: KeyMeta[] = [
  { key: 'social.commentPageSize', label: 'admin.v2.forumSettings.commentPageSize', min: 1, max: 100, hint: '1~100' },
  { key: 'social.replyPageSize', label: 'admin.v2.forumSettings.replyPageSize', min: 1, max: 100, hint: '1~100' },
  { key: 'social.reportFoldThreshold', label: 'admin.v2.forumSettings.foldThreshold', min: 3, max: 50, hint: '≥3' },
  { key: 'social.revokeWindowMinutes', label: 'admin.v2.forumSettings.revokeWindow', min: 1, max: 60, hint: '1~60 min' },
  { key: 'social.undeliveredFlushBatch', label: 'admin.v2.forumSettings.flushBatch', min: 1, max: 500, hint: '1~500' },
  { key: 'social.maxFoldersPerUser', label: 'admin.v2.forumSettings.maxFolders', min: 1, max: 100, hint: '1~100' },
]

const CONTENT_KEYS: KeyMeta[] = [
  { key: 'content.defaultPageSize', label: 'admin.v2.forumSettings.defaultPageSize', min: 1, max: 100, hint: '1~100' },
  { key: 'content.maxPageSize', label: 'admin.v2.forumSettings.maxPageSize', min: 10, max: 100, hint: '10~100' },
  { key: 'content.cacheTtlMinutes', label: 'admin.v2.forumSettings.cacheTtl', min: 1, max: 60, hint: '1~60 min' },
  { key: 'content.listCacheTtlMinutes', label: 'admin.v2.forumSettings.listCacheTtl', min: 1, max: 60, hint: '1~60 min' },
  { key: 'content.searchExcerptCodePoints', label: 'admin.v2.forumSettings.excerpt', min: 16, max: 500, hint: '16~500' },
  { key: 'content.defaultShareTtlDays', label: 'admin.v2.forumSettings.shareTtl', min: 1, max: 90, hint: '1~90 d' },
  { key: 'content.commentPageSize', label: 'admin.v2.forumSettings.detailCommentPageSize', min: 1, max: 100, hint: '1~100' },
]

const ALL_KEYS = [...SOCIAL_KEYS, ...CONTENT_KEYS].map((meta) => meta.key)

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const draft = ref<Record<string, number>>({})
const reason = ref('')

const dirty = computed(() => ALL_KEYS.some((key) => values.value
  && Number(draft.value[key]) !== Number(values.value?.[key])))

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    const next: Record<string, number> = {}
    for (const key of ALL_KEYS) next[key] = Number(data.values?.[key] ?? 0)
    draft.value = next
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.forumSettings.reasonTooShort'))
    return
  }
  if (!dirty.value) {
    ElMessage.warning(t('admin.v2.forumSettings.noChanges'))
    return
  }
  const overrides: Record<string, number> = {}
  for (const key of ALL_KEYS) {
    if (Number(draft.value[key]) !== Number(values.value?.[key] ?? 0)) overrides[key] = Number(draft.value[key])
  }
  saving.value = true
  try {
    const saved = await updateForumSettings({ expectedVersion: version.value, reason: text, overrides })
    version.value = saved.version
    values.value = saved.values
    const next: Record<string, number> = {}
    for (const key of ALL_KEYS) next[key] = Number(saved.values?.[key] ?? 0)
    draft.value = next
    reason.value = ''
    ElMessage.success(`${t('admin.v2.forumSettings.saved')}（${t('admin.v2.forumSettings.version')} ${version.value}）；${t('admin.v2.forumSettings.restartNote')}`)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, draft, version, reason, dirty, SOCIAL_KEYS, CONTENT_KEYS })

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-forum-settings__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-forum-settings__title {
  font-weight: 600;
}
.v2-forum-settings__note {
  margin-bottom: 12px;
}
.v2-forum-settings__group {
  margin: 8px 0;
  font-size: 14px;
  font-weight: 600;
}
.v2-forum-settings__hint {
  margin-left: 8px;
  color: #909399;
  font-size: 12px;
}
</style>
