<template>
  <div class="v2-rider-earnings">
    <el-card>
      <template #header>
        <div class="v2-rider-earnings__bar">
          <span class="v2-rider-earnings__title">{{ t('admin.v2.riderEarnings.title') }}</span>
          <el-select
            v-model="selectedRiderId"
            class="v2-rider-earnings__rider"
            :placeholder="t('admin.v2.riderEarnings.selectRider')"
            clearable
            filterable
          >
            <el-option
              v-for="rider in riderOptions"
              :key="rider.userId"
              :label="(rider.handle || rider.userId) + '（' + rider.state + '）'"
              :value="rider.userId"
            />
          </el-select>
        </div>
      </template>

      <!-- ADM-01 截断兜底：骑手超过安全上限时明说名单不完整，绝不静默截断 -->
      <el-alert
        v-if="ridersTruncated"
        type="warning"
        :closable="false"
        show-icon
        class="v2-rider-earnings__truncated"
        :title="t('admin.v2.riderEarnings.riderListTruncated', { limit: RIDER_FETCH_PAGE_CAP * RIDER_PAGE_SIZE })"
      />

      <el-skeleton v-if="loading" animated class="v2-rider-earnings__skeleton">
        <template #template>
          <el-skeleton-item variant="rect" style="height: 120px; margin-bottom: 16px;" />
          <el-skeleton-item variant="rect" style="height: 160px;" />
        </template>
      </el-skeleton>

      <el-empty v-else-if="!earnings" :description="t('admin.v2.riderEarnings.emptyHint')" />

      <template v-else>
        <!-- 收入汇总卡片：累计收入/累计单量来自 lifetime 桶（与骑手本人看板同口径），
             可提现余额无钱包读模型时整格缺省——显示「未开通」，不是 0 -->
        <div class="v2-rider-earnings__summary">
          <div class="v2-rider-earnings__stat">
            <div class="v2-rider-earnings__stat-label">{{ t('admin.v2.riderEarnings.lifetimeIncome') }}</div>
            <div class="v2-rider-earnings__stat-value">
              {{ formatMoneyMinor(earnings.lifetime.incomeMinor, earnings.currency) }}
            </div>
          </div>
          <div class="v2-rider-earnings__stat">
            <div class="v2-rider-earnings__stat-label">{{ t('admin.v2.riderEarnings.completedCount') }}</div>
            <div class="v2-rider-earnings__stat-value">{{ earnings.lifetime.completedCount }} {{ t('admin.v2.riderEarnings.orderUnit') }}</div>
          </div>
          <div class="v2-rider-earnings__stat">
            <div class="v2-rider-earnings__stat-label">{{ t('admin.v2.riderEarnings.walletAvailable') }}</div>
            <div class="v2-rider-earnings__stat-value">
              {{ earnings.walletAvailableMinor == null
                ? t('admin.v2.riderEarnings.walletUnavailable')
                : formatMoneyMinor(earnings.walletAvailableMinor, earnings.currency) }}
            </div>
          </div>
        </div>

        <h4 class="v2-rider-earnings__section">{{ t('admin.v2.riderEarnings.detailTitle') }}</h4>
        <el-empty :description="t('admin.v2.riderEarnings.detailHint')" />

        <h4 class="v2-rider-earnings__section">{{ t('admin.v2.riderEarnings.recentWithdrawals') }}</h4>
        <el-table v-if="earnings.withdrawals.length" :data="earnings.withdrawals" size="small">
          <el-table-column prop="withdrawalId" :label="t('admin.v2.riderEarnings.colWithdrawalId')" min-width="260" show-overflow-tooltip />
          <el-table-column :label="t('admin.v2.riderEarnings.colAmount')" width="140" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.amountMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column prop="state" :label="t('admin.v2.riderEarnings.colState')" width="110" />
          <el-table-column :label="t('admin.v2.riderEarnings.colRequestedAt')" width="200">
            <template #default="{ row }">{{ formatRfc3339(row.requestedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.riderEarnings.colSettledAt')" width="200">
            <template #default="{ row }">{{ row.settledAt ? formatRfc3339(row.settledAt) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="failureReason" :label="t('admin.v2.riderEarnings.colFailureReason')" min-width="180" show-overflow-tooltip />
        </el-table>
        <el-empty v-else :description="t('admin.v2.riderEarnings.emptyWithdrawals')" />
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 骑手收益查看（后台视角）— 接线版。
 *
 * 数据口径（契约 GET /api/v2/admin/errand/riders/{id}/earnings）：
 *  - 累计收入/完成单量 = lifetime 桶（与骑手本人 GET /errand/riders/me/earnings 同一聚合：
 *    完结订单 rider_income_minor 合计，未结算单不计）；
 *  - 可提现余额两列在无钱包读模型时缺省——显示「未开通」，不是 0；
 *  - 提现记录只内嵌最近 20 条，完整队列翻页走 GET /admin/withdrawals；
 *  - 逐单明细不重复聚合，骑手档案时间线（errand-profile）是唯一事实源，本页不另算口径。
 *  - 骑手下拉走 keyset 循环取全量（ADM-01 修复）：契约无关键字搜索，前端 filterable 过滤；
 *    超过安全页数上限时亮截断告警，绝不静默截断骑手名单。
 */
import { onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { getAdminRiderEarnings, listAdminRiders } from '../../api/admin'
import type { components } from '@api-schema'
import { formatMoneyMinor, formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']

/** 契约已接线：骑手收益端点（getAdminRiderEarnings）已在 OpenAPI 登记。 */
const backendReady = ref(true)

const riderOptions = ref<RiderRow[]>([])
const selectedRiderId = ref<string>('')
const loading = ref(false)
const earnings = ref<Schemas['AdminRiderEarningsView'] | null>(null)

/**
 * 骑手下拉数据量兜底（ADM-01 修复 2026-11-02）。
 *
 * 旧实现写死 `limit: 100` 且不续取：骑手过 100 名后，第 101 名起在本下拉里根本不存在，
 * 运营既搜不到也不知道名单被截。契约 GET /admin/errand/riders 只有 cursor/limit/state
 * 三个参数，没有关键字搜索——加搜索参数要动 OpenAPI（本轮禁改），所以取"keyset 循环取全量
 * + filterable 前端过滤"这一最小正确解，并设安全页数上限做截断兜底：触顶仍有下一页时
 * 亮截断告警（页面常驻 alert，不是一闪而过的 toast），绝不静默截断。
 */
const RIDER_PAGE_SIZE = 100
const RIDER_FETCH_PAGE_CAP = 20
const ridersTruncated = ref(false)

async function loadRiderOptions() {
  const riders: RiderRow[] = []
  let cursor: string | undefined
  for (let page = 0; page < RIDER_FETCH_PAGE_CAP; page += 1) {
    const result = await listAdminRiders({ limit: RIDER_PAGE_SIZE, cursor })
    riders.push(...result.items)
    if (!result.hasMore || !result.nextCursor) {
      riderOptions.value = riders
      return
    }
    cursor = result.nextCursor
  }
  ridersTruncated.value = true
  riderOptions.value = riders
}

onMounted(async () => {
  try {
    await loadRiderOptions()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  }
})

watch(selectedRiderId, async (id) => {
  earnings.value = null
  if (!id) return
  loading.value = true
  try {
    earnings.value = await getAdminRiderEarnings(id)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
})

defineExpose({ backendReady, riderOptions, selectedRiderId, earnings, ridersTruncated, RIDER_FETCH_PAGE_CAP, RIDER_PAGE_SIZE })
</script>

<style scoped>
.v2-rider-earnings__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-rider-earnings__title {
  font-weight: 600;
}
.v2-rider-earnings__rider {
  width: 320px;
}
.v2-rider-earnings__skeleton {
  margin-top: 16px;
}
.v2-rider-earnings__truncated {
  margin-bottom: 16px;
}
.v2-rider-earnings__summary {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
  margin: 16px 0 24px;
}
.v2-rider-earnings__stat {
  padding: 16px;
  border: 1px solid var(--feige-glass-border-subtle, #d9e4f2);
  border-radius: 8px;
}
.v2-rider-earnings__stat-label {
  font-size: 12px;
  color: var(--feige-text-secondary, #5a6e8a);
  margin-bottom: 8px;
}
.v2-rider-earnings__stat-value {
  font-size: 22px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.v2-rider-earnings__section {
  margin: 20px 0 12px;
  font-size: 15px;
}
</style>
