<template>
  <div class="v2-appeals">
    <el-card>
      <template #header>
        <div class="v2-appeals__bar">
          <span class="v2-appeals__title">{{ t('admin.v2.appeals.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-appeals__note">{{ t('admin.v2.appeals.tenantNote') }}</p>

      <el-alert
        class="v2-appeals__alert"
        type="info"
        :closable="false"
        show-icon
        :title="t('admin.v2.appeals.queueScopeTitle')"
        :description="t('admin.v2.appeals.queueScopeBody')"
      />

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-appeals__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-appeals__phase v2-appeals__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.appeals.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-appeals__table">
          <el-table-column :label="t('admin.v2.appeals.colId')" min-width="190" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colTarget')" min-width="130">
            <template #default="{ row }">
              <el-button link type="primary" @click="openTarget(asRow(row))">{{ targetText(asRow(row)) }}</el-button>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colAppellant')" min-width="140">
            <template #default="{ row }">{{ appellantText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colOriginalState')" width="150">
            <template #default="{ row }">
              <el-tag size="small" type="warning">{{ ORIGINAL_STATE_LABEL[asRow(row).originalState] ?? asRow(row).originalState }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colReason')" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).reason }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colDueAt')" min-width="150">
            <template #default="{ row }">
              <el-tag v-if="isOverdue(asRow(row))" size="small" type="danger">{{ t('admin.v2.appeals.overdue') }}</el-tag>
              <span>{{ formatRfc3339(asRow(row).dueAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.appeals.colCreatedAt')" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="230" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="success" :disabled="list.busy.value"
                         @click="openDecision(asRow(row), true)">{{ t('admin.v2.appeals.uphold') }}</el-button>
              <el-button size="small" type="warning" :disabled="list.busy.value"
                         @click="openDecision(asRow(row), false)">{{ t('admin.v2.appeals.reject') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-appeals__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog
      v-model="dialogVisible"
      :close-on-click-modal="false"
      :title="dialogTitle"
      width="560px"
      @closed="dialogFocus.restore()"
    >
      <p class="v2-appeals__dialog-fact">
        {{ t('admin.v2.appeals.dialogAppeal') }} {{ activeRow?.id }} ·
        {{ t('admin.v2.appeals.dialogTarget') }} {{ targetText(activeRow ?? null) }} ·
        {{ ORIGINAL_STATE_LABEL[activeRow?.originalState ?? ''] ?? activeRow?.originalState }}
      </p>
      <p v-if="activeUpheld === true" class="v2-appeals__dialog-warn">
        {{ t('admin.v2.appeals.upholdWarn') }}
      </p>
      <p class="v2-appeals__dialog-fact">{{ t('admin.v2.appeals.appellantReason') }}{{ activeRow?.reason }}</p>
      <el-form>
        <el-form-item :label="t('admin.v2.appeals.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.appeals.reasonPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.appeals.confirmDecision') }}</el-button>
      </template>
    </el-dialog>

    <!-- 目标复核：裁决前必须能看到被申诉的本体（内容/评论） -->
    <el-drawer v-model="targetVisible" :title="t('admin.v2.appeals.targetDrawer')" size="480px">
      <p v-if="targetLoading" class="v2-appeals__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="targetError" class="v2-appeals__phase--error">{{ targetError }}</p>
      <template v-else-if="targetComment">
        <p class="v2-appeals__dialog-fact">{{ t('admin.v2.appeals.targetKindComment') }}</p>
        <p class="v2-appeals__target-body">{{ targetComment.body }}</p>
      </template>
      <template v-else-if="targetContent">
        <h4 class="v2-appeals__target-title">{{ targetContent.title || t('admin.v2.contentReview.noTitle') }}</h4>
        <p class="v2-appeals__target-body">{{ targetContent.body }}</p>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容治理申诉裁决工作台（W2-I-P1-002 收口的管理端入口）。
 *
 * 服务端事实：
 *  - 队列只承载 OPEN 申诉（due_at 升序 = SLA 最紧在前）；超期标记由前端按 dueAt 计算（danger tag），
 *    不加定时任务、不加指标——运营面通过队列排序可见；
 *  - upheld=true 时服务端按提交时治理态自动反转（内容 HIDDEN→恢复展示、折叠→解除、评论举报折叠→解封）；
 *    upheld=false 维持原判。终态不可翻转（重复裁决 409）；
 *  - 裁决理由必填（2~500），进 operation_audit（CONTENT_APPEAL_DECIDE）；申诉人收到 SYSTEM 通知；
 *  - 权限键 forum.appeals（与举报裁决分开授予）；跨校申诉在服务端 404，本页不传任何租户参数。
 */
import { computed, onMounted, ref } from 'vue'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
// getAdminAppeal（GET /admin/appeals/{id}）不进本页：裁决上下文用目标抽屉
// （getAdminContent/getAdminComment 直接看被治理对象本体）；客户端函数保留——
// 它是该契约路由的注册消费方，删函数会破坏契约对账（check-contract-sync）。
import { decideAppeal, getAdminComment, getAdminContent, listAdminAppeals } from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type AppealRow = Schemas['AdminAppeal']
type AdminCommentDetail = Schemas['AdminCommentDetail']
type AdminContentDetail = Schemas['AdminContentDetail']

const { t } = useI18n()

function asRow(row: unknown): AppealRow {
  return row as AppealRow
}

/** original_state 快照中文映射：内容两格 + 评论一格；未知值按原文渲染（不编造）。 */
const ORIGINAL_STATE_LABEL: Record<string, string> = {
  HIDDEN: t('admin.v2.appeals.stateHidden'),
  COLLAPSED: t('admin.v2.appeals.stateCollapsed'),
  HIDDEN_BY_REPORT: t('admin.v2.appeals.stateHiddenByReport'),
}

function targetText(row: AppealRow | null): string {
  if (!row?.targetId) return '—'
  const kind = row.targetType === 'CONTENT'
    ? t('admin.v2.appeals.targetKindPost')
    : t('admin.v2.appeals.targetKindComment')
  return `${kind} ${row.targetId.slice(0, 8)}…`
}

function appellantText(row: AppealRow): string {
  return row.appellantId ? `${row.appellantId.slice(0, 8)}…` : '—'
}

/** SLA 超期：dueAt 已过且仍是 OPEN 行（队列本身只含 OPEN，无需再判状态）。 */
function isOverdue(row: AppealRow): boolean {
  return Boolean(row.dueAt && new Date(row.dueAt).getTime() < Date.now())
}

const list = useCursorList<AppealRow, Record<string, never>>({
  fetchPage: (query) => listAdminAppeals({ cursor: query.cursor, limit: query.limit }),
  filter: () => ({}),
})

const dialogVisible = ref(false)
const dialogFocus = useDialogFocusReturn()
const activeRow = ref<AppealRow | null>(null)
const activeUpheld = ref<boolean | null>(null)
const reason = ref('')

const targetVisible = ref(false)
const targetLoading = ref(false)
const targetError = ref('')
const targetComment = ref<AdminCommentDetail | null>(null)
const targetContent = ref<AdminContentDetail | null>(null)

/** 目标复核：CONTENT 走 /admin/contents/{id}，COMMENT 走 /admin/comments/{id}（正文对裁决人解密）。 */
async function openTarget(row: AppealRow): Promise<void> {
  if (!row.targetId) return
  targetVisible.value = true
  targetLoading.value = true
  targetError.value = ''
  targetComment.value = null
  targetContent.value = null
  try {
    if (row.targetType === 'CONTENT') {
      targetContent.value = await getAdminContent(row.targetId, { skipCache: true })
    } else {
      targetComment.value = await getAdminComment(row.targetId, { skipCache: true })
    }
  } catch (cause) {
    targetError.value = describeActionFailure(cause)
  } finally {
    targetLoading.value = false
  }
}

const dialogTitle = computed(() =>
  (activeUpheld.value === true ? t('admin.v2.appeals.uphold') : t('admin.v2.appeals.reject')))

function openDecision(row: AppealRow, upheld: boolean): void {
  activeRow.value = row
  activeUpheld.value = upheld
  reason.value = ''
  dialogFocus.remember()
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const upheld = activeUpheld.value
  if (!row || upheld === null || list.phase.value === 'submitting') return

  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.appeals.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.appeals.reasonTooLong'))
    return
  }

  const result = await list.runAction(() => decideAppeal(row.id, { upheld, reason: text }))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeUpheld.value = null
  const receipt = result.value
  const statusText = receipt.status === 'UPHELD'
    ? t('admin.v2.appeals.uphold')
    : receipt.status === 'REJECTED'
      ? t('admin.v2.appeals.reject')
      : receipt.status
  ElMessage.success(`${t('admin.v2.appeals.decided')}（${statusText}）；${t('admin.v2.appeals.auditPrefix')} ${receipt.auditLogId}`)
  await list.reload()
}

defineExpose({
  list,
  dialogVisible,
  activeRow,
  activeUpheld,
  reason,
  openDecision,
  confirm,
  openTarget,
  targetText,
  appellantText,
  isOverdue,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-appeals__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-appeals__title {
  font-weight: 600;
}
.v2-appeals__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-appeals__alert {
  margin-bottom: 12px;
}
.v2-appeals__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-appeals__phase--error {
  color: var(--feige-danger-text);
}
.v2-appeals__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-appeals__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-appeals__dialog-warn {
  margin: 0 0 12px;
  color: var(--feige-danger-text);
  font-size: 13px;
}
.v2-appeals__target-body {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
}
.v2-appeals__target-title {
  margin: 0 0 8px;
  font-size: 15px;
}
</style>
