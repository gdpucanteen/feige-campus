<template>
  <div class="v2-orders">
    <el-card>
      <template #header>
        <div class="v2-orders__bar">
          <span class="v2-orders__title">{{ t('admin.v2.orders.title') }}</span>
          <el-select v-model="bizTypeFilter" class="v2-orders__select">
            <el-option :label="t('admin.v2.orders.allBiz')" value="" />
            <el-option v-for="value in ORDER_BIZ_TYPE_DOMAIN" :key="value" :value="value"
                       :label="bizTypeText(value)" />
          </el-select>
          <el-select v-model="stateFilter" class="v2-orders__state" filterable>
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in ORDER_STATE_DOMAIN" :key="value" :value="value"
                       :label="`${orderStateText(value)}（${value}）`" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-orders__note">{{ list.localNote.value }}</p>
      <p class="v2-orders__note">
        {{ t('admin.v2.orders.forceNote') }}
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-orders__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-orders__phase v2-orders__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.orders.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-orders__table">
          <el-table-column :label="t('admin.v2.orders.colOrderId')" min-width="220">
            <template #default="{ row }">{{ asRow(row).orderId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colBiz')" width="100">
            <template #default="{ row }">{{ bizTypeText(asRow(row).bizType) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="120">
            <template #default="{ row }">
              <el-tag :type="orderStateTag(asRow(row).state)">{{ orderStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colAmount')" width="120">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).amountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colRefunded')" width="120">
            <template #default="{ row }">{{ refundedText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colParties')" min-width="150">
            <!-- 双表联合行的参与人天然单边为空：缺的一方显示「—」而不是补一个假账号 -->
            <template #default="{ row }">
              {{ shortId(asRow(row).buyerUserId) }} / {{ shortId(asRow(row).sellerUserId) }} / {{ shortId(asRow(row).riderUserId) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="330" fixed="right">
            <template #default="{ row }">
              <el-button
                v-for="action in actions"
                :key="action"
                size="small"
                :type="action === 'CLOSE' || action === 'FORCE_CANCEL' ? 'info' : 'danger'"
                :disabled="list.busy.value || isOrderActionBlocked(action, asRow(row).bizType)"
                @click="openAction(asRow(row), action)"
              >{{ ACTION_LABEL[action] }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-orders__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <p class="v2-orders__dialog-fact">
        {{ t('admin.v2.orders.dialogOrder') }} {{ activeRow?.orderId }} · {{ bizTypeText(activeRow?.bizType ?? '') }} ·
        {{ orderStateText(activeRow?.state) }} · {{ t('admin.v2.orders.colAmount') }} {{ activeRow ? formatMoneyMinor(activeRow.amountMinor, activeRow.currency) : '—' }}
      </p>
      <el-alert
        v-if="activeNotice"
        class="v2-orders__alert"
        type="warning"
        :closable="false"
        :title="activeNotice"
      />
      <el-form>
        <el-form-item :label="t('admin.v2.orders.labelApprovalId')">
          <el-input v-model="approvalId" :placeholder="t('admin.v2.orders.approvalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.orders.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item v-if="activeAction === 'FORCE_REFUND'" :label="t('admin.v2.orders.labelAmountMinor')">
          <el-input v-model="amountMinor" :placeholder="t('admin.v2.orders.amountPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-orders__dialog-note">
        {{ t('admin.v2.orders.currencyNote') }}
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：订单管理（Admin 端，二手 + 跑腿统一视图）。
 *
 * 服务端事实（出处见 shared/capability.ts，均为读码核对）：
 *  - 五个强动作**全部**要求 approvalId（`requireApprovalText` 在每个分支上），缺位 409；
 *    本页因此把 approvalId 设为必填，而不是"留空让它 409"。
 *  - FORCE_REFUND 还要求 amountMinor（`requireAmount`），币种缺省按订单币种；
 *    客户端只挡"明显超过订单金额"的那一类，可退余额（已退过一部分）由服务端裁决。
 *  - 跑腿的 FORCE_RELEASE_ESCROW 显式 503：骑手收入随完成动作自动投递结算命令，
 *    没有独立放款入口 —— 按钮对该类行禁用并给理由。
 *  - 列表的 bizType/state 都进 SQL（联合派生表上 biz_type 是常量列、state 是两表各自 order_state 的别名）；
 *    state 的值域是两台状态机的并集，所以选了"另一台机器"的状态就是空页——这不是筛不动，是真没有那种行。
 * 金额一律按 `*Minor` 整数处理：输入解析用 Number.isInteger 卡住，禁止浮点参与资金展示。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { actOnOrder, listAdminOrders } from '../../api/admin'
import { capabilityNotice, isBlockedAction, orderActionKey } from '../shared/capability'
import {
  ORDER_BIZ_TYPE_DOMAIN,
  ORDER_STATE_DOMAIN,
  bizTypeText,
  formatMoneyMinor,
  formatRfc3339,
  orderStateTag,
  orderStateText,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type OrderRow = Schemas['AdminOrderRecord']
type OrderAction = Schemas['AdminOrderActionRequest']['action']
type BizType = Schemas['AdminOrderActionRequest']['bizType']

const actions: OrderAction[] = ['FORCE_REFUND', 'FORCE_RELEASE_ESCROW', 'FORCE_COMPLETE', 'FORCE_CANCEL', 'CLOSE']

const { t } = useI18n()

/**
 * 七格动作的文案全量登记（契约 {@code AdminOrderActionRequest.action} 七值）。
 *
 * <b>仲裁裁决 / 执行刻意不进上面渲染的 {@code actions}</b>：后端（V2AdminOrderController 的
 * {@code RULE_ARBITRATION} / {@code EXECUTE_ARBITRATION}）已装配，但这两格另需 {@code caseId}
 * 与 {@code ruling}（退款类裁决还要 {@code amountMinor}），本页弹窗目前只有审批号/理由/金额
 * 三个输入——把按钮放出去就是两个点了必然 400 的假按钮。等弹窗补上案号与裁决结论两格再接入，
 * 那时一并撤掉本注释里这句"刻意不进"。
 */
const ACTION_LABEL: Record<OrderAction, string> = {
  FORCE_REFUND: '强制退款',
  FORCE_RELEASE_ESCROW: '放款',
  FORCE_COMPLETE: '强制完成',
  FORCE_CANCEL: '强制取消',
  CLOSE: '关单',
  RULE_ARBITRATION: '仲裁裁决',
  EXECUTE_ARBITRATION: '执行裁决',
}

/** 契约/服务端都不接受浮点分：这条正则在输入框层面先把非整数拦掉。 */
const INTEGER_MINOR = /^\d+$/

const bizTypeFilter = ref<'' | BizType>('')
const stateFilter = ref<'' | Schemas['AdminOrderState']>('')

const list = useCursorList<OrderRow, { bizType?: BizType; state?: Schemas['AdminOrderState'] }>({
  fetchPage: (query) => listAdminOrders(query),
  filter: () => ({
    bizType: bizTypeFilter.value === '' ? undefined : bizTypeFilter.value,
    state: stateFilter.value === '' ? undefined : stateFilter.value,
  }),
})

/**
 * 两枚下拉都进 SQL 了 ⇒ 改条件必须重新打服务端：本地谓词时代可以"就地把已加载行再过一遍"，
 * 现在那样做只会让页面上的行与游标所属的条件不一致（下一页是在旧条件下排出来的）。
 */
watch([bizTypeFilter, stateFilter], () => void list.reload())

function asRow(row: unknown): OrderRow {
  return row as OrderRow
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

/** 已退金额是可选事实：不下发就显示「未下发」，不能补 0（0 与"没退过款"在资金页是两件事）。 */
function refundedText(row: OrderRow): string {
  return row.refundedAmountMinor === undefined ? '未下发' : formatMoneyMinor(row.refundedAmountMinor, row.currency)
}

function isOrderActionBlocked(action: OrderAction, bizType: string): boolean {
  return isBlockedAction(orderActionKey(action, bizType))
}

const dialogVisible = ref(false)
const activeRow = ref<OrderRow | null>(null)
const activeAction = ref<OrderAction | null>(null)
const approvalId = ref('')
const reason = ref('')
const amountMinor = ref('')

const dialogTitle = computed(() => `${activeAction.value ? ACTION_LABEL[activeAction.value] : ''}`)
const activeNotice = computed(() => {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return ''
  return capabilityNotice(orderActionKey(action, row.bizType)) ?? ''
})

function openAction(row: OrderRow, action: OrderAction): void {
  const blocked = capabilityNotice(orderActionKey(action, row.bizType))
  if (blocked) {
    ElMessage.warning(`该动作服务端未装配：${blocked}`)
    return
  }
  activeRow.value = row
  activeAction.value = action
  approvalId.value = ''
  reason.value = ''
  amountMinor.value = String(row.amountMinor)
  dialogVisible.value = true
}

/**
 * 校验顺序即"先挡住必然 400/409 的那一类"：
 * approvalId → reason 长度 → 退款金额（整数分、不超订单金额、必须为正）。
 * 任一不过都直接返回，相位不会被带进 submitting。
 */
function prepare(): { ok: true; body: Schemas['AdminOrderActionRequest'] } | { ok: false; warning: string } {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return { ok: false as const, warning: '未选中订单' }

  const approval = approvalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: '强制动作必须携带审批单 approvalId（服务端缺位即 409，本页不发这种请求）' }
  }
  const text = reason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: '操作理由至少 2 个字符（进审计日志）' }
  if (text.length > 500) return { ok: false as const, warning: '操作理由最长 500 个字符' }

  const body: Schemas['AdminOrderActionRequest'] = {
    orderId: row.orderId,
    bizType: row.bizType,
    action,
    reason: text,
    approvalId: approval,
  }
  if (action === 'FORCE_REFUND') {
    const raw = amountMinor.value.trim()
    if (!INTEGER_MINOR.test(raw)) return { ok: false as const, warning: '退款金额必须是整数分（禁止小数与负号）' }
    const minor = Number(raw)
    if (minor <= 0) return { ok: false as const, warning: '退款金额必须大于 0' }
    if (minor > row.amountMinor) {
      return { ok: false as const, warning: `退款金额不得超过订单金额 ${formatMoneyMinor(row.amountMinor, row.currency)}` }
    }
    body.amountMinor = minor
    body.currency = row.currency
  }
  return { ok: true as const, body }
}

async function confirm(): Promise<void> {
  if (!activeRow.value || !activeAction.value || list.phase.value === 'submitting') return
  const prepared = prepare()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const result = await list.runAction(() => actOnOrder(prepared.body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

/**
 * NO_OP 是结算命令的同键重放（DUPLICATE），必须显式说出来：
 * 管理员把它读成"已执行"就会以为钱动了两次。
 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  if (receipt.state === 'NO_OP') return '服务端判定无需变更（同键重放或已结算）'
  if (receipt.state === 'REJECTED') return `资金侧拒绝：${receipt.message ?? receipt.state}`
  const audit = receipt.auditLogId ?? ''
  return `已受理（${receipt.state}）；${audit === '' ? '审计日志 ID 未回填（管理端审计矩阵待接入）' : `审计 ${audit}`}`
}

defineExpose({
  list,
  bizTypeFilter,
  stateFilter,
  dialogVisible,
  activeRow,
  activeAction,
  approvalId,
  reason,
  amountMinor,
  actions,
  shortId,
  refundedText,
  isOrderActionBlocked,
  openAction,
  prepare,
  confirm,
  receiptText,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-orders__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-orders__title {
  font-weight: 600;
}
.v2-orders__select {
  width: 140px;
}
.v2-orders__state {
  width: 200px;
}
.v2-orders__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-orders__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-orders__phase--error {
  color: #d03050;
}
.v2-orders__absent {
  color: #a8abb2;
  font-size: 12px;
}
.v2-orders__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-orders__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-orders__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
.v2-orders__alert {
  margin-bottom: 12px;
}
</style>
