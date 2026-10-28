<template>
  <div class="v2-push">
    <!-- 新建推送 -->
    <el-card class="v2-push__card">
      <template #header>
        <span class="v2-push__title">新建运营推送（活动通知）</span>
      </template>

      <el-alert
        class="v2-push__notice"
        type="info"
        :closable="false"
        title="站内信必达：推送会作为系统公告落到每位目标用户的站内信。订阅消息按用户授权状态尽力而为——未授权或通道未开启自动跳过，不会假装送达。单用户每日最多收到 3 条运营推送。"
      />

      <el-form label-width="110px" class="v2-push__form">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="120" show-word-limit placeholder="例如：双十一校园活动通知" />
        </el-form-item>
        <el-form-item label="正文" required>
          <el-input
            v-model="form.body"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="推送正文，最多 2000 字"
          />
        </el-form-item>
        <el-form-item label="目标范围">
          <el-radio-group v-model="form.targetType">
            <el-radio value="ALL">全部用户</el-radio>
            <el-radio value="SCHOOLS">按校区</el-radio>
            <el-radio value="TIER">按活跃度分层</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.targetType === 'SCHOOLS'" label="校区 ID">
          <el-input v-model="schoolIdsText" placeholder="多个学校 ID 用英文逗号分隔（仅平台管理员可跨校）" />
        </el-form-item>
        <el-form-item v-if="form.targetType === 'TIER'" label="活跃度分层">
          <el-checkbox-group v-model="form.tiers">
            <el-checkbox value="NEW">新用户（积分 &lt; 100）</el-checkbox>
            <el-checkbox value="ACTIVE">活跃用户（100~999）</el-checkbox>
            <el-checkbox value="LOYAL">高活用户（≥ 1000）</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item>
          <el-button :loading="previewing" @click="onPreview">预览</el-button>
          <el-button type="primary" :loading="sending" :disabled="previewing" @click="onSend">立即发送</el-button>
        </el-form-item>
      </el-form>

      <el-alert
        v-if="preview"
        class="v2-push__notice"
        :type="preview.failed ? 'error' : 'success'"
        :closable="false"
        :title="preview.failed ? preview.message : `预览：目标用户约 ${preview.estimated} 人`"
      />
    </el-card>

    <!-- 历史推送 -->
    <el-card class="v2-push__card">
      <template #header>
        <div class="v2-push__bar">
          <span class="v2-push__title">历史推送</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <div v-if="list.phase.value === 'loading'" class="v2-push__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-push__phase v2-push__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="还没有推送记录" />

      <el-table v-else :data="list.rows.value" class="v2-push__table">
        <el-table-column label="发送时间" min-width="160">
          <template #default="{ row }">{{ formatRfc3339((row as PushTaskView).createdAt ?? undefined) || '—' }}</template>
        </el-table-column>
        <el-table-column label="标题" min-width="180" prop="show-overflow-tooltip">
          <template #default="{ row }">{{ (row as PushTaskView).title }}</template>
        </el-table-column>
        <el-table-column label="范围" min-width="140">
          <template #default="{ row }">
            <span>{{ targetTypeText((row as PushTaskView).targetType) }}</span>
            <span class="v2-push__muted">{{ (row as PushTaskView).targetScope }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="stateTag((row as PushTaskView).pushState)">
              {{ stateText((row as PushTaskView).pushState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="目标数" width="90" align="right">
          <template #default="{ row }">{{ (row as PushTaskView).totalTargets }}</template>
        </el-table-column>
        <el-table-column label="成功" width="90" align="right">
          <template #default="{ row }">
            <span class="v2-push__delivered">{{ (row as PushTaskView).deliveredCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="跳过" width="90" align="right">
          <template #default="{ row }">{{ (row as PushTaskView).skippedCount }}</template>
        </el-table-column>
        <el-table-column label="失败" width="90" align="right">
          <template #default="{ row }">
            <span :class="{ 'v2-push__failed': (row as PushTaskView).failedCount > 0 }">
              {{ (row as PushTaskView).failedCount }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="160" prop="show-overflow-tooltip">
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
import {
  createPushTask,
  listPushTasks,
  type PushTaskCreateRequest,
  type PushTaskView,
} from '../../api/pushTasks'
import { formatRfc3339 } from '../shared/format'
import { V2ApiError } from '../../api/client'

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

function parseSchoolIds(): number[] {
  return schoolIdsText.value
    .split(',')
    .map(s => s.trim())
    .filter(Boolean)
    .map(s => Number(s))
    .filter(n => Number.isInteger(n) && n > 0)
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
  if (!validate()) return
  previewing.value = true
  preview.value = null
  try {
    const result = await createPushTask(buildRequest(true))
    preview.value = { estimated: result.totalTargets, failed: false, message: '' }
  } catch (cause) {
    preview.value = {
      estimated: 0,
      failed: true,
      message: cause instanceof V2ApiError ? cause.message : String(cause),
    }
  } finally {
    previewing.value = false
  }
}

async function onSend(): Promise<void> {
  if (!validate()) return
  try {
    await ElMessageBox.confirm(
      `确认向约 ${preview.value?.estimated ?? '?'} 名用户发送这条运营推送？发送后不可撤回。`,
      '发送确认',
      { type: 'warning', confirmButtonText: '发送', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  sending.value = true
  try {
    await createPushTask(buildRequest(false))
    ElMessage.success('推送已创建，正在后台分发')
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
    ElMessage.warning('请填写推送标题')
    return false
  }
  if (!form.value.body.trim()) {
    ElMessage.warning('请填写推送正文')
    return false
  }
  if (form.value.targetType === 'SCHOOLS' && parseSchoolIds().length === 0) {
    ElMessage.warning('按校区推送请填写至少一个学校 ID')
    return false
  }
  if (form.value.targetType === 'TIER' && form.value.tiers.length === 0) {
    ElMessage.warning('按分层推送请至少选择一个分层')
    return false
  }
  return true
}

function targetTypeText(type: string): string {
  switch (type) {
    case 'SCHOOLS': return '按校区'
    case 'TIER': return '按分层'
    default: return '全部'
  }
}

function stateText(state: string): string {
  switch (state) {
    case 'PENDING': return '排队中'
    case 'RUNNING': return '分发中'
    case 'DONE': return '完成'
    case 'FAILED': return '失败'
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
  &__delivered { color: var(--el-color-success); }
  &__failed { color: var(--el-color-danger); }
}
</style>
