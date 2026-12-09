<template>
  <div class="v2-reports">
    <div class="v2-reports__hero">
      <div>
        <h2 class="v2-reports__title">{{ t('admin.v2.operationalReports.title') }}</h2>
        <p class="v2-reports__sub">{{ t('admin.v2.operationalReports.subtitle') }}</p>
      </div>
      <div class="v2-reports__controls">
        <el-radio-group v-model="days" :disabled="busy" @change="reloadAll">
          <el-radio-button :value="7">{{ t('admin.v2.operationalReports.days7') }}</el-radio-button>
          <el-radio-button :value="30">{{ t('admin.v2.operationalReports.days30') }}</el-radio-button>
        </el-radio-group>
        <el-button :disabled="busy" @click="reloadAll">{{ t('admin.v2.common.refresh') }}</el-button>
      </div>
    </div>

    <!-- cohorts 缺失时不能直接 .every()：解包少一个数组就是 TypeError + 整页报错 -->
    <el-alert
      v-if="retention && Array.isArray(retention.cohorts) && retention.cohorts.length > 0 && retention.cohorts.every(c => c.retainedDay7 === null)"
      class="v2-reports__alert"
      type="info"
      :closable="false"
      :title="t('admin.v2.operationalReports.retentionWarming')"
    />

    <!-- allSettled 不代表失败被消化：哪个端点挂了就在表格上方明说，而不是一律"暂无数据" -->
    <el-alert v-if="overviewError" class="v2-reports__alert" type="error" :closable="false"
              :title="overviewError">{{ overviewError }}</el-alert>
    <el-alert v-if="retentionError" class="v2-reports__alert" type="error" :closable="false"
              :title="retentionError">{{ retentionError }}</el-alert>

    <el-tabs v-model="activeTab" class="v2-reports__tabs">
      <!-- ── 用户增长 ─────────────────────────────── -->
      <el-tab-pane :label="t('admin.v2.operationalReports.tabUserGrowth')" name="userGrowth">
        <div class="v2-reports__tab-head">
          <span class="v2-reports__note">{{ t('admin.v2.operationalReports.userGrowthNote') }}</span>
          <el-button size="small" :disabled="!seriesRows.length" @click="exportUserGrowthCsv">
            {{ t('admin.v2.operationalReports.exportCsv') }}
          </el-button>
        </div>
        <div class="v2-reports__chart-card">
          <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartNewUsers') }}</span>
          <svg v-if="userGrowthLine" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
            <polyline :points="userGrowthLine.polyline" class="v2-reports__line v2-reports__line--primary" fill="none" />
            <circle v-for="(pt, i) in userGrowthLine.points" :key="i" :cx="pt[0]" :cy="pt[1]" r="2.5" class="v2-reports__dot v2-reports__dot--primary" />
            <text v-for="(label, i) in userGrowthLine.labels" :key="'l'+i"
              :x="16 + (userGrowthLine.stepX ? i * userGrowthLine.stepX : 0)" y="214"
              class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
          </svg>
          <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
        </div>
      </el-tab-pane>

      <!-- ── 内容趋势 ─────────────────────────────── -->
      <el-tab-pane :label="t('admin.v2.operationalReports.tabContent')" name="content">
        <div class="v2-reports__tab-head">
          <span class="v2-reports__note">{{ t('admin.v2.operationalReports.contentNote') }}</span>
          <el-button size="small" :disabled="!seriesRows.length" @click="exportContentCsv">
            {{ t('admin.v2.operationalReports.exportCsv') }}
          </el-button>
        </div>
        <div class="v2-reports__chart-card">
          <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartContentTrend') }}</span>
          <svg v-if="contentLines" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
            <polyline :points="contentLines.posts.polyline" class="v2-reports__line v2-reports__line--primary" fill="none" />
            <polyline :points="contentLines.comments.polyline" class="v2-reports__line v2-reports__line--accent" fill="none" />
            <text v-for="(label, i) in contentLines.posts.labels" :key="'l'+i"
              :x="16 + (contentLines.posts.stepX ? i * contentLines.posts.stepX : 0)" y="214"
              class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
          </svg>
          <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          <div class="v2-reports__legend">
            <span class="v2-reports__legend-item"><i class="v2-reports__swatch v2-reports__swatch--primary" />{{ t('admin.v2.operationalReports.legendPosts') }}</span>
            <span class="v2-reports__legend-item"><i class="v2-reports__swatch v2-reports__swatch--accent" />{{ t('admin.v2.operationalReports.legendComments') }}</span>
          </div>
        </div>
      </el-tab-pane>

      <!-- ── 交易分析 ─────────────────────────────── -->
      <el-tab-pane :label="t('admin.v2.operationalReports.tabTrade')" name="trade">
        <div class="v2-reports__tab-head">
          <span class="v2-reports__note">{{ t('admin.v2.operationalReports.tradeNote') }}</span>
          <el-button size="small" :disabled="!seriesRows.length" @click="exportTradeCsv">
            {{ t('admin.v2.operationalReports.exportCsv') }}
          </el-button>
        </div>
        <section v-if="secondhandEfficiency || filtersApplied"
                 class="v2-reports__chart-card v2-reports__efficiency" :aria-busy="busy">
          <h3 class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.efficiencyTitle') }}</h3>
          <div v-if="(secondhandEfficiency?.version ?? 0) >= 2 || filtersApplied" class="v2-reports__filters">
            <el-select v-model="draftCategory" filterable allow-create clearable :disabled="busy"
                       :aria-label="t('admin.v2.operationalReports.efficiencyCategory')"
                       :placeholder="t('admin.v2.operationalReports.efficiencyCategory')">
              <el-option v-for="category in categoryOptions" :key="category.code"
                         :label="category.name" :value="category.code" />
            </el-select>
            <el-select v-model="draftTradeMode" clearable :disabled="busy"
                       :aria-label="t('admin.v2.operationalReports.efficiencyTradeMode')"
                       :placeholder="t('admin.v2.operationalReports.efficiencyTradeMode')">
              <el-option v-for="mode in tradeModes" :key="mode.value" :label="mode.label" :value="mode.value" />
            </el-select>
            <el-select v-if="reportCampuses.length" v-model="draftCampusId" filterable clearable :disabled="busy"
                       :aria-label="t('admin.v2.secondhandCampuses.reportFilter')"
                       :placeholder="t('admin.v2.secondhandCampuses.reportFilter')">
              <el-option v-for="campus in reportCampuses" :key="campus.id" :value="campus.id"
                         :label="campus.enabled ? campus.name : t('admin.v2.secondhandCampuses.inactive', { name: campus.name })" />
            </el-select>
            <el-button size="small" data-test="apply-efficiency-filters" :disabled="busy"
                       @click="applyEfficiencyFilters">{{ t('admin.v2.operationalReports.efficiencyApply') }}</el-button>
          </div>
          <p v-if="campusLoadError" class="v2-reports__note">
            {{ campusLoadError }}
            <el-button text :loading="campusLoading" @click="loadReportCampuses">{{ t('admin.v2.common.retry') }}</el-button>
          </p>
          <p v-if="filteredEfficiency?.campusId" class="v2-reports__note">
            {{ t('admin.v2.secondhandCampuses.applied', { name: campusName(filteredEfficiency.campusId) }) }}
          </p>
          <p v-if="filtersApplied && !filteredEfficiency" class="v2-reports__note">
            {{ t('admin.v2.operationalReports.efficiencyFilterUnavailable') }}
          </p>
          <div v-if="filteredEfficiency" class="v2-reports__grid-2">
            <div data-test="secondhand-sell-through">
              <div>{{ t('admin.v2.operationalReports.efficiencyRate') }}</div>
              <strong>{{ sellThroughRate }}</strong>
              <p class="v2-reports__note">{{ t('admin.v2.operationalReports.efficiencyRateSample', {
                sold: filteredEfficiency.soldWithinSevenDaysCount, mature: filteredEfficiency.matureListingCount,
                immature: filteredEfficiency.immatureListingCount,
              }) }}</p>
            </div>
            <div data-test="secondhand-median-completion">
              <div>{{ t('admin.v2.operationalReports.efficiencyMedian') }}</div>
              <strong>{{ medianCompletion }}</strong>
              <p class="v2-reports__note">{{ t('admin.v2.operationalReports.efficiencyMedianSample', {
                completed: filteredEfficiency.completedListingCount,
                refunded: filteredEfficiency.fullyRefundedOrderCount,
              }) }}</p>
            </div>
          </div>
          <p v-if="filteredEfficiency" class="v2-reports__note">{{ t('admin.v2.operationalReports.efficiencyAsOf', {
            asOf: formatRfc3339(filteredEfficiency.asOf), version: filteredEfficiency.version,
          }) }}</p>
          <p v-if="filtersApplied && filteredEfficiency" class="v2-reports__note">
            {{ t('admin.v2.operationalReports.efficiencyFilterNote', {
              category: categoryOptions.find(entry => entry.code === filteredEfficiency?.category)?.name
                ?? filteredEfficiency.category ?? t('admin.v2.operationalReports.efficiencyAll'),
              mode: tradeModes.find(entry => entry.value === filteredEfficiency?.tradeMode)?.label
                ?? t('admin.v2.operationalReports.efficiencyAll'),
            }) }}
          </p>
        </section>
        <section v-if="secondhandCompletions" class="v2-reports__chart-card v2-reports__efficiency">
          <h3 class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.completionsTitle') }}</h3>
          <p class="v2-reports__note">{{ t('admin.v2.operationalReports.completionsNote', {
            asOf: formatRfc3339(secondhandCompletions.asOf),
          }) }}</p>
          <p v-if="secondhandCompletions.campusId" class="v2-reports__note">
            {{ t('admin.v2.secondhandCampuses.applied', { name: campusName(secondhandCompletions.campusId) }) }}
          </p>
          <div class="v2-reports__filters">
            <label>
              <span id="secondhand-completion-delivery-label">{{ t('admin.v2.operationalReports.completionsDelivery') }}</span>
              <select v-model="completionDeliveryMode" data-test="completion-delivery-mode"
                      aria-labelledby="secondhand-completion-delivery-label" :disabled="busy">
                <option value="">{{ t('admin.v2.operationalReports.efficiencyAll') }}</option>
                <option v-for="mode in completionDeliveryOptions" :key="mode" :value="mode">
                  {{ completionDeliveryLabel(mode) }}
                </option>
              </select>
            </label>
            <label>
              <span id="secondhand-completion-payment-label">{{ t('admin.v2.operationalReports.completionsPayment') }}</span>
              <select v-model="completionPaymentChannel" data-test="completion-payment-channel"
                      aria-labelledby="secondhand-completion-payment-label" :disabled="busy">
                <option value="">{{ t('admin.v2.operationalReports.efficiencyAll') }}</option>
                <option v-for="channel in completionPaymentOptions" :key="channel" :value="channel">
                  {{ completionPaymentLabel(channel) }}
                </option>
              </select>
            </label>
            <el-button size="small" data-test="export-completions-csv"
                       :disabled="busy || !completionGroups.length" @click="exportCompletionsCsv">
              {{ t('admin.v2.operationalReports.completionsExport') }}
            </el-button>
          </div>
          <div v-if="completionGroups.length" class="v2-reports__completion-table">
            <table data-test="secondhand-completion-groups">
              <thead>
                <tr>
                  <th scope="col">{{ t('admin.v2.operationalReports.completionsDelivery') }}</th>
                  <th scope="col">{{ t('admin.v2.operationalReports.completionsPayment') }}</th>
                  <th scope="col">{{ t('admin.v2.operationalReports.completionsPaid') }}</th>
                  <th scope="col">{{ t('admin.v2.operationalReports.completionsGift') }}</th>
                  <th scope="col">{{ t('admin.v2.operationalReports.completionsRefunded') }}</th>
                  <th v-if="hasTestOrderCounts" scope="col">{{ t('admin.v2.operationalReports.completionsTest') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="group in completionGroups" :key="group.deliveryMode + ':' + group.paymentChannel">
                  <td>{{ completionDeliveryLabel(group.deliveryMode) }}</td>
                  <td>{{ completionPaymentLabel(group.paymentChannel) }}</td>
                  <td>{{ group.paidOrderCount }}</td>
                  <td>{{ group.giftOrderCount }}</td>
                  <td>{{ group.fullyRefundedOrderCount }}</td>
                  <td v-if="hasTestOrderCounts" data-test="test-order-count">{{ group.testOrderCount ?? '—' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else data-test="secondhand-completion-empty" class="v2-reports__note">
            {{ t('admin.v2.operationalReports.noData') }}
          </p>
        </section>
        <div class="v2-reports__grid-2">
          <div class="v2-reports__chart-card">
            <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartErrandOrders') }}</span>
            <svg v-if="errandLines" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
              <polyline :points="errandLines.count.polyline" class="v2-reports__line v2-reports__line--primary" fill="none" />
              <text v-for="(label, i) in errandLines.count.labels" :key="'l'+i"
                :x="16 + (errandLines.count.stepX ? i * errandLines.count.stepX : 0)" y="214"
                class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
            </svg>
            <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          </div>
          <div class="v2-reports__chart-card">
            <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartErrandGmv') }}</span>
            <svg v-if="errandLines" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
              <polyline :points="errandLines.gmv.polyline" class="v2-reports__line v2-reports__line--accent" fill="none" />
              <text v-for="(label, i) in errandLines.gmv.labels" :key="'l'+i"
                :x="16 + (errandLines.gmv.stepX ? i * errandLines.gmv.stepX : 0)" y="214"
                class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
            </svg>
            <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          </div>
          <div class="v2-reports__chart-card">
            <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartSecondhandOrders') }}</span>
            <svg v-if="secondhandLines" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
              <polyline :points="secondhandLines.count.polyline" class="v2-reports__line v2-reports__line--primary" fill="none" />
              <text v-for="(label, i) in secondhandLines.count.labels" :key="'l'+i"
                :x="16 + (secondhandLines.count.stepX ? i * secondhandLines.count.stepX : 0)" y="214"
                class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
            </svg>
            <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          </div>
          <div class="v2-reports__chart-card">
            <span class="v2-reports__chart-title">{{ t('admin.v2.operationalReports.chartSecondhandGmv') }}</span>
            <svg v-if="secondhandLines" viewBox="0 0 640 220" preserveAspectRatio="none" role="img" class="v2-reports__svg">
              <polyline :points="secondhandLines.gmv.polyline" class="v2-reports__line v2-reports__line--accent" fill="none" />
              <text v-for="(label, i) in secondhandLines.gmv.labels" :key="'l'+i"
                :x="16 + (secondhandLines.gmv.stepX ? i * secondhandLines.gmv.stepX : 0)" y="214"
                class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
            </svg>
            <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          </div>
          <div v-for="metric in secondhandActivity" :key="metric.key" class="v2-reports__chart-card">
            <span class="v2-reports__chart-title">{{ metric.label }}</span>
            <strong v-if="metric.total !== null" :data-test="metric.key">{{ metric.total }}</strong>
            <svg v-if="metric.line" viewBox="0 0 640 220" preserveAspectRatio="none" role="img"
                 :aria-label="metric.label" class="v2-reports__svg">
              <polyline :points="metric.line.polyline" class="v2-reports__line v2-reports__line--primary" fill="none" />
              <text v-for="(label, i) in metric.line.labels" :key="i"
                :x="16 + i * metric.line.stepX" y="214"
                class="v2-reports__axis" text-anchor="middle">{{ label }}</text>
            </svg>
            <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
          </div>
        </div>
      </el-tab-pane>

      <!-- ── 留存 ─────────────────────────────────── -->
      <el-tab-pane :label="t('admin.v2.operationalReports.tabRetention')" name="retention">
        <div class="v2-reports__tab-head">
          <span class="v2-reports__note">{{ t('admin.v2.operationalReports.retentionNote') }}</span>
          <el-button size="small" :disabled="!retention?.cohorts?.length" @click="exportRetentionCsv">
            {{ t('admin.v2.operationalReports.exportCsv') }}
          </el-button>
        </div>
        <el-table v-if="retention?.cohorts?.length" :data="retention.cohorts" size="small" class="v2-reports__table">
          <el-table-column prop="cohortDate" :label="t('admin.v2.operationalReports.colCohortDate')" min-width="110" />
          <el-table-column align="right" prop="cohortSize" :label="t('admin.v2.operationalReports.colCohortSize')" min-width="90" />
          <el-table-column :label="t('admin.v2.operationalReports.colNextDayRate')" min-width="110">
            <template #default="{ row }">{{ nextDayRate(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.operationalReports.colDay7Rate')" min-width="110">
            <template #default="{ row }">{{ day7Rate(row) }}</template>
          </el-table-column>
        </el-table>
        <p v-else class="v2-reports__note">{{ t('admin.v2.operationalReports.noData') }}</p>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 运营报表（用户增长 / 内容趋势 / 交易分析 / 留存）。
 *
 * 数据来源：
 *  - 用户增长/内容趋势/交易分析：单次 GET /admin/stats/overview（近 N 天 series），
 *    服务端已下发 newSessionCount/newContentCount/newCommentCount/errand/secondhand 分项；
 *    窗口内没事实的日期由前端补 0（与运营概况页同口径）。
 *  - 留存：GET /admin/stats/retention（基于 device_session 反推 DAU 队列）。
 *
 * CSV 导出在前端从已加载 JSON 生成 Blob 下载，不另发请求；与现有订单导出的"前端拼装"
 * 模式一致，避免在后端再造一套 CSV 渲染。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  listPublicSecondhandCategories, statsOverview, statsRetention,
  type AdminRetentionReport,
} from '../../api/admin'
import { describeLoadFailure } from '../shared/errors'
import { deliveryModeText, formatRfc3339 } from '../shared/format'
import type { components } from '@api-schema'
import type { AdminStatsOverview } from '../../api/admin'
import { getSecondhandCampuses, type SecondhandCampus } from '../../api/secondhandCampuses'
import { verificationSession } from '../../api/session'

type Schemas = components['schemas']
type AdminDailySeriesPoint = Schemas['AdminDailySeriesPoint']
type EfficiencyTradeMode = NonNullable<Schemas['AdminSecondhandEfficiency']['tradeMode']>
type CompletionGroup = Schemas['AdminSecondhandCompletionGroup']

const { t, locale } = useI18n()

const days = ref<7 | 30>(30)
const activeTab = ref<'userGrowth' | 'content' | 'trade' | 'retention'>('userGrowth')
const busy = ref(false)
const overview = ref<AdminStatsOverview | null>(null)
const retention = ref<AdminRetentionReport | null>(null)
/** allSettled 的拒绝必须上屏：吞掉后页面把"接口挂了"显示成"暂无数据"，运营会当成没量。 */
const overviewError = ref('')
const retentionError = ref('')
const categoryOptions = ref<Schemas['CatalogList']['items']>([])
const draftCategory = ref<string>()
const draftTradeMode = ref<EfficiencyTradeMode>()
const draftCampusId = ref<string>()
const reportCampuses = ref<SecondhandCampus[]>([])
const campusLoading = ref(false)
const campusLoadError = ref('')
const efficiencyFilters = ref<{ category?: string; tradeMode?: EfficiencyTradeMode; campusId?: string }>({})
const filtersApplied = computed(() => Boolean(
  efficiencyFilters.value.category || efficiencyFilters.value.tradeMode || efficiencyFilters.value.campusId,
))
const tradeModes = computed(() => [
  { value: 'F2F', label: t('admin.v2.secondhandReview.tradeModeF2F') },
  { value: 'EXPRESS', label: t('admin.v2.secondhandReview.tradeModeExpress') },
  { value: 'EXPRESS_PAID', label: t('admin.v2.secondhandReview.tradeModeExpressPaid') },
])

const DAY_MS = 86_400_000

function windowFor(d: number): { from: string; to: string } {
  const now = new Date()
  return {
    from: new Date(now.getTime() - d * DAY_MS).toISOString(),
    to: now.toISOString(),
  }
}

const reportWindow = ref(windowFor(days.value))
const completionDeliveryMode = ref<CompletionGroup['deliveryMode'] | ''>('')
const completionPaymentChannel = ref<CompletionGroup['paymentChannel'] | ''>('')

async function reloadOverview(): Promise<void> {
  overviewError.value = ''
  const { category, tradeMode, campusId } = efficiencyFilters.value
  try {
    overview.value = await statsOverview({
      ...reportWindow.value,
      includeSecondhandEfficiency: true,
      includeSecondhandCompletions: true,
      ...(category ? { secondhandCategory: category } : {}),
      ...(tradeMode ? { secondhandTradeMode: tradeMode } : {}),
      ...(campusId ? { campusId } : {}),
    })
  } catch (error) {
    overview.value = null
    overviewError.value = describeLoadFailure(error)
  }
}

async function applyEfficiencyFilters(): Promise<void> {
  if (busy.value) return
  const category = draftCategory.value?.trim()
  if (category && Array.from(category).length > 32) {
    overviewError.value = t('admin.v2.operationalReports.efficiencyCategoryLimit')
    return
  }
  busy.value = true
  efficiencyFilters.value = { category: category || undefined, tradeMode: draftTradeMode.value || undefined,
    campusId: draftCampusId.value || undefined }
  try {
    await reloadOverview()
  } finally {
    busy.value = false
  }
}

async function reloadAll(): Promise<void> {
  if (busy.value) return
  busy.value = true
  retentionError.value = ''
  try {
    reportWindow.value = windowFor(days.value)
    const [, rt] = await Promise.allSettled([
      reloadOverview(),
      statsRetention(reportWindow.value),
    ])
    if (rt.status === 'fulfilled') {
      retention.value = rt.value
    } else {
      retention.value = null
      retentionError.value = describeLoadFailure(rt.reason)
    }
  } finally {
    busy.value = false
  }
}

async function loadReportCampuses(): Promise<void> {
  if (campusLoading.value) return
  const session = verificationSession()
  campusLoading.value = true
  campusLoadError.value = ''
  try {
    const result = await getSecondhandCampuses()
    if (session === verificationSession()) reportCampuses.value = result.campuses
  } catch (error) {
    if (session === verificationSession()) campusLoadError.value = describeLoadFailure(error)
  } finally {
    campusLoading.value = false
  }
}

function campusName(id: string): string {
  return reportCampuses.value.find(campus => campus.id === id)?.name ?? id
}

onMounted(() => {
  void reloadAll()
  void loadReportCampuses()
  void listPublicSecondhandCategories()
    .then(result => { categoryOptions.value = result.items })
    .catch(() => undefined)
})

// ── series 行（按日期升序，窗口补 0） ──────────────────────────
interface SeriesRow {
  date: string
  newSessionCount: number
  newContentCount: number
  newCommentCount: number
  errandOrderCount: number
  errandGmvAmountMinor: number
  secondhandOrderCount: number
  secondhandGmvAmountMinor: number
  secondhandGiftOrderCompletedCount: number | null
  secondhandOfflineSoldListingCount: number | null
}

const seriesRows = computed<SeriesRow[]>(() => {
  const points: AdminDailySeriesPoint[] = overview.value?.series ?? []
  if (points.length === 0) return []
  const byDate = new Map(points.map(p => [p.date, p]))
  const hasGiftCounts = points.some(p => typeof p.secondhandGiftOrderCompletedCount === 'number')
  const hasOfflineCounts = points.some(p => typeof p.secondhandOfflineSoldListingCount === 'number')
  const w = overview.value?.from && overview.value.generatedAt
    ? { from: overview.value.from, to: overview.value.generatedAt }
    : reportWindow.value
  const start = w.from.slice(0, 10)
  const end = new Date(Date.parse(w.to) - 1).toISOString().slice(0, 10)
  const out: SeriesRow[] = []
  const cur = new Date(`${start}T00:00:00Z`)
  const stop = new Date(`${end}T00:00:00Z`)
  while (cur <= stop) {
    const key = cur.toISOString().slice(0, 10)
    const p = byDate.get(key)
    out.push({
      date: key,
      newSessionCount: p?.newSessionCount ?? 0,
      newContentCount: p?.newContentCount ?? 0,
      newCommentCount: (p as AdminDailySeriesPoint & { newCommentCount?: number })?.newCommentCount ?? 0,
      errandOrderCount: (p as AdminDailySeriesPoint & { errandOrderCount?: number })?.errandOrderCount ?? 0,
      errandGmvAmountMinor: (p as AdminDailySeriesPoint & { errandGmvAmountMinor?: number })?.errandGmvAmountMinor ?? 0,
      secondhandOrderCount: (p as AdminDailySeriesPoint & { secondhandOrderCount?: number })?.secondhandOrderCount ?? 0,
      secondhandGmvAmountMinor: (p as AdminDailySeriesPoint & { secondhandGmvAmountMinor?: number })?.secondhandGmvAmountMinor ?? 0,
      secondhandGiftOrderCompletedCount: hasGiftCounts ? p?.secondhandGiftOrderCompletedCount ?? 0 : null,
      secondhandOfflineSoldListingCount: hasOfflineCounts ? p?.secondhandOfflineSoldListingCount ?? 0 : null,
    })
    cur.setUTCDate(cur.getUTCDate() + 1)
  }
  return out
})

// ── SVG 折线几何（viewBox 640x220） ─────────────────────────
const CHART_W = 640
const CHART_H = 220
const PAD_L = 16
const PAD_B = 26
const PAD_T = 14

interface Line {
  polyline: string
  points: ReadonlyArray<readonly [number, number]>
  stepX: number
  labels: string[]
}

function buildLine(values: number[], labels: string[]): Line {
  const max = Math.max(1, ...values)
  const innerW = CHART_W - PAD_L * 2
  const innerH = CHART_H - PAD_T - PAD_B
  const stepX = values.length > 1 ? innerW / (values.length - 1) : 0
  const pts = values.map((v, i) => {
    const x = PAD_L + i * stepX
    const y = PAD_T + innerH - (v / max) * innerH
    return [Number(x.toFixed(1)), Number(y.toFixed(1))] as const
  })
  return {
    polyline: pts.map(pt => `${pt[0]},${pt[1]}`).join(' '),
    points: pts,
    stepX,
    labels,
  }
}

const dateLabels = computed(() => seriesRows.value.map(r => r.date.slice(5)))

const userGrowthLine = computed<Line | null>(() => {
  if (seriesRows.value.length === 0) return null
  return buildLine(seriesRows.value.map(r => r.newSessionCount), dateLabels.value)
})

const contentLines = computed<{ posts: Line; comments: Line } | null>(() => {
  if (seriesRows.value.length === 0) return null
  return {
    posts: buildLine(seriesRows.value.map(r => r.newContentCount), dateLabels.value),
    comments: buildLine(seriesRows.value.map(r => r.newCommentCount), dateLabels.value),
  }
})

const errandLines = computed<{ count: Line; gmv: Line } | null>(() => {
  if (seriesRows.value.length === 0) return null
  return {
    count: buildLine(seriesRows.value.map(r => r.errandOrderCount), dateLabels.value),
    gmv: buildLine(seriesRows.value.map(r => r.errandGmvAmountMinor), dateLabels.value),
  }
})

const secondhandLines = computed<{ count: Line; gmv: Line } | null>(() => {
  if (seriesRows.value.length === 0) return null
  return {
    count: buildLine(seriesRows.value.map(r => r.secondhandOrderCount), dateLabels.value),
    gmv: buildLine(seriesRows.value.map(r => r.secondhandGmvAmountMinor), dateLabels.value),
  }
})

const secondhandActivity = computed(() => [
  { key: 'gift-completed-total', label: t('admin.v2.operationalReports.chartSecondhandGifts'),
    values: seriesRows.value.map(row => row.secondhandGiftOrderCompletedCount) },
  { key: 'offline-sold-total', label: t('admin.v2.operationalReports.chartSecondhandOfflineSold'),
    values: seriesRows.value.map(row => row.secondhandOfflineSoldListingCount) },
].map(({ key, label, values }) => {
  const counts = values.filter(value => value !== null)
  return {
    key, label,
    total: counts.length > 0 ? counts.reduce((a, b) => a + b, 0) : null,
    line: counts.length > 0 ? buildLine(counts, dateLabels.value) : null,
  }
}))

const secondhandEfficiency = computed(() => overview.value?.secondhandEfficiency)
const filteredEfficiency = computed(() => {
  const stats = secondhandEfficiency.value
  const { category, tradeMode, campusId } = efficiencyFilters.value
  return stats?.category === category && stats?.tradeMode === tradeMode
    && stats?.campusId === campusId ? stats : undefined
})
const sellThroughRate = computed(() => {
  const stats = filteredEfficiency.value
  if (!stats?.matureListingCount) return t('admin.v2.operationalReports.efficiencyNoSample')
  return new Intl.NumberFormat(locale.value, { style: 'percent', maximumFractionDigits: 1 })
    .format(stats.soldWithinSevenDaysCount / stats.matureListingCount)
})
const medianCompletion = computed(() => {
  const seconds = filteredEfficiency.value?.medianCompletionSeconds
  if (seconds === undefined) return t('admin.v2.operationalReports.efficiencyNoSample')
  const style = { style: 'unit', unitDisplay: 'short', maximumFractionDigits: 1 } as const
  if (seconds < 3600) {
    return new Intl.NumberFormat(locale.value, { ...style, unit: 'minute' }).format(seconds / 60)
  }
  return new Intl.NumberFormat(locale.value, { ...style, unit: 'hour' }).format(seconds / 3600)
})

const secondhandCompletions = computed(() => {
  const stats = overview.value?.secondhandCompletions
  return stats?.campusId === efficiencyFilters.value.campusId ? stats : undefined
})
const hasTestOrderCounts = computed(() =>
  secondhandCompletions.value?.groups.some(group => group.testOrderCount !== undefined) ?? false)
const completionDeliveryOptions: CompletionGroup['deliveryMode'][] =
  ['CAMPUS_PICKUP', 'IN_PERSON', 'ERRAND', 'EXPRESS', 'UNKNOWN']
const completionPaymentOptions: CompletionGroup['paymentChannel'][] =
  ['WECHAT', 'WECHAT_FALLBACK', 'TIANQUE', 'NO_PAYMENT', 'UNKNOWN']
const completionGroups = computed(() => (secondhandCompletions.value?.groups ?? []).filter(group =>
  (!completionDeliveryMode.value || group.deliveryMode === completionDeliveryMode.value)
  && (!completionPaymentChannel.value || group.paymentChannel === completionPaymentChannel.value)))

function completionDeliveryLabel(mode: CompletionGroup['deliveryMode']): string {
  return mode === 'UNKNOWN' ? t('admin.v2.operationalReports.completionsUnknown') : deliveryModeText(mode)
}

function completionPaymentLabel(channel: CompletionGroup['paymentChannel']): string {
  const labels: Record<CompletionGroup['paymentChannel'], string> = {
    WECHAT: t('admin.v2.operationalReports.completionsWechat'),
    WECHAT_FALLBACK: t('admin.v2.operationalReports.completionsWechatFallback'),
    TIANQUE: t('admin.v2.operationalReports.completionsTianque'),
    NO_PAYMENT: t('admin.v2.operationalReports.completionsNoPayment'),
    UNKNOWN: t('admin.v2.operationalReports.completionsUnknown'),
  }
  return labels[channel]
}

// ── 留存率 ─────────────────────────────────────────────────
function nextDayRate(row: { cohortSize: number; retainedNextDay: number }): string {
  if (!row.cohortSize) return '—'
  return `${((row.retainedNextDay / row.cohortSize) * 100).toFixed(1)}%`
}
function day7Rate(row: { cohortSize: number; retainedDay7: number | null }): string {
  if (row.retainedDay7 === null) return '—'
  if (!row.cohortSize) return '—'
  return `${((row.retainedDay7 / row.cohortSize) * 100).toFixed(1)}%`
}

// ── CSV 导出（前端 Blob 下载） ─────────────────────────────
function downloadCsv(filename: string, header: string[], rows: Array<Array<string | number>>): void {
  const esc = (v: string | number): string => {
    const s = String(v)
    return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
  }
  const lines = [header.map(esc).join(','), ...rows.map(r => r.map(esc).join(','))]
  // 加 BOM 让 Excel 正确识别 UTF-8
  const blob = new Blob([`﻿${lines.join('\n')}`], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

function exportUserGrowthCsv(): void {
  downloadCsv(`user-growth-${days.value}d.csv`,
    ['date', 'newSessionCount'],
    seriesRows.value.map(r => [r.date, r.newSessionCount]))
}
function exportContentCsv(): void {
  downloadCsv(`content-trend-${days.value}d.csv`,
    ['date', 'newContentCount', 'newCommentCount'],
    seriesRows.value.map(r => [r.date, r.newContentCount, r.newCommentCount]))
}
function exportTradeCsv(): void {
  downloadCsv(`trade-${days.value}d.csv`,
    ['date', 'errandOrderCount', 'errandGmvAmountMinor', 'secondhandOrderCount', 'secondhandGmvAmountMinor',
      'secondhandGiftOrderCompletedCount', 'secondhandOfflineSoldListingCount'],
    seriesRows.value.map(r => [r.date, r.errandOrderCount, r.errandGmvAmountMinor, r.secondhandOrderCount,
      r.secondhandGmvAmountMinor, r.secondhandGiftOrderCompletedCount ?? '', r.secondhandOfflineSoldListingCount ?? '']))
}
function exportCompletionsCsv(): void {
  const report = secondhandCompletions.value
  if (busy.value || !report || !completionGroups.value.length) return
  const from = overview.value?.from ?? reportWindow.value.from
  const campusId = report.campusId
  downloadCsv(`secondhand-completions-${days.value}d.csv`,
    ['from', 'asOf', 'deliveryMode', 'paymentChannel', 'paidOrderCount', 'giftOrderCount',
      'fullyRefundedOrderCount', 'testOrderCount', ...(campusId ? ['campusId'] : [])],
    completionGroups.value.map(group => [from, report.asOf, group.deliveryMode, group.paymentChannel,
      group.paidOrderCount, group.giftOrderCount, group.fullyRefundedOrderCount, group.testOrderCount ?? '',
      ...(campusId ? [campusId] : [])]))
}
function exportRetentionCsv(): void {
  // cohorts 缺失时导出空表头，不要让 .map 抛 TypeError
  const cohorts = retention.value?.cohorts
  if (!Array.isArray(cohorts) || cohorts.length === 0) return
  downloadCsv(`retention-${days.value}d.csv`,
    ['cohortDate', 'cohortSize', 'retainedNextDay', 'retainedDay7'],
    cohorts.map(c => [c.cohortDate, c.cohortSize, c.retainedNextDay, c.retainedDay7 ?? '']))
}
</script>

<style scoped>
.v2-reports {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-4);
}
.v2-reports__hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--feige-space-3);
  flex-wrap: wrap;
}
.v2-reports__title {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  color: var(--feige-text-primary);
}
.v2-reports__sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--feige-text-secondary);
}
.v2-reports__controls {
  display: flex;
  align-items: center;
  gap: var(--feige-space-2);
}
.v2-reports__alert { margin-bottom: var(--feige-space-2); }
.v2-reports__tabs { margin-top: var(--feige-space-2); }
.v2-reports__tab-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--feige-space-2);
  margin-bottom: var(--feige-space-2);
}
.v2-reports__note {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-reports__chart-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: var(--feige-space-3);
  border: 1px solid var(--feige-glass-border-subtle);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
}
.v2-reports__chart-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-primary);
}
.v2-reports__efficiency {
  margin-bottom: var(--feige-space-3);
}
.v2-reports__filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--feige-space-2);
}
.v2-reports__filters .el-select {
  width: min(100%, 230px);
}
.v2-reports__filters select {
  margin-inline-start: var(--feige-space-2);
  padding: var(--feige-space-1) var(--feige-space-2);
  color: var(--feige-text-primary);
  background: var(--feige-surface);
  border: 1px solid var(--feige-border-color);
  border-radius: var(--feige-radius-sm);
}
.v2-reports__completion-table {
  overflow-x: auto;
}
.v2-reports__completion-table table {
  width: 100%;
  border-collapse: collapse;
}
.v2-reports__completion-table th,
.v2-reports__completion-table td {
  padding: var(--feige-space-2);
  border-bottom: 1px solid var(--feige-border-color);
  text-align: start;
  white-space: nowrap;
}
.v2-reports__completion-table :is(th, td):nth-child(n + 3) {
  text-align: end;
  font-variant-numeric: tabular-nums;
}
.v2-reports__svg {
  width: 100%;
  height: 220px;
}
.v2-reports__line { stroke-width: 2; }
.v2-reports__line--primary { stroke: var(--feige-primary, #3b6fe0); }
.v2-reports__line--accent { stroke: var(--feige-info, #3b6fe0); }
.v2-reports__dot--primary { fill: var(--feige-primary, #3b6fe0); }
.v2-reports__axis {
  font-size: 9px;
  fill: var(--feige-text-secondary);
}
.v2-reports__legend {
  display: flex;
  gap: var(--feige-space-3);
  margin-top: 4px;
}
.v2-reports__legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-reports__swatch {
  display: inline-block;
  width: 14px;
  height: 3px;
  border-radius: 2px;
}
.v2-reports__swatch--primary { background: var(--feige-primary, #3b6fe0); }
.v2-reports__swatch--accent { background: var(--feige-info, #3b6fe0); }
.v2-reports__grid-2 {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: var(--feige-space-3);
}
.v2-reports__table { width: 100%; }
html.dark .v2-reports__chart-card {
  background: var(--feige-surface-2);
  border-color: var(--feige-border-color);
}
</style>
