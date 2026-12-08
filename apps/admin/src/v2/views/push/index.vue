<template>
  <div class="v2-push">
    <!-- 新建推送 -->
    <el-card class="v2-push__card">
      <template #header>
        <span class="v2-push__title">{{ t('admin.v2.push.newTitle') }}</span>
      </template>

      <el-alert
        class="v2-push__notice"
        type="info"
        :closable="false"
        :title="t('admin.v2.push.noticeTitle')"
      />

      <el-form label-width="128px" class="v2-push__form">
        <el-form-item :label="t('admin.v2.push.labelTitle')" required>
          <el-input v-model="form.title" maxlength="120" show-word-limit :placeholder="t('admin.v2.push.titlePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.push.labelBody')" required>
          <el-input
            v-model="form.body"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            :placeholder="t('admin.v2.push.bodyPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.push.labelTarget')">
          <el-radio-group v-model="form.targetType">
            <el-radio value="ALL">{{ t('admin.v2.push.targetAllUsers') }}</el-radio>
            <el-radio value="SCHOOLS">{{ t('admin.v2.push.targetSchools') }}</el-radio>
            <el-radio value="TIER">{{ t('admin.v2.push.targetTierByActivity') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.targetType === 'SCHOOLS'" :label="t('admin.v2.push.labelSchoolIds')">
          <el-input v-model="schoolIdsText" :placeholder="t('admin.v2.push.schoolIdsPlaceholder')" />
        </el-form-item>
        <el-form-item v-if="form.targetType === 'TIER'" :label="t('admin.v2.push.labelTiers')">
          <el-checkbox-group v-model="form.tiers">
            <el-checkbox value="NEW">{{ t('admin.v2.push.tierNew') }}</el-checkbox>
            <el-checkbox value="ACTIVE">{{ t('admin.v2.push.tierActive') }}</el-checkbox>
            <el-checkbox value="LOYAL">{{ t('admin.v2.push.tierLoyal') }}</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item>
          <el-button :loading="previewing" :disabled="sending" @click="onPreview">{{ t('admin.v2.push.preview') }}</el-button>
          <el-button type="primary" :loading="sending" :disabled="previewing" @click="onSend">{{ t('admin.v2.push.sendNow') }}</el-button>
        </el-form-item>
      </el-form>

      <el-alert
        v-if="preview"
        class="v2-push__notice"
        :type="preview.failed ? 'error' : 'success'"
        :closable="false"
        :title="preview.failed ? preview.message : t('admin.v2.push.previewTitle', { count: preview.estimated })"
      />
    </el-card>

    <!-- 历史推送 -->
    <el-card class="v2-push__card">
      <template #header>
        <div class="v2-push__bar">
          <span class="v2-push__title">{{ t('admin.v2.push.historyTitle') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <div v-if="list.phase.value === 'loading'" class="v2-push__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-push__phase v2-push__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.push.emptyHistory')" />

      <el-table v-else :data="list.rows.value" class="v2-push__table">
        <el-table-column :label="t('admin.v2.push.colCreatedAt')" min-width="160">
          <template #default="{ row }">{{ formatRfc3339((row as PushTaskView).createdAt ?? undefined) || '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colTitle')" min-width="180" prop="show-overflow-tooltip">
          <template #default="{ row }">{{ (row as PushTaskView).title }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colScope')" min-width="140">
          <template #default="{ row }">
            <span>{{ targetTypeText((row as PushTaskView).targetType) }}</span>
            <span class="v2-push__muted">{{ (row as PushTaskView).targetScope }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colState')" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="stateTag((row as PushTaskView).pushState)">
              {{ stateText((row as PushTaskView).pushState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colTotal')" width="90" align="right">
          <template #default="{ row }">{{ (row as PushTaskView).totalTargets }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colDelivered')" width="90" align="right">
          <template #default="{ row }">
            <span class="v2-push__delivered">{{ (row as PushTaskView).deliveredCount }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colSkipped')" width="90" align="right">
          <template #default="{ row }">{{ (row as PushTaskView).skippedCount }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colFailed')" width="90" align="right">
          <template #default="{ row }">
            <span :class="{ 'v2-push__failed': (row as PushTaskView).failedCount > 0 }">
              {{ (row as PushTaskView).failedCount }}
            </span>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.push.colFailureReason')" min-width="160" prop="show-overflow-tooltip">
          <template #default="{ row }">{{ (row as PushTaskView).failureReason || '—' }}</template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V126 运营推送管理页：新建（内容 + 目标范围 + 预览 + 发送）+ 历史列表 + 送达统计。
 *
 * 发送是异步的：POST 落 PENDING 后由服务端 worker 分发，列表轮询刷新看进度。
 * 统计三列口径见契约 AdminPushTaskView：成功=站内信已落库；跳过=退订/超频/幂等；失败=异常。
 */
import { onMounted, ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import {
  createPushTask,
  listPushTasks,
  type PushTaskCreateRequest,
  type PushTaskView,
} from '../../api/pushTasks'
import { formatRfc3339 } from '../shared/format'
import { V2ApiError } from '../../api/client'

const { t } = useI18n()

// ---------- 表单 ----------
type PushTier = 'NEW' | 'ACTIVE' | 'LOYAL'

const form = ref({
  title: '',
  body: '',
  targetType: 'ALL' as 'ALL' | 'SCHOOLS' | 'TIER',
  tiers: ['ACTIVE'] as PushTier[],
})
const schoolIdsText = ref('')
const previewing = ref(false)
const sending = ref(false)
const preview = ref<{ estimated: number; failed: boolean; message: string } | null>(null)
/**
 * 预览代次计数：发送开始后仍未返回的 dry-run 一律作废——迟到的预估数会把刚清掉的
 * 预览条又顶回来，让管理员误以为发送动作没生效。
 */
let previewGeneration = 0

function parseSchoolIds(): number[] {
  return schoolIdsText.value
    .split(',')
    .map(s => s.trim())
    .filter(Boolean)
    .map(s => Number(s))
    .filter(n => Number.isInteger(n) && n > 0)
}

/** 形参非法的校区 ID 原文（非正整数）：不静默丢弃，提交前如实回告。 */
function invalidSchoolIdTokens(): string[] {
  return schoolIdsText.value
    .split(',')
    .map(s => s.trim())
    .filter((s) => {
      const n = Number(s)
      return !(Number.isInteger(n) && n > 0)
    })
}

function buildRequest(dryRun: boolean): PushTaskCreateRequest {
  return {
    title: form.value.title.trim(),
    body: form.value.body.trim(),
    targetType: form.value.targetType,
    schoolIds: form.value.targetType === 'SCHOOLS' ? parseSchoolIds() : [],
    tiers: form.value.targetType === 'TIER' ? ([...form.value.tiers] as PushTier[]) : [],
    dryRun,
  }
}

async function onPreview(): Promise<void> {
  if (!validate() || sending.value) return
  const generation = ++previewGeneration
  previewing.value = true
  preview.value = null
  try {
    const result = await createPushTask(buildRequest(true))
    if (generation !== previewGeneration) return // 发送已开跑：迟到的 dry-run 结果作废
    preview.value = { estimated: result.totalTargets, failed: false, message: '' }
  } catch (cause) {
    if (generation !== previewGeneration) return
    preview.value = {
      estimated: 0,
      failed: true,
      message: cause instanceof V2ApiError ? cause.message : String(cause),
    }
  } finally {
    // previewing 跟着请求本身走（无条件复位）：代次只作废结果，不把 loading 永久卡死
    previewing.value = false
  }
}

async function onSend(): Promise<void> {
  if (!validate()) return
  try {
    await ElMessageBox.confirm(
      t('admin.v2.push.sendConfirm', { count: preview.value?.estimated ?? '?' }),
      t('admin.v2.push.sendConfirmTitle'),
      { type: 'warning', confirmButtonText: t('admin.v2.push.send'), cancelButtonText: t('admin.v2.push.cancel') },
    )
  } catch {
    return
  }
  sending.value = true
  previewGeneration += 1 // 作废在途 dry-run：发送开始后预览结果不许再回填
  try {
    await createPushTask(buildRequest(false))
    ElMessage.success(t('admin.v2.push.created'))
    form.value.title = ''
    form.value.body = ''
    preview.value = null
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    sending.value = false
  }
}

function validate(): boolean {
  if (!form.value.title.trim()) {
    ElMessage.warning(t('admin.v2.push.titleRequired'))
    return false
  }
  if (!form.value.body.trim()) {
    ElMessage.warning(t('admin.v2.push.bodyRequired'))
    return false
  }
  if (form.value.targetType === 'SCHOOLS') {
    const invalid = invalidSchoolIdTokens()
    if (invalid.length > 0) {
      ElMessage.warning(t('admin.v2.push.schoolIdsInvalid', { count: invalid.length }))
      return false
    }
    if (parseSchoolIds().length === 0) {
      ElMessage.warning(t('admin.v2.push.schoolsRequired'))
      return false
    }
  }
  if (form.value.targetType === 'TIER' && form.value.tiers.length === 0) {
    ElMessage.warning(t('admin.v2.push.tiersRequired'))
    return false
  }
  return true
}

function targetTypeText(type: string): string {
  switch (type) {
    case 'SCHOOLS': return t('admin.v2.push.targetSchools')
    case 'TIER': return t('admin.v2.push.targetTier')
    default: return t('admin.v2.push.targetAll')
  }
}

function stateText(state: string): string {
  switch (state) {
    case 'PENDING': return t('admin.v2.push.statePending')
    case 'RUNNING': return t('admin.v2.push.stateRunning')
    case 'DONE': return t('admin.v2.push.stateDone')
    case 'FAILED': return t('admin.v2.push.stateFailed')
    default: return state
  }
}

function stateTag(state: string): 'success' | 'warning' | 'danger' | 'info' {
  switch (state) {
    case 'DONE': return 'success'
    case 'RUNNING': return 'warning'
    case 'FAILED': return 'danger'
    default: return 'info'
  }
}

// ---------- 历史列表 ----------
interface ListState {
  phase: Ref<'loading' | 'error' | 'empty' | 'ready'>
  rows: Ref<PushTaskView[]>
  busy: Ref<boolean>
  errorText: Ref<string>
  reload: () => Promise<void>
}

const list = createListState()

function createListState(): ListState {
  const phase = ref<'loading' | 'error' | 'empty' | 'ready'>('loading')
  const rows = ref<PushTaskView[]>([])
  const busy = ref(false)
  const errorText = ref('')

  async function reload(): Promise<void> {
    busy.value = true
    errorText.value = ''
    try {
      const response = await listPushTasks()
      rows.value = response.items ?? []
      phase.value = rows.value.length === 0 ? 'empty' : 'ready'
    } catch (cause) {
      errorText.value = cause instanceof V2ApiError ? cause.message : String(cause)
      phase.value = 'error'
    } finally {
      busy.value = false
    }
  }

  return { phase, rows, busy, errorText, reload }
}

onMounted(() => {
  void list.reload()
})
</script>

<style lang="scss" scoped>
.v2-push {
  padding: 0;

  &__card { margin-bottom: 12px; }
  &__title { font-size: 16px; font-weight: 600; }
  &__bar { display: flex; align-items: center; justify-content: space-between; }
  &__notice { margin: 0 0 12px; }
  &__form { max-width: 720px; }
  &__phase { padding: 48px 0; text-align: center; color: var(--el-text-color-secondary); &--error { color: var(--el-color-danger); } }
  &__table { width: 100%; }
  &__muted { color: var(--el-text-color-secondary); font-size: 12px; margin-left: 6px; }
  &__delivered { color: var(--feige-success-text); }
  &__failed { color: var(--el-color-danger); }
}
</style>
