<template>
  <div class="v2-dashboard">
    <el-card>
      <template #header>
        <div class="v2-dashboard__bar">
          <span class="v2-dashboard__title">{{ t('admin.v2.dashboard.title') }}</span>
          <el-select
            v-model="rangeDays"
            class="v2-dashboard__range"
            :disabled="busy"
          >
            <el-option
              v-for="days in RANGE_OPTIONS"
              :key="days"
              :label="t('admin.v2.dashboard.rangeOption', { n: days })"
              :value="days"
            />
          </el-select>
          <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <!-- topN 是服务端不消费的查询参数（能力登记表在册）：本页不传、也不提供控件，口径说明照登记表原文展示 -->
      <el-alert
        class="v2-dashboard__alert"
        type="info"
        :closable="false"
        :title="TOPN_NOTICE"
      />

      <div v-if="phase === 'loading'" class="v2-dashboard__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-dashboard__phase v2-dashboard__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>

      <template v-else-if="overview">
        <el-descriptions :column="2" border class="v2-dashboard__meta">
          <el-descriptions-item :label="t('admin.v2.common.colTenant')">{{ overview.tenantId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelGeneratedAt')">{{ formatRfc3339(overview.generatedAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelScope')">
            <el-tag :type="overview.scope === 'PLATFORM' ? 'warning' : 'info'">{{ scopeText(overview.scope) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelRangeDays')">
            {{ t('admin.v2.dashboard.rangeOption', { n: overview.rangeDays }) }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 服务端声明 truncated 时必须如实亮出来（当前本校口径恒 false，但契约允许 true） -->
        <el-alert
          v-if="overview.truncated === true"
          class="v2-dashboard__alert"
          type="warning"
          :closable="false"
          :title="t('admin.v2.dashboard.truncated')"
        />

        <div class="v2-dashboard__cards">
          <el-card
            v-for="card in TOTAL_CARDS"
            :key="card.key"
            class="v2-dashboard__card"
          >
            <span class="v2-dashboard__card-label">{{ t(card.label) }}</span>
            <span class="v2-dashboard__card-value">{{ card.text(totals) }}</span>
          </el-card>
        </div>

        <h3 class="v2-dashboard__section">{{ t('admin.v2.dashboard.tenantsTitle') }}</h3>
        <el-table :data="overview.tenants ?? []" class="v2-dashboard__table">
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="120">
            <template #default="{ row }">{{ asTenant(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.dashboard.colTenantName')" min-width="160">
            <template #default="{ row }">
              <span v-if="asTenant(row).tenantName">{{ asTenant(row).tenantName }}</span>
              <span v-else class="v2-dashboard__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column
            v-for="column in TENANT_COLUMNS"
            :key="column.key"
            :label="t(column.label)"
            min-width="110"
          >
            <template #default="{ row }">{{ column.text(asTenant(row).metrics) }}</template>
          </el-table-column>
        </el-table>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：数据看板（GET /api/v2/admin/stats/overview）。
 *
 * 服务端事实（shared/capability.ts 在册条目）：
 *  - 该路由只回本校口径：`tenants` 恒一行、`truncated` 恒 false；本页按契约形状把
 *    `totals` 七个指标与 `tenants` 行渲染出来——有什么渲染什么，不补造服务端没给的数。
 *  - 查询参数 `topN`（跨校明细条数上限）服务端不参与查询：没有可截断的集合，传与不传返回
 *    完全一样。本页因此**不提供** topN 控件，登记表说明以原文展示在页首（口径未决，不许由
 *    页面替筛，也不许看起来像在筛）。
 *  - `rangeDays`（1..366，缺省 30）是真实参数：换窗口即重新请求，与其它页的"服务端筛选"同责。
 *  - 金额一律 `*Minor` 整数 + `currency`，展示走 shared/format 的整数运算，禁止浮点参与。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { statsOverview, type AdminStatsOverview } from '../../api/admin'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type StatMetrics = Schemas['StatMetrics']
type TenantStat = Schemas['TenantStat']
import { capabilityNotice } from '../shared/capability'
import { describeLoadFailure } from '../shared/errors'
import { formatMoneyMinor, formatRfc3339 } from '../shared/format'

type Phase = 'loading' | 'error' | 'success'

const { t } = useI18n()

/** 契约 rangeDays：minimum 1, maximum 366。候选窗口全落在契约域内。 */
const RANGE_OPTIONS: readonly number[] = [1, 7, 30, 90, 365]

/** 登记表在册口径：topN 不参与查询（页面消费了 totals/tenants，但这枚参数本身仍未被服务端消费）。 */
const TOPN_NOTICE = capabilityNotice('GET /api/v2/admin/stats/overview#topN') ?? ''

const phase = ref<Phase>('loading')
const errorText = ref('')
const overview = ref<AdminStatsOverview | null>(null)
const rangeDays = ref(30)

const busy = computed(() => phase.value === 'loading')

/** totals 的七个指标：契约里除 currency 外全部可缺（无事实源不下发），缺就是缺，显示「未下发」。 */
const TOTAL_CARDS: ReadonlyArray<{ key: string; label: string; text: (metrics: StatMetrics | undefined) => string }> = [
  { key: 'publishedContent', label: 'admin.v2.dashboard.cardPublishedContent', text: (m) => countText(m?.publishedContentCount) },
  { key: 'newContent', label: 'admin.v2.dashboard.cardNewContent', text: (m) => countText(m?.newContentCount) },
  { key: 'activeUsers', label: 'admin.v2.dashboard.cardActiveUsers', text: (m) => countText(m?.activeUserCount) },
  { key: 'newVerifications', label: 'admin.v2.dashboard.cardNewVerifications', text: (m) => countText(m?.newVerificationCount) },
  { key: 'orders', label: 'admin.v2.dashboard.cardOrders', text: (m) => countText(m?.orderCount) },
  {
    key: 'gmv',
    label: 'admin.v2.dashboard.cardGmv',
    text: (m) => (m?.gmvAmountMinor === undefined ? notIssued() : formatMoneyMinor(m.gmvAmountMinor, m.currency)),
  },
  {
    key: 'refund',
    label: 'admin.v2.dashboard.cardRefund',
    text: (m) => (m?.refundAmountMinor === undefined ? notIssued() : formatMoneyMinor(m.refundAmountMinor, m.currency)),
  },
]

/** 分校表的指标列：与卡片同一组事实，换成列呈现（多校口径落地后本表自动长出多行）。 */
const TENANT_COLUMNS = TOTAL_CARDS.filter((card) => card.key !== 'gmv' && card.key !== 'refund')

function notIssued(): string {
  return t('admin.v2.common.notIssued')
}

function countText(value: number | undefined): string {
  return value === undefined ? notIssued() : String(value)
}

function scopeText(scope: AdminStatsOverview['scope']): string {
  return scope === 'PLATFORM' ? t('admin.v2.dashboard.scopePlatform') : t('admin.v2.dashboard.scopeCurrentTenant')
}

/** el-table 的插槽作用域把行标成 DefaultRow（Element Plus 不泛型化插槽），在这一处收窄。 */
function asTenant(row: unknown): TenantStat {
  return row as TenantStat
}

const totals = computed<StatMetrics | undefined>(() => overview.value?.totals)

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    // topN 刻意不传：登记表在册（服务端不消费），传了等于宣称它会改变返回。
    overview.value = await statsOverview({ rangeDays: rangeDays.value })
    phase.value = 'success'
  } catch (cause) {
    overview.value = null
    errorText.value = describeLoadFailure(cause)
    phase.value = 'error'
  }
}

/** 换窗口 = 换服务端查询参数，重新打服务端（不是在本地换算）。 */
watch(rangeDays, () => void reload())

defineExpose({ phase, errorText, overview, rangeDays, reload, RANGE_OPTIONS, TOPN_NOTICE })

onMounted(() => {
  void reload()
})
</script>

<style scoped>
.v2-dashboard__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-dashboard__title {
  font-weight: 600;
}
.v2-dashboard__range {
  width: 160px;
}
.v2-dashboard__alert {
  margin-bottom: 12px;
}
.v2-dashboard__meta {
  margin-bottom: 16px;
}
.v2-dashboard__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-dashboard__phase--error {
  color: #d03050;
}
.v2-dashboard__cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 12px;
}
.v2-dashboard__card {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.v2-dashboard__card-label {
  color: #646a73;
  font-size: 12px;
}
.v2-dashboard__card-value {
  font-size: 24px;
  font-weight: 600;
  color: #1f2329;
  word-break: break-all;
}
.v2-dashboard__section {
  margin: 20px 0 12px;
  font-size: 15px;
  color: #1f2329;
}
.v2-dashboard__table {
  width: 100%;
}
.v2-dashboard__absent {
  color: #a8abb2;
  font-size: 12px;
}
</style>
