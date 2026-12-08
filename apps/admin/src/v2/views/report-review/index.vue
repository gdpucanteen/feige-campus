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
      <p v-if="activeRow?.targetType === 'USER' || activeRow?.targetType === 'LISTING'" class="v2-report-review__dialog-warn">
        {{ t('admin.v2.reportReview.decisionOnly') }}
      </p>
      <p v-else-if="activeRow?.targetType === 'DIRECT_MESSAGE'" class="v2-report-review__dialog-warn">
        {{ t('admin.v2.reportReview.dmDecisionOnly') }}
      </p>
      <p v-else-if="activeOutcome === 'REJECTED'" class="v2-report-review__dialog-warn">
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
        <!-- 评论配图（V64）：与正文同抽屉复核，点开大图；签名失败的图如实缺席并可数 -->
        <p v-if="!canViewMedia && (targetComment.mediaIds?.length ?? 0) > 0" class="v2-report-review__media-note">
          {{ t('admin.v2.common.mediaGateTip') }}
        </p>
        <template v-else>
          <div v-if="targetCommentMedia.length" class="v2-report-review__media">
            <el-image v-for="item in targetCommentMedia" :key="item.mediaId" :src="item.url" fit="cover" lazy
                      :preview-src-list="[item.url]" hide-on-click-modal class="v2-report-review__media-item">
              <!-- 短时效签名 URL 在抽屉里坐一会儿就可能过期：加载失败必须可见，不能假装没配图 -->
              <template #error>
                <div class="v2-report-review__media-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
              </template>
            </el-image>
          </div>
          <p v-if="mediaSignFailedCount > 0" class="v2-report-review__media-note" data-test="media-sign-failed">
            {{ t('admin.v2.reportReview.mediaSignFailed', { n: mediaSignFailedCount }) }}
          </p>
        </template>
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
          <el-link v-if="targetContent.author?.authorId && hasPermission('users.read')" type="primary" :underline="false"
                   @click="goTargetAuthor(targetContent)">{{ targetContent.author.handle || targetContent.author.authorId }}</el-link>
          <span v-else>{{ targetContent.author?.handle || t('admin.v2.reportReview.authorMasked') }}</span>
        </p>
        <p class="v2-report-review__target-body">{{ targetContent.body }}</p>
        <p v-if="!canViewMedia && targetContent.media?.length" class="v2-report-review__media-note">
          {{ t('admin.v2.common.mediaGateTip') }}
        </p>
        <div v-else-if="targetContent.media?.length" class="v2-report-review__media">
          <el-image v-for="item in targetContent.media" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal class="v2-report-review__media-item">
            <template #error>
              <div class="v2-report-review__media-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
            </template>
          </el-image>
        </div>
      </template>
      <template v-else-if="targetDirectMessage">
        <p class="v2-report-review__dialog-fact">{{ t('admin.v2.reportReview.dmEvidenceTitle') }} · {{ targetDirectMessage.messageId }}</p>
        <p>{{ t('admin.v2.reportReview.dmEvidenceSender') }} {{ targetDirectMessage.senderId }}</p>
        <p class="v2-report-review__target-body">{{ targetDirectMessage.body || t('admin.v2.reportReview.dmEvidenceDestroyed') }}</p>
        <p>{{ t('admin.v2.reportReview.dmEvidenceState') }} {{ targetDirectMessage.contentState }} · {{ t('admin.v2.reportReview.auditPrefix') }} {{ targetDirectMessage.auditLogId }}</p>
      </template>
      <template v-else-if="targetUser">
        <h4>{{ targetUser.displayName }}</h4>
        <p>{{ t('admin.v2.users.labelUserId') }}：{{ targetUser.userId }}</p>
        <p>{{ t(targetUser.banned ? 'admin.v2.reportReview.accountBanned' : 'admin.v2.reportReview.accountUnbanned') }}</p>
        <p v-if="targetUser.banReason">{{ targetUser.banReason }}</p>
        <p v-if="targetUser.bannedUntil">{{ formatRfc3339(targetUser.bannedUntil) }}</p>
        <p>{{ t(targetUser.mutedNow ? 'admin.v2.reportReview.accountMuted' : 'admin.v2.reportReview.accountUnmuted') }}</p>
        <p v-if="targetUser.muteReason">{{ targetUser.muteReason }}</p>
        <p v-if="targetUser.mutedUntil">{{ formatRfc3339(targetUser.mutedUntil) }}</p>
      </template>
      <template v-else-if="targetListing">
        <h4>{{ targetListing.title }}</h4>
        <p>{{ listingStateText(targetListing.state) }} · {{ formatMoneyMinor(targetListing.priceAmountMinor, targetListing.currency) }}</p>
        <p>{{ t('admin.v2.secondhandReview.sellerPrefix', { seller: targetListing.seller.handle || targetListing.seller.authorId || '—' }) }}</p>
        <p class="v2-report-review__target-body">{{ targetListing.description || '—' }}</p>
        <p v-if="!canViewMedia && targetListing.mediaIds?.length" class="v2-report-review__media-note">{{ t('admin.v2.common.mediaGateTip') }}</p>
        <template v-else>
          <div v-if="targetCommentMedia.length" class="v2-report-review__media">
            <el-image v-for="item in targetCommentMedia" :key="item.mediaId" :src="item.url" fit="cover" lazy
                      :preview-src-list="[item.url]" hide-on-click-modal class="v2-report-review__media-item">
              <template #error><div class="v2-report-review__media-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div></template>
            </el-image>
          </div>
          <p v-if="mediaSignFailedCount > 0" class="v2-report-review__media-note" data-test="media-sign-failed">{{ t('admin.v2.reportReview.mediaSignFailed', { n: mediaSignFailedCount }) }}</p>
        </template>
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
 *  - 内容/评论沿用举报折叠规则；USER/LISTING 裁决只记录结论，独立治理走原授权入口；
 *  - 裁决理由必填（2~500），进 operation_audit；回执 auditLogId 服务端已回填，
 *    仍按可缺失处理（缺失时如实标注）；
 *  - 跨校举报在服务端 404（TENANT_MISMATCH 前置），本页不传任何租户参数。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { usePermissions } from '../../shared/permissions'
import { decideReport, getAdminComment, getAdminContent, getAdminDmReportEvidence, getAdminMediaDownloadUrl, getAdminUserDetail, getAdminSecondhandListingDetail, listAdminReports } from '../../api/admin'
import { apiClient } from '../../api/client'
import {
  actionReceiptStateText,
  formatRfc3339,
  formatMoneyMinor,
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
  if (!authorId || !hasPermission('users.read')) return
  void router.push({ path: '/v2/users', query: { userId: authorId } })
}

function targetText(row: ReportRow | null): string {
  if (!row?.targetId) return '—'
  const kind = t(TARGET_LABEL[row.targetType])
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
const targetUser = ref<Awaited<ReturnType<typeof getAdminUserDetail>> | null>(null)
const targetListing = ref<Schemas['SecondhandListing'] | null>(null)
const targetDirectMessage = ref<Schemas['AdminDmReportEvidence'] | null>(null)
/** 评论/商品配图逐张走管理端媒体预览端点；失败图片如实计数。 */
const targetCommentMedia = ref<Array<{ mediaId: string; url: string }>>([])
/** 配图里签不出来的张数（未过审/已删/权限不足）：缺席必须可数，不能和"本来没图"混成一件事。 */
const mediaSignFailedCount = ref(0)

// 媒体读权限前置门（fail-open 同全站口径）：没权限时 gate 提示替代注定 403 的签发请求。
const { has: hasPermission, keys: permissionKeys, loaded: permissionsLoaded } = usePermissions()
const canViewMedia = computed(() => hasPermission('media.review'))

const TARGET_LABEL: Record<ReportRow['targetType'], string> = {
  CONTENT: 'admin.v2.reportReview.targetKindPost', COMMENT: 'admin.v2.reportReview.targetKindComment',
  USER: 'admin.v2.reportReview.targetKindUser', LISTING: 'admin.v2.reportReview.targetKindListing',
  DIRECT_MESSAGE: 'admin.v2.reportReview.targetKindDm',
}
const TARGET_PERMISSION: Record<ReportRow['targetType'], string> = {
  CONTENT: 'forum.contents', COMMENT: 'forum.contents', USER: 'users.read', LISTING: 'secondhand.review',
  DIRECT_MESSAGE: 'users.dm-view',
}
function listingStateText(state: Schemas['SecondhandListing']['state']): string {
  const labels: Record<Schemas['SecondhandListing']['state'], string> = {
    DRAFT: 'admin.v2.reportReview.listingDraft', REVIEWING: 'admin.v2.secondhandReview.stateReviewing',
    ON_SALE: 'admin.v2.secondhandReview.stateOnSale', LOCKED: 'admin.v2.secondhandReview.stateLocked',
    SOLD: 'admin.v2.secondhandReview.stateSold', REMOVED: 'admin.v2.secondhandReview.stateRemoved', REJECTED: 'admin.v2.secondhandReview.stateRejected',
  }
  return t(labels[state])
}

let previewGeneration = 0
function clearPreview(): void {
  previewGeneration += 1
  targetLoading.value = false
  targetError.value = ''
  targetComment.value = null
  targetContent.value = null
  targetUser.value = null
  targetListing.value = null
  targetDirectMessage.value = null
  targetCommentMedia.value = []
  mediaSignFailedCount.value = 0
}
function closePreview(): void {
  targetVisible.value = false
  clearPreview()
}
watch(targetVisible, (visible) => { if (!visible) clearPreview() }, { flush: 'sync' })
// 登出重置、权限强刷都更换 keys；切校现行流程整页刷新。请求另外绑定客户端账号/租户缓存作用域。
watch([permissionKeys, permissionsLoaded], () => {
  closePreview()
  dialogVisible.value = false
  activeRow.value = null
  activeOutcome.value = null
  reason.value = ''
}, { flush: 'sync' })
onBeforeUnmount(clearPreview)

function isCurrentPreview(generation: number, scope: string): boolean {
  if (generation !== previewGeneration || !targetVisible.value) return false
  if (scope !== apiClient.cacheScope()) {
    closePreview()
    return false
  }
  return true
}

/** 四类目标各走已有专项授权详情，响应与当前抽屉、权限及账号/租户作用域绑定。 */
async function openTarget(row: { id?: string; targetType: ReportRow['targetType']; targetId: string }): Promise<void> {
  if (!row.targetId) return
  clearPreview()
  targetVisible.value = true
  const generation = previewGeneration
  const scope = apiClient.cacheScope()
  if (!hasPermission(TARGET_PERMISSION[row.targetType])) {
    targetError.value = t('admin.v2.reportReview.previewPermissionDenied', { target: t(TARGET_LABEL[row.targetType]) })
    return
  }
  targetLoading.value = true
  try {
    if (row.targetType === 'DIRECT_MESSAGE') {
      if (!row.id) {
        targetError.value = t('admin.v2.reportReview.dmEvidenceMissingCase')
        return
      }
      let reason: string
      try {
        const prompt = await ElMessageBox.prompt(t('admin.v2.reportReview.dmEvidenceReasonPrompt'),
          t('admin.v2.reportReview.dmEvidenceReasonTitle'), {
            inputType: 'textarea', inputPattern: /^.{2,512}$/s,
            inputErrorMessage: t('admin.v2.reportReview.dmEvidenceReasonInvalid'),
            confirmButtonText: t('admin.v2.common.confirm'), cancelButtonText: t('admin.v2.common.cancel'),
          })
        reason = prompt.value.trim()
      } catch {
        if (isCurrentPreview(generation, scope)) closePreview()
        return
      }
      if (!isCurrentPreview(generation, scope)) return
      targetDirectMessage.value = await getAdminDmReportEvidence(row.id, reason, { skipCache: true })
      return
    }
    switch (row.targetType) {
      case 'CONTENT': {
        const detail = await getAdminContent(row.targetId, { skipCache: true })
        if (isCurrentPreview(generation, scope)) targetContent.value = detail
        break
      }
      case 'COMMENT': {
        const detail = await getAdminComment(row.targetId, { skipCache: true })
        if (!isCurrentPreview(generation, scope)) return
        targetComment.value = detail
        await loadTargetMedia(detail.mediaIds ?? [], generation, scope)
        break
      }
      case 'USER': {
        const detail = await getAdminUserDetail(row.targetId, { skipCache: true })
        if (isCurrentPreview(generation, scope)) targetUser.value = detail
        break
      }
      case 'LISTING': {
        const detail = await getAdminSecondhandListingDetail(row.targetId, {}, { skipCache: true })
        if (!isCurrentPreview(generation, scope)) return
        targetListing.value = detail.listing
        await loadTargetMedia(detail.listing.mediaIds ?? [], generation, scope)
        break
      }
    }
  } catch (cause) {
    if (isCurrentPreview(generation, scope)) targetError.value = describeActionFailure(cause)
  } finally {
    if (isCurrentPreview(generation, scope)) targetLoading.value = false
  }
}

/** 配图签名逐张拉取：单张失败不拖垮整组，但失败张数必须显出来（缺席≠没图）。
 *  权限前置：已加载且无 media.review 时一张都不签（gate 提示已由模板给出）。 */
async function loadTargetMedia(ids: string[], generation: number, scope: string): Promise<void> {
  if (!canViewMedia.value || !isCurrentPreview(generation, scope)) return
  const settled = await Promise.allSettled(
    ids.map(async (mediaId) => ({ mediaId, url: (await getAdminMediaDownloadUrl(mediaId, { skipCache: true })).url })),
  )
  if (!isCurrentPreview(generation, scope)) return
  mediaSignFailedCount.value = settled.filter((entry) => entry.status === 'rejected').length
  targetCommentMedia.value = settled.flatMap((entry) => (entry.status === 'fulfilled' ? [entry.value] : []))
}

/** 从评论预览跳到承载内容的复核（正文+图片同抽屉）。 */
async function openContent(contentId: string): Promise<void> {
  await openTarget({ targetId: contentId, targetType: 'CONTENT' })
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
  const stateLabel = actionReceiptStateText(receipt.state)
  ElMessage.success(receipt.auditLogId
    ? `${t('admin.v2.reportReview.decided')}（${stateLabel}）；${t('admin.v2.reportReview.auditPrefix')} ${receipt.auditLogId}`
    : `${t('admin.v2.reportReview.decided')}（${stateLabel}）；${t('admin.v2.reportReview.auditMissing')}`)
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
  targetUser,
  targetListing,
  targetError,
  targetLoading,
  targetCommentMedia,
  mediaSignFailedCount,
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
.v2-report-review__media-note {
  margin-top: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-report-review__media-item {
  width: 160px;
  height: 160px;
  border-radius: 8px;
}
.v2-report-review__media-error {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  padding: 8px;
  text-align: center;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
</style>
