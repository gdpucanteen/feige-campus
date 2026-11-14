<template>
  <div class="v2-report-review">
    <el-card>
      <template #header>
        <div class="v2-report-review__bar">
          <span class="v2-report-review__title">{{ t('admin.v2.reportReview.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-report-review__note">{{ t('admin.v2.reportReview.tenantNote') }}</p>

      <el-alert
        class="v2-report-review__alert"
        type="info"
        :closable="false"
        show-icon
        :title="t('admin.v2.reportReview.queueScopeTitle')"
        :description="t('admin.v2.reportReview.queueScopeBody')"
      />

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-report-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-report-review__phase v2-report-review__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.reportReview.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-report-review__table">
          <el-table-column :label="t('admin.v2.reportReview.colId')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.reportReview.colTarget')" min-width="140">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!asRow(row).targetId" :title="asRow(row).targetId ? '' : t('admin.v2.reportReview.noTarget')" @click="openTarget(asRow(row))">{{ targetText(asRow(row)) }}</el-button>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.reportReview.colReporter')" min-width="150">
            <template #default="{ row }">{{ reporterText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.reportReview.colReason')" width="110">
            <template #default="{ row }">{{ REASON_LABEL[asRow(row).reason] ?? asRow(row).reason ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.reportReview.colDetail')" min-width="180">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).detail) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="statusTag(asRow(row).status)">{{ STATUS_LABEL[asRow(row).status] ?? asRow(row).status ?? '—' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.reportReview.colCreatedAt')" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="220" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="warning" :disabled="list.busy.value"
                         @click="openDecision(asRow(row), 'REJECTED')">{{ t('admin.v2.reportReview.reject') }}</el-button>
              <el-button size="small" type="danger" :disabled="list.busy.value"
                         @click="openDecision(asRow(row), 'UPHELD')">{{ t('admin.v2.reportReview.uphold') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-report-review__more">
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
      <p class="v2-report-review__dialog-fact">
        {{ t('admin.v2.reportReview.dialogReport') }} {{ activeRow?.id }} ·
        {{ STATUS_LABEL[activeRow?.status ?? 'PENDING'] }} ·
        {{ t('admin.v2.reportReview.dialogTarget') }} {{ targetText(activeRow ?? null) }}
      </p>
      <p v-if="activeOutcome === 'REJECTED'" class="v2-report-review__dialog-warn">
        {{ t('admin.v2.reportReview.rejectWarn') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.reportReview.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.reportReview.reasonPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.reportReview.confirmDecision') }}</el-button>
      </template>
    </el-dialog>

    <!-- 目标预览（论坛 B1.5 盲裁收口）：裁决前必须看到被举报本体 -->
    <el-drawer v-model="targetVisible" :title="t('admin.v2.reportReview.targetDrawer')" size="480px">
      <p v-if="targetLoading" class="v2-report-review__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="targetError" class="v2-report-review__phase--error">{{ targetError }}</p>
      <template v-else-if="targetComment">
        <p class="v2-report-review__dialog-fact">
          {{ t('admin.v2.reportReview.targetKindComment') }}
          <el-tag size="small" type="warning">{{ commentStateText(targetComment.state) }}</el-tag>
        </p>
        <p class="v2-report-review__target-body">{{ targetComment.body }}</p>
        <!-- 评论配图（V64）：与正文同抽屉复核，点开大图；签名失败的图如实缺席 -->
        <div v-if="targetCommentMedia.length" class="v2-report-review__media">
          <el-image v-for="item in targetCommentMedia" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal class="v2-report-review__media-item" />
        </div>
        <p class="v2-report-review__dialog-fact">
          {{ t('admin.v2.reportReview.targetContent') }}
          <el-button link type="primary" @click="openContent(targetComment.contentId)">{{ targetComment.contentId }}</el-button>
        </p>
      </template>
      <template v-else-if="targetContent">
        <h4 class="v2-report-review__target-title">{{ targetContent.title || t('admin.v2.contentReview.noTitle') }}</h4>
        <!-- 被举报帖的作者联动（V69）：详情快照未脱敏时给跳用户档案的链接；
             AdminReport 行本身不带作者，评论目标（AdminCommentDetail）也不下发作者——缺事实就不渲染。 -->
        <p class="v2-report-review__dialog-fact">
          {{ t('admin.v2.reportReview.authorLabel') }}
          <el-link v-if="targetContent.author?.authorId" type="primary" :underline="false"
                   @click="goTargetAuthor(targetContent)">{{ targetContent.author.handle || targetContent.author.authorId }}</el-link>
          <span v-else>{{ t('admin.v2.reportReview.authorMasked') }}</span>
        </p>
        <p class="v2-report-review__target-body">{{ targetContent.body }}</p>
        <div v-if="targetContent.media?.length" class="v2-report-review__media">
          <el-image v-for="item in targetContent.media" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal class="v2-report-review__media-item" />
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：举报裁决工作台（论坛 P1-7 治理闭环的管理端入口）。
 *
 * 服务端事实：
 *  - 队列固定承载待裁决两态（PENDING + FOLDED），服务端硬编码不提供状态筛选——
 *    历史裁决经审计日志按 REPORT_UPHELD/REPORT_REJECTED 检索，本页不重复承载；
 *  - REJECTED 视为误报：服务端联动解封被折叠评论（restoreVisibility），是折叠评论的
 *    唯一解封通道；UPHELD 维持折叠/下架联动。页面只把这两个词如实摆出来，不做第三种裁决；
 *  - 裁决理由必填（2~500），进 operation_audit；回执 auditLogId 服务端已回填，
 *    仍按可缺失处理（缺失时如实标注）；
 *  - 跨校举报在服务端 404（TENANT_MISMATCH 前置），本页不传任何租户参数。
 */
import { computed, onMounted, ref } from 'vue'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { decideReport, getAdminComment, getAdminContent, getAdminMediaDownloadUrl, listAdminReports } from '../../api/admin'
import {
  formatRfc3339,
  maskedOrDash,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ReportRow = Schemas['AdminReport']
type AdminCommentDetail = Schemas['AdminCommentDetail']
type AdminContentDetail = Schemas['AdminContentDetail']
type DecisionOutcome = Schemas['AdminReportDecisionRequest']['outcome']

const { t } = useI18n()

/** 被举报评论状态中文映射（2026-10-24）：此前英文枚举直出（VISIBLE/DELETED/HIDDEN_BY_REPORT）。 */
function commentStateText(state: string): string {
  if (state === 'VISIBLE') return t('admin.v2.reportReview.commentStateVisible')
  if (state === 'DELETED') return t('admin.v2.reportReview.commentStateDeleted')
  if (state === 'HIDDEN_BY_REPORT') return t('admin.v2.reportReview.commentStateHiddenByReport')
  return state
}

const STATUS_LABEL: Record<ReportRow['status'], string> = {
  PENDING: t('admin.v2.reportReview.stateOpen'),
  FOLDED: t('admin.v2.reportReview.stateFolded'),
  UPHELD: t('admin.v2.reportReview.stateUpheld'),
  REJECTED: t('admin.v2.reportReview.stateRejected'),
}

const REASON_LABEL: Record<ReportRow['reason'], string> = {
  SPAM: t('admin.v2.reportReview.reasonSpam'),
  HARASSMENT: t('admin.v2.reportReview.reasonHarass'),
  FRAUD: t('admin.v2.reportReview.reasonFraud'),
  PRIVACY_LEAK: t('admin.v2.reportReview.reasonPrivacy'),
  ILLEGAL: t('admin.v2.reportReview.reasonIllegal'),
  OTHER: t('admin.v2.reportReview.reasonOther'),
}

function asRow(row: unknown): ReportRow {
  return row as ReportRow
}

/** 被举报帖作者 → 用户档案：authorId 在详情快照里且未脱敏才有事实可跳。 */
const router = useRouter()

function goTargetAuthor(detail: AdminContentDetail): void {
  const authorId = detail.author?.authorId
  if (!authorId) return
  void router.push({ path: '/v2/users', query: { userId: authorId } })
}

function targetText(row: ReportRow | null): string {
  if (!row?.targetId) return '—'
  const kind = row.targetType === 'CONTENT' ? t('admin.v2.reportReview.targetKindPost') : t('admin.v2.reportReview.targetKindComment')
  return `${kind} ${row.targetId.slice(0, 8)}…`
}

/** 举报人只展示 ID 前缀；测试台架的假行缺字段时退回 '—'（渲染不炸）。 */
function reporterText(row: ReportRow): string {
  return row.reporterId ? `${row.reporterId.slice(0, 8)}…` : '—'
}

function statusTag(status: ReportRow['status']): 'warning' | 'info' | 'danger' | 'success' {
  if (status === 'FOLDED') return 'danger'
  if (status === 'PENDING') return 'warning'
  if (status === 'REJECTED') return 'info'
  return 'success'
}

const list = useCursorList<ReportRow, Record<string, never>>({
  fetchPage: (query) => listAdminReports({ cursor: query.cursor, limit: query.limit }),
  filter: () => ({}),
})

const dialogVisible = ref(false)
/** 决策弹窗关闭后把焦点还给「处置」按钮（7.补.65 口径：改完一行要能回到下一行）。 */
const dialogFocus = useDialogFocusReturn()
const activeRow = ref<ReportRow | null>(null)
const activeOutcome = ref<DecisionOutcome | null>(null)
const reason = ref('')

const targetVisible = ref(false)
const targetLoading = ref(false)
const targetError = ref('')
const targetComment = ref<AdminCommentDetail | null>(null)
const targetContent = ref<AdminContentDetail | null>(null)
/** 评论配图的签名预览（V64）：逐张走管理端媒体预览端点（仅 APPROVED 可签，失败的图如实缺席）。 */
const targetCommentMedia = ref<Array<{ mediaId: string; url: string }>>([])

/** 目标预览（B1.5 盲裁收口）：COMMENT 走 /admin/comments/{id}，CONTENT 复用 /admin/contents/{id}。 */
async function openTarget(row: ReportRow): Promise<void> {
  if (!row.targetId) return
  targetVisible.value = true
  targetLoading.value = true
  targetError.value = ''
  targetComment.value = null
  targetContent.value = null
  targetCommentMedia.value = []
  try {
    if (row.targetType === 'CONTENT') {
      targetContent.value = await getAdminContent(row.targetId, { skipCache: true })
    } else {
      targetComment.value = await getAdminComment(row.targetId, { skipCache: true })
      targetCommentMedia.value = await loadCommentMedia(targetComment.value)
    }
  } catch (cause) {
    targetError.value = describeActionFailure(cause)
  } finally {
    targetLoading.value = false
  }
}

/** 配图签名逐张拉取：单张失败不拖垮整组（未过审图签不出 = 如实不可见）。 */
async function loadCommentMedia(detail: AdminCommentDetail): Promise<Array<{ mediaId: string; url: string }>> {
  const ids = detail.mediaIds ?? []
  const settled = await Promise.allSettled(
    ids.map(async (mediaId) => ({ mediaId, url: (await getAdminMediaDownloadUrl(mediaId, { skipCache: true })).url })),
  )
  return settled.flatMap((entry) => (entry.status === 'fulfilled' ? [entry.value] : []))
}

/** 从评论预览跳到承载内容的复核（正文+图片同抽屉）。 */
async function openContent(contentId: string): Promise<void> {
  targetComment.value = null
  targetContent.value = null
  targetCommentMedia.value = []
  targetLoading.value = true
  try {
    targetContent.value = await getAdminContent(contentId, { skipCache: true })
  } catch (cause) {
    targetError.value = describeActionFailure(cause)
  } finally {
    targetLoading.value = false
  }
}

const dialogTitle = computed(() =>
  `${activeOutcome.value === 'REJECTED' ? t('admin.v2.reportReview.reject') : t('admin.v2.reportReview.uphold')}`)

function openDecision(row: ReportRow, outcome: DecisionOutcome): void {
  activeRow.value = row
  activeOutcome.value = outcome
  reason.value = ''
  dialogFocus.remember()
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const outcome = activeOutcome.value
  if (!row || !outcome || list.phase.value === 'submitting') return

  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.reportReview.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.reportReview.reasonTooLong'))
    return
  }

  const result = await list.runAction(() => decideReport(row.id, { outcome, reason: text }))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeOutcome.value = null
  const receipt = result.value
  ElMessage.success(receipt.auditLogId
    ? `${t('admin.v2.reportReview.decided')}（${receipt.state}）；${t('admin.v2.reportReview.auditPrefix')} ${receipt.auditLogId}`
    : `${t('admin.v2.reportReview.decided')}（${receipt.state}）；${t('admin.v2.reportReview.auditMissing')}`)
  await list.reload()
}

defineExpose({
  list,
  dialogVisible,
  activeRow,
  activeOutcome,
  reason,
  openDecision,
  confirm,
  statusTag,
  targetText,
  reporterText,
  targetVisible,
  targetComment,
  targetContent,
  openTarget,
  openContent,
  goTargetAuthor,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-report-review__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-report-review__title {
  font-weight: 600;
}
.v2-report-review__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-report-review__alert {
  margin-bottom: 12px;
}
.v2-report-review__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-report-review__phase--error {
  color: var(--feige-danger-text);
}
.v2-report-review__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-report-review__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-report-review__dialog-warn {
  margin: 0 0 12px;
  color: var(--feige-danger-text);
  font-size: 13px;
}
.v2-report-review__target-body {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
}
.v2-report-review__target-title {
  margin: 0 0 8px;
  font-size: 15px;
}
.v2-report-review__media {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}
.v2-report-review__media-item {
  width: 160px;
  height: 160px;
  border-radius: 8px;
}
</style>
