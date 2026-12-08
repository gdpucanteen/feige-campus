<template>
  <div class="v2-dashboard">
    <!-- 常规视图：包在 v-if 内，大屏模式下整体替换为深色块 -->
    <template v-if="!screenMode">
    <el-card>
      <template #header>
        <div class="v2-dashboard__bar">
          <span class="v2-dashboard__title">{{ t('admin.v2.dashboard.title') }}</span>
          <el-radio-group
            v-model="rangeKey"
            class="v2-dashboard__presets"
            :disabled="busy"
            @change="onPresetChange"
          >
            <el-radio-button
              v-for="preset in RANGE_PRESETS"
              :key="preset.key"
              :value="preset.key"
            >
              {{ preset.label }}
            </el-radio-button>
          </el-radio-group>
          <el-date-picker
            v-model="customRange"
            type="daterange"
            class="v2-dashboard__custom"
            value-format="YYYY-MM-DD"
            :range-separator="t('admin.v2.dashboard.rangeSeparator')"
            :start-placeholder="t('admin.v2.dashboard.startPlaceholder')"
            :end-placeholder="t('admin.v2.dashboard.endPlaceholder')"
            :clearable="true"
            :disabled="busy"
            :disabled-date="disabledDate"
            @change="onCustomRangeChange"
          />
          <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button @click="enterScreen">
            {{ t('admin.v2.dashboard.screenMode') }}
          </el-button>
        </div>
      </template>

      <!-- §33：topN 已从契约与控制器删除（它从未参与查询）；本页只传显式 from/to，不再挂空提示 -->

      <!-- 首次加载无数据时才显示占位；已有数据时换窗/刷新用 v-loading 遮罩，避免整页内容消失造成布局跳动 -->
      <div v-if="phase === 'loading' && !overview" class="v2-dashboard__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error' && !overview" class="v2-dashboard__phase v2-dashboard__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>

      <div v-else-if="overview" v-loading="phase === 'loading'" class="v2-dashboard__content">
        <el-descriptions :column="3" border class="v2-dashboard__meta">
          <el-descriptions-item :label="t('admin.v2.common.colTenant')">{{ overview.tenantId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelGeneratedAt')">{{ formatRfc3339(overview.generatedAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelScope')">
            <el-tag :type="overview.scope === 'PLATFORM' ? 'warning' : 'info'">{{ scopeText(overview.scope) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.labelRangeDays')">
            {{ t('admin.v2.dashboard.rangeDaysNote', { n: overview.rangeDays }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.statWindow')">{{ windowCaption }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.dashboard.seriesBucket')">{{ t('admin.v2.dashboard.seriesBucketValue') }}</el-descriptions-item>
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

        <h3 class="v2-dashboard__section">{{ t('admin.v2.dashboard.derivedTitle') }}</h3>
        <div class="v2-dashboard__cards v2-dashboard__cards--derived">
          <div
            v-for="item in DERIVED_CARDS"
            :key="item.key"
            class="v2-dashboard__card v2-dashboard__card--derived"
          >
            <span class="v2-dashboard__card-label">{{ item.label }}</span>
            <span class="v2-dashboard__card-value">{{ derivedValues[item.key] }}</span>
            <span class="v2-dashboard__card-hint">{{ item.hint }}</span>
          </div>
        </div>

        <h3 class="v2-dashboard__section">{{ t('admin.v2.dashboard.trendTitle') }}</h3>
        <el-alert
          v-if="seriesAllZero"
          class="v2-dashboard__alert"
          type="info"
          :closable="false"
          :title="t('admin.v2.dashboard.seriesAllZero')"
        />
        <div class="v2-dashboard__charts">
          <div class="v2-dashboard__chart-box">
            <span class="v2-dashboard__chart-title">{{ t('admin.v2.dashboard.trendChartTitle') }}</span>
            <div
              ref="trendChartEl"
              class="v2-dashboard__chart"
            />
          </div>
          <div class="v2-dashboard__chart-box">
            <span class="v2-dashboard__chart-title">{{ t('admin.v2.dashboard.orderChartTitle') }}</span>
            <div
              ref="orderChartEl"
              class="v2-dashboard__chart"
            />
          </div>
        </div>

        <h3 class="v2-dashboard__section">{{ t('admin.v2.dashboard.queuesTitle') }}</h3>
        <div class="v2-dashboard__queues">
          <button
            v-for="queue in QUEUE_CARDS"
            :key="queue.key"
            type="button"
            class="v2-dashboard__queue"
            @click="go(queue.path)"
          >
            <span class="v2-dashboard__queue-value">{{ queueText(queue) }}</span>
            <span class="v2-dashboard__queue-label">{{ queue.label }}</span>
            <span
              v-if="queue.note"
              class="v2-dashboard__queue-note"
            >{{ queue.note }}</span>
            <span class="v2-dashboard__queue-path">{{ t('admin.v2.dashboard.goto', { path: queue.path }) }}</span>
          </button>
        </div>
        <div class="v2-dashboard__backlog">
          <div
            ref="queueChartEl"
            class="v2-dashboard__chart v2-dashboard__chart--backlog"
          />
        </div>
        <p class="v2-dashboard__footnote">
          {{ t('admin.v2.dashboard.queuesFootnote', { notIssued: t('admin.v2.common.notIssued') }) }}
        </p>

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
      </div>
    </el-card>

    <el-card class="v2-dashboard__matrix-card">
      <template #header>
        <span class="v2-dashboard__title">{{ t('admin.v2.dashboard.matrixTitle') }}</span>
      </template>
      <el-table :data="[...COVERAGE_MATRIX]" class="v2-dashboard__table">
        <el-table-column prop="domain" :label="t('admin.v2.dashboard.colDomain')" min-width="150" />
        <el-table-column prop="backend" :label="t('admin.v2.dashboard.colBackend')" min-width="280" />
        <el-table-column prop="page" :label="t('admin.v2.dashboard.colPage')" min-width="200" />
        <el-table-column prop="audit" :label="t('admin.v2.dashboard.colAudit')" min-width="260" />
        <el-table-column :label="t('admin.v2.dashboard.colCoverage')" width="110">
          <template #default="{ row }">
            <el-tag :type="coverageTag(asCoverage(row).state)">{{ coverageStateText(asCoverage(row).state) }}</el-tag>
          </template>
        </el-table-column>
      </el-table>
      <p class="v2-dashboard__footnote">
        {{ t('admin.v2.dashboard.matrixFootnote') }}
      </p>
    </el-card>
    </template>

    <!-- 大屏模式：深色 DataV 风，整页替换；不新增路由，不依赖 html.dark -->
    <template v-else-if="overview">
      <div class="v2-dashboard__screen">
        <div class="v2-dashboard__screen-header">
          <span class="v2-dashboard__screen-title">{{ t('admin.v2.dashboard.screenTitle') }}</span>
          <span class="v2-dashboard__screen-window">{{ windowCaption }}</span>
          <span class="v2-dashboard__screen-clock">{{ clockText }}</span>
          <span
            class="v2-dashboard__screen-freshness"
            :class="{ 'is-failed': refreshFailed }"
          >{{ freshnessText }}</span>
          <el-button size="small" @click="exitScreen">{{ t('admin.v2.dashboard.exitScreen') }}</el-button>
        </div>

        <div class="v2-dashboard__screen-kpis">
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.cardGmv') }}</span>
            <span class="v2-dashboard__screen-kpi-value">
              {{ totals?.gmvAmountMinor === undefined ? '—' : formatMoneyMinor(totals.gmvAmountMinor, totals.currency) }}
            </span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.cardOrders') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ totals?.orderCount ?? '—' }}</span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.cardActiveUsers') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ totals?.activeUserCount ?? '—' }}</span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.kpiSecondhandOrders') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ windowSecondhandTotal }}</span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.kpiGiftClaims') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ windowGiftTotal }}</span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.kpiGiftCompleted') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ windowGiftCompletedTotal }}</span>
          </div>
          <div class="v2-dashboard__screen-kpi">
            <span class="v2-dashboard__screen-kpi-label">{{ t('admin.v2.dashboard.kpiErrandOrders') }}</span>
            <span class="v2-dashboard__screen-kpi-value">{{ windowErrandTotal }}</span>
          </div>
        </div>

        <div class="v2-dashboard__screen-main">
          <div class="v2-dashboard__screen-panel v2-dashboard__screen-panel--main">
            <span class="v2-dashboard__screen-panel-title">{{ t('admin.v2.dashboard.screenTrendOrderTitle') }}</span>
            <div ref="screenOrderChartEl" class="v2-dashboard__screen-chart" />
          </div>
          <div class="v2-dashboard__screen-side">
            <div class="v2-dashboard__screen-panel">
              <span class="v2-dashboard__screen-panel-title">{{ t('admin.v2.dashboard.screenTrendActiveTitle') }}</span>
              <div ref="screenActiveChartEl" class="v2-dashboard__screen-chart v2-dashboard__screen-chart--small" />
            </div>
            <div class="v2-dashboard__screen-panel">
              <span class="v2-dashboard__screen-panel-title">{{ t('admin.v2.dashboard.screenBacklogTitle') }}</span>
              <div ref="screenQueueChartEl" class="v2-dashboard__screen-chart v2-dashboard__screen-chart--small" />
            </div>
          </div>
        </div>

        <div class="v2-dashboard__screen-alerts">
          <div class="v2-dashboard__screen-alert v2-dashboard__screen-alert--danger">
            <span class="v2-dashboard__screen-alert-label">{{ t('admin.v2.dashboard.screenSlaAlert') }}</span>
            <span class="v2-dashboard__screen-alert-value">{{ overview.queues?.overdueContentCount ?? '—' }}</span>
          </div>
          <div class="v2-dashboard__screen-alert">
            <span class="v2-dashboard__screen-alert-label">{{ t('admin.v2.dashboard.screenBacklogTotal') }}</span>
            <span class="v2-dashboard__screen-alert-value">{{ derivedValues.backlog }}</span>
          </div>
          <div class="v2-dashboard__screen-alert">
            <span class="v2-dashboard__screen-alert-label">{{ t('admin.v2.dashboard.queueOpenFeedback') }}</span>
            <span class="v2-dashboard__screen-alert-value">{{ overview.queues?.openFeedbackCount ?? '—' }}</span>
          </div>
          <div class="v2-dashboard__screen-alert v2-dashboard__screen-alert--gap">
            <span class="v2-dashboard__screen-alert-label">{{ t('admin.v2.dashboard.screenRiderGap') }}</span>
            <span class="v2-dashboard__screen-alert-value">—</span>
          </div>
          <div class="v2-dashboard__screen-alert v2-dashboard__screen-alert--gap">
            <span class="v2-dashboard__screen-alert-label">{{ t('admin.v2.dashboard.screenErrorGap') }}</span>
            <span class="v2-dashboard__screen-alert-value">—</span>
          </div>
        </div>
      </div>
    </template>

    <!-- 大屏首次进入、数据未到时的轻量占位；加载失败也给退出大屏的出口，不留整页空白死胡同 -->
    <div v-else-if="screenMode" class="v2-dashboard__phase">
      <template v-if="phase === 'error'">
        <p class="v2-dashboard__phase--error">{{ errorText }}</p>
        <el-button @click="exitScreen">{{ t('admin.v2.dashboard.exitScreen') }}</el-button>
      </template>
      <template v-else>{{ t('admin.v2.common.loading') }}</template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 数据看板（GET /api/v2/admin/stats/overview）。
 *
 * 服务端事实（shared/capability.ts 在册条目 + V2AdminReadController#statsOverview）：
 *  - 时间窗：显式 `from`/`to` 优先，服务端据此折算回声 `rangeDays`；本页的
 *    今天/昨天/近7天/近30天/自定义选择器全部落到这两个参数（含头不含尾的本地自然日边界），
 *    不再传 rangeDays，也不在浏览器里换算指标。
 *  - 该路由只回本校口径：`tenants` 恒一行、`truncated` 恒 false；有什么渲染什么，不补造服务端没给的数。
 *  - `topN` 已在 §33 从契约与控制器删除：它从未参与查询，页面也不再保留一条“传了也没用”的说明。
 *  - `queues` 是六个待办队列的存量计数（不看时间窗）；`series` 按天序列是 **UTC 日界**，
 *    该日没发生的事实的日期由前端补零（契约注明）。
 *  - 金额一律 `*Minor` 整数：图表数据保持 minor 整数，只有展示格式化（轴标签/悬浮框）
 *    走 shared/format 的整数运算换算成元，禁止把浮点结果再写回数据。
 */
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
// 按需引入 echarts：数据看板只用 line/bar + grid/tooltip/legend + SVG 渲染器。
// 全量 `import 'echarts'` 会打进约 1.1MB（gzip 370KB）的独立 chunk，按需注册后大幅瘦身。
import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import {
  AxisPointerComponent,
  GridComponent,
  LegendComponent,
  TooltipComponent,
} from 'echarts/components'
import { SVGRenderer } from 'echarts/renderers'
import type { EChartsCoreOption } from 'echarts/core'

echarts.use([
  BarChart,
  LineChart,
  PieChart,
  GridComponent,
  LegendComponent,
  TooltipComponent,
  AxisPointerComponent,
  SVGRenderer,
])
import { statsOverview, type AdminStatsOverview } from '../../api/admin'
import { useAppStore } from '@/stores'
import type { components } from '@api-schema'
import { describeLoadFailure } from '../shared/errors'
import { formatMoneyMinor, formatRfc3339 } from '../shared/format'

type Schemas = components['schemas']
type StatMetrics = Schemas['StatMetrics']
type TenantStat = Schemas['TenantStat']
type SeriesPoint = NonNullable<AdminStatsOverview['series']>[number]
type QueuesOverview = NonNullable<AdminStatsOverview['queues']>

type Phase = 'loading' | 'error' | 'success'

const { t } = useI18n()
const router = useRouter()
const appStore = useAppStore()

/** 服务端 requireWindow：窗口上限 366 天，超出是 VALIDATION_FAILED——选择器在这里就拦住，不放行到 400。 */
const MAX_RANGE_DAYS = 366
const DAY_MS = 86_400_000

// ── 统计窗：预设 + 自定义，全部折算成本地自然日边界（含头不含尾）的 RFC3339 ──

type RangeKey = 'today' | 'yesterday' | 'last7' | 'last30' | 'custom'

const RANGE_PRESETS: ReadonlyArray<{ key: RangeKey; label: string }> = [
  { key: 'today', label: t('admin.v2.dashboard.presetToday') },
  { key: 'yesterday', label: t('admin.v2.dashboard.presetYesterday') },
  { key: 'last7', label: t('admin.v2.dashboard.presetLast7') },
  { key: 'last30', label: t('admin.v2.dashboard.presetLast30') },
]

const rangeKey = ref<RangeKey>('last7')
/** value-format="YYYY-MM-DD" 后 v-model 是日期字符串对；null = 未选或已清空。 */
const customRange = ref<[string, string] | null>(null)

function startOfDay(date: Date): Date {
  const day = new Date(date)
  day.setHours(0, 0, 0, 0)
  return day
}

function addDays(date: Date, days: number): Date {
  return new Date(date.getTime() + days * DAY_MS)
}

/** 契约 DateTimeRfc3339 必须带时区偏移：把本地墙钟 + 本机偏移写全，不做浏览器替管理员猜的隐式 UTC。 */
function toRfc3339(date: Date): string {
  const pad = (value: number): string => String(value).padStart(2, '0')
  const offsetMinutes = -date.getTimezoneOffset()
  const sign = offsetMinutes >= 0 ? '+' : '-'
  const abs = Math.abs(offsetMinutes)
  const offset = `${sign}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + `T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}${offset}`
}

/** 当前统计窗（含头不含尾）：预设取本地自然日，自定义取选择器的 [起始 00:00, 结束次日 00:00)。 */
const activeWindow = computed<{ from: string; to: string } | null>(() => {
  const today = startOfDay(new Date())
  let start: Date
  let endExclusive: Date
  if (rangeKey.value === 'today') {
    start = today
    endExclusive = addDays(today, 1)
  } else if (rangeKey.value === 'yesterday') {
    start = addDays(today, -1)
    endExclusive = today
  } else if (rangeKey.value === 'last30') {
    start = addDays(today, -29)
    endExclusive = addDays(today, 1)
  } else if (rangeKey.value === 'last7') {
    start = addDays(today, -6)
    endExclusive = addDays(today, 1)
  } else {
    const range = customRange.value
    if (!range || !range[0] || !range[1]) return null
    start = startOfDay(new Date(`${range[0]}T00:00:00`))
    endExclusive = addDays(startOfDay(new Date(`${range[1]}T00:00:00`)), 1)
  }
  return { from: toRfc3339(start), to: toRfc3339(endExclusive) }
})

const windowCaption = computed(() => {
  const win = activeWindow.value
  if (!win) return '—'
  return t('admin.v2.dashboard.windowCaption', { from: formatRfc3339(win.from), to: formatRfc3339(win.to) })
})

/** 自定义窗只许往回翻：未来没有事实可统计；回溯超过服务端上限的日子直接禁选，免得放行一个 400。 */
function disabledDate(date: Date): boolean {
  const today = startOfDay(new Date()).getTime()
  const day = startOfDay(date).getTime()
  if (day > today) return true
  return (today - day) / DAY_MS > MAX_RANGE_DAYS - 1
}

// ── 加载状态 ──

const phase = ref<Phase>('loading')
const errorText = ref('')
const overview = ref<AdminStatsOverview | null>(null)

const busy = computed(() => phase.value === 'loading')
const totals = computed<StatMetrics | undefined>(() => overview.value?.totals)
const currency = computed(() => overview.value?.totals.currency ?? 'CNY')

/**
 * 经营效率派生指标：不新拉接口，全部由 totals/queues 已有字段前端推导。
 * 客单价=GMV/订单数；退款率=退款额/GMV；待办积压=五个互斥队列之和（overdueContent 是
 * pendingContent 的子集，不计入避免重复计数）。任一缺数据该格显示「—」，不补造。
 */
const DERIVED_CARDS = [
  { key: 'avgOrder', label: t('admin.v2.dashboard.derivedAvgOrder'), hint: t('admin.v2.dashboard.derivedAvgOrderHint') },
  { key: 'refundRate', label: t('admin.v2.dashboard.derivedRefundRate'), hint: t('admin.v2.dashboard.derivedRefundRateHint') },
  { key: 'backlog', label: t('admin.v2.dashboard.derivedBacklog'), hint: t('admin.v2.dashboard.derivedBacklogHint') },
] as const

const derivedValues = computed<Record<(typeof DERIVED_CARDS)[number]['key'], string>>(() => {
  const m = totals.value
  if (!m) return { avgOrder: '—', refundRate: '—', backlog: '—' }
  const orders = m.orderCount ?? 0
  const gmv = m.gmvAmountMinor
  const refund = m.refundAmountMinor
  const avgOrder = orders > 0 && gmv !== undefined
    ? formatMoneyMinor(Math.round(gmv / orders), m.currency)
    : '—'
  const refundRate = gmv !== undefined && gmv > 0 && refund !== undefined
    ? `${((refund / gmv) * 100).toFixed(1)}%`
    : '—'
  const q = overview.value?.queues
  const backlog = q
    ? String([
        q.pendingContentCount, q.pendingReportCount, q.pendingVerificationCount,
        q.pendingSecondhandReviewCount, q.openFeedbackCount, q.pendingApprovalCount,
      ].reduce((sum, v) => sum + (v ?? 0), 0))
    : '—'
  return { avgOrder, refundRate, backlog }
})

async function reload(): Promise<void> {
  const win = activeWindow.value
  if (!win) return
  phase.value = 'loading'
  errorText.value = ''
  try {
    // 只传显式 from/to：topN 刻意不传（登记表在册，服务端不消费）；rangeDays 让服务端自己折算回声。
    overview.value = await statsOverview({ from: win.from, to: win.to })
    phase.value = 'success'
  } catch (cause) {
    overview.value = null
    errorText.value = describeLoadFailure(cause)
    phase.value = 'error'
  }
}

function onPresetChange(): void {
  void reload()
}

/** daterange 的 change 在完整选完一段（或清空）时触发；清空回落到默认近7天（与 overview 同口径），
 *  否则 rangeKey 卡死在 'custom' 而 activeWindow 变 null，reload 直接 return，整页静默失效。 */
function onCustomRangeChange(value: unknown): void {
  if (!Array.isArray(value) || value.length !== 2 || !value[0] || !value[1]) {
    rangeKey.value = 'last7'
    void reload()
    return
  }
  customRange.value = [String(value[0]), String(value[1])]
  rangeKey.value = 'custom'
  void reload()
}

// ── KPI：totals 七项，缺就是缺（无事实源不下发），显示「未下发」 ──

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
  // 第 8 张卡：`totals.onlineRiderCount` 一直在响应里但页面没用，7 张卡在 4 列网格上会留一个整轨空位
  // （1440 下右侧空约 275px，看着像漏了一块）。补上第 8 张正好 4×2 满铺。
  { key: 'onlineRiders', label: 'admin.v2.dashboard.cardOnlineRiders', text: (m) => countText(m?.onlineRiderCount) },
]

/** 分校表的指标列：与卡片同一组事实，换成列呈现（多校口径落地后本表自动长出多行）。
 *  金额两列与在线骑手数不进分校表：分校口径里这两项尚未按校拆分（进了就是每校一个「—」）。 */
const TENANT_COLUMNS = TOTAL_CARDS.filter(
  (card) => card.key !== 'gmv' && card.key !== 'refund' && card.key !== 'onlineRiders',
)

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

// ── 每日趋势：UTC 日界补零 + echarts 双图 ──

const trendChartEl = ref<HTMLDivElement | null>(null)
const orderChartEl = ref<HTMLDivElement | null>(null)
const queueChartEl = ref<HTMLDivElement | null>(null)
let trendChart: echarts.ECharts | null = null
let orderChart: echarts.ECharts | null = null
let queueChart: echarts.ECharts | null = null

// ── 大屏模式（DataV 风）：不新增路由，screenMode 控制 v-if 切换 ──
const screenMode = ref(false)
const clockText = ref('')
const refreshFailed = ref(false)
const screenOrderChartEl = ref<HTMLDivElement | null>(null)
const screenActiveChartEl = ref<HTMLDivElement | null>(null)
const screenQueueChartEl = ref<HTMLDivElement | null>(null)
let screenOrderChart: echarts.ECharts | null = null
let screenActiveChart: echarts.ECharts | null = null
let screenQueueChart: echarts.ECharts | null = null

/** 大屏轮询：45s（落在 30~60s 区间），后台标签页暂停，切回立即刷一次。 */
const POLL_INTERVAL_MS = 45_000
let pollTimer: ReturnType<typeof setInterval> | null = null
let clockTimer: ReturnType<typeof setInterval> | null = null

/** 窗口内跑腿/二手订单合计：series 扩展格是可选，缺省按 0；不新拉接口。 */
const windowSecondhandTotal = computed(() => seriesPoints.value.reduce(
  (sum, point) => sum + (point.secondhandOrderCount ?? 0), 0))
const windowGiftTotal = computed(() => seriesPoints.value.reduce(
  (sum, point) => sum + (point.secondhandGiftOrderCount ?? 0), 0))
const windowGiftCompletedTotal = computed(() => seriesPoints.value.reduce(
  (sum, point) => sum + (point.secondhandGiftOrderCompletedCount ?? 0), 0))
const windowErrandTotal = computed(() => seriesPoints.value.reduce(
  (sum, point) => sum + (point.errandOrderCount ?? 0), 0))

const freshnessText = computed(() => {
  const raw = overview.value?.generatedAt
  if (!raw) return '—'
  const time = formatRfc3339(raw)
  return refreshFailed.value
    ? t('admin.v2.dashboard.refreshFailed', { time })
    : t('admin.v2.dashboard.dataFreshness', { time })
})

/**
 * 契约注明：series 按天序列是 UTC 日界，「没发生事实的日期由前端补零」。
 * 这里按窗口覆盖到的 UTC 自然日补全序列；缺日补全零，绝不把"没这个点"画成断线。
 */
const seriesPoints = computed<SeriesPoint[]>(() => {
  const raw = overview.value?.series ?? []
  const win = activeWindow.value
  if (!win) return raw
  const byDate = new Map(raw.map((point) => [point.date, point]))
  const toMs = Date.parse(win.to)
  // 对齐到 from 所在 UTC 自然日的零点，按恒定 86400000ms 步进（UTC 无夏令时）。
  let cursor = Math.floor(Date.parse(win.from) / DAY_MS) * DAY_MS
  const filled: SeriesPoint[] = []
  // 窗口本身受 366 天上限约束；这个硬上限只是防脏数据下的死循环护栏。
  while (cursor < toMs && filled.length <= MAX_RANGE_DAYS + 1) {
    const key = new Date(cursor).toISOString().slice(0, 10)
    const point = byDate.get(key)
    filled.push(point ?? {
      date: key, newContentCount: 0, newVerificationCount: 0,
      newSessionCount: 0, orderCount: 0, gmvAmountMinor: 0,
      // 补零日也是"该日 GMV=0（本租户币种）"这条事实，币种跟 totals 同源，不在这里另立口径。
      currency: currency.value,
    })
    cursor += DAY_MS
  }
  return filled
})

const seriesAllZero = computed(() => seriesPoints.value.every((point) =>
  point.newContentCount === 0 && point.newVerificationCount === 0 && point.newSessionCount === 0
    && point.orderCount === 0 && point.gmvAmountMinor === 0
    && (point.secondhandGiftOrderCount ?? 0) === 0
    && (point.secondhandGiftOrderCompletedCount ?? 0) === 0))

/** 复用既有实例；error→success 之间容器会被 v-if 重建，绑在旧 DOM 上的实例必须换掉。 */
function ensureChart(el: HTMLElement, existing: echarts.ECharts | null): echarts.ECharts {
  if (existing && !existing.isDisposed() && existing.getDom() === el) return existing
  existing?.dispose()
  // SVG 渲染器：不依赖 canvas 2d 上下文（无 GPU/jsdom 环境同样可渲染）
  return echarts.init(el, undefined, { renderer: 'svg' })
}

/**
 * 图表主题：ECharts 不读 CSS 变量，自己带一套默认蓝绿，
 * 和后台的纯黑白主色放同一屏就是两套配色。这里每次渲染从令牌取色，
 * 暗色切换后由下列 watch 重渲染，保证坐标轴文字不会在黑底上消失。
 */
function tokenColor(name: string, fallback: string): string {
  if (typeof window === 'undefined') return fallback
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim()
  return value === '' ? fallback : value
}

function chartChrome() {
  return {
    axis: tokenColor('--feige-text-secondary', '#5a6e8a'),
    split: tokenColor('--feige-divider-color', '#e6eef9'),
    surface: tokenColor('--feige-surface', '#ffffff'),
    border: tokenColor('--feige-border-color', '#d9e4f2'),
    text: tokenColor('--feige-text-regular', '#334761'),
  }
}

function chartPalette(): string[] {
  return [
    tokenColor('--feige-chart-1', '#3b6fe0'),
    tokenColor('--feige-chart-2', '#8db2f2'),
    tokenColor('--feige-chart-3', '#1f8f68'),
    tokenColor('--feige-chart-4', '#c2413b'),
    tokenColor('--feige-chart-5', '#b7791f'),
  ]
}

/**
 * GMV 轴标签：minor 整数统一走 shared/format 的 formatMoneyMinor（整数运算、跟随当前币种）
 * 后剥掉货币符号——轴 name 已注明「元」，页面里不再裸做 /100 浮点换算。
 * 符号剥离按 formatMoneyMinor 的拼装规则反向移除一次（CNY 前缀 ¥，其余币种前缀 `XXX `）。
 */
function minorToAxisLabel(value: number): string {
  const code = currency.value
  const symbol = code === 'CNY' ? '¥' : `${code} `
  return formatMoneyMinor(value, code).replace(symbol, '')
}

const CHART_FONT = "'PingFang SC', 'HarmonyOS Sans SC', 'Microsoft YaHei', sans-serif"

function renderTrendChart(): void {
  const el = trendChartEl.value
  if (!el) return
  trendChart = ensureChart(el, trendChart)
  const points = seriesPoints.value
  const chrome = chartChrome()
  const option: EChartsCoreOption = {
    color: chartPalette(),
    textStyle: { fontFamily: CHART_FONT, color: chrome.text, fontSize: 12 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: chrome.surface,
      borderColor: chrome.border,
      borderWidth: 1,
      padding: [8, 10],
      textStyle: { color: chrome.text, fontSize: 12, fontFamily: CHART_FONT },
      extraCssText: 'border-radius:8px;',
      axisPointer: { type: 'line', lineStyle: { color: chrome.border, width: 1 } },
    },
    legend: {
      data: [t('admin.v2.dashboard.chartNewContent'), t('admin.v2.dashboard.chartNewVerification'), t('admin.v2.dashboard.chartNewSession')],
      bottom: 0,
      itemWidth: 12,
      itemHeight: 8,
      itemGap: 18,
      icon: 'roundRect',
      textStyle: { color: chrome.axis, fontSize: 12, fontFamily: CHART_FONT },
    },
    grid: { left: 8, right: 16, top: 16, bottom: 44, containLabel: true },
    xAxis: {
      type: 'category',
      data: points.map((point) => point.date),
      axisTick: { show: false },
      axisLine: { lineStyle: { color: chrome.border } },
      axisLabel: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, hideOverlap: true },
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT },
      splitLine: { lineStyle: { color: chrome.split, type: 'dashed' } },
    },
    series: [
      { name: t('admin.v2.dashboard.chartNewContent'), type: 'line', smooth: true, symbol: 'circle', showSymbol: points.length <= 32, symbolSize: 5, itemStyle: { color: chartPalette()[0] }, lineStyle: { width: 2, type: 'solid', color: chartPalette()[0] }, data: points.map((point) => point.newContentCount) },
      { name: t('admin.v2.dashboard.chartNewVerification'), type: 'line', smooth: true, symbol: 'rect', showSymbol: points.length <= 32, symbolSize: 5, itemStyle: { color: chartPalette()[0] }, lineStyle: { width: 2, type: 'dashed', color: chartPalette()[0] }, data: points.map((point) => point.newVerificationCount) },
      { name: t('admin.v2.dashboard.chartNewSession'), type: 'line', smooth: true, symbol: 'triangle', showSymbol: points.length <= 32, symbolSize: 6, itemStyle: { color: chartPalette()[0] }, lineStyle: { width: 2, type: 'dotted', color: chartPalette()[0] }, data: points.map((point) => point.newSessionCount) },
    ],
  }
  trendChart.setOption(option, true)
}

function renderOrderChart(): void {
  const el = orderChartEl.value
  if (!el) return
  orderChart = ensureChart(el, orderChart)
  const points = seriesPoints.value
  const chrome = chartChrome()
  const option: EChartsCoreOption = {
    color: chartPalette(),
    textStyle: { fontFamily: CHART_FONT, color: chrome.text, fontSize: 12 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: chrome.surface,
      borderColor: chrome.border,
      borderWidth: 1,
      padding: [8, 10],
      textStyle: { color: chrome.text, fontSize: 12, fontFamily: CHART_FONT },
      extraCssText: 'border-radius:8px;',
      axisPointer: { type: 'line', lineStyle: { color: chrome.border } },
    },
    legend: {
      data: [t('admin.v2.dashboard.chartOrderCount'), t('admin.v2.dashboard.chartOrderGmv')],
      bottom: 0,
      itemWidth: 12,
      itemHeight: 8,
      itemGap: 18,
      icon: 'roundRect',
      textStyle: { color: chrome.axis, fontSize: 12, fontFamily: CHART_FONT },
    },
    grid: { left: 8, right: 8, top: 28, bottom: 44, containLabel: true },
    xAxis: {
      type: 'category',
      data: points.map((point) => point.date),
      axisTick: { show: false },
      axisLine: { lineStyle: { color: chrome.border } },
      axisLabel: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, hideOverlap: true },
    },
    yAxis: [
      {
        type: 'value',
        name: t('admin.v2.dashboard.chartOrderCount'),
        minInterval: 1,
        nameTextStyle: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, padding: [0, 0, 6, 0] },
        axisLine: { show: false },
        axisTick: { show: false },
        axisLabel: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT },
        splitLine: { lineStyle: { color: chrome.split, type: 'dashed' } },
      },
      {
        type: 'value',
        name: t('admin.v2.dashboard.chartOrderGmvAxis'),
        splitLine: { show: false },
        nameTextStyle: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, padding: [0, 0, 6, 0] },
        axisLine: { show: false },
        axisTick: { show: false },
        // 数据保持 minor 整数，只有轴标签经 minorToAxisLabel 做一次整数运算展示换算
        axisLabel: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, formatter: minorToAxisLabel },
      },
    ],
    series: [
      {
        name: t('admin.v2.dashboard.chartOrderCount'),
        type: 'bar',
        yAxisIndex: 0,
        barMaxWidth: 22,
        itemStyle: { color: chartPalette()[0], borderColor: chartPalette()[0], borderWidth: 1, borderRadius: [4, 4, 0, 0] },
        data: points.map((point) => point.orderCount),
      },
      {
        name: t('admin.v2.dashboard.chartOrderGmv'),
        type: 'line',
        smooth: true,
        symbol: 'diamond',
        yAxisIndex: 1,
        showSymbol: points.length <= 32,
        symbolSize: 6,
        itemStyle: { color: chartPalette()[0] },
        lineStyle: { width: 2, type: 'dashed', color: chartPalette()[0] },
        data: points.map((point) => point.gmvAmountMinor),
        // 只有成交额这条线按金额格式化（minor → 元，整数运算）；订单数走默认计数展示
        tooltip: { valueFormatter: (value: unknown) => (typeof value === 'number' ? formatMoneyMinor(value, currency.value) : String(value ?? '—')) },
      },
    ],
  }
  orderChart.setOption(option, true)
}

/**
 * 待办积压分布（环形图）：只用五个互斥队列；overdueContent 是 pendingContent 的子集，
 * 不进图避免重复计数。全为 0 时不渲染（没有积压事实），容器留空即可。
 */
function renderQueueChart(): void {
  if (!queueChartEl.value) return
  const q = overview.value?.queues
  if (!q) return
  const chrome = chartChrome()
  const data = [
    { name: t('admin.v2.dashboard.queuePendingContent'), value: q.pendingContentCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingReport'), value: q.pendingReportCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingVerification'), value: q.pendingVerificationCount ?? 0 },
    { name: t('admin.v2.dashboard.queueSecondhandReview'), value: q.pendingSecondhandReviewCount ?? 0 },
    { name: t('admin.v2.dashboard.queueOpenFeedback'), value: q.openFeedbackCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingApproval'), value: q.pendingApprovalCount ?? 0 },
  ].filter((d) => d.value > 0)
  if (data.length === 0) return
  // 与 renderScreenQueueChart 同口径：error→success 之间容器会被 v-if 重建，
  // ??= 会把绑在已脱离 DOM 的旧实例继续用（画面冻结且 resize 报错），必须走 ensureChart 换绑。
  queueChart = ensureChart(queueChartEl.value, queueChart)
  const option: EChartsCoreOption = {
    color: chartPalette(),
    textStyle: { fontFamily: CHART_FONT, color: chrome.text, fontSize: 12 },
    tooltip: {
      trigger: 'item',
      backgroundColor: chrome.surface,
      borderColor: chrome.border,
      borderWidth: 1,
      padding: [8, 10],
      textStyle: { color: chrome.text, fontSize: 12, fontFamily: CHART_FONT },
      extraCssText: 'border-radius:8px;',
    },
    legend: {
      bottom: 0,
      left: 'center',
      width: '96%',
      icon: 'circle',
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 10,
      textStyle: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT },
    },
    series: [{
      type: 'pie',
      center: ['50%', '40%'],
      radius: ['36%', '58%'],
      itemStyle: { borderColor: chartPalette()[0], borderWidth: 1 },
      label: { color: chrome.axis, fontSize: 11, fontFamily: CHART_FONT, formatter: '{c}' },
      labelLine: { lineStyle: { color: chrome.border } },
      data,
    }],
  }
  queueChart.setOption(option, true)
}

function renderCharts(): void {
  if (phase.value !== 'success' || !overview.value) return
  if (screenMode.value) {
    renderScreenOrderChart()
    renderScreenActiveChart()
    renderScreenQueueChart()
  } else {
    renderTrendChart()
    renderOrderChart()
    renderQueueChart()
  }
}

// 图表是从令牌取色的，切主题后必须重画：否则坐标轴文字仍是上一套底色上的颜色。
watch(() => appStore.isDark, () => {
  if (phase.value === 'success' && !screenMode.value) renderCharts()
})

// ── 大屏深色图表（透明背景，落在 .v2-dashboard__screen 深蓝底上） ──

const SCREEN_AXIS_COLOR = '#9fc2ff'
const SCREEN_SPLIT_LINE = 'rgba(59, 88, 124, 0.45)'
const SCREEN_TOOLTIP = {
  backgroundColor: '#0d213c',
  borderColor: '#3b587c',
  textStyle: { color: '#e8f1ff' },
}

function renderScreenOrderChart(): void {
  const el = screenOrderChartEl.value
  if (!el) return
  screenOrderChart = ensureChart(el, screenOrderChart)
  const points = seriesPoints.value
  const errandLabel = t('admin.v2.dashboard.kpiErrandOrders')
  const secondhandLabel = t('admin.v2.dashboard.kpiSecondhandOrders')
  const giftLabel = t('admin.v2.dashboard.kpiGiftClaims')
  const giftCompletedLabel = t('admin.v2.dashboard.kpiGiftCompleted')
  const gmvLabel = t('admin.v2.dashboard.chartOrderGmv')
  const option: EChartsCoreOption = {
    backgroundColor: 'transparent',
    tooltip: { trigger: 'axis', ...SCREEN_TOOLTIP },
    legend: { type: 'scroll', data: [errandLabel, secondhandLabel, giftLabel, giftCompletedLabel, gmvLabel], textStyle: { color: SCREEN_AXIS_COLOR }, bottom: 0 },
    grid: { left: 48, right: 60, top: 24, bottom: 40 },
    xAxis: {
      type: 'category', data: points.map((point) => point.date),
      axisLine: { lineStyle: { color: '#3b587c' } },
      axisLabel: { color: SCREEN_AXIS_COLOR },
    },
    yAxis: [
      { type: 'value', name: t('admin.v2.dashboard.chartOrdersAxis'), nameTextStyle: { color: SCREEN_AXIS_COLOR }, axisLabel: { color: SCREEN_AXIS_COLOR }, splitLine: { lineStyle: { color: SCREEN_SPLIT_LINE } } },
      {
        type: 'value', name: t('admin.v2.dashboard.chartGmvAxis'), nameTextStyle: { color: SCREEN_AXIS_COLOR },
        axisLabel: { color: SCREEN_AXIS_COLOR, formatter: minorToAxisLabel },
        splitLine: { show: false },
      },
    ],
    series: [
      { name: errandLabel, type: 'bar', stack: 'orders', itemStyle: { color: '#5b9dff' }, data: points.map((p) => p.errandOrderCount ?? 0) },
      { name: secondhandLabel, type: 'bar', stack: 'orders', itemStyle: { color: '#a9c8ff', borderColor: '#0b2140', borderWidth: 1 }, data: points.map((p) => p.secondhandOrderCount ?? 0) },
      { name: giftLabel, type: 'bar', stack: 'orders', itemStyle: { color: '#66c5a7' }, data: points.map((p) => p.secondhandGiftOrderCount ?? 0) },
      { name: giftCompletedLabel, type: 'line', yAxisIndex: 0, showSymbol: points.length <= 32, itemStyle: { color: '#ffb36b' }, data: points.map((p) => p.secondhandGiftOrderCompletedCount ?? 0) },
      {
        name: gmvLabel, type: 'line', yAxisIndex: 1, smooth: true, showSymbol: points.length <= 32, symbol: 'diamond',
        itemStyle: { color: '#f2c66d' }, lineStyle: { width: 2, type: 'dashed', color: '#f2c66d' },
        data: points.map((p) => p.gmvAmountMinor),
        tooltip: { valueFormatter: (value: unknown) => (typeof value === 'number' ? formatMoneyMinor(value, currency.value) : String(value ?? '—')) },
      },
    ],
  }
  screenOrderChart.setOption(option, true)
}

function renderScreenActiveChart(): void {
  const el = screenActiveChartEl.value
  if (!el) return
  screenActiveChart = ensureChart(el, screenActiveChart)
  const points = seriesPoints.value
  const option: EChartsCoreOption = {
    backgroundColor: 'transparent',
    tooltip: { trigger: 'axis', ...SCREEN_TOOLTIP },
    grid: { left: 40, right: 16, top: 16, bottom: 24 },
    xAxis: {
      type: 'category', data: points.map((p) => p.date),
      axisLine: { lineStyle: { color: '#3b587c' } },
      axisLabel: { color: SCREEN_AXIS_COLOR },
    },
    yAxis: { type: 'value', axisLabel: { color: SCREEN_AXIS_COLOR }, splitLine: { lineStyle: { color: SCREEN_SPLIT_LINE } } },
    series: [{
      name: t('admin.v2.dashboard.chartNewSession'), type: 'line', smooth: true, showSymbol: points.length <= 32,
      itemStyle: { color: '#5fd3a6' },
      data: points.map((p) => p.newSessionCount),
    }],
  }
  screenActiveChart.setOption(option, true)
}

function renderScreenQueueChart(): void {
  const el = screenQueueChartEl.value
  if (!el) return
  const q = overview.value?.queues
  if (!q) return
  const data = [
    { name: t('admin.v2.dashboard.queuePendingContent'), value: q.pendingContentCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingReport'), value: q.pendingReportCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingVerification'), value: q.pendingVerificationCount ?? 0 },
    { name: t('admin.v2.dashboard.queueSecondhandReview'), value: q.pendingSecondhandReviewCount ?? 0 },
    { name: t('admin.v2.dashboard.queueOpenFeedback'), value: q.openFeedbackCount ?? 0 },
    { name: t('admin.v2.dashboard.queuePendingApproval'), value: q.pendingApprovalCount ?? 0 },
  ].filter((d) => d.value > 0)
  if (data.length === 0) return
  screenQueueChart = ensureChart(el, screenQueueChart)
  const palette = ['#5b9dff', '#a9c8ff', '#5fd3a6', '#f2c66d', '#ff928a', '#7ea8ff']
  const option: EChartsCoreOption = {
    backgroundColor: 'transparent',
    tooltip: { trigger: 'item', ...SCREEN_TOOLTIP },
    legend: { orient: 'vertical', right: 6, top: 'middle', itemWidth: 8, itemHeight: 8, itemGap: 6, textStyle: { color: SCREEN_AXIS_COLOR, fontSize: 10 } },
    color: palette,
    series: [{
      type: 'pie', center: ['36%', '50%'], radius: ['30%', '48%'], label: { color: SCREEN_AXIS_COLOR, formatter: '{c}' },
      labelLayout: { hideOverlap: true },
      itemStyle: { borderColor: '#0b2140', borderWidth: 1 },
      data,
    }],
  }
  screenQueueChart.setOption(option, true)
}

function handleResize(): void {
  trendChart?.resize()
  orderChart?.resize()
  queueChart?.resize()
  screenOrderChart?.resize()
  screenActiveChart?.resize()
  screenQueueChart?.resize()
}

// series 在数据到达/换窗后变化；flush: 'post' 保证图表容器已随 v-else-if 挂载
watch(seriesPoints, () => renderCharts(), { flush: 'post' })
// 大屏切换时容器整体重建，flush: 'post' 等 DOM 挂完再 init
watch(screenMode, () => renderCharts(), { flush: 'post' })

// ── 大屏轮询 / 时钟 / 可见性 ──

function updateClock(): void {
  clockText.value = new Date().toLocaleTimeString()
}

function startClock(): void {
  stopClock()
  updateClock()
  clockTimer = setInterval(updateClock, 1000)
}

function stopClock(): void {
  if (clockTimer !== null) {
    clearInterval(clockTimer)
    clockTimer = null
  }
}

/** 静默刷新：轮询失败不白屏、不动 phase（保留旧数据），只翻转 refreshFailed 状态。 */
async function silentReload(): Promise<void> {
  const win = activeWindow.value
  if (!win) return
  try {
    overview.value = await statsOverview({ from: win.from, to: win.to })
    refreshFailed.value = false
  } catch {
    refreshFailed.value = true
  }
}

function startPolling(): void {
  stopPolling()
  pollTimer = setInterval(() => {
    if (document.visibilityState === 'visible') void silentReload()
  }, POLL_INTERVAL_MS)
}

function stopPolling(): void {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function onVisibilityChange(): void {
  if (!screenMode.value) return
  if (document.visibilityState === 'visible') {
    startPolling()
    startClock()
    void silentReload()
  } else {
    // 标签页在后台时停表停轮询：1s 时钟会让整个看板每秒重渲染一次，后台没必要付这笔账。
    stopPolling()
    stopClock()
  }
}

function enterScreen(): void {
  screenMode.value = true
  refreshFailed.value = false
  startPolling()
  startClock()
  document.addEventListener('visibilitychange', onVisibilityChange)
}

function exitScreen(): void {
  screenMode.value = false
  stopPolling()
  stopClock()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  refreshFailed.value = false
}

// ── 待办队列：六个存量计数，点击直达对应队列页 ──

interface QueueCard {
  key: keyof QueuesOverview
  label: string
  path: string
  note?: string
}

const QUEUE_CARDS: ReadonlyArray<QueueCard> = [
  { key: 'pendingContentCount', label: t('admin.v2.dashboard.queuePendingContent'), path: '/v2/contents' },
  { key: 'overdueContentCount', label: t('admin.v2.dashboard.queueOverdueContent'), path: '/v2/contents', note: t('admin.v2.dashboard.queueOverdueNote') },
  { key: 'pendingReportCount', label: t('admin.v2.dashboard.queuePendingReport'), path: '/v2/reports' },
  { key: 'pendingVerificationCount', label: t('admin.v2.dashboard.queuePendingVerification'), path: '/v2/verifications' },
  { key: 'pendingSecondhandReviewCount', label: t('admin.v2.dashboard.queueSecondhandReview'), path: '/v2/secondhand-review' },
  { key: 'openFeedbackCount', label: t('admin.v2.dashboard.queueOpenFeedback'), path: '/v2/feedback' },
  { key: 'pendingApprovalCount', label: t('admin.v2.dashboard.queuePendingApproval'), path: '/v2/approvals' },
]

function queueText(queue: QueueCard): string {
  const value = overview.value?.queues?.[queue.key]
  return value === undefined ? notIssued() : String(value)
}

function go(path: string): void {
  void router.push(path)
}

// ── 监控覆盖矩阵：静态审计快照（curated），与能力登记表对账 ──

type CoverageState = 'COVERED' | 'PARTIAL' | 'NO_BACKEND'

/** 覆盖态展示文案的键路径：比较与渲染分离——状态是标识符，不是给用户看的串。 */
const COVERAGE_STATE_KEY: Record<CoverageState, string> = {
  COVERED: 'admin.v2.dashboard.coverageStateCovered',
  PARTIAL: 'admin.v2.dashboard.coverageStatePartial',
  NO_BACKEND: 'admin.v2.dashboard.coverageStateNoBackend',
}

interface CoverageRow {
  domain: string
  backend: string
  page: string
  audit: string
  state: CoverageState
}

const COVERAGE_MATRIX: ReadonlyArray<CoverageRow> = [
  {
    domain: t('admin.v2.dashboard.coverage.forumContent.domain'),
    backend: 'GET /api/v2/admin/contents',
    page: '/v2/contents',
    audit: t('admin.v2.dashboard.coverage.forumContent.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.reportVerdict.domain'),
    backend: t('admin.v2.dashboard.coverage.reportVerdict.backend'),
    page: '/v2/reports',
    audit: t('admin.v2.dashboard.coverage.reportVerdict.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.studentVerification.domain'),
    backend: 'GET /api/v2/admin/verifications',
    page: '/v2/verifications',
    audit: t('admin.v2.dashboard.coverage.studentVerification.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.campusTenant.domain'),
    backend: t('admin.v2.dashboard.coverage.campusTenant.backend'),
    page: '/v2/campuses',
    audit: t('admin.v2.dashboard.coverage.campusTenant.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.ordersTrade.domain'),
    backend: t('admin.v2.dashboard.coverage.ordersTrade.backend'),
    page: '/v2/orders',
    audit: t('admin.v2.dashboard.coverage.ordersTrade.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.paymentChannels.domain'),
    backend: t('admin.v2.dashboard.coverage.paymentChannels.backend'),
    page: '/v2/settings/payment',
    audit: t('admin.v2.dashboard.coverage.paymentChannels.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.walletWithdrawals.domain'),
    backend: t('admin.v2.dashboard.coverage.walletWithdrawals.backend'),
    page: '/v2/withdrawals',
    audit: t('admin.v2.dashboard.coverage.walletWithdrawals.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.errandDesk.domain'),
    backend: '/api/v2/admin/errand/orders、rescue-queue、riders、config',
    page: t('admin.v2.dashboard.coverage.errandDesk.page'),
    audit: t('admin.v2.dashboard.coverage.errandDesk.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.errandSlaAppeal.domain'),
    backend: t('admin.v2.dashboard.coverage.errandSlaAppeal.backend'),
    page: t('admin.v2.dashboard.coverage.errandSlaAppeal.page'),
    audit: t('admin.v2.dashboard.coverage.errandSlaAppeal.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.errandZones.domain'),
    backend: t('admin.v2.dashboard.coverage.errandZones.backend'),
    page: '/v2/errand/zones',
    audit: t('admin.v2.dashboard.coverage.errandZones.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.secondhand.domain'),
    backend: '/api/v2/admin/secondhand/listings、users',
    page: t('admin.v2.dashboard.coverage.secondhand.page'),
    audit: t('admin.v2.dashboard.coverage.secondhand.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.pageRelease.domain'),
    backend: '/api/v2/admin/pages',
    page: t('admin.v2.dashboard.coverage.pageRelease.page'),
    audit: t('admin.v2.dashboard.coverage.pageRelease.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.aiUsage.domain'),
    backend: 'GET /api/v2/ai/usage',
    page: '/v2/ai',
    audit: t('admin.v2.dashboard.coverage.aiUsage.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.accountsRoles.domain'),
    backend: '/api/v2/admin/users、roles',
    page: '/v2/users + /v2/roles',
    audit: t('admin.v2.dashboard.coverage.accountsRoles.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.operationAudit.domain'),
    backend: 'GET /api/v2/admin/audit-logs',
    page: '/v2/audit-logs',
    audit: t('admin.v2.dashboard.coverage.operationAudit.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.feedbackTickets.domain'),
    backend: '/api/v2/admin/feedback',
    page: '/v2/feedback',
    audit: t('admin.v2.dashboard.coverage.feedbackTickets.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.ratingAppeals.domain'),
    backend: '/api/v2/admin/ratings',
    page: '/v2/ratings',
    audit: t('admin.v2.dashboard.coverage.ratingAppeals.audit'),
    state: 'COVERED',
  },
  {
    domain: t('admin.v2.dashboard.coverage.taxonomy.domain'),
    backend: '/api/v2/admin/topics、boards、announcements、activities、courses',
    page: '/v2/topics、/v2/boards、/v2/announcements、/v2/activities、/v2/courses',
    // 2026-10-12 全维度审查修正：原写"活动无写入用例，POST 恒 503 并在册"，与
    // V2AdminOperationController#POST /activities → ActivityApplicationService 已装配的事实
    // 相反（capability.ts 里那条 action 登记也早已摘除，见 capability.spec 的断言）。
    // 这行直接渲染给管理员，等于宣称一个可用功能恒不可用，属负向误导。
    audit: t('admin.v2.dashboard.coverage.taxonomy.audit'),
    state: 'COVERED',
  },
]

function asCoverage(row: unknown): CoverageRow {
  return row as CoverageRow
}

function coverageTag(state: CoverageState): 'success' | 'warning' | 'info' {
  if (state === 'COVERED') return 'success'
  if (state === 'PARTIAL') return 'warning'
  return 'info'
}

/**
 * 覆盖态展示文案。
 * 守卫是必需的：`state` 来自表格行的 `unknown` 断言（asCoverage），一旦行形状对不上
 * （表格组件未解析、契约字段缺位）就是 undefined，而 vue-i18n 对非字符串 key 抛
 * INVALID_ARGUMENT（code 17）——会把整张覆盖矩阵打成一个未处理拒绝，而不是少渲染一个标签。
 */
function coverageStateText(state: CoverageState): string {
  const key = COVERAGE_STATE_KEY[state]
  return typeof key === 'string' ? t(key) : '—'
}

defineExpose({
  phase, errorText, overview, rangeKey, customRange, activeWindow, seriesPoints,
  reload, onPresetChange, onCustomRangeChange, disabledDate,
  RANGE_PRESETS, QUEUE_CARDS, COVERAGE_MATRIX, MAX_RANGE_DAYS,
  coverageStateText,
  screenMode, enterScreen, exitScreen, clockText, freshnessText, refreshFailed,
  windowSecondhandTotal, windowGiftTotal, windowGiftCompletedTotal, windowErrandTotal, seriesAllZero, POLL_INTERVAL_MS,
})

onMounted(() => {
  window.addEventListener('resize', handleResize)
  void reload()
})

/* keep-alive 下离开看板：组件不卸载，*Screen 模式的 1s 时钟和 45s 轮询会继续跑
   （document.visibilityState 仍是 visible），最多 15 个缓存页各带一套定时器就是纯耗电。
   离开时收掉，回来时按原模式恢复。 */
onDeactivated(() => {
  if (!screenMode.value) return
  stopPolling()
  stopClock()
  document.removeEventListener('visibilitychange', onVisibilityChange)
})

onActivated(() => {
  if (!screenMode.value) return
  startPolling()
  startClock()
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  stopPolling()
  stopClock()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  trendChart?.dispose()
  orderChart?.dispose()
  queueChart?.dispose()
  screenOrderChart?.dispose()
  screenActiveChart?.dispose()
  screenQueueChart?.dispose()
  trendChart = null
  orderChart = null
  queueChart = null
  screenOrderChart = null
  screenActiveChart = null
  screenQueueChart = null
})
</script>

<style scoped>
.v2-dashboard {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-6);
}
.v2-dashboard__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.v2-dashboard__title {
  font-weight: 600;
}
.v2-dashboard__custom {
  width: 260px;
}
.v2-dashboard__alert {
  margin-bottom: 12px;
}
.v2-dashboard__meta {
  margin-bottom: 16px;
}
/* 6 项元信息按 3 列排时，「统计口径/统计窗口」这类 4 字标签在窄列里会被折成两行，
   同一行还夹着「本校口径」标签，读起来像坏掉的表格。标签不换行 + 固定 92px，
   单元格补内边距，长窗口文案允许在值里自然换行。 */
.v2-dashboard__meta :deep(.el-descriptions__label) {
  width: 92px;
  min-width: 92px;
  padding: 10px 14px;
  white-space: nowrap;
  vertical-align: middle;
  font-weight: 500;
  color: var(--feige-text-secondary);
}
.v2-dashboard__meta :deep(.el-descriptions__content) {
  padding: 10px 14px;
  line-height: 1.6;
  vertical-align: middle;
  color: var(--feige-text-primary);
  word-break: break-word;
}
.v2-dashboard__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-regular);
}
.v2-dashboard__phase--error {
  color: var(--feige-danger-text);
}
.v2-dashboard__cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(232px, 1fr));
  gap: 12px;
}
.v2-dashboard__card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  transition:
    transform 0.24s var(--feige-ease-spring),
    box-shadow 0.24s var(--feige-ease-default),
    border-color 0.24s var(--feige-ease-default);
}
.v2-dashboard__card:hover {
  transform: translateY(-2px);
  border-color: var(--feige-primary);
  box-shadow: var(--feige-shadow-hover);
}
/* el-card 的 padding 在 .el-card__body 上，flex 必须落到这一层，否则标签和数字挤成一行。 */
.v2-dashboard__card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 16px 18px;
}
.v2-dashboard__card-label {
  color: var(--feige-text-secondary);
  font-size: 12px;
  letter-spacing: 0.02em;
}
.v2-dashboard__card-value {
  font-size: 26px;
  font-weight: 650;
  line-height: 1.15;
  letter-spacing: -0.015em;
  font-variant-numeric: tabular-nums;
  color: var(--feige-text-primary);
  word-break: break-all;
}
.v2-dashboard__section {
  margin: 20px 0 12px;
  font-size: 15px;
  color: var(--feige-text-primary);
}
.v2-dashboard__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(360px, 1fr));
  gap: 16px;
}
.v2-dashboard__chart-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--feige-glass-border-subtle, rgba(185, 205, 230, 0.45));
  border-radius: 8px;
}
.v2-dashboard__chart-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-primary);
}
.v2-dashboard__chart {
  width: 100%;
  height: 280px;
}
/* 派生卡与上方 KPI 同为实值，只靠「经营效率」分区标题区分层级；不用虚线，避免看成缺数占位。 */
.v2-dashboard__card--derived {
  padding: 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  background: var(--el-fill-color-light);
}
/* 派生指标只有三项，若沿用 auto-fill 会被 4 列轨道约束、右侧空出一整轨（1440 下约 275px），
   看起来像区块被截断。这里改成 3 等分，右缘与上面 8 张 KPI 卡对齐。 */
.v2-dashboard__cards--derived {
  grid-template-columns: repeat(3, 1fr);
}
@media (max-width: 1100px) {
  .v2-dashboard__cards--derived {
    grid-template-columns: repeat(auto-fill, minmax(232px, 1fr));
  }
}
.v2-dashboard__card-hint {
  color: var(--feige-text-secondary);
  font-size: 11px;
}
.v2-dashboard__backlog {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--feige-glass-border-subtle, rgba(185, 205, 230, 0.45));
  border-radius: 8px;
}
.v2-dashboard__chart--backlog {
  height: 260px;
}
.v2-dashboard__queues {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 12px;
}
.v2-dashboard__queue {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: 14px;
  border: 1px solid var(--feige-glass-border-subtle, rgba(185, 205, 230, 0.45));
  border-radius: 8px;
  background: var(--feige-glass-bg, #fff);
  cursor: pointer;
  text-align: left;
  font: inherit;
  transition: transform 0.15s ease, box-shadow 0.15s ease, border-color 0.15s ease;
}
.v2-dashboard__queue:hover {
  transform: translateY(-2px);
  border-color: var(--feige-primary, #3b6fe0);
  box-shadow: var(--feige-shadow-hover);
}
.v2-dashboard__queue-value {
  font-size: 24px;
  font-weight: 600;
  color: var(--feige-text-primary);
  font-variant-numeric: tabular-nums;
}
.v2-dashboard__queue-label {
  font-size: 13px;
  color: var(--feige-text-regular);
}
.v2-dashboard__queue-note {
  font-size: 11px;
  color: var(--feige-text-secondary);
}
.v2-dashboard__queue-path {
  font-size: 11px;
  color: var(--feige-primary, #3b6fe0);
}
.v2-dashboard__footnote {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--feige-text-secondary);
  line-height: 1.6;
}
.v2-dashboard__matrix-card :deep(.el-card__body) {
  padding-top: 8px;
}
.v2-dashboard__table {
  width: 100%;
}
.v2-dashboard__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}

html.dark .v2-dashboard__chart-title,
html.dark .v2-dashboard__section,
html.dark .v2-dashboard__card-value,
html.dark .v2-dashboard__queue-value {
  color: var(--feige-text-primary);
}
html.dark .v2-dashboard__queue {
  background: var(--feige-surface-2);
  border-color: var(--feige-border-color);
}

/* ── 大屏模式：深海蓝 DataV 风，不依赖 html.dark ── */
.v2-dashboard__screen {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 16px;
  min-height: calc(100vh - 120px);
  background:
    radial-gradient(1000px 520px at 15% -10%, rgba(91, 157, 255, 0.2), transparent 62%),
    linear-gradient(160deg, #071426 0%, #0b2140 55%, #07182e 100%);
  border: 1px solid #1e446d;
  border-radius: 10px;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.04), 0 24px 60px rgba(7, 20, 38, 0.24);
  color: #e8f1ff;
}
.v2-dashboard__screen-header {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}
.v2-dashboard__screen-title {
  font-size: 20px;
  font-weight: 700;
  color: #f2f7ff;
  letter-spacing: 1px;
}
.v2-dashboard__screen-window {
  font-size: 12px;
  color: #9fc2ff;
}
.v2-dashboard__screen-clock {
  margin-left: auto;
  font-size: 18px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: #f2f7ff;
}
.v2-dashboard__screen-freshness {
  font-size: 12px;
  color: #9fc2ff;
}
.v2-dashboard__screen-freshness.is-failed {
  color: #ff928a;
}
.v2-dashboard__screen-kpis {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 16px;
}
.v2-dashboard__screen-kpi {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 8px;
  padding: 16px;
  background: linear-gradient(180deg, rgba(22, 48, 82, 0.9), rgba(13, 33, 60, 0.86));
  border: 1px solid #24456f;
  border-radius: 10px;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.06);
}
.v2-dashboard__screen-kpi-label {
  font-size: 12px;
  color: #93a8c4;
}
.v2-dashboard__screen-kpi-value {
  font-size: 32px;
  font-weight: 700;
  color: #f2f7ff;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.v2-dashboard__screen-main {
  display: grid;
  grid-template-columns: 2fr 1fr;
  gap: 16px;
  flex: 1;
  min-height: 360px;
}
.v2-dashboard__screen-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.v2-dashboard__screen-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  background: linear-gradient(180deg, rgba(16, 38, 67, 0.92), rgba(11, 30, 55, 0.88));
  border: 1px solid #24456f;
  border-radius: 10px;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.05);
  flex: 1;
}
.v2-dashboard__screen-panel-title {
  font-size: 13px;
  font-weight: 600;
  color: #cfe0ff;
}
.v2-dashboard__screen-chart {
  flex: 1;
  width: 100%;
  min-height: 280px;
}
.v2-dashboard__screen-chart--small {
  min-height: 160px;
}
.v2-dashboard__screen-alerts {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 16px;
}
.v2-dashboard__screen-alert {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 16px;
  background: #0f2440;
  border: 1px solid #24456f;
  border-radius: 10px;
}
.v2-dashboard__screen-alert--danger {
  background: rgba(194, 65, 59, 0.16);
  border-color: #ff928a;
  border-width: 2px;
}
.v2-dashboard__screen-alert--danger .v2-dashboard__screen-alert-label {
  color: #ffb8b2;
}
.v2-dashboard__screen-alert--danger .v2-dashboard__screen-alert-value {
  color: #ffd3d0;
}
.v2-dashboard__screen-alert--gap {
  border-style: dashed;
  border-color: #3b587c;
  background: rgba(13, 33, 60, 0.6);
}
.v2-dashboard__screen-alert--gap .v2-dashboard__screen-alert-label {
  color: #93a8c4;
}
.v2-dashboard__screen-alert-label {
  font-size: 12px;
  color: #93a8c4;
}
.v2-dashboard__screen-alert-value {
  font-size: 22px;
  font-weight: 700;
  color: #f2f7ff;
  font-variant-numeric: tabular-nums;
}
.v2-dashboard__screen .el-button {
  --el-button-bg-color: rgba(22, 48, 82, 0.9);
  --el-button-border-color: #3b587c;
  --el-button-text-color: #cfe0ff;
  --el-button-hover-bg-color: #1c3557;
  --el-button-hover-border-color: #5b9dff;
  --el-button-hover-text-color: #f2f7ff;
}
@media (max-width: 1900px) {
  .v2-dashboard__screen-kpis { grid-template-columns: repeat(4, minmax(0, 1fr)); }
}
@media (max-width: 1200px) {
  .v2-dashboard__screen-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .v2-dashboard__screen-main { grid-template-columns: 1fr; }
  .v2-dashboard__screen-alerts { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 600px) {
  .v2-dashboard__screen-kpis { grid-template-columns: minmax(0, 1fr); }
}
</style>
