<template>
  <div class="v2-approvals">
    <el-card class="v2-approvals__summary" shadow="never">
      <div class="v2-approvals__summary-inner">
        <div>
          <div class="v2-approvals__summary-label">{{ t('admin.v2.approvals.summaryPending') }}</div>
          <div class="v2-approvals__summary-value">
            <span v-if="summaryLoading">…</span>
            <span v-else-if="summaryError" class="v2-approvals__summary-error">{{ t('admin.v2.approvals.summaryLoadFailed') }}</span>
            <span v-else>{{ summary?.pendingCount ?? 0 }}</span>
          </div>
        </div>
        <p class="v2-approvals__summary-hint">{{ t('admin.v2.approvals.summaryHint') }}</p>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-approvals__bar">
          <span class="v2-approvals__title">{{ t('admin.v2.approvals.title') }}</span>
          <el-select v-model="stateFilter" class="v2-approvals__select" clearable
                     :placeholder="t('admin.v2.approvals.allStates')" data-testid="approval-state-filter">
            <el-option v-for="value in APPROVAL_STATE_DOMAIN" :key="value" :value="value"
                       :label="approvalStateText(value)" />
          </el-select>
          <el-select v-model="actionFilter" class="v2-approvals__select" clearable
                     :placeholder="t('admin.v2.approvals.allActions')" data-testid="approval-action-filter">
            <el-option v-for="value in APPROVAL_ACTION_DOMAIN" :key="value" :value="value" :label="approvalActionText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" @click="openCreate">{{ t('admin.v2.approvals.create') }}</el-button>
        </div>
      </template>

      <p class="v2-approvals__note">{{ t('admin.v2.approvals.note') }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-approvals__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0"
           class="v2-approvals__phase v2-approvals__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.approvals.empty')" />

      <template v-else>
        <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" class="v2-approvals__table"
                  :fit="true">
          <!-- 2026-11-13：9 列 1420 对 1082，中部还有 400px 左右固定列，申请/到期时间被推出视口。
               动作、目标、金额、时间逐列压缩，审批仍保持时间双行完整可读，结果 9 列 1082，一屏无横滚。 -->
          <el-table-column fixed="left" :label="t('admin.v2.approvals.colAction')" width="100">
            <template #default="{ row }">{{ approvalActionText(asRow(row).action) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colTarget')" width="110">
            <template #default="{ row }">
              <div>{{ targetTypeText(asRow(row).targetType) }}</div>
              <code class="v2-approvals__code" :title="asRow(row).targetId ?? ''">…{{ tail(asRow(row).targetId) }}</code>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colAmount')" width="105" align="right">
            <template #default="{ row }">
              {{ asRow(row).amountMinor == null ? '—' : formatMoneyMinor(asRow(row).amountMinor ?? 0, asRow(row).currency) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colState')" width="112">
            <template #default="{ row }">
              <el-tag :type="stateTag(asRow(row).state)">{{ approvalStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colVotes')" width="85" align="center">
            <template #default="{ row }">{{ asRow(row).approvedCount }} / {{ asRow(row).requiredApprovals }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colRequester')" width="150">
            <template #default="{ row }">
              <span :title="asRow(row).requestedBy ?? ''">{{ shortId(asRow(row).requestedBy) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colRequestedAt')" width="120">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).requestedAt)" class="v2-approvals__time">
                <span>{{ timeParts(asRow(row).requestedAt)!.date }}</span>
                <span class="v2-approvals__time-sub">{{ timeParts(asRow(row).requestedAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.approvals.colExpiresAt')" width="120">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).expiresAt)" class="v2-approvals__time">
                <span>{{ timeParts(asRow(row).expiresAt)!.date }}</span>
                <span class="v2-approvals__time-sub">{{ timeParts(asRow(row).expiresAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="180" fixed="right"
                           class-name="v2-approvals__actions-col">
            <template #default="{ row }">
              <el-button size="small" plain :disabled="list.busy.value"
                         @click="openDetail(asRow(row))">{{ t('admin.v2.approvals.detail') }}</el-button>
              <template v-if="isPending(asRow(row))">
                <el-button size="small" type="success" :disabled="list.busy.value"
                           @click="openDecision(asRow(row), 'APPROVE')">
                  {{ t('admin.v2.approvals.actionApprove') }}
                </el-button>
                <el-button size="small" type="danger" plain :disabled="list.busy.value"
                           @click="openDecision(asRow(row), 'REJECT')">
                  {{ t('admin.v2.approvals.actionReject') }}
                </el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-approvals__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="createVisible" :title="t('admin.v2.approvals.createTitle')" width="560px">
      <el-form label-width="128px">
        <el-form-item :label="t('admin.v2.approvals.formAction')">
          <el-select v-model="createForm.action" class="v2-approvals__wide" data-testid="approval-create-action">
            <el-option v-for="value in createActions" :key="value" :value="value" :label="approvalActionText(value)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.approvals.formTargetType')">
          <el-select v-model="createForm.targetType" class="v2-approvals__wide" data-testid="approval-create-target-type">
            <el-option value="SECONDHAND_ORDER" :label="t('admin.v2.approvals.targetSecondhand')" />
            <el-option value="ERRAND_ORDER" :label="t('admin.v2.approvals.targetErrand')" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.approvals.formTargetId')">
          <el-input v-model="createForm.targetId" data-testid="approval-create-target-id"
                    :placeholder="t('admin.v2.approvals.formTargetIdPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.approvals.formAmount')">
          <el-input v-model="createForm.amountMinor" data-testid="approval-create-amount"
                    :disabled="!amountRelevant"
                    :placeholder="t('admin.v2.approvals.formAmountPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.approvals.formReason')">
          <el-input v-model="createForm.reason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    data-testid="approval-create-reason"
                    :placeholder="t('admin.v2.approvals.formReasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-approvals__dialog-note">{{ t('admin.v2.approvals.tierNote') }}</p>
      <p v-if="createError" class="v2-approvals__phase--error">{{ createError }}</p>
      <template #footer>
        <el-button :disabled="createSubmitting" @click="createVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="createSubmitting" :disabled="!createValid"
                   @click="submitCreate">{{ t('admin.v2.approvals.submitCreate') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="decisionVisible" :title="decisionTitle" width="560px">
      <p class="v2-approvals__dialog-fact">
        {{ decisionRow ? approvalActionText(decisionRow.action) : '—' }} · {{ targetTypeText(decisionRow?.targetType) }} · …{{ tail(decisionRow?.targetId) }} ·
        {{ decisionRow?.amountMinor == null ? '—' : formatMoneyMinor(decisionRow.amountMinor ?? 0, decisionRow.currency ?? 'CNY') }}
      </p>
      <el-input v-model="decisionComment" type="textarea" :rows="3" maxlength="500" show-word-limit
                data-testid="approval-decision-comment"
                :placeholder="t('admin.v2.approvals.commentPlaceholder')" />
      <p v-if="decisionError" class="v2-approvals__phase--error">{{ decisionError }}</p>
      <p v-if="decisionLoading">{{ t('admin.v2.common.loading') }}</p>
      <ApprovalImpact v-else-if="decisionRow && isErrandApproval(decisionRow)" :commitment="decisionRow.errandCommitment" :action-label="approvalActionText" />
      <template #footer>
        <el-button :disabled="decisionSubmitting" @click="decisionVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button :type="decisionKind === 'APPROVE' ? 'success' : 'danger'" :loading="decisionSubmitting"
                   :disabled="!decisionValid" @click="submitDecision">
          {{ decisionKind === 'APPROVE' ? t('admin.v2.approvals.actionApprove') : t('admin.v2.approvals.actionReject') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" :title="t('admin.v2.approvals.detailTitle')" size="560px">
      <template v-if="detail">
        <ApprovalImpact v-if="isErrandApproval(detail)" :commitment="detail.errandCommitment" :action-label="approvalActionText" />
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item :label="t('admin.v2.approvals.colAction')">{{ approvalActionText(detail.action) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colState')">{{ approvalStateText(detail.state) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colTarget')">
            {{ targetTypeText(detail.targetType) }} · {{ detail.targetId }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colAmount')">
            {{ detail.amountMinor == null ? '—' : formatMoneyMinor(detail.amountMinor, detail.currency ?? 'CNY') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colVotes')">
            {{ detail.approvedCount }} / {{ detail.requiredApprovals }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colRequester')">
            {{ shortId(detail.requestedBy) }} · {{ detail.requestedRole }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.reason')">{{ detail.reason }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colRequestedAt')">
            {{ formatRfc3339(detail.requestedAt) || '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.approvals.colExpiresAt')">
            {{ formatRfc3339(detail.expiresAt) || '—' }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.executedAt" :label="t('admin.v2.approvals.executedAt')">
            {{ formatRfc3339(detail.executedAt) }} · {{ shortId(detail.executedBy) }}
          </el-descriptions-item>
        </el-descriptions>
        <h4 class="v2-approvals__detail-title">{{ t('admin.v2.approvals.decisions') }}</h4>
        <el-empty v-if="detail.decisions.length === 0" :description="t('admin.v2.approvals.noDecisions')" />
        <el-table v-else :data="detail.decisions" size="small">
          <el-table-column prop="actorRole" :label="t('admin.v2.approvals.colReviewer')" width="140" />
          <el-table-column :label="t('admin.v2.approvals.colDecision')" width="100">
            <template #default="{ row }">
              <el-tag :type="row.decision === 'APPROVE' ? 'success' : 'danger'">{{ row.decision }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="comment" :label="t('admin.v2.approvals.comment')" min-width="160" />
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="160">
            <template #default="{ row }">{{ formatRfc3339(row.decidedAt) || '—' }}</template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  createApproval, decideApproval, getApproval, getApprovalSummary, listApprovals,
  type AdminApproval, type AdminApprovalCreateRequest, type AdminApprovalState, type AdminApprovalSummary,
} from '../../api/admin'
import { APPROVAL_ACTION_DOMAIN, APPROVAL_STATE_DOMAIN, formatMoneyMinor, formatRfc3339 } from '../shared/format'
import { verificationSession } from '../../api/session'
import { ApprovalImpact } from './impact'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'

const { t } = useI18n()

const stateFilter = ref<AdminApprovalState | ''>('')
const actionFilter = ref<AdminApprovalCreateRequest['action'] | ''>('')

const list = useCursorList<AdminApproval, {
  state?: AdminApprovalState
  action?: AdminApprovalCreateRequest['action']
}>({
  fetchPage: (query) => listApprovals(query),
  filter: () => ({
    ...(stateFilter.value ? { state: stateFilter.value } : {}),
    ...(actionFilter.value ? { action: actionFilter.value } : {}),
  }),
})

/** 筛选进了服务端查询 ⇒ 改条件必须重打服务端并丢弃旧游标（与 withdrawals 同款）：
 *  否则列表还停在旧条件的行上，而"加载更多"会用新条件拼旧游标，翻页错乱。 */
watch([stateFilter, actionFilter], () => void list.reload())

/**
 * 待复核存量汇总（GET /admin/approvals/summary）：与侧栏角标同口径（只数未过期的 PENDING）。
 * 单列一张卡是因为角标只在导航上，进页面后看不到总量；复核完一单要能立刻看到盘子在变小。
 * 读失败如实报错、不显示 0——0 会被误读成"没有待办了"。
 */
const summary = ref<AdminApprovalSummary | null>(null)
const summaryLoading = ref(true)
const summaryError = ref('')

async function loadSummary(): Promise<void> {
  summaryLoading.value = true
  summaryError.value = ''
  try {
    summary.value = await getApprovalSummary({ skipCache: true })
  } catch (cause) {
    summary.value = null
    summaryError.value = describeActionFailure(cause)
  } finally {
    summaryLoading.value = false
  }
}

onMounted(() => {
  void list.reload()
  void loadSummary()
})

function asRow(row: unknown): AdminApproval {
  return row as AdminApproval
}

function tail(value: string | null | undefined): string {
  return value ? value.slice(-8) : '—'
}

function shortId(value: string | null | undefined): string {
  return value ? `${value.slice(0, 8)}…${value.slice(-4)}` : '—'
}

/** 120px 列放不下完整时间戳：日期一行、时刻一行，避免浏览器从中间硬折成三行。 */
function timeParts(value: string | null | undefined): { date: string; time: string } | null {
  const text = formatRfc3339(value ?? undefined)
  if (!text) return null
  const [date, time = ''] = text.split(' ')
  return { date, time }
}

function approvalStateText(value: string | undefined): string {
  switch (value) {
    case 'PENDING':
      return t('admin.v2.approvals.statePending')
    case 'APPROVED':
      return t('admin.v2.approvals.stateApproved')
    case 'REJECTED':
      return t('admin.v2.approvals.stateRejected')
    case 'EXECUTED':
      return t('admin.v2.approvals.stateExecuted')
    case 'EXPIRED':
      return t('admin.v2.approvals.stateExpired')
    default:
      return value ?? '—'
  }
}

/** 动作码的中文标签（与订单页的 ACTION_LABEL 同词表）；筛选与申请下拉共用。 */
/** 审批目标的出参是真实表名；页面按业务语言显示，原始表名仍保留在详情里。 */
function targetTypeText(value: string | undefined): string {
  switch (value) {
    case 'secondhand_order':
      return t('admin.v2.approvals.targetSecondhand')
    case 'errand_order':
      return t('admin.v2.approvals.targetErrand')
    default:
      return value ?? '—'
  }
}

function isErrandApproval(row: AdminApproval): boolean {
  return row.targetType.toLowerCase() === 'errand_order'
}

function approvalActionText(value: string): string {
  switch (value) {
    case 'FORCE_REFUND':
      return t('admin.v2.approvals.actionForceRefund')
    case 'ESCROW_RELEASE':
      return t('admin.v2.approvals.actionRelease')
    case 'ORDER_FORCE_COMPLETE':
      return t('admin.v2.approvals.actionForceComplete')
    case 'ORDER_FORCE_CANCEL':
      return t('admin.v2.approvals.actionForceCancel')
    case 'ORDER_CLOSE':
      return t('admin.v2.approvals.actionClose')
    case 'ARBITRATION_RULE':
      return t('admin.v2.approvals.actionArbitrate')
    case 'ARBITRATION_EXECUTE':
      return t('admin.v2.approvals.actionEnforce')
    case 'ERRAND_CONFIRM_DISPUTE_UPHOLD':
      return t('admin.v2.approvals.confirmUphold')
    case 'ERRAND_CONFIRM_DISPUTE_REJECT':
      return t('admin.v2.approvals.confirmReject')
    case 'ERRAND_POSTSALE_DISPUTE_UPHOLD':
      return t('admin.v2.approvals.postSaleUphold')
    case 'ERRAND_POSTSALE_DISPUTE_REJECT':
      return t('admin.v2.approvals.postSaleReject')
    case 'ERRAND_DISPUTE_RESOLVE':
      return t('admin.v2.approvals.actionErrandDisputeResolve')
    case 'ERRAND_RIDER_DEFAULT':
      return t('admin.v2.approvals.actionErrandRiderDefault')
    default:
      return value
  }
}

function stateTag(value: string | undefined): 'success' | 'danger' | 'warning' | 'info' {
  switch (value) {
    case 'APPROVED':
      return 'success'
    case 'REJECTED':
      return 'danger'
    case 'PENDING':
      return 'warning'
    default:
      return 'info'
  }
}

function isPending(row: AdminApproval): boolean {
  return row.state === 'PENDING'
}

// ------------------------------------------------------------------ 申请

const createVisible = ref(false)
const createSubmitting = ref(false)
const createError = ref('')
const createForm = reactive<{
  action: AdminApprovalCreateRequest['action']
  targetType: AdminApprovalCreateRequest['targetType']
  targetId: string
  amountMinor: string
  reason: string
}>({
  action: 'FORCE_REFUND',
  targetType: 'SECONDHAND_ORDER',
  targetId: '',
  amountMinor: '',
  reason: '',
})

const errandCreateActions = new Set<string>([
  'FORCE_REFUND', 'ESCROW_RELEASE', 'ORDER_FORCE_COMPLETE', 'ORDER_FORCE_CANCEL', 'ERRAND_RIDER_DEFAULT',
  'ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
  'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT',
])
const createActions = computed(() => APPROVAL_ACTION_DOMAIN.filter((action) =>
  createForm.targetType === 'ERRAND_ORDER' ? errandCreateActions.has(action) : !action.startsWith('ERRAND_'),
))

watch(createActions, (actions) => {
  if (!actions.includes(createForm.action)) {
    createForm.action = 'FORCE_REFUND'
    createForm.amountMinor = ''
  }
})

/**
 * 审批金额与动作的对应关系必须与订单页一致，否则建出来的单永远对不上执行请求：
 * 强制退款恒带金额（必填）；仲裁裁决只有退款类结论带金额（可选，按裁决结论决定）；
 * 其余动作不产生资金，带金额会被服务端按"金额不一致"拒绝。
 */
const amountRelevant = computed(() => createForm.action === 'FORCE_REFUND'
  || createForm.action === 'ARBITRATION_RULE')

/**
 * 切到不涉及资金的动作时清空金额：金额输入框在那两个动作之外是禁用的，
 * 若保留上一个动作输入的数字，createValid 会一直判非法，而管理员已经没有可编辑的入口。
 */
watch(() => createForm.action, (action) => {
  if (action !== 'FORCE_REFUND' && action !== 'ARBITRATION_RULE') {
    createForm.amountMinor = ''
  }
})

const createValid = computed(() => {
  if (!createActions.value.includes(createForm.action)) return false
  if (!createForm.targetId.trim() || createForm.reason.trim().length < 2) return false
  const amount = createForm.amountMinor.trim()
  if (createForm.action === 'FORCE_REFUND' && amount === '') return false
  if (!amountRelevant.value && amount !== '') return false
  if (amount === '') return true
  // 上限 15 位：超过 2^53 的整数在 JS 里已无法精确表示，转成 Number 会静默改额。
  return /^\d{1,15}$/.test(amount) && Number(amount) > 0
})

function openCreate(): void {
  createError.value = ''
  createForm.action = 'FORCE_REFUND'
  createForm.targetType = 'SECONDHAND_ORDER'
  createForm.targetId = ''
  createForm.amountMinor = ''
  createForm.reason = ''
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (!createValid.value || createSubmitting.value) return
  createSubmitting.value = true
  createError.value = ''
  try {
    await createApproval({
      action: createForm.action,
      targetType: createForm.targetType,
      targetId: createForm.targetId.trim(),
      ...(createForm.amountMinor.trim() === ''
        ? {}
        : { amountMinor: Number(createForm.amountMinor.trim()), currency: 'CNY' }),
      reason: createForm.reason.trim(),
    })
    createVisible.value = false
    ElMessage.success(t('admin.v2.approvals.created'))
    await list.reload()
    await loadSummary()
  } catch (cause) {
    createError.value = describeActionFailure(cause)
  } finally {
    createSubmitting.value = false
  }
}

// ------------------------------------------------------------------ 复核

const decisionVisible = ref(false)
const decisionSubmitting = ref(false)
const decisionError = ref('')
const decisionKind = ref<'APPROVE' | 'REJECT'>('APPROVE')
const decisionRow = ref<AdminApproval | null>(null)
const decisionComment = ref('')
const decisionLoading = ref(false)
let decisionGeneration = 0
let decisionSession = ''
let decisionApprovalId = ''

function decisionCurrent(generation: number, id: string): boolean {
  return decisionVisible.value && generation === decisionGeneration
    && id === decisionApprovalId && decisionSession === verificationSession()
}

const decisionTitle = computed(() => decisionKind.value === 'APPROVE'
  ? t('admin.v2.approvals.approveTitle')
  : t('admin.v2.approvals.rejectTitle'))

const decisionValid = computed(() => !!decisionRow.value && !decisionLoading.value
  && (decisionKind.value === 'APPROVE' || decisionComment.value.trim().length >= 2))

async function openDecision(row: AdminApproval, kind: 'APPROVE' | 'REJECT'): Promise<void> {
  const generation = ++decisionGeneration
  decisionSession = verificationSession()
  decisionApprovalId = row.id
  decisionSubmitting.value = false
  decisionRow.value = row
  decisionKind.value = kind
  decisionComment.value = ''
  decisionError.value = ''
  decisionVisible.value = true
  decisionLoading.value = isErrandApproval(row)
  if (!decisionLoading.value) return
  decisionRow.value = null
  try {
    const loaded = await getApproval(row.id, {
      skipCache: true,
      assertCurrent() {
        if (!decisionCurrent(generation, row.id)) throw new Error('Approval review changed')
      },
    })
    if (!decisionCurrent(generation, row.id)) return
    if (loaded.id !== row.id || !isErrandApproval(loaded) || !isPending(loaded)) {
      decisionError.value = t('admin.v2.approvals.reviewUnavailable')
      return
    }
    decisionRow.value = loaded
  } catch (cause) {
    if (decisionCurrent(generation, row.id)) {
      decisionError.value = describeActionFailure(cause)
    }
  } finally {
    if (decisionCurrent(generation, row.id)) decisionLoading.value = false
  }
}

async function submitDecision(): Promise<void> {
  if (!decisionRow.value || !decisionValid.value || decisionSubmitting.value) return
  const generation = decisionGeneration
  const id = decisionRow.value.id
  if (!decisionCurrent(generation, id)) return
  decisionSubmitting.value = true
  decisionError.value = ''
  try {
    await decideApproval(id, {
      decision: decisionKind.value,
      ...(decisionComment.value.trim() === '' ? {} : { comment: decisionComment.value.trim() }),
    }, {
      assertCurrent() {
        if (!decisionCurrent(generation, id)) throw new Error('Approval review changed')
      },
    })
    if (!decisionCurrent(generation, id)) return
    decisionSubmitting.value = false
    decisionVisible.value = false
    ElMessage.success(t('admin.v2.approvals.decided'))
    await list.reload()
    await loadSummary()
  } catch (cause) {
    if (decisionCurrent(generation, id)) decisionError.value = describeActionFailure(cause)
  } finally {
    if (decisionCurrent(generation, id)) decisionSubmitting.value = false
  }
}

// ------------------------------------------------------------------ 详情

const detailVisible = ref(false)
const detail = ref<AdminApproval | null>(null)
/** 请求代次：连续点两行详情时，慢回的第一份不能覆盖第二份。 */
let detailGeneration = 0

async function openDetail(row: AdminApproval): Promise<void> {
  const generation = ++detailGeneration
  const session = verificationSession()
  const current = () => detailVisible.value && generation === detailGeneration && session === verificationSession()
  detail.value = null
  detailVisible.value = true
  try {
    const loaded = await getApproval(row.id, {
      skipCache: true,
      assertCurrent() {
        if (!current()) throw new Error('Approval detail changed')
      },
    })
    if (!current()) return
    if (loaded.id !== row.id) throw new Error(t('admin.v2.approvals.reviewUnavailable'))
    detail.value = loaded
  } catch (cause) {
    if (!current()) return
    detailVisible.value = false
    ElMessage.error(describeActionFailure(cause))
  }
}
function closeApprovalWindows(): void {
  decisionGeneration++
  detailGeneration++
  decisionVisible.value = false
  detailVisible.value = false
  decisionRow.value = null
  detail.value = null
  decisionLoading.value = false
  decisionSubmitting.value = false
}

onDeactivated(closeApprovalWindows)
onUnmounted(closeApprovalWindows)
</script>

<style scoped>
.v2-approvals__bar {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
}
.v2-approvals__title {
  font-weight: 600;
  margin-right: 8px;
}
.v2-approvals__select {
  width: 180px;
}
.v2-approvals__note {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  margin: 0 0 12px;
}
.v2-approvals__phase {
  padding: 32px 0;
  text-align: center;
  color: var(--el-text-color-secondary);
}
.v2-approvals__phase--error {
  color: var(--feige-danger-text);
}
/* 180px 单行：详情 + 通过 + 驳回；到期时间已缩到 120px 双行，不再被固定列压住。 */
.v2-approvals__table :deep(.v2-approvals__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-approvals__table :deep(.v2-approvals__actions-col .cell .el-button) {
  margin: 0 0 0 6px;
  padding: 5px 9px;
}
.v2-approvals__table :deep(.v2-approvals__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
.v2-approvals__time {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.v2-approvals__time-sub {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-approvals__more {
  margin-top: 12px;
  text-align: center;
}
.v2-approvals__code {
  color: var(--feige-text-secondary);
  font-size: 12px;
  white-space: nowrap;
}
.v2-approvals__wide {
  width: 100%;
}
.v2-approvals__dialog-fact {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  margin-bottom: 12px;
}
.v2-approvals__dialog-note {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-approvals__detail-title {
  margin: 16px 0 8px;
}
.v2-approvals__summary {
  margin-bottom: 16px;
}
.v2-approvals__summary-inner {
  display: flex;
  align-items: center;
  gap: 24px;
}
/* 数字块不参与收缩：否则右侧说明一长，"待复核存量"就被挤成两行。 */
.v2-approvals__summary-inner > div:first-child {
  flex: none;
}
.v2-approvals__summary-label {
  color: var(--feige-text-secondary);
  font-size: 12px;
  white-space: nowrap;
}
.v2-approvals__summary-value {
  margin-top: 2px;
  font-size: 30px;
  font-weight: 650;
  line-height: 1.2;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: var(--feige-text-primary);
}
.v2-approvals__summary-error {
  font-size: 13px;
  font-weight: 400;
  color: var(--feige-danger-text);
}
.v2-approvals__summary-hint {
  margin: 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
  line-height: 1.7;
  max-width: 560px;
}
</style>
