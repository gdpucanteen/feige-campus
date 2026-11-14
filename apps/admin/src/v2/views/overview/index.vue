<template>
  <div class="v2-overview">
    <!-- 页头：欢迎 + 统计窗口 -->
    <div class="v2-overview__hero">
      <div>
        <h2 class="v2-overview__title">{{ t('admin.v2.overview.title') }}</h2>
        <p class="v2-overview__sub">{{ welcomeText }}</p>
      </div>
      <div class="v2-overview__controls">
        <el-radio-group
          v-model="preset"
          class="v2-overview__presets"
          :disabled="statsPhase === 'loading'"
        >
          <el-radio-button value="today">{{ t('admin.v2.overview.presetToday') }}</el-radio-button>
          <el-radio-button value="yesterday">{{ t('admin.v2.overview.presetYesterday') }}</el-radio-button>
          <el-radio-button value="last7">{{ t('admin.v2.overview.presetLast7') }}</el-radio-button>
          <el-radio-button value="last30">{{ t('admin.v2.overview.presetLast30') }}</el-radio-button>
        </el-radio-group>
        <el-date-picker
          v-model="customRange"
          type="daterange"
          class="v2-overview__custom"
          value-format="YYYY-MM-DD"
          range-separator="~"
          :start-placeholder="t('admin.v2.overview.startPlaceholder')"
          :end-placeholder="t('admin.v2.overview.endPlaceholder')"
          :clearable="true"
          :disabled="statsPhase === 'loading'"
        />
        <el-button
          :disabled="reloading"
          @click="reloadAll"
        >
          {{ t('admin.v2.common.refresh') }}
        </el-button>
      </div>
    </div>

    <!-- 今日速览：所选窗口最新一日的订单/新增用户/交易额 + 两个存量队列；环比取序列倒数第二日 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.todayTitle') }}</h3>
        <span
          v-if="todayDate"
          class="v2-overview__note"
        >{{ t('admin.v2.overview.todayCaption', { date: todayDate }) }}</span>
      </div>
      <div
        v-if="statsPhase === 'loading'"
        class="v2-overview__phase"
      >{{ t('admin.v2.common.loading') }}</div>
      <div v-else class="v2-overview__today">
        <el-card
          v-for="card in todayCards"
          :key="card.key"
          class="v2-overview__today-card"
        >
          <span class="v2-overview__today-label">{{ card.label }}</span>
          <span
            class="v2-overview__today-value"
            :class="{ 'v2-overview__today-value--absent': card.absent }"
          >{{ card.value }}</span>
          <span
            v-if="card.dod !== null"
            class="v2-overview__today-dod"
            :class="card.dod.up ? 'v2-overview__today-dod--up' : 'v2-overview__today-dod--down'"
          >
            {{ t('admin.v2.overview.dodLabel') }} {{ card.dod.text }}
          </span>
          <span
            v-else
            class="v2-overview__today-dod v2-overview__today-dod--flat"
          >{{ t('admin.v2.overview.dodLabel') }} —</span>
        </el-card>
      </div>
    </section>

    <!-- 告警汇总：三条可点击直达对应队列；待审核内容带红色 badge，异常订单首屏条数 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.alertsTitle') }}</h3>
      </div>
      <div class="v2-overview__alerts">
        <button
          v-for="alert in alertRows"
          :key="alert.key"
          type="button"
          class="v2-overview__alert"
          :class="{ 'v2-overview__alert--danger': alert.danger }"
          @click="go(alert.path, alert.query)"
        >
          <div class="v2-overview__alert-main">
            <span class="v2-overview__alert-label">{{ alert.label }}</span>
            <span
              v-if="alert.note"
              class="v2-overview__alert-note"
            >{{ alert.note }}</span>
          </div>
          <el-badge
            v-if="!alert.empty"
            :value="alert.badgeText"
            :type="alert.danger ? 'danger' : 'primary'"
          />
          <span
            v-else
            class="v2-overview__alert-empty"
            :title="alert.emptyHint"
          >—</span>
        </button>
      </div>
    </section>

    <!-- 核心指标：与数据看板同一服务端事实（GET /admin/stats/overview），换的是呈现 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.kpiTitleWindow', { window: windowLabel }) }}</h3>
        <el-button link type="primary" size="small" @click="metricDictVisible = true">
          {{ t('admin.v2.overview.metricDictOpen') }}
        </el-button>
      </div>
      <div
        v-if="statsPhase === 'loading'"
        class="v2-overview__phase"
      >
        {{ t('admin.v2.common.loading') }}
      </div>
      <div
        v-else-if="statsPhase === 'error'"
        class="v2-overview__phase v2-overview__phase--error"
      >
        <p>{{ statsErrorText }}</p>
        <el-button @click="reloadStats">
          {{ t('admin.v2.common.retry') }}
        </el-button>
      </div>
      <template v-else>
        <div class="v2-overview__kpis">
          <div
            v-for="card in kpiCards"
            :key="card.key"
            class="v2-overview__kpi"
          >
            <span class="v2-overview__kpi-label">{{ card.label }}</span>
            <span
              class="v2-overview__kpi-value"
              :class="{ 'v2-overview__kpi-value--absent': card.absent }"
            >{{ card.value }}</span>
          </div>
        </div>
        <p class="v2-overview__meta">
          <el-tag
            v-if="overview"
            :type="overview.scope === 'PLATFORM' ? 'warning' : 'info'"
            size="small"
          >
            {{ scopeText(overview.scope) }}
          </el-tag>
          <span
            v-if="overview"
            class="v2-overview__meta-text"
          >{{ t('admin.v2.overview.generatedAt') }} {{ formatRfc3339(overview.generatedAt) }}</span>
          <span
            v-if="overview?.from"
            class="v2-overview__meta-text"
          >{{ t('admin.v2.overview.windowStartNote', { from: formatRfc3339(overview.from) }) }}</span>
        </p>

        <!-- 按天明细：契约约定窗口内没发生事实的日期由前端补 0（超过 92 天的窗口只展示服务端下发的日期） -->
        <div class="v2-overview__series-head">
          <span class="v2-overview__series-title">{{ t('admin.v2.overview.seriesTitle') }}</span>
          <span class="v2-overview__note">{{ t('admin.v2.overview.seriesNote') }}</span>
        </div>
        <el-table
          v-if="seriesRows.length > 0"
          :data="seriesRows"
          size="small"
          class="v2-overview__series"
        >
          <el-table-column
            prop="date"
            :label="t('admin.v2.overview.colDateUtc')"
            min-width="110"
          />
          <el-table-column align="right"
            prop="newContentCount"
            :label="t('admin.v2.overview.colNewContent')"
            min-width="80"
          />
          <el-table-column align="right"
            prop="newVerificationCount"
            :label="t('admin.v2.overview.colNewVerification')"
            min-width="80"
          />
          <el-table-column align="right"
            prop="newSessionCount"
            :label="t('admin.v2.overview.colNewSession')"
            min-width="80"
          />
          <el-table-column align="right"
            prop="newUserCount"
            :label="t('admin.v2.overview.colNewUser')"
            min-width="80"
          >
            <template #default="{ row }">
              {{ row.newUserCount === undefined ? t('admin.v2.common.notIssued') : row.newUserCount }}
            </template>
          </el-table-column>
          <el-table-column align="right"
            prop="orderCount"
            :label="t('admin.v2.overview.colOrders')"
            min-width="70"
          />
          <el-table-column align="right"
            prop="gmvText"
            :label="t('admin.v2.overview.colGmv')"
            min-width="100"
          />
        </el-table>
        <p
          v-else
          class="v2-overview__note"
        >
          {{ t('admin.v2.overview.seriesNotIssued') }}
        </p>
      </template>
    </section>

    <!-- 近7天趋势：纯 SVG 折线/柱状，数据来自 series（UTC 日界补零）；无额外请求 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.trendTitle') }}</h3>
      </div>
      <div class="v2-overview__charts">
        <div class="v2-overview__chart">
          <span class="v2-overview__chart-title">{{ t('admin.v2.overview.trendOrdersTitle') }}</span>
          <svg
            v-if="orderLine"
            class="v2-overview__chart-svg"
            viewBox="0 0 320 180"
            preserveAspectRatio="none"
            role="img"
          >
            <polyline
              :points="orderLine.polyline"
              class="v2-overview__trend-line"
              fill="none"
            />
            <circle
              v-for="(pt, i) in orderLine.points"
              :key="i"
              :cx="pt[0]"
              :cy="pt[1]"
              r="2.5"
              class="v2-overview__trend-dot"
            />
            <text
              v-for="(label, i) in orderLine.labels"
              :key="'l' + i"
              :x="16 + (orderLine.stepX ? i * orderLine.stepX : 0)"
              y="174"
              class="v2-overview__trend-axis"
              text-anchor="middle"
            >{{ label }}</text>
          </svg>
          <p v-else class="v2-overview__note">{{ t('admin.v2.overview.trendNoData') }}</p>
        </div>
        <div class="v2-overview__chart">
          <span class="v2-overview__chart-title">{{ t('admin.v2.overview.trendUsersTitle') }}</span>
          <svg
            v-if="userBars"
            class="v2-overview__chart-svg"
            viewBox="0 0 320 180"
            preserveAspectRatio="none"
            role="img"
          >
            <rect
              v-for="(bar, i) in userBars.bars"
              :key="i"
              :x="bar.x"
              :y="bar.y"
              :width="bar.w"
              :height="bar.h"
              class="v2-overview__trend-bar"
            />
            <text
              v-for="(bar, i) in userBars.bars"
              :key="'l' + i"
              :x="bar.x + bar.w / 2"
              y="174"
              class="v2-overview__trend-axis"
              text-anchor="middle"
            >{{ bar.label }}</text>
          </svg>
          <p v-else class="v2-overview__note">{{ t('admin.v2.overview.trendNoData') }}</p>
        </div>
      </div>
    </section>

    <!-- 待办存量：计数来自 GET /admin/stats/overview 的 queues（V69），存量口径、不随上方时间窗变化 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.queueStockTitle') }}</h3>
        <span class="v2-overview__note">{{ t('admin.v2.overview.queueStockNote') }}</span>
      </div>
      <div class="v2-overview__queue-counts">
        <button
          v-for="card in queueCountCards"
          :key="card.key"
          type="button"
          class="v2-overview__queue-count"
          :class="{
            'v2-overview__queue-count--prominent': card.prominent,
            'v2-overview__queue-count--danger': card.danger,
          }"
          @click="go(card.path, card.query)"
        >
          <span class="v2-overview__queue-count-label">{{ card.label }}</span>
          <span
            class="v2-overview__queue-count-value"
            :class="{ 'v2-overview__queue-count-value--absent': card.absent }"
          >{{ card.absent ? '—' : card.count }}</span>
        </button>
      </div>
      <p
        v-if="statsPhase === 'success' && overview && !overview.queues"
        class="v2-overview__note"
      >
        {{ t('admin.v2.overview.queuesNotIssued') }}
      </p>
    </section>

    <!-- M3 转化漏斗：四步是窗口内独立事实（不是 cohort），只展示步骤间转化率 -->
    <section v-if="funnelSteps.length > 0" class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.funnelTitle') }}</h3>
        <span class="v2-overview__note">{{ t('admin.v2.overview.funnelNote') }}</span>
      </div>
      <div class="v2-overview__funnel">
        <div v-for="(step, index) in funnelSteps" :key="step.key" class="v2-overview__funnel-step">
          <div class="v2-overview__funnel-head">
            <span class="v2-overview__funnel-label">{{ step.label }}</span>
            <strong class="v2-overview__funnel-count">{{ step.count }}</strong>
          </div>
          <div class="v2-overview__funnel-bar">
            <span :style="{ width: `${step.width}%` }" />
          </div>
          <span v-if="index > 0" class="v2-overview__funnel-rate">
            {{ t('admin.v2.overview.funnelRate', { rate: step.rate }) }}
          </span>
        </div>
      </div>
    </section>

    <!-- M3 跑腿履约漏斗：与二手漏斗同一窗口口径，步骤间比率不冒充留存 -->
    <section v-if="errandFunnelSteps.length > 0" class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">{{ t('admin.v2.overview.funnelErrandTitle') }}</h3>
        <span class="v2-overview__note">{{ t('admin.v2.overview.funnelErrandNote') }}</span>
      </div>
      <div class="v2-overview__funnel">
        <div v-for="(step, index) in errandFunnelSteps" :key="step.key" class="v2-overview__funnel-step">
          <div class="v2-overview__funnel-head">
            <span class="v2-overview__funnel-label">{{ step.label }}</span>
            <strong class="v2-overview__funnel-count">{{ step.count }}</strong>
          </div>
          <div class="v2-overview__funnel-bar">
            <span :style="{ width: `${step.width}%` }" />
          </div>
          <span v-if="index > 0" class="v2-overview__funnel-rate">
            {{ t('admin.v2.overview.funnelRate', { rate: step.rate }) }}
          </span>
        </div>
      </div>
    </section>

    <!-- 待办与队列：列表契约只有游标分页、没有总数，所以展示的是"各队列最新条目"而不是编一个数字 -->
    <section class="v2-overview__section">
      <div class="v2-overview__section-head">
        <h3 class="v2-overview__section-title">
          {{ t('admin.v2.overview.todoTitle') }}
        </h3>
        <span class="v2-overview__note">{{ t('admin.v2.overview.todoNote') }}</span>
      </div>
      <div class="v2-overview__queues">
        <el-card
          v-for="queue in queues"
          :key="queue.key"
          class="v2-overview__queue"
          :class="{ 'v2-overview__queue--empty': queue.phase === 'success' && queue.items.length === 0 }"
        >
          <div class="v2-overview__queue-head">
            <span class="v2-overview__queue-title">{{ queue.title }}</span>
            <el-button
              link
              type="primary"
              @click="go(queue.path)"
            >
              {{ t('admin.v2.overview.goto') }}
            </el-button>
          </div>

          <div
            v-if="queue.phase === 'loading'"
            class="v2-overview__queue-phase"
          >
            {{ t('admin.v2.common.loading') }}
          </div>
          <div
            v-else-if="queue.phase === 'error'"
            class="v2-overview__queue-phase v2-overview__queue-phase--error"
          >
            <p>{{ queue.errorText }}</p>
            <el-button
              size="small"
              @click="reloadQueues"
            >
              {{ t('admin.v2.common.retry') }}
            </el-button>
          </div>
          <div
            v-else-if="queue.items.length === 0"
            class="v2-overview__queue-phase v2-overview__queue-phase--clear"
          >
            {{ t('admin.v2.overview.empty') }}
          </div>
          <ul
            v-else
            class="v2-overview__queue-list"
          >
            <li
              v-for="item in queue.items"
              :key="item.id"
              class="v2-overview__queue-item"
              data-test="queue-item"
              @click="goItem(queue, item)"
            >
              <div class="v2-overview__queue-item-main">
                <span class="v2-overview__queue-item-text">{{ item.primary }}</span>
                <span
                  v-if="item.secondary"
                  class="v2-overview__queue-item-sub"
                >{{ item.secondary }}</span>
              </div>
              <div class="v2-overview__queue-item-side">
                <el-tag
                  v-if="item.tagText"
                  size="small"
                  :type="item.tagType ?? 'info'"
                >
                  {{ item.tagText }}
                </el-tag>
                <span
                  v-if="item.time"
                  class="v2-overview__queue-item-time"
                >{{ item.time }}</span>
              </div>
            </li>
          </ul>
          <p
            v-if="queue.note"
            class="v2-overview__queue-note"
          >
            {{ queue.note }}
          </p>
        </el-card>
      </div>
    </section>

    <!-- 功能导航：所有管理能力都在左侧菜单分组里；这里是高频入口的直达卡片 -->
    <section class="v2-overview__section">
      <h3 class="v2-overview__section-title">
        {{ t('admin.v2.overview.shortcutTitle') }}
      </h3>
      <div class="v2-overview__shortcuts">
        <button
          v-for="shortcut in SHORTCUTS"
          :key="shortcut.path"
          type="button"
          class="v2-overview__shortcut"
          @click="go(shortcut.path)"
        >
          <el-icon
            class="v2-overview__shortcut-icon"
            size="22"
          >
            <component :is="iconOf(shortcut.icon)" />
          </el-icon>
          <span class="v2-overview__shortcut-title">{{ shortcut.title }}</span>
          <span class="v2-overview__shortcut-desc">{{ shortcut.desc }}</span>
        </button>
      </div>
    </section>

    <!-- 指标字典（M2-4）：每个 KPI 的定义/数据源/窗口口径集中说明，管理员据此判断能不能横向比较 -->
    <el-drawer v-model="metricDictVisible" :title="t('admin.v2.overview.metricDictTitle')" size="620px">
      <p class="v2-overview__note">{{ t('admin.v2.overview.metricDictIntro') }}</p>
      <el-table :data="metricDictionary" size="small" border>
        <el-table-column prop="label" :label="t('admin.v2.overview.metricDictColMetric')" width="120" />
        <el-table-column prop="definition" :label="t('admin.v2.overview.metricDictColDefinition')" min-width="220" />
        <el-table-column prop="source" :label="t('admin.v2.overview.metricDictColSource')" width="140" />
        <el-table-column prop="window" :label="t('admin.v2.overview.metricDictColWindow')" width="110" />
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 运营概况（登录落地页）。
 *
 * 与数据看板的分工：看板页是 stats/overview 的完整契约呈现（含 tenants 表与口径说明）；
 * 本页是运营者的第一屏——同一份指标换成 KPI 卡，加上六个待办队列的存量计数、
 * 最新条目与模块直达入口。
 *
 * 诚实边界（与全仓口径一致）：
 *  - 时间窗（今天/昨天/近7天/近30天/自定义）永远发显式 from/to（V69：契约注明成对给出时
 *    优先于 rangeDays）；rangeDays 只作为窗口解析失败时的内部回退参数；
 *  - 待办存量计数来自 stats/overview 的 queues（存量口径，不看时间窗）；未下发显示 —，不编数字；
 *  - 列表契约只有游标分页（禁止 total），所以待办卡片展示"最新一页条目"，与计数各说各的事实；
 *  - 举报列表没有服务端状态筛选（契约无该参数），PENDING 是本地筛出来的，必须标注；
 *  - 队列之间用 allSettled 隔离：一个队列 403/失败不拖垮整页，各自显示失败与重试。
 */
import { computed, onMounted, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElNotification } from 'element-plus'
import { subscribeReviewNotifications } from '../../shared/reviewNotifications'
import { currentV2BaseUrl } from '../../api/client'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet, Odometer, TrendCharts,
} from '@element-plus/icons-vue'
import { me } from '../../api/auth'
import {
  statsOverview, listAdminContents, listAdminReports, listAdminVerifications,
  listSecondhandReviewQueue, listFeedback, listErrandRescueQueue,
  type AdminStatsOverview,
} from '../../api/admin'
import type { components } from '@api-schema'
import { describeLoadFailure } from '../shared/errors'
import type { TagType } from '../shared/format'
import {
  formatMoneyMinor, formatRfc3339, contentStateText, feedbackCategoryText,
  blockReasonText, riskLevelText,
} from '../shared/format'

type Schemas = components['schemas']
type StatMetrics = Schemas['StatMetrics']
type AdminContentRecord = Schemas['AdminContentRecord']
type AdminReportRow = Schemas['AdminReport']
type StudentVerification = Schemas['StudentVerification']
type SecondhandListing = Schemas['SecondhandListing']
type FeedbackRow = Schemas['Feedback']
type AdminErrandOrderRow = Schemas['AdminErrandOrderRow']
type AdminQueuesOverview = Schemas['AdminQueuesOverview']
type AdminDailySeriesPoint = Schemas['AdminDailySeriesPoint']
/** statsOverview 的查询参数直接取 API 函数签名的第一参（契约 ListQuery<'adminStatsOverview'>）。 */
type StatsOverviewQuery = Parameters<typeof statsOverview>[0]

const { t } = useI18n()
const router = useRouter()

/** 待办卡片一次取几条：给概览扫一眼用的宽度，处理动作去各自的队列页做。 */
const QUEUE_LIMIT = 5
/** 举报没有服务端状态筛选：本地筛 PENDING 的取样窗口。 */
const REPORT_SAMPLE_LIMIT = 20

/** 契约 rangeDays 的边界（minimum 1, maximum 366）：只作为显式 from/to 不可用时的内部回退。 */
const FALLBACK_RANGE_LIMITS = { min: 1, max: 366 } as const
const DAY_MS = 86_400_000

/** 时间窗预设：统一落成显式 from/to（契约：成对给出时优先于 rangeDays）。 */
type WindowPreset = 'today' | 'yesterday' | 'last7' | 'last30'

const WINDOW_PRESET_TEXT: Record<WindowPreset, string> = {
  today: t('admin.v2.overview.presetToday'),
  yesterday: t('admin.v2.overview.presetYesterday'),
  last7: t('admin.v2.overview.presetLast7'),
  last30: t('admin.v2.overview.presetLast30'),
}

type Phase = 'loading' | 'error' | 'success'

interface QueueItemView {
  id: string
  primary: string
  secondary?: string
  time?: string
  tagText?: string
  tagType?: TagType
}

interface QueueView {
  key: string
  title: string
  path: string
  phase: Phase
  items: QueueItemView[]
  /**
   * 点条目时把 item.id 作为这个 query 键带过去（深链到那一条）。
   * 只有语义对得上的队列才填：内容队列的 id 就是 contentId，举报/认证/反馈那些 id
   * 各自另有含义，不共用一个 query 名——留空即维持"跳到该队列列表"的原行为。
   */
  itemQueryKey?: string
  /** 本地筛选等必须让管理员看见的口径说明 */
  note: string
  errorText: string
}

const statsPhase = ref<Phase>('loading')
const statsErrorText = ref('')
const overview = ref<AdminStatsOverview | null>(null)
/** 默认窗口：近7天。选自定义时置空（预设取消选中）。 */
const preset = ref<WindowPreset | ''>('last7')
/** 自定义区间（YYYY-MM-DD，含起止）：起始 00:00 → 结束日 +1 天 00:00（终点不含）。 */
const customRange = ref<[string, string] | null>(null)
/** 内部回退参数：只在 from/to 解析失败时兜底发送。 */
const rangeDays = ref(7)

const adminName = ref('')
const welcomeText = computed(() => {
  const base = t('admin.v2.overview.welcome', { name: adminName.value || t('admin.administrator') })
  return base
})

function go(path: string, query?: Record<string, string>): void {
  void router.push(query === undefined ? path : { path, query })
}

/** 队列条目：该队列声明了深链 query 键就点到那一条，否则维持跳列表。 */
function goItem(queue: QueueView, item: QueueItemView): void {
  const key = queue.itemQueryKey
  if (!key) {
    go(queue.path)
    return
  }
  void router.push({ path: queue.path, query: { [key]: item.id } })
}

// ── KPI：与数据看板同一组 totals 指标 ─────────────────────────
const kpiCards = computed(() => {
  const metrics: StatMetrics | undefined = overview.value?.totals
  const absent = t('admin.v2.common.notIssued')
  return [
    { key: 'activeUsers', label: t('admin.v2.overview.kpiActiveUsers'), value: countText(metrics?.activeUserCount, absent), absent: metrics?.activeUserCount === undefined },
    { key: 'newContent', label: t('admin.v2.overview.kpiNewContent'), value: countText(metrics?.newContentCount, absent), absent: metrics?.newContentCount === undefined },
    { key: 'publishedContent', label: t('admin.v2.overview.kpiPublishedContent'), value: countText(metrics?.publishedContentCount, absent), absent: metrics?.publishedContentCount === undefined },
    { key: 'newVerifications', label: t('admin.v2.overview.kpiNewVerifications'), value: countText(metrics?.newVerificationCount, absent), absent: metrics?.newVerificationCount === undefined },
    { key: 'orders', label: t('admin.v2.overview.kpiOrders'), value: countText(metrics?.orderCount, absent), absent: metrics?.orderCount === undefined },
    { key: 'gmv', label: t('admin.v2.overview.kpiGmv'), value: metrics?.gmvAmountMinor === undefined ? absent : formatMoneyMinor(metrics.gmvAmountMinor, metrics.currency), absent: metrics?.gmvAmountMinor === undefined },
    { key: 'refund', label: t('admin.v2.overview.kpiRefund'), value: metrics?.refundAmountMinor === undefined ? absent : formatMoneyMinor(metrics.refundAmountMinor, metrics.currency), absent: metrics?.refundAmountMinor === undefined },
  ]
})

/**
 * 指标字典（M2-4）：与 JooqAdminReadGateway 的实现逐项对齐——定义、数据源、窗口。
 * "当前登录账号"是快照口径（device_session.status=ACTIVE 的去重 account_id），不随窗口变化；
 * 把它写成窗口指标会让管理员把"在登"误读成"窗口内活跃"，因此字典明确标注 SNAPSHOT。
 */
const metricDictVisible = ref(false)
const metricDictionary = computed(() => [
  {
    key: 'activeUsers',
    label: t('admin.v2.overview.kpiActiveUsers'),
    definition: t('admin.v2.overview.metricDictActive'),
    source: 'device_session',
    window: t('admin.v2.overview.metricDictWindowSnapshot'),
  },
  {
    key: 'newContent',
    label: t('admin.v2.overview.kpiNewContent'),
    definition: t('admin.v2.overview.metricDictNewContent'),
    source: 'content.created_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'publishedContent',
    label: t('admin.v2.overview.kpiPublishedContent'),
    definition: t('admin.v2.overview.metricDictPublishedContent'),
    source: 'content.state',
    window: t('admin.v2.overview.metricDictWindowAll'),
  },
  {
    key: 'newVerifications',
    label: t('admin.v2.overview.kpiNewVerifications'),
    definition: t('admin.v2.overview.metricDictNewVerification'),
    source: 'student_verification.applied_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'orders',
    label: t('admin.v2.overview.kpiOrders'),
    definition: t('admin.v2.overview.metricDictOrders'),
    source: 'secondhand_order / errand_order',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'gmv',
    label: t('admin.v2.overview.kpiGmv'),
    definition: t('admin.v2.overview.metricDictGmv'),
    source: 'order.amount_minor',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'refund',
    label: t('admin.v2.overview.kpiRefund'),
    definition: t('admin.v2.overview.metricDictRefund'),
    source: 'refund_order.state=SUCCEEDED',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'newUser',
    label: t('admin.v2.overview.colNewUser'),
    definition: t('admin.v2.overview.metricDictNewUser'),
    source: 'account.created_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'newSession',
    label: t('admin.v2.overview.colNewSession'),
    definition: t('admin.v2.overview.metricDictNewSession'),
    source: 'device_session.issued_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
])

function countText(value: number | undefined, absent: string): string {
  return value === undefined ? absent : String(value)
}

function scopeText(scope: AdminStatsOverview['scope']): string {
  return scope === 'PLATFORM' ? t('admin.v2.overview.scopePlatform') : t('admin.v2.overview.scopeCurrent')
}

// ── 时间窗：预设/自定义 → 显式 from/to ────────────────────────

/** 本地自然日 00:00 → UTC 时刻（ISO 字符串）。日界按管理员本地时区，时刻本身是绝对瞬间。 */
function localDayStartISO(year: number, month: number, day: number): string {
  return new Date(year, month, day).toISOString()
}

interface StatsWindow {
  from: string
  to: string
}

/**
 * 显式统计窗：
 *  - 今天 = 本地今天 00:00 → 现在；昨天 = 昨天 00:00 → 今天 00:00；
 *  - 近7天/近30天 = 现在 - 7d/30d → 现在；
 *  - 自定义 = 起始日 00:00 → 结束日 +1 天 00:00（终点不含）。
 * 解析不出（自定义被清了一半）时返回 null，由调用方回退 rangeDays。
 */
const statsWindow = computed<StatsWindow | null>(() => {
  const now = new Date()
  const custom = customRange.value
  if (custom) {
    const [start, end] = custom
    if (!start || !end) return null
    const [sy, sm, sd] = start.split('-').map(Number)
    const [ey, em, ed] = end.split('-').map(Number)
    if (!sy || !sm || !sd || !ey || !em || !ed) return null
    return {
      from: localDayStartISO(sy, sm - 1, sd),
      to: localDayStartISO(ey, em - 1, ed + 1),
    }
  }
  switch (preset.value) {
    case 'today':
      return {
        from: localDayStartISO(now.getFullYear(), now.getMonth(), now.getDate()),
        to: now.toISOString(),
      }
    case 'yesterday': {
      const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate())
      return {
        from: localDayStartISO(todayStart.getFullYear(), todayStart.getMonth(), todayStart.getDate() - 1),
        to: todayStart.toISOString(),
      }
    }
    case 'last7':
      return { from: new Date(now.getTime() - 7 * DAY_MS).toISOString(), to: now.toISOString() }
    case 'last30':
      return { from: new Date(now.getTime() - 30 * DAY_MS).toISOString(), to: now.toISOString() }
    default:
      return null
  }
})

/** KPI 标题里的窗口文案：自定义给出日期区间，其余给预设名。 */
const windowLabel = computed(() => {
  const custom = customRange.value
  if (custom && custom[0] && custom[1]) return `${custom[0]} ~ ${custom[1]}`
  return preset.value ? WINDOW_PRESET_TEXT[preset.value] : t('admin.v2.overview.windowNearDays', { n: rangeDays.value })
})

/** rangeDays 仅作为 from/to 不可用时的内部回退参数；跟随所选窗口同步，契约上限 366。 */
function syncFallbackRangeDays(): void {
  if (preset.value === 'today' || preset.value === 'yesterday') rangeDays.value = 1
  else if (preset.value === 'last7') rangeDays.value = 7
  else if (preset.value === 'last30') rangeDays.value = 30
  else if (customRange.value?.[0] && customRange.value?.[1]) {
    const spanMs = Date.parse(`${customRange.value[1]}T00:00:00`) - Date.parse(`${customRange.value[0]}T00:00:00`)
    const days = Number.isFinite(spanMs) ? Math.round(spanMs / DAY_MS) + 1 : 1
    rangeDays.value = Math.min(FALLBACK_RANGE_LIMITS.max, Math.max(FALLBACK_RANGE_LIMITS.min, days))
  }
}

async function reloadStats(): Promise<void> {
  statsPhase.value = 'loading'
  statsErrorText.value = ''
  try {
    const windowRange = statsWindow.value
    // 预设与自定义永远发显式 from/to；rangeDays 只在窗口解析失败时兜底
    const query: StatsOverviewQuery = windowRange ?? { rangeDays: rangeDays.value }
    overview.value = await statsOverview(query)
    statsPhase.value = 'success'
  } catch (cause) {
    overview.value = null
    statsErrorText.value = describeLoadFailure(cause)
    statsPhase.value = 'error'
  }
}

// ── 待办存量：queues 六格计数（存量口径，不看时间窗） ──────────

interface QueueCountCard {
  key: keyof AdminQueuesOverview
  label: string
  path: string
  query?: Record<string, string>
  count: number
  /** 服务端未下发 queues 时的显式缺位：显示 —，不编 0 */
  absent: boolean
  /** 已超SLA：计数 > 0 时整卡标红 */
  danger: boolean
  /** 内容待审核：首页必须一眼看到的格子 */
  prominent: boolean
}

const QUEUE_COUNT_DEFS: readonly {
  key: QueueCountCard['key']
  label: string
  path: string
  /** 带上就按条件进队列，不带就是原来的整串列表 */
  query?: Record<string, string>
  prominent?: boolean
}[] = [
  {
    key: 'pendingContentCount',
    label: t('admin.v2.overview.queuePendingContent'),
    path: '/v2/contents',
    query: { state: 'UNDER_REVIEW' },
    prominent: true,
  },
  // 服务端没有"只看超时"这个过滤参数（属契约改动，台账 §81.12 留了口径），
  // 所以这枚只能把人送到待审队列——那一列自己会把"已超时 X 小时"标红，不再让他在全量里翻。
  {
    key: 'overdueContentCount',
    label: t('admin.v2.overview.queueOverdueContent'),
    path: '/v2/contents',
    query: { state: 'UNDER_REVIEW' },
  },
  { key: 'pendingReportCount', label: t('admin.v2.overview.queuePendingReport'), path: '/v2/reports' },
  { key: 'pendingVerificationCount', label: t('admin.v2.overview.queuePendingVerification'), path: '/v2/verifications' },
  { key: 'pendingSecondhandReviewCount', label: t('admin.v2.overview.queueSecondhandReview'), path: '/v2/secondhand-review' },
  { key: 'openFeedbackCount', label: t('admin.v2.overview.queueOpenFeedback'), path: '/v2/feedback' },
  { key: 'pendingApprovalCount', label: t('admin.v2.overview.queuePendingApproval'), path: '/v2/approvals' },
]

const queueCountCards = computed<QueueCountCard[]>(() => {
  const stock = overview.value?.queues
  return QUEUE_COUNT_DEFS.map(def => ({
    key: def.key,
    label: def.label,
    path: def.path,
    query: def.query,
    count: stock?.[def.key] ?? 0,
    absent: stock?.[def.key] === undefined,
    danger: def.key === 'overdueContentCount' && (stock?.[def.key] ?? 0) > 0,
    prominent: def.prominent === true,
  }))
})

interface FunnelStep {
  key: string
  label: string
  count: number
  width: number
  rate: string
}

/**
 * 二手转化漏斗：四步是窗口内独立事实，比率只表达"相邻两步的数量比"，
 * 不是同一批商品的 cohort 留存（发布数本来就不等于下单数）。
 * 宽度以第一步为 100%；第一步为 0 时全部 0 宽，数字仍然可见。
 */
function buildFunnelSteps<T extends Record<string, number>>(
  source: T,
  defs: ReadonlyArray<{ key: keyof T; label: string }>,
): FunnelStep[] {
  const base = Math.max(Number(source[defs[0].key]), 1)
  return defs.map((def, index) => {
    const count = Number(source[def.key] ?? 0)
    const previous = index === 0 ? null : Number(source[defs[index - 1].key] ?? 0)
    const rate = previous === null
      ? ''
      : previous === 0
        ? '—'
        : `${((count / previous) * 100).toFixed(1)}%`
    return {
      key: String(def.key),
      label: def.label,
      count,
      width: Math.min(100, Math.round((count / base) * 100)),
      rate,
    }
  })
}

const funnelSteps = computed<FunnelStep[]>(() => {
  const funnel = overview.value?.funnel
  if (!funnel) return []
  return buildFunnelSteps(funnel, [
    { key: 'listingCreatedCount', label: t('admin.v2.overview.funnelListing') },
    { key: 'orderCreatedCount', label: t('admin.v2.overview.funnelOrder') },
    { key: 'orderPaidCount', label: t('admin.v2.overview.funnelPaid') },
    { key: 'orderCompletedCount', label: t('admin.v2.overview.funnelCompleted') },
  ])
})

const errandFunnelSteps = computed<FunnelStep[]>(() => {
  const funnel = overview.value?.funnel
  if (!funnel) return []
  return buildFunnelSteps(funnel, [
    { key: 'errandOrderCreatedCount', label: t('admin.v2.overview.funnelErrandCreated') },
    { key: 'errandOrderAcceptedCount', label: t('admin.v2.overview.funnelErrandAccepted') },
    { key: 'errandOrderDeliveredCount', label: t('admin.v2.overview.funnelErrandDelivered') },
    { key: 'errandOrderCompletedCount', label: t('admin.v2.overview.funnelErrandCompleted') },
  ])
})

// ── 按天明细：series 按 UTC 自然日，窗口内没事实的日期由前端补 0 ──

interface SeriesRow {
  date: string
  newContentCount: number
  newVerificationCount: number
  newSessionCount: number
  newUserCount: number | undefined
  orderCount: number
  gmvText: string
}

/** [startDay, endDayExclusive) 的 UTC 自然日列表；跨度超 366 天或日期不合法返回 null。 */
function utcDayList(startDay: string, endDayExclusive: string): string[] | null {
  const start = Date.parse(`${startDay}T00:00:00Z`)
  const end = Date.parse(`${endDayExclusive}T00:00:00Z`)
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) return null
  if ((end - start) / DAY_MS > 366) return null
  const days: string[] = []
  for (let t = start; t < end; t += DAY_MS) days.push(new Date(t).toISOString().slice(0, 10))
  return days
}

const seriesRows = computed<SeriesRow[]>(() => {
  const points: AdminDailySeriesPoint[] | undefined = overview.value?.series
  if (!points || points.length === 0) return []
  const currency = overview.value?.totals.currency
  const toRow = (point: AdminDailySeriesPoint): SeriesRow => ({
    date: point.date,
    newContentCount: point.newContentCount,
    newVerificationCount: point.newVerificationCount,
    newSessionCount: point.newSessionCount,
    // 旧服务端不下发这一格：保留 undefined（页面显示"未下发"），不拿会话数冒充新增用户
    newUserCount: point.newUserCount,
    orderCount: point.orderCount,
    gmvText: formatMoneyMinor(point.gmvAmountMinor, currency),
  })
  const byDate = new Map(points.map(point => [point.date, point]))
  const windowRange = statsWindow.value
  const days = windowRange ? utcDayList(windowRange.from.slice(0, 10), windowRange.to.slice(0, 10)) : null
  // ≤92 天的窗口逐日补 0；更长的窗口只展示服务端下发的日期（升序进来，倒序出去）
  const source = days && days.length > 0 && days.length <= 92
    ? days
    : points.map(point => point.date).sort((a, b) => a.localeCompare(b))
  return source.slice().reverse().map((day) => {
    const point = byDate.get(day)
    return toRow(point ?? {
      date: day, newContentCount: 0, newVerificationCount: 0, newSessionCount: 0, newUserCount: 0,
      orderCount: 0, gmvAmountMinor: 0,
      // 补零日的币种与 totals 同源（缺格时按空串出，金额 0 无币种可声称，展示层仍走 totals）
      currency: currency ?? '',
    })
  })
})

// ── 今日速览 + 告警汇总 + 近7天趋势（全部派生自单次 statsOverview，不新增请求） ──

const TREND_DAYS = 7

/**
 * 近 7 个 UTC 自然日（以序列最新一日为锚向前补零）：
 * 契约约定没发生事实的日期由前端补 0；图表与"今日"卡共用这一份升序序列。
 */
const trendPoints = computed<AdminDailySeriesPoint[]>(() => {
  const raw = overview.value?.series ?? []
  if (raw.length === 0) return []
  const byDate = new Map(raw.map(point => [point.date, point]))
  const dates = raw.map(point => point.date).sort()
  const last = dates[dates.length - 1]
  const [y, m, d] = last.split('-').map(Number)
  const currency = overview.value?.totals.currency ?? ''
  const filled: AdminDailySeriesPoint[] = []
  for (let i = TREND_DAYS - 1; i >= 0; i -= 1) {
    const key = new Date(Date.UTC(y, m - 1, d - i)).toISOString().slice(0, 10)
    filled.push(byDate.get(key) ?? {
      date: key, newContentCount: 0, newVerificationCount: 0,
      newSessionCount: 0, newUserCount: 0, orderCount: 0, gmvAmountMinor: 0, currency,
    })
  }
  return filled
})

const todayPoint = computed(() => trendPoints.value[trendPoints.value.length - 1])
const yesterdayPoint = computed(() => trendPoints.value[trendPoints.value.length - 2])
const todayDate = computed(() => todayPoint.value?.date ?? '')

/** 环比：今日 vs 昨日；昨日缺失或为 0 时返回 null（前端不编百分比）。 */
function dod(today: number | undefined, yesterday: number | undefined): { text: string; up: boolean } | null {
  if (today === undefined || yesterday === undefined || yesterday === 0) return null
  const pct = ((today - yesterday) / yesterday) * 100
  const up = pct >= 0
  return { text: `${up ? '+' : ''}${pct.toFixed(1)}%`, up }
}

interface TodayCard {
  key: string
  label: string
  value: string
  absent: boolean
  dod: { text: string; up: boolean } | null
}

const todayCards = computed<TodayCard[]>(() => {
  const cur = todayPoint.value
  const prev = yesterdayPoint.value
  const stock = overview.value?.queues
  const curOrders = cur?.orderCount
  const curUsers = cur?.newUserCount
  const curGmv = cur?.gmvAmountMinor
  return [
    {
      key: 'orders',
      label: t('admin.v2.overview.todayOrders'),
      value: curOrders === undefined ? t('admin.v2.common.notIssued') : String(curOrders),
      absent: curOrders === undefined,
      dod: dod(curOrders, prev?.orderCount),
    },
    {
      key: 'newUsers',
      label: t('admin.v2.overview.todayNewUsers'),
      value: curUsers === undefined ? t('admin.v2.common.notIssued') : String(curUsers),
      absent: curUsers === undefined,
      dod: dod(curUsers, prev?.newUserCount),
    },
    {
      key: 'gmv',
      label: t('admin.v2.overview.todayGmv'),
      value: curGmv === undefined ? t('admin.v2.common.notIssued') : formatMoneyMinor(curGmv, cur?.currency),
      absent: curGmv === undefined,
      dod: dod(curGmv, prev?.gmvAmountMinor),
    },
    {
      key: 'pendingContent',
      label: t('admin.v2.overview.todayPendingContent'),
      value: stock?.pendingContentCount === undefined ? t('admin.v2.common.notIssued') : String(stock.pendingContentCount),
      absent: stock?.pendingContentCount === undefined,
      dod: null,
    },
    {
      key: 'pendingDisputes',
      label: t('admin.v2.overview.todayPendingDisputes'),
      value: stock?.pendingReportCount === undefined ? t('admin.v2.common.notIssued') : String(stock.pendingReportCount),
      absent: stock?.pendingReportCount === undefined,
      dod: null,
    },
  ]
})

interface AlertRow {
  key: string
  label: string
  badgeText: string
  danger: boolean
  path: string
  query?: Record<string, string>
  note?: string
  /** 服务端未下发该计数：不画 Badge（原来画成"深色胶囊 + —"，看起来像可点按钮） */
  empty?: boolean
  emptyHint?: string
}

const alertRows = computed<AlertRow[]>(() => {
  const stock = overview.value?.queues
  // 异常订单：后端 queues 已下发未处置救援任务存量（errand_sla_task.status=OPEN），不再拿首屏条数近似。
  const rescueCount = stock?.openRescueTaskCount
  const pendingContent = stock?.pendingContentCount
  const pendingDispute = stock?.pendingReportCount
  return [
    {
      key: 'content',
      label: t('admin.v2.overview.alertPendingContent'),
      badgeText: pendingContent === undefined ? '—' : String(pendingContent),
      danger: (pendingContent ?? 0) > 0,
      path: '/v2/contents',
      query: { state: 'UNDER_REVIEW' },
      empty: pendingContent === undefined,
    },
    {
      key: 'dispute',
      label: t('admin.v2.overview.alertPendingDisputes'),
      badgeText: pendingDispute === undefined ? '—' : String(pendingDispute),
      danger: (pendingDispute ?? 0) > 0,
      path: '/v2/reports',
      empty: pendingDispute === undefined,
    },
    {
      key: 'abnormal',
      label: t('admin.v2.overview.alertAbnormalOrders'),
      badgeText: rescueCount === undefined ? '—' : String(rescueCount),
      danger: (rescueCount ?? 0) > 0,
      path: '/v2/errand',
      note: t('admin.v2.overview.alertAbnormalNote'),
      empty: rescueCount === undefined,
    },
  ]
})

// ── SVG 趋势几何（viewBox 320x180，纯计算，无 echarts 生命周期） ──

const CHART_W = 320
const CHART_H = 180
const CHART_PAD_L = 16
const CHART_PAD_B = 24
const CHART_PAD_T = 12

const orderLine = computed(() => {
  const pts = trendPoints.value
  if (pts.length === 0) return null
  const max = Math.max(1, ...pts.map(p => p.orderCount))
  const innerW = CHART_W - CHART_PAD_L * 2
  const innerH = CHART_H - CHART_PAD_T - CHART_PAD_B
  const stepX = pts.length > 1 ? innerW / (pts.length - 1) : 0
  const points = pts.map((p, i) => {
    const x = CHART_PAD_L + i * stepX
    const y = CHART_PAD_T + innerH - (p.orderCount / max) * innerH
    return [Number(x.toFixed(1)), Number(y.toFixed(1))] as const
  })
  return {
    polyline: points.map(pt => `${pt[0]},${pt[1]}`).join(' '),
    points,
    stepX,
    labels: pts.map(p => p.date.slice(5)),
  }
})

const userBars = computed(() => {
  const pts = trendPoints.value
  if (pts.length === 0) return null
  const max = Math.max(1, ...pts.map(p => p.newSessionCount))
  const innerW = CHART_W - CHART_PAD_L * 2
  const innerH = CHART_H - CHART_PAD_T - CHART_PAD_B
  const slot = innerW / pts.length
  const barW = Math.max(4, slot * 0.6)
  const bars = pts.map((p) => {
    const h = (p.newSessionCount / max) * innerH
    const x = CHART_PAD_L + pts.indexOf(p) * slot + (slot - barW) / 2
    const y = CHART_PAD_T + innerH - h
    return { x: Number(x.toFixed(1)), y: Number(y.toFixed(1)), w: Number(barW.toFixed(1)), h: Number(Math.max(0, h).toFixed(1)), label: p.date.slice(5) }
  })
  return { bars }
})

// ── 待办队列：六路并行，彼此隔离 ───────────────────────────────
const VERIFICATION_TYPE_TEXT: Record<string, string> = {
  STUDENT_CARD: t('admin.v2.overview.verificationStudentCard'),
  ENROLLMENT_PROOF: t('admin.v2.overview.verificationEnrollmentProof'),
  OFFLINE_COUNTER: t('admin.v2.overview.verificationOfflineCounter'),
  EDU_EMAIL: t('admin.v2.overview.verificationEduEmail'),
  ACADEMIC_NETWORK: t('admin.v2.overview.verificationAcademicNetwork'),
}

const REPORT_REASON_TEXT: Record<string, string> = {
  SPAM: t('admin.v2.overview.reportReasonSpam'),
  HARASSMENT: t('admin.v2.overview.reportReasonHarassment'),
  FRAUD: t('admin.v2.overview.reportReasonFraud'),
  PRIVACY_LEAK: t('admin.v2.overview.reportReasonPrivacyLeak'),
  ILLEGAL: t('admin.v2.overview.reportReasonIllegal'),
  OTHER: t('admin.v2.overview.reportReasonOther'),
}

function makeQueue(key: string, title: string, path: string, itemQueryKey?: string): QueueView {
  // 必须是 reactive 代理：fillQueue 通过这些模块级 const 写入，普通对象会绕过 ref 内层
  // 代理，phase/items 不触发重渲染——队列卡停在"加载中…"，直到页面别处恰好引起一次渲染。
  return reactive({ key, title, path, itemQueryKey, phase: 'loading', items: [], note: '', errorText: '' })
}

const queueContents = makeQueue('contents', t('admin.v2.overview.queueContents'), '/v2/contents', 'contentId')
const queueReports = makeQueue('reports', t('admin.v2.overview.queueReports'), '/v2/reports')
const queueVerifications = makeQueue('verifications', t('admin.v2.overview.queueVerifications'), '/v2/verifications')
const queueSecondhand = makeQueue('secondhand', t('admin.v2.overview.queueSecondhand'), '/v2/secondhand-review')
const queueFeedback = makeQueue('feedback', t('admin.v2.overview.queueFeedback'), '/v2/feedback')
const queueRescue = makeQueue('rescue', t('admin.v2.overview.queueRescue'), '/v2/errand')

const queues = ref<QueueView[]>([
  queueContents, queueReports, queueVerifications, queueSecondhand, queueFeedback, queueRescue,
])

function fillQueue<T>(
  queue: QueueView,
  settled: PromiseSettledResult<{ items: T[] }>,
  toView: (row: T) => QueueItemView,
  note = '',
  keep?: (row: T) => boolean,
): void {
  queue.note = note
  if (settled.status === 'rejected') {
    queue.phase = 'error'
    queue.items = []
    queue.errorText = describeLoadFailure(settled.reason)
    return
  }
  queue.phase = 'success'
  queue.errorText = ''
  queue.items = settled.value.items
    .filter(row => keep?.(row) ?? true)
    .slice(0, QUEUE_LIMIT)
    .map(toView)
}

/**
 * 队列刷新单飞 + 尾随合并：
 *  - 同一时刻只允许一轮 6 个列表请求在飞（SSE 事件/手动刷新/首屏可能同时到达）；
 *  - 在飞期间又有刷新请求 ⇒ 记一次尾随，待当前轮结束后**再补一轮**，不会漏掉最新事件；
 *  - 没有代次覆盖问题：旧轮结果在新一轮开始前已经写回，且新一轮读到的是最新数据。
 */
let queuesInFlight: Promise<void> | null = null
let queuesRerunRequested = false

function reloadQueues(): Promise<void> {
  if (queuesInFlight) {
    queuesRerunRequested = true
    return queuesInFlight
  }
  queuesInFlight = (async () => {
    try {
      do {
        queuesRerunRequested = false
        await fetchQueuesOnce()
      } while (queuesRerunRequested)
    } finally {
      queuesInFlight = null
    }
  })()
  return queuesInFlight
}

async function fetchQueuesOnce(): Promise<void> {
  for (const queue of queues.value) {
    queue.phase = 'loading'
    queue.errorText = ''
  }
  const [contents, reports, verifications, secondhand, feedback, rescue] = await Promise.allSettled([
    listAdminContents({ reviewOnly: true, limit: QUEUE_LIMIT }),
    listAdminReports({ limit: REPORT_SAMPLE_LIMIT }),
    listAdminVerifications({ status: 'PENDING', limit: QUEUE_LIMIT }),
    listSecondhandReviewQueue({ state: 'REVIEWING', limit: QUEUE_LIMIT }),
    listFeedback({ state: 'OPEN', limit: QUEUE_LIMIT }),
    listErrandRescueQueue({ limit: QUEUE_LIMIT }),
  ])

  fillQueue(queueContents, contents, (row: AdminContentRecord) => ({
    id: row.contentId,
    primary: row.title || contentStateText(row.state),
    secondary: row.author?.handle,
    time: formatRfc3339(row.submittedAt),
    tagText: contentStateText(row.state),
  }))

  // 举报列表契约没有状态筛选参数：PENDING 从最新 20 条里本地筛，说明必须跟着展示
  const reportNote = t('admin.v2.overview.reportsLocalNote', { n: REPORT_SAMPLE_LIMIT })
  fillQueue(queueReports, reports, (row: AdminReportRow) => ({
    id: row.id,
    primary: `${REPORT_REASON_TEXT[row.reason] ?? row.reason} · ${row.targetType === 'COMMENT' ? t('admin.v2.overview.targetComment') : t('admin.v2.overview.targetContent')}`,
    time: formatRfc3339(row.createdAt),
    tagText: row.status,
  }), reportNote, (row) => row.status === 'PENDING')

  fillQueue(queueVerifications, verifications, (row: StudentVerification) => ({
    id: row.id,
    primary: VERIFICATION_TYPE_TEXT[row.verificationType ?? ''] ?? row.verificationType ?? row.id,
    secondary: row.studentNumberMasked,
    time: formatRfc3339(row.submittedAt),
    tagText: row.status,
  }))

  fillQueue(queueSecondhand, secondhand, (row: SecondhandListing) => ({
    id: row.id,
    primary: row.title,
    secondary: row.seller?.handle,
    time: formatRfc3339(row.createdAt),
    tagText: formatMoneyMinor(row.priceAmountMinor, row.currency),
    tagType: 'warning',
  }))

  fillQueue(queueFeedback, feedback, (row: FeedbackRow) => ({
    id: row.id,
    primary: row.content ? row.content.slice(0, 60) : feedbackCategoryText(row.category),
    // 无正文时主行已回退为分类文案，副行不再重复
    secondary: row.content ? feedbackCategoryText(row.category) : undefined,
    time: formatRfc3339(row.createdAt),
    tagText: row.state,
    tagType: 'warning',
  }))

  fillQueue(queueRescue, rescue, (row: AdminErrandOrderRow) => ({
    id: row.id,
    primary: row.orderNo,
    secondary: blockReasonText(row.blockReason),
    time: formatRfc3339(row.createdAt),
    tagText: riskLevelText(row.riskLevel),
    tagType: 'danger',
  }))
}

async function reloadAll(): Promise<void> {
  await Promise.all([reloadStats(), reloadQueues()])
}

const reloading = computed(() => statsPhase.value === 'loading' || queues.value.every(q => q.phase === 'loading'))

// 换窗口只重打指标；队列存量/条目与窗口无关，不跟着抖动
watch(preset, (value) => {
  if (!value) return // 置空只发生在自定义接管时，由 customRange 侧负责
  customRange.value = null
  syncFallbackRangeDays()
  void reloadStats()
})

watch(customRange, (value) => {
  if (value) {
    preset.value = '' // 自定义生效时预设取消选中
    syncFallbackRangeDays()
    void reloadStats()
    return
  }
  // 自定义被清空：回到默认近7天（由 preset watcher 触发重打）
  if (preset.value === '') preset.value = 'last7'
})

// ── 功能导航 ──────────────────────────────────────────────────
interface ShortcutView {
  path: string
  icon: string
  title: string
  desc: string
}

const SHORTCUTS: readonly ShortcutView[] = [
  { path: '/v2/editor-v3', icon: 'MagicStick', title: t('admin.v2.overview.scEditor'), desc: t('admin.v2.overview.scEditorDesc') },
  { path: '/v2/pages', icon: 'Upload', title: t('admin.v2.overview.scPages'), desc: t('admin.v2.overview.scPagesDesc') },
  { path: '/v2/announcements', icon: 'Notification', title: t('admin.v2.overview.scAnnouncements'), desc: t('admin.v2.overview.scAnnouncementsDesc') },
  { path: '/v2/activities', icon: 'Calendar', title: t('admin.v2.overview.scActivities'), desc: t('admin.v2.overview.scActivitiesDesc') },
  { path: '/v2/courses', icon: 'Reading', title: t('admin.v2.overview.scCourses'), desc: t('admin.v2.overview.scCoursesDesc') },
  { path: '/v2/orders', icon: 'ShoppingCart', title: t('admin.v2.overview.scOrders'), desc: t('admin.v2.overview.scOrdersDesc') },
  { path: '/v2/users', icon: 'UserFilled', title: t('admin.v2.overview.scUsers'), desc: t('admin.v2.overview.scUsersDesc') },
  { path: '/v2/access-policy', icon: 'OfficeBuilding', title: t('admin.v2.overview.scAccess'), desc: t('admin.v2.overview.scAccessDesc') },
  { path: '/v2/dashboard', icon: 'DataAnalysis', title: t('admin.v2.overview.scDashboard'), desc: t('admin.v2.overview.scDashboardDesc') },
  { path: '/v2/operational-reports', icon: 'TrendCharts', title: t('admin.v2.operationalReports.title'), desc: t('admin.v2.operationalReports.subtitle') },
  { path: '/v2/settings/payment', icon: 'Wallet', title: t('admin.v2.overview.scPayment'), desc: t('admin.v2.overview.scPaymentDesc') },
]

const SHORTCUT_ICONS: Record<string, unknown> = {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet, TrendCharts,
}

function iconOf(name: string): unknown {
  return SHORTCUT_ICONS[name] ?? Odometer
}

/** 推送连接状态（connecting/open/reconnecting/auth-failed/stopped）：出问题时界面可见，不再静默死亡。 */
const reviewPushStatus = ref<'connecting' | 'open' | 'reconnecting' | 'auth-failed' | 'stopped'>('stopped')

defineExpose({
  statsPhase, statsErrorText, overview, rangeDays,
  preset, customRange, statsWindow, windowLabel, queueCountCards, seriesRows,
  queues, reloadStats, reloadQueues, reloadAll, reviewPushStatus,
  todayCards, alertRows, trendPoints, todayDate, orderLine, userBars,
  kpiCards, metricDictionary, metricDictVisible,
  QUEUE_LIMIT, REPORT_SAMPLE_LIMIT, SHORTCUTS,
})

// 人工审核推送（V82）：SSE 长连，收到事件弹提醒并刷新待办队列；组件卸载即断开。
const QUEUE_REFRESH_DEBOUNCE_MS = 400
let reviewPush: { stop: () => void } | null = null
let queueRefreshTimer: ReturnType<typeof setTimeout> | null = null

/** 审核事件合并：高峰期一串事件只触发一轮队列刷新（6 个请求），而不是每条事件一轮。 */
function scheduleQueueRefresh(): void {
  if (queueRefreshTimer !== null) clearTimeout(queueRefreshTimer)
  queueRefreshTimer = setTimeout(() => {
    queueRefreshTimer = null
    void reloadQueues()
  }, QUEUE_REFRESH_DEBOUNCE_MS)
}

function stopQueueRefreshTimer(): void {
  if (queueRefreshTimer !== null) {
    clearTimeout(queueRefreshTimer)
    queueRefreshTimer = null
  }
}

onMounted(async () => {
  void reloadAll()
  // 头像栏身份展示：失败不拦路（同 Layout 顶栏口径）
  try {
    const user = await me({ skipCache: true })
    adminName.value = user.nickname
  } catch {
    adminName.value = ''
  }
  reviewPush = subscribeReviewNotifications(currentV2BaseUrl(), () => {
    ElNotification.info({ title: t('admin.v2.overview.reviewPushTitle'), message: t('admin.v2.overview.reviewPushBody') })
    scheduleQueueRefresh()
  }, {
    onStatusChange: (status) => { reviewPushStatus.value = status },
    // SSE 401 时不再无限空转：借一次受保护请求触发客户端单飞刷新；刷新成功才自动重连。
    onAuthError: async () => {
      try {
        await me({ skipCache: true })
        return true
      } catch {
        ElNotification.error({
          title: t('admin.v2.overview.reviewPushDisconnectedTitle'),
          message: t('admin.v2.overview.reviewPushDisconnectedBody'),
        })
        return false
      }
    },
  })
})

onBeforeUnmount(() => {
  stopQueueRefreshTimer()
  reviewPush?.stop()
  reviewPush = null
})
</script>

<style scoped>
.v2-overview {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-6);
}

/* ── 页头 ── */
.v2-overview__hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--feige-space-4);
  flex-wrap: wrap;
}

.v2-overview__title {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  color: var(--feige-text-primary);
  letter-spacing: -0.3px;
}

.v2-overview__sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--feige-text-secondary);
}

.v2-overview__controls {
  display: flex;
  align-items: center;
  gap: var(--feige-space-2);
  /* 701px 实测：时间范围 + 按钮组右缘跑到 771px，被裁在视口外。窄屏允许换行。 */
  flex-wrap: wrap;
  justify-content: flex-end;
  row-gap: 8px;
}

.v2-overview__presets {
  flex-shrink: 0;
}

.v2-overview__custom {
  width: 260px;
}

/* ── 分区 ── */
.v2-overview__section {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-3);
}

.v2-overview__section-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__section-head {
  display: flex;
  align-items: baseline;
  gap: var(--feige-space-3);
  flex-wrap: wrap;
}

.v2-overview__note {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__phase {
  padding: 32px 0;
  text-align: center;
  color: var(--feige-text-secondary);
  font-size: 13px;
}

.v2-overview__phase--error {
  color: var(--el-color-danger, #c2413b);
}

/* ── KPI ── */
.v2-overview__kpis {
  display: grid;
  /* 170px 在 1440 视口下排成 6 列，7–8 张卡就出现"第二行只剩 1 张、右侧整片留白"。
     265px 是算过 gap 的取值：1124 内容宽只放得下 4 列（8 卡 4×2、7 卡 4+3），
     1920 到 5 列、不会再多到 6 列；280px 反而因 gap 溢出成 3 列、第三行仍孤 1 张。 */
  grid-template-columns: repeat(auto-fill, minmax(265px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__kpi {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--feige-space-4);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
  border: 1px solid var(--feige-glass-border-subtle);
  transition: transform var(--feige-duration-fast) var(--feige-ease-default),
              box-shadow var(--feige-duration-fast) var(--feige-ease-default);
}

.v2-overview__kpi:hover {
  transform: translateY(-2px);
  box-shadow: var(--feige-shadow-lg, none);
}

.v2-overview__kpi-label {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__kpi-value {
  font-size: 26px;
  font-weight: 700;
  color: var(--feige-text-primary);
  font-variant-numeric: tabular-nums;
  word-break: break-all;
}

.v2-overview__kpi-value--absent {
  color: var(--feige-text-secondary);
  font-weight: 500;
}

.v2-overview__meta {
  display: flex;
  align-items: center;
  gap: var(--feige-space-2);
  margin: 0;
  font-size: 12px;
  color: var(--feige-text-secondary);
}

/* ── 待办存量计数卡 ── */
.v2-overview__queue-counts {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__queue-count {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: var(--feige-space-4);
  border: 1px solid var(--feige-glass-border-subtle);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
  cursor: pointer;
  text-align: left;
  font: inherit;
  transition: transform var(--feige-duration-fast) var(--feige-ease-default),
              box-shadow var(--feige-duration-fast) var(--feige-ease-default),
              border-color var(--feige-duration-fast) var(--feige-ease-default);
}

.v2-overview__queue-count:hover {
  transform: translateY(-2px);
  border-color: var(--feige-primary-text);
  box-shadow: none;
}

.v2-overview__queue-count-label {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__queue-count-value {
  font-size: 26px;
  font-weight: 700;
  color: var(--feige-text-primary);
  font-variant-numeric: tabular-nums;
}

.v2-overview__queue-count-value--absent {
  color: var(--feige-text-secondary);
  font-weight: 500;
}

/* M3 转化漏斗：步骤条 + 相邻步骤比率 */
.v2-overview__funnel {
  display: grid;
  gap: 12px;
}
.v2-overview__funnel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 4px;
}
.v2-overview__funnel-label {
  font-size: 13px;
  color: var(--feige-text-secondary);
}
.v2-overview__funnel-count {
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}
.v2-overview__funnel-bar {
  height: 8px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  overflow: hidden;
}
.v2-overview__funnel-bar span {
  display: block;
  height: 100%;
  background: var(--feige-primary);
  border-radius: 4px;
  transition: width 0.3s ease;
}
.v2-overview__funnel-rate {
  display: inline-block;
  margin-top: 4px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}

/* 内容待审核：首页第一眼要看到待审核是多少 */
.v2-overview__queue-count--prominent {
  border-color: var(--feige-primary-text);
  box-shadow: 0 0 0 1px var(--feige-primary) inset;
}

.v2-overview__queue-count--prominent .v2-overview__queue-count-label {
  color: var(--feige-primary-text);
  font-weight: 600;
}

.v2-overview__queue-count--prominent .v2-overview__queue-count-value {
  color: var(--feige-primary-text);
}

/* 已超SLA：计数 > 0 标红 */
.v2-overview__queue-count--danger {
  border-color: var(--el-color-danger, #c2413b);
}

.v2-overview__queue-count--danger .v2-overview__queue-count-label,
.v2-overview__queue-count--danger .v2-overview__queue-count-value {
  color: var(--el-color-danger, #c2413b);
}

/* ── 按天明细 ── */
.v2-overview__series-head {
  display: flex;
  align-items: baseline;
  gap: var(--feige-space-3);
  flex-wrap: wrap;
}

.v2-overview__series-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__series {
  width: 100%;
}

/* ── 待办队列 ── */
.v2-overview__queues {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__queue-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--feige-space-2);
}

.v2-overview__queue-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__queue-phase {
  padding: 20px 0;
  text-align: center;
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__queue-phase--error {
  color: var(--el-color-danger, #c2413b);
}

.v2-overview__queue-phase--clear {
  color: var(--feige-text-secondary);
}

.v2-overview__queue-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.v2-overview__queue-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--feige-space-2);
  padding: 8px 6px;
  border-radius: var(--feige-radius-md);
  cursor: pointer;
  transition: background var(--feige-duration-fast) var(--feige-ease-default);
}

.v2-overview__queue-item:hover {
  outline: 1px solid var(--feige-primary);
  outline-offset: -1px;
}

.v2-overview__queue-item-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.v2-overview__queue-item-text {
  font-size: 13px;
  color: var(--feige-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.v2-overview__queue-item-sub {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__queue-item-side {
  display: flex;
  align-items: center;
  gap: var(--feige-space-2);
  flex-shrink: 0;
}

.v2-overview__queue-item-time {
  font-size: 11px;
  color: var(--feige-text-secondary);
  white-space: nowrap;
}

.v2-overview__queue-note {
  margin: var(--feige-space-2) 0 0;
  font-size: 11px;
  color: var(--feige-text-secondary);
}

/* ── 功能导航 ── */
.v2-overview__shortcuts {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__shortcut {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: var(--feige-space-4);
  border: 1px solid var(--feige-glass-border-subtle);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
  cursor: pointer;
  text-align: left;
  font: inherit;
  transition: transform var(--feige-duration-fast) var(--feige-ease-default),
              box-shadow var(--feige-duration-fast) var(--feige-ease-default),
              border-color var(--feige-duration-fast) var(--feige-ease-default);
}

.v2-overview__shortcut:hover {
  transform: translateY(-2px);
  border-color: var(--feige-primary-text);
  box-shadow: none;
}

.v2-overview__shortcut-icon {
  color: var(--feige-primary-text);
}

.v2-overview__shortcut-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__shortcut-desc {
  font-size: 12px;
  color: var(--feige-text-secondary);
  line-height: 1.5;
}

/* ── 今日速览 ── */
.v2-overview__today {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__today-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

/* el-card 的 display:flex 只作用在卡片根节点，内容其实在 .el-card__body 里——
   body 默认是 block，三个 span 又都是 inline，于是"标题 + 大数字 + 环比"被排进
   同一行内流：数字会被 break-all 从中间断行，"环比昨日 —" 贴在数字底部。
   701px 实测就是这个形态（卡片 191×116，value 与 dod 上下重叠 19px）。 */
.v2-overview__today-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.v2-overview__today-label {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-overview__today-value {
  font-size: 26px;
  font-weight: 700;
  color: var(--feige-text-primary);
  font-variant-numeric: tabular-nums;
  word-break: break-all;
}

.v2-overview__today-value--absent {
  color: var(--feige-text-secondary);
  font-weight: 500;
}

.v2-overview__today-dod {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.v2-overview__today-dod--up {
  color: var(--el-color-success, #1f8f68);
}

.v2-overview__today-dod--down {
  color: var(--el-color-danger, #c2413b);
}

.v2-overview__today-dod--flat {
  color: var(--feige-text-secondary);
}

/* ── 告警汇总 ── */
.v2-overview__alerts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__alert {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--feige-space-3);
  padding: var(--feige-space-4);
  border: 1px solid var(--feige-glass-border-subtle);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
  cursor: pointer;
  text-align: left;
  font: inherit;
  transition: transform var(--feige-duration-fast) var(--feige-ease-default),
              box-shadow var(--feige-duration-fast) var(--feige-ease-default),
              border-color var(--feige-duration-fast) var(--feige-ease-default);
}

.v2-overview__alert:hover {
  transform: translateY(-2px);
  border-color: var(--feige-primary-text);
  box-shadow: none;
}

.v2-overview__alert--danger {
  border-color: var(--el-color-danger, #c2413b);
}

/* 计数未知时的占位：中性灰文字，不伪装成可点的计数胶囊 */
.v2-overview__alert-empty {
  min-width: 24px;
  text-align: right;
  font-size: 14px;
  color: var(--feige-text-secondary);
}

.v2-overview__alert-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.v2-overview__alert-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__alert-note {
  font-size: 11px;
  color: var(--feige-text-secondary);
  line-height: 1.4;
}

/* ── 近7天趋势 ── */
.v2-overview__charts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: var(--feige-space-3);
}

.v2-overview__chart {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: var(--feige-space-3);
  border: 1px solid var(--feige-glass-border-subtle);
  border-radius: var(--feige-radius-xl);
  background: var(--feige-glass-bg);
}

.v2-overview__chart-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.v2-overview__chart-svg {
  width: 100%;
  height: 180px;
}

.v2-overview__trend-line {
  stroke: var(--feige-primary, #3b6fe0);
  stroke-width: 2;
}

.v2-overview__trend-dot {
  fill: var(--feige-primary, #3b6fe0);
}

.v2-overview__trend-bar {
  fill: var(--feige-primary, #3b6fe0);
}

.v2-overview__trend-axis {
  font-size: 9px;
  fill: var(--feige-text-secondary);
}

/* ── 暗色适配 ── */
html.dark .v2-overview__kpi,
html.dark .v2-overview__queue-count,
html.dark .v2-overview__shortcut {
  background: var(--feige-surface-2);
  border-color: var(--feige-border-color);
}

html.dark .v2-overview__kpi-value,
html.dark .v2-overview__title,
html.dark .v2-overview__section-title,
html.dark .v2-overview__queue-title,
html.dark .v2-overview__queue-item-text,
html.dark .v2-overview__series-title,
html.dark .v2-overview__queue-count-value,
html.dark .v2-overview__shortcut-title {
  color: var(--feige-text-primary);
}
</style>
