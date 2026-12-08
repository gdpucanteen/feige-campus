<template>
  <div class="v2-forum-settings">
    <el-card>
      <template #header>
        <div class="v2-forum-settings__bar">
          <span class="v2-forum-settings__title">{{ t('admin.v2.forumSettings.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.forumSettings.version') }} {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button @click="openHistory">{{ t('admin.v2.forumSettings.historyButton') }}</el-button>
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
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupNotification') }}</h4>
        <el-form-item v-for="meta in NOTIFICATION_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-select v-if="meta.options" v-model="draft[meta.key]" class="v2-forum-settings__select">
            <el-option v-for="option in meta.options" :key="option.value" :value="option.value"
                       :label="t(option.label)" />
          </el-select>
          <el-switch v-else-if="meta.binary" v-model="binaryDraft[meta.key]"
                     :active-text="t('admin.v2.forumSettings.switchOn')"
                     :inactive-text="t('admin.v2.forumSettings.switchOff')" />
          <el-input-number v-else v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupProfile') }}</h4>
        <el-form-item v-for="meta in PROFILE_KEYS" :key="meta.key" :label="t(meta.label)">
          <el-select v-if="meta.options" v-model="draft[meta.key]" class="v2-forum-settings__select">
            <el-option v-for="option in meta.options" :key="option.value" :value="option.value"
                       :label="t(option.label)" />
          </el-select>
          <el-switch v-else-if="meta.binary" v-model="binaryDraft[meta.key]"
                     :active-text="t('admin.v2.forumSettings.switchOn')"
                     :inactive-text="t('admin.v2.forumSettings.switchOff')" />
          <el-input-number v-else v-model="draft[meta.key]" :min="meta.min" :max="meta.max" />
          <span class="v2-forum-settings__hint">{{ meta.hint }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.forumSettings.profileMenuDesignerEntry')">
          <el-button data-test="open-profile-menu-designer" @click="profileMenuDesignerOpen = true">
            {{ t('admin.v2.forumSettings.profileMenuDesignerOpen') }}
          </el-button>
          <span class="v2-forum-settings__hint">{{ t('admin.v2.forumSettings.profileMenuDesignerEntryHint') }}</span>
        </el-form-item>
        <h4 class="v2-forum-settings__group">{{ t('admin.v2.forumSettings.groupReaction') }}</h4>
        <el-form-item :label="t('admin.v2.forumSettings.reactionPublicKinds')">
          <el-checkbox-group v-model="publicKindsDraft">
            <el-checkbox v-for="kind in REACTION_KINDS" :key="kind" :value="kind">
              {{ t(`admin.v2.forumSettings.kind${kind}`) }}
            </el-checkbox>
          </el-checkbox-group>
          <span class="v2-forum-settings__hint">{{ t('admin.v2.forumSettings.reactionPublicKindsHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.forumSettings.reactionPrimaryKind')">
          <el-select v-model="primaryKindDraft" class="v2-forum-settings__select">
            <el-option v-for="kind in publicKindsDraft" :key="kind" :value="kind"
                       :label="t(`admin.v2.forumSettings.kind${kind}`)" />
          </el-select>
          <span class="v2-forum-settings__hint">{{ t('admin.v2.forumSettings.reactionPrimaryKindHint') }}</span>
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

    <el-drawer v-model="historyVisible" :title="t('admin.v2.forumSettings.historyTitle')" size="720px">
      <div v-loading="historyLoading">
        <el-empty v-if="!historyLoading && historyItems.length === 0"
                  :description="t('admin.v2.forumSettings.historyEmpty')" />
        <el-table v-else :data="historyItems" size="small">
          <el-table-column :label="t('admin.v2.forumSettings.historyAt')" width="170">
            <template #default="{ row }">{{ formatRfc3339(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.forumSettings.historyActor')" width="150">
            <template #default="{ row }">
              <span class="v2-forum-settings__mono">{{ row.actorRole ?? '-' }}</span>
              <div class="v2-forum-settings__hint">{{ row.actorId }}</div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.forumSettings.historyReason')" prop="reason" />
          <el-table-column :label="t('admin.v2.forumSettings.historyBefore')" min-width="180">
            <template #default="{ row }">
              <span class="v2-forum-settings__mono">{{ row.before || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.forumSettings.historyAfter')" min-width="180">
            <template #default="{ row }">
              <span class="v2-forum-settings__mono">{{ row.after || '-' }}</span>
            </template>
          </el-table-column>
        </el-table>
        <el-button v-if="historyHasMore" class="v2-forum-settings__more" :loading="historyLoading"
                   @click="loadHistory(true)">{{ t('admin.v2.forumSettings.historyLoadMore') }}</el-button>
      </div>
    </el-drawer>

    <ProfileMenuDesigner v-model="profileMenuDesignerOpen" @saved="load" />
  </div>
</template>

<script setup lang="ts">
/**
 * V2 论坛设置中心（论坛执行计划 B5）。
 *
 * 服务端事实：values 键集 = 服务端注册表（整数/档位字符串两种语义）；expectedVersion 乐观锁 +
 * 变更理由必填（落 forum_setting.reason 行内审计）；各域装配层按 Supplier 每次请求读当前缓存，
 * 保存后下一请求即生效（不需要重启，也不必等发布窗口）。
 * 键的分组/文案在前端维护一份展示元数据——键名与取值域的真源仍是服务端注册表，
 * 前端只负责把这些数字框/开关/档位摆好看。
 * 表态档位（reaction.publicKinds 为 CSV、reaction.primaryKind 为枚举名）是唯二的字符串键，
 * 写入口已放宽（override 值接受 string），前端按"可见档位 + 主档"两格提交。
 * 匿名发布开关（匿名功能 D11）：content.anonymousPostingEnabled 为 0/1 语义、注册表默认 1。
 * 保存走服务端 merge（P1-10）补丁语义：前端只发 dirty 键，未提交键不会被重置。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getForumSettingChanges, getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettingChange, AdminForumSettings } from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { describeActionFailure } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'
import ProfileMenuDesigner from './ProfileMenuDesigner.vue'

const { t } = useI18n()

type KeyMeta = {
  key: string
  label: string
  min: number
  max: number
  hint: string
  binary?: boolean
  defaultValue?: number
  /** 有候选档位的键用下拉，不再让运营记 0/1/2/3 的含义 */
  options?: { value: number; label: string }[]
}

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

/** 通知中心版式（2026-11-22）：0=旧横滚胶囊，1=4×2 宫格，2=2×4 卡片，3=5×2 Dock。 */
const NOTIFICATION_KEYS: KeyMeta[] = [
  { key: 'notifications.layoutMode', label: 'admin.v2.forumSettings.notificationLayout', min: 0, max: 3,
    hint: t('admin.v2.forumSettings.notificationLayoutHint'), defaultValue: 1,
    options: [
      { value: 0, label: 'admin.v2.forumSettings.notificationLayoutClassic' },
      { value: 1, label: 'admin.v2.forumSettings.notificationLayoutGrid' },
      { value: 2, label: 'admin.v2.forumSettings.notificationLayoutBento' },
      { value: 3, label: 'admin.v2.forumSettings.notificationLayoutDock' },
    ] },
]

/** 个人中心功能入口版式（2026-11-22）：0=旧单列，1=分组 4 列宫格，2=分组 2 列横卡，3=分组 5 列 Dock。 */
const PROFILE_KEYS: KeyMeta[] = [
  { key: 'profile.menuLayout', label: 'admin.v2.forumSettings.profileLayout', min: 0, max: 6,
    hint: t('admin.v2.forumSettings.profileLayoutHint'), defaultValue: 1,
    options: [
      { value: 0, label: 'admin.v2.forumSettings.profileLayoutClassic' },
      { value: 1, label: 'admin.v2.forumSettings.profileLayoutGrid' },
      { value: 2, label: 'admin.v2.forumSettings.profileLayoutBento' },
      { value: 3, label: 'admin.v2.forumSettings.profileLayoutDock' },
      { value: 4, label: 'admin.v2.forumSettings.profileLayoutTiles' },
      { value: 5, label: 'admin.v2.forumSettings.profileLayoutMosaic' },
      { value: 6, label: 'admin.v2.forumSettings.profileLayoutGlass' },
    ] },
]

const ALL_META = [...FLOOD_KEYS, ...SOCIAL_KEYS, ...CONTENT_KEYS, ...NOTIFICATION_KEYS, ...PROFILE_KEYS]
const ALL_KEYS = ALL_META.map((meta) => meta.key)

/**
 * 表态档位（B7-2）是注册表里唯二的字符串键：整数框摆不下，改用复选框 + 下拉。
 * 真源仍是服务端 REACTION_KIND_DOMAIN（新增档位必须两边同步，前端越界会被 400 拦下）。
 */
const REACTION_KINDS = ['LIKE', 'AGREE', 'INSIGHTFUL', 'FUNNY', 'SAD'] as const
const REACTION_PUBLIC_KEY = 'reaction.publicKinds'
const REACTION_PRIMARY_KEY = 'reaction.primaryKind'

const publicKindsDraft = ref<string[]>([...REACTION_KINDS])
const primaryKindDraft = ref<string>('LIKE')

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const draft = ref<Record<string, number>>({})
/** 0/1 语义键的开关镜像（switch 只吃 boolean，提交前折算回整数）。 */
const binaryDraft = ref<Record<string, boolean>>({})
const reason = ref('')
/** “我的”页功能入口可视化编排（低代码编辑器与设置中心共用同一组件）。 */
const profileMenuDesignerOpen = ref(false)

/** 服务端 values 缺键时的读数口径：按 meta.defaultValue（如匿名发布注册表默认开=1），没声明才折 0。 */
function currentOf(key: string, source: AdminForumSettings['values'] | null): number {
  const meta = ALL_META.find((item) => item.key === key)
  return Number(source?.[key] ?? meta?.defaultValue ?? 0)
}

const dirty = computed(() => {
  if (!values.value) return false
  for (const key of ALL_KEYS) {
    const current = currentOf(key, values.value)
    const meta = ALL_META.find((item) => item.key === key)
    if (meta?.binary) {
      if ((binaryDraft.value[key] ? 1 : 0) !== current) return true
      continue
    }
    // 数字框清空后是 null：清空 = 没动，不算 dirty（Number(null)=0 会把 min>=1 的键判成假改动）
    const raw = draft.value[key]
    if (!Number.isFinite(raw)) continue
    if (Number(raw) !== current) return true
  }
  const currentKinds = readPublicKinds(values.value)
  const currentPrimary = readPrimaryKind(values.value, currentKinds)
  return publicKindsDraft.value.join(',') !== currentKinds.join(',')
    || primaryKindDraft.value !== currentPrimary
})

/** values 里的档位 CSV → 已过滤数组（未知档位丢弃，空集合回落全部默认档）。 */
function readPublicKinds(source: AdminForumSettings['values'] | null): string[] {
  const raw = String(source?.[REACTION_PUBLIC_KEY] ?? '')
  const parsed = raw.split(',').map((kind) => kind.trim())
    .filter((kind) => (REACTION_KINDS as readonly string[]).includes(kind))
  return parsed.length > 0 ? parsed : [...REACTION_KINDS]
}

function readPrimaryKind(source: AdminForumSettings['values'] | null, visible: string[]): string {
  const raw = String(source?.[REACTION_PRIMARY_KEY] ?? '').trim()
  return visible.includes(raw) ? raw : visible[0]
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    applyResolved(data.values, data.version)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

/** 把服务端 values/version 同步到草稿：整数键、0/1 镜像、表态档位三块一起刷，避免半新半旧。 */
function applyResolved(source: AdminForumSettings['values'], nextVersion: number): void {
  version.value = nextVersion
  values.value = source
  const next: Record<string, number> = {}
  const binaries: Record<string, boolean> = {}
  for (const meta of ALL_META) {
    const value = currentOf(meta.key, source)
    next[meta.key] = value
    if (meta.binary) binaries[meta.key] = value === 1
  }
  draft.value = next
  binaryDraft.value = binaries
  const kinds = readPublicKinds(source)
  publicKindsDraft.value = kinds
  primaryKindDraft.value = readPrimaryKind(source, kinds)
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.forumSettings.reasonTooShort'))
    return
  }
  if (publicKindsDraft.value.length === 0) {
    ElMessage.warning(t('admin.v2.forumSettings.reactionKindsRequired'))
    return
  }
  if (!publicKindsDraft.value.includes(primaryKindDraft.value)) {
    ElMessage.warning(t('admin.v2.forumSettings.reactionPrimaryRequired'))
    return
  }
  if (!dirty.value) {
    ElMessage.warning(t('admin.v2.forumSettings.noChanges'))
    return
  }
  const overrides: Record<string, number | string> = {}
  for (const meta of ALL_META) {
    const current = currentOf(meta.key, values.value)
    if (meta.binary) {
      const proposedBinary = binaryDraft.value[meta.key] ? 1 : 0
      if (proposedBinary !== current) overrides[meta.key] = proposedBinary
      continue
    }
    // 数字框清空（el-input-number 置 null）不发送：Number(null)=0 对注册表 min>=1 的键是
    // 一发就 400 的假改动。清空的语义 = 保留现值，等价于没动它。
    const raw = draft.value[meta.key]
    if (!Number.isFinite(raw)) continue
    const proposed = Number(raw)
    if (proposed !== current) overrides[meta.key] = proposed
  }
  if (publicKindsDraft.value.join(',') !== readPublicKinds(values.value).join(',')) {
    overrides[REACTION_PUBLIC_KEY] = publicKindsDraft.value.join(',')
  }
  if (primaryKindDraft.value !== readPrimaryKind(values.value, readPublicKinds(values.value))) {
    overrides[REACTION_PRIMARY_KEY] = primaryKindDraft.value
  }
  saving.value = true
  try {
    const saved = await updateForumSettings({ expectedVersion: version.value, reason: text, overrides })
    applyResolved(saved.values, saved.version)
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

/* ---------------------------------------------------------------- 变更记录（W2-T-P1-001）
 * 行内 version/reason 只保留最新一份：第二次保存就把第一次的理由和旧值抹掉了。
 * 历史来自 append-only 审计行（FORUM_SETTINGS_UPDATE），因此能看到**其他管理员**的修改。
 */
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyItems = ref<AdminForumSettingChange[]>([])
const historyCursor = ref<string | null>(null)
const historyHasMore = ref(false)

async function openHistory(): Promise<void> {
  historyVisible.value = true
  historyItems.value = []
  historyCursor.value = null
  historyHasMore.value = false
  await loadHistory(false)
}

/** append=true 是"加载更多"：沿用上一页游标，结果追加而不是覆盖。 */
async function loadHistory(append: boolean): Promise<void> {
  historyLoading.value = true
  try {
    const page = await getForumSettingChanges({ cursor: historyCursor.value ?? undefined, limit: 20 })
    historyItems.value = append ? [...historyItems.value, ...page.items] : page.items
    historyCursor.value = page.nextCursor ?? null
    historyHasMore.value = page.hasMore
  } catch (cause) {
    ElMessage.error(`${t('admin.v2.forumSettings.historyFailed')}：${describeActionFailure(cause)}`)
  } finally {
    historyLoading.value = false
  }
}

defineExpose({ load, save, values, draft, binaryDraft, version, reason, dirty, FLOOD_KEYS, SOCIAL_KEYS, CONTENT_KEYS,
  publicKindsDraft, primaryKindDraft, REACTION_KINDS, openHistory, loadHistory, historyVisible, historyItems,
  historyHasMore, historyCursor, profileMenuDesignerOpen })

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
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-forum-settings__select {
  width: 220px;
}
.v2-forum-settings__mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  word-break: break-all;
}
.v2-forum-settings__more {
  margin-top: 12px;
}
</style>
