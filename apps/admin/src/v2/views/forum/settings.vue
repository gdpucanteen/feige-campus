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
                :title="t('admin.v2.forumSettings.effectiveNote')" />

      <el-form v-if="values" label-width="260px">
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupFlood') }}</h4>
        <el-form-item v-for="meta in FLOOD_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-switch v-if="meta.binary" v-model="binaryDraft[meta.key]"
                     :active-text="t('admin.v2.forumSettings.switchOn')"
                     :inactive-text="t('admin.v2.forumSettings.switchOff')" />
          <el-input-number v-else v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupSocial') }}</h4>
        <el-form-item v-for="meta in SOCIAL_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-input-number v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupContent') }}</h4>
        <el-form-item v-for="meta in CONTENT_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-switch v-if="meta.binary" v-model="binaryDraft[meta.key]"
                     :active-text="t('admin.v2.forumSettings.switchOn')"
                     :inactive-text="t('admin.v2.forumSettings.switchOff')" />
          <el-input-number v-else v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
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
 * 服务端事实：values 键集 = 服务端注册表（整数语义）；expectedVersion 乐观锁 +
 * 变更理由必填（落 forum_setting.reason 行内审计）；保存后重启生效（compose-once 如实提示）。
 * 键的分组/文案在前端维护一份展示元数据——键名与取值域的真源仍是服务端注册表，
 * 前端只负责把这些整数框/开关摆好看。
 * 匿名发布开关（匿名功能 D11）：content.anonymousPostingEnabled 为 0/1 语义、注册表默认 1。
 * 保存走服务端 merge（P1-10）补丁语义：前端只发 dirty 键，未提交键不会被重置。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

type KeyMeta = { key: string; label: string; min: number; max: number; hint: string; binary?: boolean; defaultValue?: number }

/**
 * 防注水/机审（2026-10-24 新增四键）：摆在最前（运营最常调的治理旋钮）。
 * binary 键是 0/1 语义，前端用开关渲染、提交时折算回整数。
 */
const FLOOD_KEYS: KeyMeta[] = [
  { key: 'social.commentIntervalSeconds', label: 'admin.v2.forumSettings.commentInterval',
    min: 0, max: 600, hint: t('admin.v2.forumSettings.commentIntervalHint') },
  { key: 'social.commentDailyLimit', label: 'admin.v2.forumSettings.commentDailyLimit',
    min: 0, max: 2000, hint: t('admin.v2.forumSettings.commentDailyLimitHint') },
  { key: 'social.commentMachineReviewEnabled', label: 'admin.v2.forumSettings.commentMachineReview',
    min: 0, max: 1, hint: t('admin.v2.forumSettings.commentMachineReviewHint'), binary: true },
  { key: 'content.machineReviewEnabled', label: 'admin.v2.forumSettings.contentMachineReview',
    min: 0, max: 1, hint: t('admin.v2.forumSettings.contentMachineReviewHint'), binary: true },
]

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
  // 匿名发布开关（匿名功能 D11）：0/1 开关，注册表默认 1（开）。键已在注册表落地，
  // values 恒含此键；保存走服务端 merge（P1-10），未提交键不会被本次保存重置。
  { key: 'content.anonymousPostingEnabled', label: 'admin.v2.forumSettings.anonymousPosting', min: 0, max: 1,
    hint: t('admin.v2.forumSettings.anonymousPostingHint'), binary: true, defaultValue: 1 },
]

const ALL_KEYS = [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS].map((meta) => meta.key)

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const draft = ref<Record<string, number>>({})
/** 0/1 语义键的开关镜像（switch 只吃 boolean，提交前折算回整数）。 */
const binaryDraft = ref<Record<string, boolean>>({})
const reason = ref('')

/** 服务端 values 缺键时的读数口径：按 meta.defaultValue（如匿名发布注册表默认开=1），没声明才折 0。 */
function currentOf(key: string, source: AdminForumSettings['values'] | null): number {
  const meta = [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS].find((item) => item.key === key)
  return Number(source?.[key] ?? meta?.defaultValue ?? 0)
}

const dirty = computed(() => ALL_KEYS.some((key) => {
  if (!values.value) return false
  const current = currentOf(key, values.value)
  const meta = [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS].find((item) => item.key === key)
  const proposed = meta?.binary ? (binaryDraft.value[key] ? 1 : 0) : Number(draft.value[key])
  return proposed !== current
}))

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    const next: Record<string, number> = {}
    const binaries: Record<string, boolean> = {}
    for (const key of ALL_KEYS) {
      const value = currentOf(key, data.values)
      next[key] = value
      const meta = [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS].find((item) => item.key === key)
      if (meta?.binary) binaries[key] = value === 1
    }
    draft.value = next
    binaryDraft.value = binaries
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
  for (const meta of [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS]) {
    const current = currentOf(meta.key, values.value)
    const proposed = meta.binary ? (binaryDraft.value[meta.key] ? 1 : 0) : Number(draft.value[meta.key])
    if (proposed !== current) overrides[meta.key] = proposed
  }
  saving.value = true
  try {
    const saved = await updateForumSettings({ expectedVersion: version.value, reason: text, overrides })
    version.value = saved.version
    values.value = saved.values
    const next: Record<string, number> = {}
    const binaries: Record<string, boolean> = {}
    for (const meta of [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS]) {
      const value = currentOf(meta.key, saved.values)
      next[meta.key] = value
      if (meta.binary) binaries[meta.key] = value === 1
    }
    draft.value = next
    binaryDraft.value = binaries
    reason.value = ''
    ElMessage.success(`${t('admin.v2.forumSettings.saved')}（${t('admin.v2.forumSettings.version')} ${version.value}）；${t('admin.v2.forumSettings.effectiveNote')}`)
  } catch (cause) {
    // P1-10：并发 409 后服务端版本已前进；不刷新基线，重试永远再撞 409。
    // 保留草稿（未保存改动不丢），只刷新 values/version 基线，核对后可直接重试保存。
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      try {
        const data = await getForumSettings()
        values.value = data.values
        version.value = data.version
      } catch {
        // 基线刷新失败时不掩盖原 409：仍按普通失败上屏原话
        ElMessage.error(describeActionFailure(cause))
        return
      }
      ElMessage.warning(t('admin.v2.forumSettings.conflictRefreshed'))
    } else {
      ElMessage.error(describeActionFailure(cause))
    }
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, draft, binaryDraft, version, reason, dirty, FLOOD_KEYS, SOCIAL_KEYS, CONTENT_KEYS })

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
