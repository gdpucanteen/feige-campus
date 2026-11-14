<template>
  <div class="v2-withdrawals">
    <el-card>
      <template #header>
        <div class="v2-withdrawals__bar">
          <span class="v2-withdrawals__title">{{ t('admin.v2.withdrawals.title') }}</span>
          <!-- P1-05：资金裁决强制二次因子；验证码经 X-MFA-Code 头发送，不落请求体/日志。 -->
          <el-input v-model="mfaCode" class="v2-withdrawals__mfa" maxlength="16"
                    :placeholder="t('admin.v2.withdrawals.mfaPlaceholder')" />
          <el-button :disabled="list.busy.value" @click="refresh">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <!-- 钱的事实口径先说清：这里裁的是"钱往哪边走"，不是改一行状态 -->
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-withdrawals__alert"
        :title="t('admin.v2.withdrawals.noteTitle')"
      />

      <p class="v2-withdrawals__note">
        {{ t('admin.v2.withdrawals.note') }}
      </p>

      <div class="v2-withdrawals__filters">
        <el-select v-model="stateFilter" class="v2-withdrawals__select">
          <el-option :label="t('admin.v2.common.allStates')" value="" />
          <el-option v-for="value in WITHDRAWAL_STATE_DOMAIN" :key="value" :value="value"
                     :label="withdrawalStateText(value)" />
        </el-select>
      </div>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-withdrawals__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-withdrawals__phase v2-withdrawals__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.withdrawals.emptyText')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-withdrawals__table">
          <!-- 2026-11-13：两个 290px 裸 UUID 占掉一半屏，9 列合计 1720 对 1082，操作列把
               「渠道受理 / 失败原因」压在底下。ID 缩短（悬停看全）、渠道与失败原因合并为「结单信息」，
               结果 8 列 1070，全部事实保留。 -->
          <el-table-column :label="t('admin.v2.withdrawals.colWithdrawal')" width="120">
            <template #default="{ row }">
              <span class="v2-withdrawals__id" :title="asRow(row).withdrawalId">{{ shortId(asRow(row).withdrawalId) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.withdrawals.colWallet')" width="120">
            <template #default="{ row }">
              <span class="v2-withdrawals__id" :title="asRow(row).walletAccountId ?? '—'">{{ shortId(asRow(row).walletAccountId) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.withdrawals.colAmount')" width="100" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).amountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="150">
            <template #default="{ row }">
              <el-tag :type="stateTag(asRow(row).state)">{{ withdrawalStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.withdrawals.colRequestedAt')" min-width="120">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).requestedAt)" class="v2-withdrawals__time">
                <span>{{ timeParts(asRow(row).requestedAt)!.date }}</span>
                <span class="v2-withdrawals__time-sub">{{ timeParts(asRow(row).requestedAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.withdrawals.colSettledAt')" min-width="120">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).settledAt)" class="v2-withdrawals__time">
                <span>{{ timeParts(asRow(row).settledAt)!.date }}</span>
                <span class="v2-withdrawals__time-sub">{{ timeParts(asRow(row).settledAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.withdrawals.colSettlement')" min-width="170">
            <template #default="{ row }">
              <template v-if="asRow(row).channelRef || asRow(row).channelAcceptedAt">
                <code class="v2-withdrawals__channel-ref" :title="asRow(row).channelRef ?? ''">{{ shortId(asRow(row).channelRef) }}</code>
                <div class="v2-withdrawals__channel-at">
                  {{ t('admin.v2.withdrawals.acceptedAt', { at: formatRfc3339(asRow(row).channelAcceptedAt) || '—' }) }}
                </div>
              </template>
              <span
                v-else-if="asRow(row).failureReason"
                class="v2-withdrawals__failure"
                :title="asRow(row).failureReason"
              >{{ asRow(row).failureReason }}</span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="180" fixed="right"
                           class-name="v2-withdrawals__actions-col">
            <template #default="{ row }">
              <template v-if="canAct(asRow(row))">
                <el-button link type="primary" size="small" :disabled="submitting"
                           @click="settleWithdrawal(asRow(row), 'complete')">{{ t('admin.v2.withdrawals.actionSettle') }}</el-button>
                <el-button link type="warning" size="small" :disabled="submitting"
                           @click="settleWithdrawal(asRow(row), 'reject')">{{ t('admin.v2.withdrawals.actionReject') }}</el-button>
              </template>
              <template v-else-if="canConfirmChannel(asRow(row))">
                <el-button link type="success" size="small" :disabled="submitting"
                           @click="confirmChannel(asRow(row), 'succeeded')">{{ t('admin.v2.withdrawals.actionConfirmSucceeded') }}</el-button>
                <el-button link type="danger" size="small" :disabled="submitting"
                           :title="t('admin.v2.withdrawals.actionConfirmFailed')"
                           @click="confirmChannel(asRow(row), 'failed')">{{ t('admin.v2.withdrawals.actionConfirmFailedShort') }}</el-button>
              </template>
              <span v-else class="v2-withdrawals__settled">—</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-withdrawals__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 提现队列（裁决台，契约 AdminWithdrawalListResponse / AdminWithdrawalView）。
 *
 * 服务端事实（出处 packages/api-contract/openapi.yaml，读码核对）：
 *  - GET /admin/withdrawals：state 一枚筛选全部服务端消费（useCursorList 的 server 模式），
 *    创建序倒序 keyset 游标；行上的 walletAccountId 是申请人的钱包账户（伪标识）。
 *  - POST complete / reject：body 只有 { reason }（2~512，放款与驳回都进 operation_audit，
 *    与资金侧结算审计双轨）；只有"未受理的 PENDING"可放款/驳回（状态闸在领域内），终态再动 409 ——
 *    本页对 409 明说"已被他人处置"并就地刷新，不让资金操作员对着旧行反复点。
 *  - P0-04：真实出款渠道受理后状态为 PAYOUT_ACCEPTED（受理≠到账，冻结保持）；超时无终态转
 *    STUCK（人工核实）。这两种状态只出现"确认到账 / 确认失败"两个动作：
 *    succeeded = 消费冻结槽位落 SETTLED（不再外呼渠道）；failed = 唯一解冻出口（置 FAILED）。
 *    受理后的行不再提供"驳回"——钱可能已经打出，解冻即双出。
 *  - 放款 = 解冻槽位出款给用户；驳回 = 解冻回可用余额（不出款）。动作都不可逆，
 *    弹窗里先说清资金方向再让管理员填理由。
 *  - 角色（SCHOOL_ADMIN / PLATFORM_ADMIN / FINANCE_OPERATOR）由服务端 x-roles 强制，
 *    本页不预判角色，403 照实透出错误信息。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  completeAdminWithdrawal,
  confirmAdminWithdrawalPayoutFailed,
  confirmAdminWithdrawalPayoutSucceeded,
  listAdminWithdrawals,
  rejectAdminWithdrawal,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import {
  WITHDRAWAL_STATE_DOMAIN,
  withdrawalStateText,
  formatMoneyMinor,
  formatRfc3339,
  type TagType,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type AdminWithdrawalState = Schemas['AdminWithdrawalState']
type WithdrawalRow = Schemas['AdminWithdrawalRecord']

const { t } = useI18n()

/** 列表里只放前后各一截（36 位 UUID 缩到 14 字符），全值挂在 title 上，复制请用悬停提示或详情审计。 */
function shortId(value?: string | null): string {
  if (!value) return '—'
  return value.length > 16 ? `${value.slice(0, 8)}…${value.slice(-4)}` : value
}

/** 日期单行、时刻降到第二行的小字；125px 列宽放不下完整「YYYY-MM-DD HH:mm」而不折行。 */
function timeParts(value?: string): { date: string; time: string } | null {
  const text = formatRfc3339(value)
  if (!text) return null
  const [date, time = ''] = text.split(' ')
  return { date, time }
}

/** 终态行不可再动：只有待处理（PENDING，未受理）可以放款/驳回。 */
function canAct(row: WithdrawalRow): boolean {
  return row.state === 'PENDING'
}

/** P0-04：渠道已受理（或受理后转人工）只允许"确认到账/确认失败"，不再外呼渠道。 */
function canConfirmChannel(row: WithdrawalRow): boolean {
  return row.state === 'PAYOUT_ACCEPTED' || row.state === 'STUCK'
}

function stateTag(state: AdminWithdrawalState): TagType {
  if (state === 'PENDING' || state === 'PAYOUT_ACCEPTED') return 'warning'
  if (state === 'SETTLED') return 'success'
  return 'info' // STUCK（人工核实）/FAILED（已驳回）/REVERSED 都是事实态，不给 danger 制造"出错了"的误读
}

// ---------------------------------------------------------------- 队列（服务端筛选 + 游标）

interface WithdrawalFilters {
  state?: AdminWithdrawalState
}

const stateFilter = ref<'' | AdminWithdrawalState>('')

const list = useCursorList<WithdrawalRow, WithdrawalFilters>({
  fetchPage: (query) => listAdminWithdrawals(query),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
  }),
})

/** 筛选进了服务端查询 ⇒ 改条件必须重新打服务端（游标属于旧条件）。 */
watch(stateFilter, () => void list.reload())

function refresh(): void {
  void list.reload()
}

function asRow(row: unknown): WithdrawalRow {
  return row as WithdrawalRow
}

onMounted(() => {
  void list.reload()
})

// ---------------------------------------------------------------- 裁决（理由必填，409 就地刷新）

type WithdrawalAction = 'complete' | 'reject'

const submitting = ref(false)
/** P1-05：提现放款/驳回强制 MFA；页面级输入一次，所有裁决动作共用。 */
const mfaCode = ref('')

function requireMfa(): string | null {
  const otp = mfaCode.value.trim()
  if (otp === '') {
    ElMessage.warning(t('admin.v2.withdrawals.mfaRequired'))
    return null
  }
  return otp
}

async function settleWithdrawal(row: WithdrawalRow, action: WithdrawalAction): Promise<void> {
  if (submitting.value) return
  if (!canAct(row)) {
    ElMessage.warning(t('admin.v2.withdrawals.pendingOnly'))
    return
  }
  const label = t(action === 'complete' ? 'admin.v2.withdrawals.actionSettle' : 'admin.v2.withdrawals.actionReject')
  let reason: string
  try {
    const answer = await ElMessageBox.prompt(
      action === 'complete'
        ? t('admin.v2.withdrawals.promptComplete')
        : t('admin.v2.withdrawals.promptReject'),
      t('admin.v2.withdrawals.promptTitle', { action: label, id: row.withdrawalId,
        amount: formatMoneyMinor(row.amountMinor, row.currency) }),
      {
        type: 'warning',
        confirmButtonText: t('admin.v2.withdrawals.confirmAction', { action: label }),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputPlaceholder: t('admin.v2.withdrawals.reasonPlaceholder'),
        inputPattern: /^[\s\S]{2,512}$/,
        inputErrorMessage: t('admin.v2.withdrawals.reasonLengthError'),
      },
    )
    reason = (answer.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning(t('admin.v2.withdrawals.reasonLengthWarn'))
    return
  }
  const otp = requireMfa()
  if (otp === null) return
  submitting.value = true
  try {
    const view = action === 'complete'
      ? await completeAdminWithdrawal(row.withdrawalId, reason, otp)
      : await rejectAdminWithdrawal(row.withdrawalId, reason, otp)
    ElMessage.success(t('admin.v2.withdrawals.submitSuccess', {
      action: label,
      state: withdrawalStateText(view.state),
    }))
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error(t('admin.v2.withdrawals.alreadyHandled'))
      await list.reload()
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    submitting.value = false
  }
}

// ---------------------------------------------------------------- 渠道受理后的人工确认（P0-04）

type ChannelOutcome = 'succeeded' | 'failed'

/**
 * 已受理待对账（PAYOUT_ACCEPTED/STUCK）的收敛出口：
 *  - succeeded：渠道/人工核实确认到账 → SETTLED（消费冻结槽位，不再外呼渠道）；
 *  - failed：渠道回执确认失败 → FAILED 并解冻回可用余额（唯一解冻出口）。
 * 两个动作都必须带核实依据；受理后的行不再出现"驳回"按钮（钱可能已打出）。
 */
async function confirmChannel(row: WithdrawalRow, outcome: ChannelOutcome): Promise<void> {
  if (submitting.value) return
  if (!canConfirmChannel(row)) {
    ElMessage.warning(t('admin.v2.withdrawals.acceptedOnly'))
    return
  }
  const label = t(outcome === 'succeeded'
    ? 'admin.v2.withdrawals.actionConfirmSucceeded'
    : 'admin.v2.withdrawals.actionConfirmFailed')
  let reason: string
  try {
    const answer = await ElMessageBox.prompt(
      outcome === 'succeeded'
        ? t('admin.v2.withdrawals.promptConfirmSucceeded')
        : t('admin.v2.withdrawals.promptConfirmFailed'),
      t('admin.v2.withdrawals.promptTitle', { action: label, id: row.withdrawalId,
        amount: formatMoneyMinor(row.amountMinor, row.currency) }),
      {
        type: 'warning',
        confirmButtonText: t('admin.v2.withdrawals.confirmAction', { action: label }),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputPlaceholder: t('admin.v2.withdrawals.reasonPlaceholder'),
        inputPattern: /^[\s\S]{2,512}$/,
        inputErrorMessage: t('admin.v2.withdrawals.reasonLengthError'),
      },
    )
    reason = (answer.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning(t('admin.v2.withdrawals.reasonLengthWarn'))
    return
  }
  const otp = requireMfa()
  if (otp === null) return
  submitting.value = true
  try {
    const view = outcome === 'succeeded'
      ? await confirmAdminWithdrawalPayoutSucceeded(row.withdrawalId, reason, otp)
      : await confirmAdminWithdrawalPayoutFailed(row.withdrawalId, reason, otp)
    ElMessage.success(t('admin.v2.withdrawals.submitSuccess', {
      action: label,
      state: withdrawalStateText(view.state),
    }))
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error(t('admin.v2.withdrawals.alreadyHandled'))
      await list.reload()
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    submitting.value = false
  }
}

defineExpose({
  list,
  stateFilter,
  refresh,
  submitting,
  mfaCode,
  canAct,
  canConfirmChannel,
  stateTag,
  settleWithdrawal,
  confirmChannel,
  describeLoadFailure,
})
</script>

<style scoped>
.v2-withdrawals__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-withdrawals__title {
  font-weight: 600;
}
.v2-withdrawals__alert {
  margin-bottom: 8px;
}
.v2-withdrawals__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-withdrawals__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-withdrawals__select {
  width: 160px;
}
.v2-withdrawals__mfa {
  width: 300px;
  margin-left: auto;
}
.v2-withdrawals__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-withdrawals__phase--error {
  color: var(--feige-danger-text);
}
.v2-withdrawals__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-withdrawals__settled {
  color: var(--feige-text-secondary);
}
.v2-withdrawals__channel-at {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-withdrawals__id,
.v2-withdrawals__channel-ref {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  white-space: nowrap;
}
.v2-withdrawals__failure {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}
.v2-withdrawals__table :deep(.v2-withdrawals__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-withdrawals__time {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}
.v2-withdrawals__time-sub {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
