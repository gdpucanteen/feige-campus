<template>
  <div class="v2-feedback">
    <el-card>
      <template #header>
        <div class="v2-feedback__bar">
          <span class="v2-feedback__title">{{ t('admin.v2.feedback.title') }}</span>
          <el-select v-model="stateFilter" class="v2-feedback__select"
                     :placeholder="t('admin.v2.common.allStates')">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in FEEDBACK_STATE_DOMAIN" :key="value" :value="value"
                       :label="feedbackStateText(value)" />
          </el-select>
          <el-checkbox v-model="responseOverdueOnly" data-test="response-overdue-only">
            {{ t('admin.v2.feedback.responseOverdueOnly') }}
          </el-checkbox>
          <el-checkbox v-model="resolutionOverdueOnly" data-test="resolution-overdue-only">
            {{ t('admin.v2.feedback.resolutionOverdueOnly') }}
          </el-checkbox>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-feedback__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-feedback__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-feedback__phase v2-feedback__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.feedback.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" :fit="false" scrollbar-always-on class="v2-feedback__table">
          <el-table-column :label="t('admin.v2.feedback.colId')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colCategory')" width="110">
            <template #default="{ row }">{{ feedbackCategoryText(asRow(row).category) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="feedbackStateTag(asRow(row).state)">{{ feedbackStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colOutcome')" width="110">
            <template #default="{ row }">
              <el-tag v-if="asRow(row).outcome" :type="feedbackOutcomeTag(asRow(row).outcome)">
                {{ feedbackOutcomeText(asRow(row).outcome) }}
              </el-tag>
              <span v-else class="v2-feedback__absent">—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colContent')" min-width="140"
                           show-overflow-tooltip>
            <template #default="{ row }">
              <span v-if="asRow(row).content">{{ asRow(row).content }}</span>
              <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.contentAbsent') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colSubmitter')" min-width="90"
                           show-overflow-tooltip>
            <template #default="{ row }">{{ shortId(asRow(row).submitterUserId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="120">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colRepliedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).repliedAt) || t('admin.v2.feedback.notReplied') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.responseDeadline')" min-width="165">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).responseDeadline) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.resolutionDeadline')" min-width="165">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).resolutionDeadline) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="210" fixed="right"
                           class-name="v2-feedback__actions-col">
            <template #default="{ row }">
              <el-button
                size="small"
                plain
                @click="openDetail(asRow(row))"
              >{{ t('admin.v2.feedback.view') }}</el-button>
              <el-button
                size="small"
                :disabled="list.busy.value || !canSendFirstReply(asRow(row))"
                @click="openAction(asRow(row), 'IN_PROGRESS')"
              >{{ asRow(row).state === 'HANDLING' ? t('admin.v2.feedback.firstReply') : t('admin.v2.feedback.accept') }}</el-button>
              <!-- 关闭/驳回是终态，收进下拉：一是 360px 固定列会盖住创建/回复时间，
                   二是终态动作多一步确认，避免误点。 -->
              <el-dropdown trigger="click" :disabled="list.busy.value" @command="rowCommand(asRow(row))">
                <el-button size="small">{{ t('admin.v2.common.moreActions') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="RESOLVED" :disabled="!closable(asRow(row))">
                      {{ t('admin.v2.feedback.close') }}
                    </el-dropdown-item>
                    <el-dropdown-item command="REJECTED" class="v2-feedback__dropdown-danger"
                                      :disabled="!closable(asRow(row))">
                      {{ t('admin.v2.feedback.reject') }}
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-feedback__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 工单详情（M2）：列表不解密正文，处置前按 id 取一次；回复只读展示，写回复仍走处置弹窗 -->
    <el-dialog v-model="detailVisible" :title="t('admin.v2.feedback.detailTitle')" width="560px">
      <p v-if="detailLoading" class="v2-feedback__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="detailError" class="v2-feedback__phase--error">{{ detailError }}</p>
      <template v-else-if="detailRow">
        <p class="v2-feedback__dialog-fact">
          {{ detailRow.id }} · {{ feedbackCategoryText(detailRow.category) }} ·
          {{ feedbackStateText(detailRow.state) }} · {{ formatRfc3339(detailRow.createdAt) }}
          <template v-if="detailRow.outcome">
            · {{ t('admin.v2.feedback.colOutcome') }} {{ feedbackOutcomeText(detailRow.outcome) }}
          </template>
        </p>
        <el-descriptions :column="1" border>
          <el-descriptions-item v-if="detailRow.responseDeadline" :label="t('admin.v2.feedback.responseDeadline')">
            {{ formatRfc3339(detailRow.responseDeadline) }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detailRow.resolutionDeadline" :label="t('admin.v2.feedback.resolutionDeadline')">
            {{ formatRfc3339(detailRow.resolutionDeadline) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.feedback.colContent')">
            <span v-if="detailRow.content">{{ detailRow.content }}</span>
            <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.contentAbsent') }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.feedback.detailReply')">
            <span v-if="detailRow.reply">{{ detailRow.reply }}</span>
            <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.notReplied') }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <p v-if="followUpError" class="v2-feedback__phase--error">{{ followUpError }}</p>
        <el-descriptions v-if="followUp?.source || followUp?.supplements.length" :column="1" border>
          <el-descriptions-item v-if="followUp.source" :label="sourceLabel(followUp.source)">
            {{ followUp.source.id }}
          </el-descriptions-item>
          <el-descriptions-item v-for="entry in followUp.supplements" :key="entry.id"
                                :label="t('admin.v2.feedback.supplement')">
            <p>{{ entry.body }}</p>
            <small>{{ formatRfc3339(entry.createdAt) }}</small>
          </el-descriptions-item>
        </el-descriptions>
        <template v-if="followUp?.source && closable(detailRow)">
          <el-divider>{{ t('admin.v2.feedback.handlingTitle') }}</el-divider>
          <p v-if="handlingError" class="v2-feedback__phase--error">{{ handlingError }}</p>
            <el-button v-if="!handling || handlingError" :loading="handlingBusy" @click="loadHandling(detailRow.id, detailRequest)">
            {{ t('admin.v2.common.refresh') }}
          </el-button>
          <template v-if="handling">
            <p>{{ t('admin.v2.feedback.currentAssignee') }} {{ handling.assigneeId ?? '—' }}</p>
            <el-form-item :label="t('admin.v2.feedback.chooseAssignee')">
              <el-select v-model="handlingAssignee" filterable remote reserve-keyword
                         :remote-method="searchHandlingAssignees" :loading="assigneeLoading"
                         :disabled="handlingBusy" @visible-change="onAssigneeSelectVisible">
                <el-option v-for="member in assignees" :key="member.id" :label="member.displayName" :value="member.id" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('admin.v2.feedback.handlingReason')">
              <el-input v-model="handlingReason" :disabled="handlingBusy" maxlength="200" />
            </el-form-item>
            <el-button :disabled="!canSaveHandling || !handlingAssignee" @click="saveHandling('ASSIGN')">
              {{ t('admin.v2.feedback.assign') }}
            </el-button>
            <el-button :disabled="!canSaveHandling" @click="saveHandling('TAKE_OVER')">
              {{ t('admin.v2.feedback.takeOver') }}
            </el-button>
            <el-button v-if="handling.overdue" type="warning" :disabled="!canSaveHandling || !handlingAssignee"
                       @click="saveHandling('ESCALATE')">{{ t('admin.v2.feedback.escalate') }}</el-button>
          </template>
        </template>
        <el-divider>{{ t('admin.v2.feedback.dmEvidenceTitle') }}</el-divider>
        <p class="v2-feedback__note">{{ t('admin.v2.feedback.dmEvidenceScope') }}</p>
        <el-form label-position="top">
          <el-form-item :label="t('admin.v2.feedback.dmReportId')">
            <el-input v-model="dmReportId" :disabled="detailRow.state === 'CLOSED'" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.feedback.dmReason')">
            <el-input v-model="dmReason" type="textarea" :rows="2" maxlength="500" />
          </el-form-item>
        </el-form>
        <div class="v2-feedback__evidence-actions">
          <el-button :loading="evidenceBusy" :disabled="detailRow.state === 'CLOSED'"
                     @click="linkEvidence">{{ t('admin.v2.feedback.dmLink') }}</el-button>
          <el-button :loading="evidenceBusy" @click="readEvidence">{{ t('admin.v2.feedback.dmRead') }}</el-button>
        </div>
        <p v-if="evidenceError" class="v2-feedback__phase--error">{{ evidenceError }}</p>
        <el-descriptions v-if="evidenceMessage" :column="1" border class="v2-feedback__evidence">
          <el-descriptions-item :label="t('admin.v2.feedback.dmMessage')">{{ evidenceMessage.body || t('admin.v2.feedback.dmBodyUnavailable') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.feedback.dmSender')">{{ evidenceMessage.senderId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.feedback.dmAudit')">{{ evidenceMessage.auditLogId }}</el-descriptions-item>
        </el-descriptions>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="dialogTitle" width="560px">
      <p class="v2-feedback__dialog-fact">
        {{ t('admin.v2.feedback.dialogTicket') }} {{ activeRow?.id }} · {{ feedbackCategoryText(activeRow?.category) }} ·
        {{ t('admin.v2.ratings.dialogCurrent') }} {{ feedbackStateText(activeRow?.state) }} · {{ t('admin.v2.feedback.dialogSubmittedAt') }} {{ formatRfc3339(activeRow?.createdAt) }}
      </p>
      <el-alert v-if="REPLY_NOTICE" class="v2-feedback__alert" type="warning" :closable="false" :title="REPLY_NOTICE" />
      <el-form>
        <el-form-item :label="t('admin.v2.feedback.labelReply')">
          <el-input v-model="reply" type="textarea" :rows="4" maxlength="4000" :placeholder="t('admin.v2.feedback.replyPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.feedback.confirmAction') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：用户反馈工单（Admin 端）。
 *
 * 服务端事实决定了本页的形状（出处登记在 shared/capability.ts）：
 *  - `reply` 文本**有落点**（V36 起 feedback_ticket 补了 reply / replied_at /
 *    idempotency_key 三格，见 V2AdminOperationController#replyFeedback），列表的
 *    「回复时间」列（`repliedAt`）就是它的可见证据。所以文案按"回复已保存"说。
 *    （2026-10-12 全维度审查修正：此前本页一直写着"处置说明当前不落库"，与
 *    同页渲染的 repliedAt 列自相矛盾，会诱导管理员敷衍填写回复。）
 *  - `state=RESOLVED` 与 `REJECTED` 不再被服务端收敛到同一个无差别 CLOSED：V166
 *    给 feedback_ticket 补了 outcome 列，两个动作分别落 RESOLVED / REJECTED，并通过
 *    Feedback.outcome 回显。因此本页给出「结单（已解决）」与「驳回」两个按钮。
 * 受理只对 OPEN 工单开放；结单/驳回对 OPEN 与 HANDLING 开放（服务端终审）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  listFeedback, getFeedbackDetail, getFeedbackFollowUp, replyFeedback, linkFeedbackDmEvidence, getFeedbackDmEvidence,
  getFeedbackHandling, listFeedbackAssignees, updateFeedbackHandling,
} from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import {
  FEEDBACK_STATE_DOMAIN,
  feedbackCategoryText,
  feedbackStateTag,
  feedbackStateText,
  formatRfc3339,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type FeedbackRow = Schemas['Feedback']
type FeedbackState = Schemas['FeedbackReplyRequest']['state']
type FeedbackOutcome = NonNullable<Schemas['Feedback']['outcome']>

const { t } = useI18n()

const REPLY_NOTICE = capabilityNotice('POST /api/v2/admin/feedback#reply') ?? ''
// feedback#reply / #state 两条登记都已摘除（V36 回复落库、V166 结单结论落库），
// 这里保留唯一事实源查询：登记若复活，警告条才重新出现。

const stateFilter = ref<'' | Schemas['Feedback']['state']>('')
const responseOverdueOnly = ref(false)
const resolutionOverdueOnly = ref(false)

const list = useCursorList<FeedbackRow, {
  state?: Schemas['Feedback']['state']
  responseOverdueOnly?: boolean
  resolutionOverdueOnly?: boolean
}>({
  fetchPage: (query) => listFeedback(query),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
    ...(responseOverdueOnly.value ? { responseOverdueOnly: true } : {}),
    ...(resolutionOverdueOnly.value ? { resolutionOverdueOnly: true } : {}),
  }),
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch([stateFilter, responseOverdueOnly, resolutionOverdueOnly], () => void list.reload())

function asRow(row: unknown): FeedbackRow {
  return row as FeedbackRow
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

/** 结单结论是 V166 的新事实：只有 CLOSED 行有值，未结单/历史行显示 — 而不是编一个默认值。 */
function feedbackOutcomeText(value: FeedbackOutcome | null | undefined): string {
  if (value === 'RESOLVED') return t('admin.v2.feedback.outcomeResolved')
  if (value === 'REJECTED') return t('admin.v2.feedback.outcomeRejected')
  return '—'
}

function feedbackOutcomeTag(value: FeedbackOutcome | null | undefined): 'success' | 'danger' {
  return value === 'REJECTED' ? 'danger' : 'success'
}

function closable(row: FeedbackRow): boolean {
  // 未受理（OPEN）与已受理（HANDLING）都能直接结单。
  return row.state === 'OPEN' || row.state === 'HANDLING'
}

function canSendFirstReply(row: FeedbackRow): boolean {
  return row.state === 'OPEN' || (row.state === 'HANDLING' && !row.repliedAt)
}

const dialogVisible = ref(false)
const activeRow = ref<FeedbackRow | null>(null)
const activeState = ref<FeedbackState | null>(null)
const reply = ref('')

// 工单详情（M2）：管理列表只有 id/category/state，正文与已有回复按 id 单独取。
const detailVisible = ref(false)
const detailRow = ref<FeedbackRow | null>(null)
const detailLoading = ref(false)
const detailError = ref('')
const followUpError = ref('')
const followUp = ref<Schemas['FeedbackFollowUp'] | null>(null)
let detailRequest = 0
const handling = ref<Schemas['FeedbackHandling'] | null>(null)
const handlingError = ref('')
const handlingAssignee = ref('')
const handlingReason = ref('')
const handlingBusy = ref(false)
const assignees = ref<Schemas['FeedbackAssigneeList']['items']>([])
const assigneeLoading = ref(false)
let assigneeRequest = 0
const canSaveHandling = computed(() => !handlingBusy.value && !!handlingReason.value.trim())
const dmReportId = ref('')
const dmReason = ref('')
const evidenceBusy = ref(false)
const evidenceError = ref('')
const evidenceMessage = ref<Schemas['FeedbackDmEvidence'] | null>(null)

async function openDetail(row: FeedbackRow): Promise<void> {
  const request = ++detailRequest
  detailVisible.value = true
  detailRow.value = null
  detailError.value = ''
  followUp.value = null
  followUpError.value = ''
  handling.value = null
  handlingError.value = ''
  handlingAssignee.value = ''
  handlingReason.value = ''
  handlingBusy.value = false
  assignees.value = []
  assigneeLoading.value = false
  ++assigneeRequest
  dmReportId.value = ''
  dmReason.value = ''
  evidenceError.value = ''
  evidenceMessage.value = null
  detailLoading.value = true
  try {
    const detail = await getFeedbackDetail(row.id)
    if (request !== detailRequest) return
    detailRow.value = detail
    if (detail.submitterUserId) {
      void loadFollowUp(row.id, request)
    }
  } catch (cause) {
    if (request === detailRequest) detailError.value = `${t('admin.v2.feedback.detailFailed')}：${describeLoadFailure(cause)}`
  } finally {
    if (request === detailRequest) detailLoading.value = false
  }
}

async function loadFollowUp(id: string, request: number): Promise<void> {
  try {
    const result = await getFeedbackFollowUp(id)
    if (request === detailRequest && detailVisible.value) {
      followUp.value = result
      if (result.source && detailRow.value && closable(detailRow.value)) void loadHandling(id, request)
    }
  } catch (cause) {
    if (request === detailRequest && detailVisible.value) followUpError.value = describeLoadFailure(cause)
  }
}

async function loadHandling(id: string, request: number): Promise<void> {
  handlingBusy.value = true
  handlingError.value = ''
  try {
    const result = await getFeedbackHandling(id)
    if (request === detailRequest && detailVisible.value) handling.value = result
  } catch (cause) {
    if (request === detailRequest) handlingError.value = describeLoadFailure(cause)
  } finally {
    if (request === detailRequest) handlingBusy.value = false
  }
}

async function searchHandlingAssignees(query: string): Promise<void> {
  const request = ++assigneeRequest
  assigneeLoading.value = true
  handlingError.value = ''
  try {
    const result = await listFeedbackAssignees(query.trim().slice(0, 80))
    if (request === assigneeRequest && detailVisible.value) assignees.value = result.items
  } catch (cause) {
    if (request === assigneeRequest) handlingError.value = describeLoadFailure(cause)
  } finally {
    if (request === assigneeRequest) assigneeLoading.value = false
  }
}

function onAssigneeSelectVisible(visible: boolean): void {
  if (visible) void searchHandlingAssignees('')
}

async function saveHandling(action: Schemas['FeedbackHandlingRequest']['action']): Promise<void> {
  const ticket = detailRow.value
  if (!ticket || !handling.value || !canSaveHandling.value || (action !== 'TAKE_OVER' && !handlingAssignee.value)) return
  const request = detailRequest
  handlingBusy.value = true
  handlingError.value = ''
  try {
    const result = await updateFeedbackHandling(ticket.id, {
      action,
      expectedVersion: handling.value.version,
      reason: handlingReason.value.trim(),
      ...(action === 'TAKE_OVER' ? {} : { assigneeId: handlingAssignee.value }),
    })
    if (request !== detailRequest || !detailVisible.value) return
    handling.value = result
    handlingReason.value = ''
    handlingAssignee.value = ''
  } catch (cause) {
    if (request === detailRequest) handlingError.value = describeLoadFailure(cause)
  } finally {
    if (request === detailRequest) handlingBusy.value = false
  }
}

function sourceLabel(source: Schemas['FeedbackSecondhandSource']): string {
  return source.type === 'SECONDHAND_ORDER' ? t('admin.v2.feedback.relatedOrder') : t('admin.v2.feedback.relatedListing')
}

async function linkEvidence(): Promise<void> {
  const ticket = detailRow.value
  const reportId = dmReportId.value.trim()
  const reason = dmReason.value.trim()
  if (!ticket || !reportId || reason.length < 2) {
    evidenceError.value = t('admin.v2.feedback.dmInputRequired')
    return
  }
  evidenceBusy.value = true
  evidenceError.value = ''
  try {
    await linkFeedbackDmEvidence(ticket.id, { reportId, reason })
    ElMessage.success(t('admin.v2.feedback.dmLinked'))
  } catch (cause) {
    evidenceError.value = describeActionFailure(cause)
  } finally {
    evidenceBusy.value = false
  }
}

async function readEvidence(): Promise<void> {
  const ticket = detailRow.value
  const reason = dmReason.value.trim()
  if (!ticket || reason.length < 2) {
    evidenceError.value = t('admin.v2.feedback.dmInputRequired')
    return
  }
  evidenceBusy.value = true
  evidenceError.value = ''
  evidenceMessage.value = null
  try {
    evidenceMessage.value = await getFeedbackDmEvidence(ticket.id, reason)
  } catch (cause) {
    evidenceError.value = describeLoadFailure(cause)
  } finally {
    evidenceBusy.value = false
  }
}

const dialogTitle = computed(() => {
  if (activeState.value === 'IN_PROGRESS') {
    return activeRow.value?.state === 'HANDLING' ? t('admin.v2.feedback.firstReply') : t('admin.v2.feedback.acceptTicket')
  }
  if (activeState.value === 'REJECTED') return t('admin.v2.feedback.rejectTicket')
  return t('admin.v2.feedback.closeTicket')
})

function openAction(row: FeedbackRow, state: FeedbackState): void {
  const allowed = state === 'IN_PROGRESS' ? canSendFirstReply(row) : closable(row)
  if (!allowed) {
    ElMessage.warning(t('admin.v2.feedback.stateNotActionable'))
    return
  }
  activeRow.value = row
  activeState.value = state
  reply.value = ''
  dialogVisible.value = true
}

/** 下拉只接受两个终态命令，未知 command 不误开处置弹窗。 */
function rowCommand(row: FeedbackRow): (command: string) => void {
  return (command: string) => {
    if (command !== 'RESOLVED' && command !== 'REJECTED') return
    openAction(row, command)
  }
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const state = activeState.value
  if (!row || !state || list.phase.value === 'submitting') return
  const text = reply.value.trim()
  if (text === '') {
    ElMessage.warning(t('admin.v2.feedback.noteRequired'))
    return
  }
  if (text.length > 4000) {
    ElMessage.warning(t('admin.v2.feedback.noteMaxLength'))
    return
  }
  const body: Schemas['FeedbackReplyRequest'] = { feedbackId: row.id, reply: text, state }
  const result = await list.runAction(() => replyFeedback(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeState.value = null
  // 回复正文自 V36 起落 feedback_ticket.reply_ciphertext（列表的「回复时间」列即证据），
  // 结单结论自 V166 起落 outcome；因此这里如实说"已保存并随状态推进"。
  const label = state === 'IN_PROGRESS'
    ? feedbackStateText(result.value.state)
    : feedbackOutcomeText(result.value.outcome)
  ElMessage.success(state === 'IN_PROGRESS' && row.state === 'HANDLING'
    ? t('admin.v2.feedback.firstReplySaved')
    : t('admin.v2.feedback.advanced', { state: label }))
  await list.reload()
}

defineExpose({
  list,
  stateFilter,
  responseOverdueOnly,
  resolutionOverdueOnly,
  dialogVisible,
  activeRow,
  activeState,
  reply,
  closable,
  shortId,
  feedbackOutcomeText,
  feedbackOutcomeTag,
  openAction,
  rowCommand,
  confirm,
  detailVisible,
  detailRow,
  detailLoading,
  detailError,
  openDetail,
  handling,
  handlingAssignee,
  handlingReason,
  searchHandlingAssignees,
  saveHandling,
  dmReportId,
  dmReason,
  evidenceError,
  evidenceMessage,
  linkEvidence,
  readEvidence,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-feedback__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-feedback__title {
  font-weight: 600;
}
.v2-feedback__select {
  width: 140px;
}
.v2-feedback__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-feedback__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-feedback__phase--error {
  color: var(--feige-danger-text);
}
.v2-feedback__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-feedback__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-feedback__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-feedback__alert {
  margin-bottom: 12px;
}
/* 操作列 210px 单行：查看/受理留面上，关闭/驳回进「更多操作」。
   360px 时代它固定盖住创建时间与回复时间两列。 */
.v2-feedback__table :deep(.v2-feedback__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-feedback__table :deep(.v2-feedback__actions-col .cell .el-button) {
  margin: 0 0 0 6px;
  padding: 5px 9px;
}
.v2-feedback__table :deep(.v2-feedback__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
.v2-feedback__dropdown-danger {
  color: var(--feige-danger-text);
}
</style>
