<template>
  <div class="v2-withdrawals">
    <el-card>
      <template #header>
        <div class="v2-withdrawals__bar">
          <span class="v2-withdrawals__title">提现队列</span>
          <el-button :disabled="list.busy.value" @click="refresh">刷新</el-button>
        </div>
      </template>

      <!-- 钱的事实口径先说清：这里裁的是"钱往哪边走"，不是改一行状态 -->
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-withdrawals__alert"
        title="提现单来自用户钱包冻结槽位；放款=出款给用户，驳回=解冻回可用余额。全部动作落 operation_audit 与资金侧审计双轨。"
      />

      <p class="v2-withdrawals__note">
        只有待处理（PENDING）的提现单可以裁决；终态再动会被服务端 409——本页对 409 明说"已被他人处置"并就地刷新。
        裁决理由必填（2-512 字符），随动作进操作审计与资金侧结算审计。
      </p>

      <div class="v2-withdrawals__filters">
        <el-select v-model="stateFilter" class="v2-withdrawals__select">
          <el-option label="全部状态" value="" />
          <el-option v-for="value in WITHDRAWAL_STATE_DOMAIN" :key="value" :value="value"
                     :label="WITHDRAWAL_STATE_LABEL[value]" />
        </el-select>
      </div>

      <div v-if="list.phase.value === 'loading'" class="v2-withdrawals__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-withdrawals__phase v2-withdrawals__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="没有符合条件的提现单" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-withdrawals__table">
          <el-table-column label="提现单" min-width="290">
            <template #default="{ row }">{{ asRow(row).withdrawalId }}</template>
          </el-table-column>
          <el-table-column label="钱包账户" min-width="290">
            <template #default="{ row }">{{ asRow(row).walletAccountId ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="金额" width="130" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).amountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="stateTag(asRow(row).state)">{{ WITHDRAWAL_STATE_LABEL[asRow(row).state] }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="申请时间" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).requestedAt) || '—' }}</template>
          </el-table-column>
          <el-table-column label="完成时间" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).settledAt) || '—' }}</template>
          </el-table-column>
          <el-table-column label="驳回理由" min-width="180">
            <template #default="{ row }">{{ asRow(row).failureReason ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="160" fixed="right">
            <template #default="{ row }">
              <template v-if="canAct(asRow(row))">
                <el-button size="small" type="primary" :disabled="submitting"
                           @click="settleWithdrawal(asRow(row), 'complete')">放款</el-button>
                <el-button size="small" type="warning" :disabled="submitting"
                           @click="settleWithdrawal(asRow(row), 'reject')">驳回</el-button>
              </template>
              <span v-else class="v2-withdrawals__settled">—</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-withdrawals__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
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
 *    与资金侧结算审计双轨）；只有 PENDING 可动（状态闸在领域内），终态再动 409 ——
 *    本页对 409 明说"已被他人处置"并就地刷新，不让资金操作员对着旧行反复点。
 *  - 放款 = 解冻槽位出款给用户；驳回 = 解冻回可用余额（不出款）。动作都不可逆，
 *    弹窗里先说清资金方向再让管理员填理由。
 *  - 角色（SCHOOL_ADMIN / PLATFORM_ADMIN / FINANCE_OPERATOR）由服务端 x-roles 强制，
 *    本页不预判角色，403 照实透出错误信息。
 */
import { onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  completeAdminWithdrawal,
  listAdminWithdrawals,
  rejectAdminWithdrawal,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import {
  WITHDRAWAL_STATE_DOMAIN,
  WITHDRAWAL_STATE_LABEL,
  formatMoneyMinor,
  formatRfc3339,
  type TagType,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AdminWithdrawalState = Schemas['AdminWithdrawalState']
type WithdrawalRow = Schemas['AdminWithdrawalRecord']

/** 终态行不可再动：只有待处理（PENDING）可以裁决。 */
function canAct(row: WithdrawalRow): boolean {
  return row.state === 'PENDING'
}

function stateTag(state: AdminWithdrawalState): TagType {
  if (state === 'PENDING') return 'warning'
  if (state === 'SETTLED') return 'success'
  return 'info' // FAILED（已驳回）与 REVERSED（已红冲）都是终态事实，不给 danger 制造"出错了"的误读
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

const ACTION_TEXT: Record<WithdrawalAction, string> = {
  complete: '放款',
  reject: '驳回',
}

const submitting = ref(false)

async function settleWithdrawal(row: WithdrawalRow, action: WithdrawalAction): Promise<void> {
  if (submitting.value) return
  if (!canAct(row)) {
    ElMessage.warning('只有待处理（PENDING）的提现单可以裁决')
    return
  }
  const label = ACTION_TEXT[action]
  let reason: string
  try {
    const answer = await ElMessageBox.prompt(
      action === 'complete'
        ? '放款说明（必填）：放款 = 解冻槽位并出款给用户，动作不可逆；说明将写入操作审计与资金侧结算审计。'
        : '驳回理由（必填）：驳回 = 解冻回用户可用余额（不出款）；理由将写入操作审计与资金侧结算审计。',
      `${label} · 提现单 ${row.withdrawalId}`,
      {
        type: 'warning',
        confirmButtonText: `确认${label}`,
        cancelButtonText: '取消',
        inputPlaceholder: '请输入理由（2-512 个字符）',
        inputPattern: /^[\s\S]{2,512}$/,
        inputErrorMessage: '理由需 2-512 个字符',
      },
    )
    reason = (answer.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning('理由需 2-512 个字符（进操作审计与资金侧审计）')
    return
  }
  submitting.value = true
  try {
    const view = action === 'complete'
      ? await completeAdminWithdrawal(row.withdrawalId, reason)
      : await rejectAdminWithdrawal(row.withdrawalId, reason)
    ElMessage.success(`${label}已提交（${WITHDRAWAL_STATE_LABEL[view.state]}）`)
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error('该提现单已被他人处置，列表已刷新')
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
  canAct,
  stateTag,
  settleWithdrawal,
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
  color: #646a73;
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
.v2-withdrawals__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-withdrawals__phase--error {
  color: #d03050;
}
.v2-withdrawals__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-withdrawals__settled {
  color: #c0c4cc;
}
</style>
