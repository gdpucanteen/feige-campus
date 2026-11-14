<template>
  <div class="v2-sh-fees">
    <el-card>
      <template #header>
        <div class="v2-sh-fees__bar">
          <span class="v2-sh-fees__title">{{ t('admin.v2.secondhandFees.title') }}</span>
          <div>
            <el-tag class="v2-sh-fees__total" type="success">
              {{ t('admin.v2.secondhandFees.totalLabel', { total: formatMoneyMinor(totalMinor) }) }}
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
        <el-table v-loading="busy" :data="rows" size="small">
          <el-table-column :label="t('admin.v2.secondhandFees.colCreatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colOrderId')" min-width="220">
            <template #default="{ row }"><code class="v2-sh-fees__order">{{ row.orderId }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colItem')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.itemAmountMinor) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colBuyerFee')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.buyerServiceFeeMinor) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colSellerCommission')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.sellerCommissionMinor) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colBuyerTotal')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.buyerTotalMinor) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colSellerNet')" width="120" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.sellerNetMinor) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandFees.colPlatform')" width="120" align="right">
            <template #default="{ row }">
              <span class="v2-sh-fees__platform">{{ formatMoneyMinor(row.platformRevenueMinor) }}</span>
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
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { listSecondhandFeeSnapshots } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import type { components } from '@api-schema'

const { t } = useI18n()

type Schemas = components['schemas']
type FeeRow = Schemas['AdminSecondhandFeeSnapshot']

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const rows = ref<FeeRow[]>([])
const nextCursor = ref<string | null>(null)
const totalMinor = ref(0)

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
