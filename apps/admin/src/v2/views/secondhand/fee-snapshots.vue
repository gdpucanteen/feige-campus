<template>
  <div class="v2-sh-fees">
    <el-card>
      <template #header>
        <div class="v2-sh-fees__bar">
          <span class="v2-sh-fees__title">{{ t('admin.v2.secondhandFees.title') }}</span>
          <div>
            <el-tag class="v2-sh-fees__total" type="success">
              {{ t('admin.v2.secondhandFees.totalLabel', { total: formatMoneyMinor(totalMinor, totalCurrency) }) }}
            </el-tag>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-fees__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandFees.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-fees__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-fees__phase v2-sh-fees__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-table v-loading="busy" :data="rows" size="small" :row-expandable="hasSnapshotDetails">
          <el-table-column type="expand">
            <template #default="{ row }">
              <section v-if="hasSubsidy(row)" class="v2-sh-fees__subsidy">
                <h3>{{ t('admin.v2.secondhandFees.subsidyTitle') }}</h3>
                <el-descriptions :column="2" border>
                  <el-descriptions-item :label="t('admin.v2.secondhandFees.subsidyAmount')">
                    {{ formatMoneyMinor(row.subsidyDiscountMinor, row.currency) }}
                  </el-descriptions-item>
                  <el-descriptions-item :label="t('admin.v2.secondhandFees.subsidyCampaign')">
                    {{ row.subsidyCampaignKey }}
                  </el-descriptions-item>
                  <el-descriptions-item :label="t('admin.v2.secondhandFees.subsidyRevision')">
                    {{ row.subsidySettingsRevision }}
                  </el-descriptions-item>
                </el-descriptions>
              </section>
              <el-descriptions v-if="row.channelFeeEstimate" :column="2" border
                               :title="t('admin.v2.secondhandFees.channelEstimate')">
                <el-descriptions-item :label="t('admin.v2.secondhandSettings.channelFeeChannel')">
                  {{ t(`admin.v2.secondhandSettings.channel${row.channelFeeEstimate.channel}`) }}
                </el-descriptions-item>
                <el-descriptions-item :label="t('admin.v2.secondhandFees.channelEstimateVersion')">
                  {{ row.channelFeeEstimate.settingsVersion }}
                </el-descriptions-item>
                <el-descriptions-item v-for="entry in estimateRows(row.channelFeeEstimate)" :key="entry.label"
                                      :label="entry.label">
                  {{ entry.value }}
                </el-descriptions-item>
              </el-descriptions>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colCreatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colOrderId')" min-width="220">
            <template #default="{ row }"><code class="v2-sh-fees__order">{{ row.orderId }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colItem')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.itemAmountMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colBuyerFee')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.buyerServiceFeeMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colSellerCommission')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.sellerCommissionMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.subsidyAmount')" width="120" align="right">
            <template #default="{ row }">{{ hasSubsidy(row) ? formatMoneyMinor(row.subsidyDiscountMinor, row.currency) : '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colBuyerTotal')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.buyerTotalMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colSellerNet')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.sellerNetMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colPlatform')" width="120" align="right">
            <template #default="{ row }">
              <span class="v2-sh-fees__platform">{{ formatMoneyMinor(row.platformRevenueMinor, row.currency) }}</span>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="nextCursor" class="v2-sh-fees__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
        <el-empty v-if="rows.length === 0 && phase === 'ready'" :description="t('admin.v2.secondhandFees.empty')" />
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手佣金对账列表（GET /admin/secondhand/fee-snapshots，V2 PM 审查 C 新增）。
 * 只读：费用事实由下单/降价写路径产生，管理端不提供改写。
 * 顶部 totalMinor 是该租户全部快照的平台收入合计（不分页），翻页看明细。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { listSecondhandFeeSnapshots } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import type { components } from '@api-schema'

const { t } = useI18n()

type Schemas = components['schemas']
type FeeRow = Schemas['AdminSecondhandFeeSnapshot']

function hasSubsidy(row: FeeRow): boolean {
  return (row.subsidyDiscountMinor ?? 0) > 0
}

function hasSnapshotDetails(row: FeeRow): boolean {
  return hasSubsidy(row) || Boolean(row.channelFeeEstimate)
}

function estimateRows(estimate: Schemas['AdminSecondhandChannelFeeEstimate']) {
  return [
    { label: t('admin.v2.secondhandSettings.channelFeePreviewCost'), amount: estimate.costMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewBuyerShare'), amount: estimate.buyerShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewSellerShare'), amount: estimate.sellerShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewPlatformShare'), amount: estimate.platformShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewBuyer'), amount: estimate.buyerChargeMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewSeller'), amount: estimate.sellerReceivesMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewMargin'), amount: estimate.platformMarginMinor },
  ].map(({ label, amount }) => ({ label, value: formatMoneyMinor(amount, estimate.currency) }))
}

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const rows = ref<FeeRow[]>([])
const nextCursor = ref<string | null>(null)
const totalMinor = ref(0)

/**
 * 合计响应（platformRevenueTotalMinor）在契约里不带伴随币种——金额与币种成对出场的语义
 * 在这一格上只能取近似：有行时按首行币种（同校快照混币种现实中不会发生），无行退 CNY。
 */
const totalCurrency = computed<string>(() => rows.value[0]?.currency ?? 'CNY')

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  busy.value = true
  try {
    const page = await listSecondhandFeeSnapshots({ limit: 50 })
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    totalMinor.value = page.platformRevenueTotalMinor ?? 0
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandFees.loadFailed'))
  } finally {
    busy.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || busy.value) return
  busy.value = true
  try {
    const page = await listSecondhandFeeSnapshots({ limit: 50, cursor: nextCursor.value })
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
    totalMinor.value = page.platformRevenueTotalMinor ?? totalMinor.value
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandFees.loadMoreFailed')), t('admin.v2.common.noticeTitle'))
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, rows, nextCursor, totalMinor, reload, loadMore })
</script>

<style scoped>
.v2-sh-fees__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-fees__title {
  font-weight: 600;
}
.v2-sh-fees__total {
  margin-right: 12px;
}
.v2-sh-fees__note {
  margin-bottom: 16px;
}
.v2-sh-fees__subsidy {
  margin-bottom: 16px;
}
.v2-sh-fees__subsidy h3 {
  font-size: 14px;
  margin: 0 0 8px;
}
.v2-sh-fees__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-fees__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-fees__order {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-sh-fees__platform {
  font-weight: 600;
  color: var(--feige-success-text);
}
.v2-sh-fees__more {
  margin-top: 12px;
  text-align: center;
}
</style>
