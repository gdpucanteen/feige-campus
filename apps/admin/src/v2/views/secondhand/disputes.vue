<template>
  <div class="v2-sh-disputes">
    <el-card>
      <template #header>
        <div class="v2-sh-disputes__bar">
          <span class="v2-sh-disputes__title">{{ t('admin.v2.secondhandDisputes.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-sh-disputes__alert"
        :title="t('admin.v2.secondhandDisputes.note')"
      />

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-sh-disputes__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-sh-disputes__phase v2-sh-disputes__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.secondhandDisputes.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" size="small">
          <el-table-column :label="t('admin.v2.secondhandDisputes.colOrderNo')" min-width="180">
            <template #default="{ row }">{{ asRow(row).orderNo }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colClaim')" min-width="220">
            <template #default="{ row }">{{ asRow(row).claim || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colBuyer')" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).buyerId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colSeller')" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).sellerId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag type="warning">{{ stateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colFiledAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).filedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colEvidenceDeadline')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).evidenceDeadline) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="120" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="primary" :disabled="list.busy.value"
                         @click="openRuling(asRow(row))">{{ t('admin.v2.secondhandDisputes.actionRuling') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-sh-disputes__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="rulingVisible" :close-on-click-modal="false" :title="t('admin.v2.secondhandDisputes.rulingTitle')" width="560px">
      <el-alert
        v-if="current"
        :type="buyerRulingBlocked(current) ? 'error' : 'warning'"
        :closable="false"
        class="v2-sh-disputes__ruling-alert"
        :title="rulingHintOf(current)"
      />
      <el-form label-width="128px" class="v2-sh-disputes__form">
        <el-form-item :label="t('admin.v2.secondhandDisputes.labelJudgement')" required>
          <el-radio-group v-model="rulingForm.judgement">
            <!-- 期外（已放款且到账期已结束）平台不得判退款：置灰而不是让运营点了才被后端 409/拒绝 -->
            <el-radio value="BUYER" :disabled="buyerRulingBlocked(current)">{{ t('admin.v2.secondhandDisputes.judgementBuyer') }}</el-radio>
            <el-radio value="SELLER">{{ t('admin.v2.secondhandDisputes.judgementSeller') }}</el-radio>
            <el-radio value="MEDIATED">{{ t('admin.v2.secondhandDisputes.judgementMediated') }}</el-radio>
            <el-radio value="PLATFORM">{{ t('admin.v2.secondhandDisputes.judgementPlatform') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandDisputes.labelReason')" required>
          <el-input
            v-model="rulingForm.reason"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            :placeholder="rulingForm.judgement === 'MEDIATED'
              ? t('admin.v2.secondhandDisputes.mediationReasonPlaceholder')
              : ''"
          />
        </el-form-item>
      </el-form>
      <p v-if="rulingError" class="v2-sh-disputes__error">{{ rulingError }}</p>
      <template #footer>
        <el-button :disabled="submitting" @click="rulingVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" :loading="submitting" @click="submitRuling">
          {{ t('admin.v2.secondhandDisputes.confirmBtn') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手开放仲裁队列（P2-7，V117）。
 *
 * GET /admin/secondhand/disputes：只返回 state=FILED 的未决案件，游标分页。
 * POST /admin/secondhand/disputes/{orderId}/ruling：judgement=BUYER/SELLER/MEDIATED/PLATFORM + reason 必填。
 * MEDIATED 是"双方已和解、平台不再裁"（不动资金、不扣信用分），PLATFORM 只是"驳回买家诉求"。
 * 裁决落审计与 Outbox，重复裁决被状态机拒绝（409）——本页对 409 明说"已被他人处置"并就地刷新。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  listSecondhandDisputes, ruleSecondhandDispute,
  type DisputeQueueItem,
} from '@/v2/api/admin'
import { describeActionFailure } from '@/v2/views/shared/errors'
import { formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import { useCursorList } from '@/v2/views/shared/useCursorList'

const { t } = useI18n()

function asRow(row: unknown): DisputeQueueItem {
  return row as DisputeQueueItem
}

/** UUIDv7 太长，表格里只显示前 8 位伪标识；缺失显示占位符。 */
function shortId(id: string | undefined): string {
  if (!id) return '—'
  return id.length > 8 ? `${id.slice(0, 8)}…` : id
}

function stateText(state: string): string {
  if (state === 'FILED') return t('admin.v2.secondhandDisputes.stateFiled')
  if (state === 'RULED') return t('admin.v2.secondhandDisputes.stateRuled')
  if (state === 'EXECUTED') return t('admin.v2.secondhandDisputes.stateExecuted')
  return state
}

const list = useCursorList<DisputeQueueItem, Record<string, never>>({
  fetchPage: (query) => listSecondhandDisputes(query),
  filter: () => ({}),
  limit: 20,
})

const rulingVisible = ref(false)
const submitting = ref(false)
const rulingError = ref('')
const current = ref<DisputeQueueItem | null>(null)
const rulingForm = ref<{ judgement: 'BUYER' | 'SELLER' | 'MEDIATED' | 'PLATFORM'; reason: string }>({
  judgement: 'BUYER',
  reason: '',
})

/**
 * 期外能不能判退款（V179）：已放款到卖家钱包 + 到账期已结束（或压根没有到账期）= 平台只能调解结案。
 *
 * <p>判据与后端 {@code requireRefundWithinArrivalWindow} 同一口径：未放款（钱还在担保户）随时可退；
 * 已放款且窗口关着才禁止退款。前端置灰只是提前告知，真正拦得住的是后端。
 */
function refundRulingBlocked(row: DisputeQueueItem | null): boolean {
  if (!row || !row.escrowReleased) return false
  const until = row.payoutHoldUntil
  return !until || new Date(until).getTime() <= Date.now()
}

/**
 * 判买家全额退款会不会超"已取货运费不退"的上限（V184）：上限由后端同一口子给出，
 * 前端只比较，不自己拿实付减运费——运费金额前端没有。
 */
function refundExceedsCeiling(row: DisputeQueueItem | null): boolean {
  if (!row) return false
  const ceiling = row.refundableCeilingMinor
  const paid = row.paidAmountMinor
  if (ceiling === null || ceiling === undefined || paid === null || paid === undefined) return false
  return ceiling < paid
}

/** 判买家这条路被哪条规则挡住：期外，或已取货运费不退导致全额退款超上限。 */
function buyerRulingBlocked(row: DisputeQueueItem | null): boolean {
  return refundRulingBlocked(row) || refundExceedsCeiling(row)
}

function rulingHintOf(row: DisputeQueueItem | null): string {
  if (!row) return ''
  if (refundRulingBlocked(row)) {
    return t('admin.v2.secondhandDisputes.arrivalClosed', { orderNo: row.orderNo })
  }
  if (refundExceedsCeiling(row)) {
    return t('admin.v2.secondhandDisputes.ceilingBlocked', {
      // 币种消费服务端下发值（金额与币种成对出场的契约语义）；旧后端缺省时兜底 CNY
      ceiling: formatMoneyMinor(row.refundableCeilingMinor ?? 0, row.currency ?? 'CNY'),
      paid: formatMoneyMinor(row.paidAmountMinor ?? 0, row.currency ?? 'CNY'),
    })
  }
  if (row.payoutHoldUntil) {
    return t('admin.v2.secondhandDisputes.arrivalOpen', {
      orderNo: row.orderNo,
      time: formatRfc3339(row.payoutHoldUntil),
    })
  }
  return t('admin.v2.secondhandDisputes.rulingHint', { orderNo: row.orderNo })
}

function openRuling(row: DisputeQueueItem): void {
  current.value = row
  // 期外 / 全额退款超上限都默认落在"调解结案"，别让运营一打开就停在一个必定失败的选项上
  rulingForm.value = { judgement: buyerRulingBlocked(row) ? 'MEDIATED' : 'BUYER', reason: '' }
  rulingError.value = ''
  rulingVisible.value = true
}

async function submitRuling(): Promise<void> {
  if (!current.value) return
  if (rulingForm.value.reason.trim().length < 4) {
    rulingError.value = t('admin.v2.secondhandDisputes.reasonRequired')
    return
  }
  if (rulingForm.value.judgement === 'BUYER' && refundRulingBlocked(current.value)) {
    rulingError.value = t('admin.v2.secondhandDisputes.arrivalClosedBlocked')
    return
  }
  if (rulingForm.value.judgement === 'BUYER' && refundExceedsCeiling(current.value)) {
    rulingError.value = t('admin.v2.secondhandDisputes.ceilingBlocked', {
      // 币种消费服务端下发值；旧后端缺省时兜底 CNY
      ceiling: formatMoneyMinor(current.value.refundableCeilingMinor ?? 0, current.value.currency ?? 'CNY'),
      paid: formatMoneyMinor(current.value.paidAmountMinor ?? 0, current.value.currency ?? 'CNY'),
    })
    return
  }
  submitting.value = true
  rulingError.value = ''
  try {
    // runAction 把异常收进返回值而不是抛出：不读 ok 就会把 409/403/网络失败当成裁决成功。
    const outcome = await list.runAction(async () => {
      await ruleSecondhandDispute(current.value!.orderId, {
        judgement: rulingForm.value.judgement,
        reason: rulingForm.value.reason.trim(),
      })
    })
    if (!outcome.ok) {
      rulingError.value = describeActionFailure(outcome.cause)
      return
    }
    rulingVisible.value = false
    ElMessage.success(t('admin.v2.secondhandDisputes.ruledToast'))
    await list.reload()
  } catch (cause) {
    rulingError.value = describeActionFailure(cause)
  } finally {
    submitting.value = false
  }
}

onMounted(() => { void list.reload() })

defineExpose({
  list, rulingVisible, current, rulingForm, openRuling, submitRuling, submitting,
  refundRulingBlocked, refundExceedsCeiling, buyerRulingBlocked, rulingHintOf,
})
</script>

<style scoped>
.v2-sh-disputes__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-disputes__title {
  font-weight: 600;
}
.v2-sh-disputes__alert {
  margin-bottom: 12px;
}
.v2-sh-disputes__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-disputes__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-disputes__more {
  margin-top: 12px;
  text-align: center;
}
.v2-sh-disputes__ruling-alert {
  margin-bottom: 16px;
}
.v2-sh-disputes__error {
  color: var(--feige-danger-text);
  font-size: 13px;
  margin-top: 8px;
}
</style>
