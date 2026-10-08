<template>
  <div class="v2-overview">
    <!-- 页头：欢迎 + 统计窗口 -->
    <div class="v2-overview__hero">
      <div>
        <h2 class="v2-overview__title">{{ t('admin.v2.overview.title') }}</h2>
        <p class="v2-overview__sub">{{ welcomeText }}</p>
      </div>
      <div class="v2-overview__controls">
        <el-select
          v-model="rangeDays"
          class="v2-overview__range"
          :disabled="statsPhase === 'loading'"
        >
          <el-option
            v-for="days in RANGE_OPTIONS"
            :key="days"
            :label="t('admin.v2.dashboard.rangeOption', { n: days })"
            :value="days"
          />
        </el-select>
        <el-button
          :disabled="reloading"
          @click="reloadAll"
        >
          {{ t('admin.v2.common.refresh') }}
        </el-button>
      </div>
    </div>

    <!-- 核心指标：与数据看板同一服务端事实（GET /admin/stats/overview），换的是呈现 -->
    <section class="v2-overview__section">
      <h3 class="v2-overview__section-title">
        {{ t('admin.v2.overview.kpiTitle', { n: rangeDays }) }}
      </h3>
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
        </p>
      </template>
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
              @click="go(queue.path)"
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
  </div>
</template>

<script setup lang="ts">
/**
 * V2 运营概况（登录落地页）。
 *
 * 与数据看板的分工：看板页是 stats/overview 的完整契约呈现（含 tenants 表与口径说明）；
 * 本页是运营者的第一屏——同一份指标换成 KPI 卡，加上各待处理队列的最新条目与模块直达入口。
 *
 * 诚实边界（与全仓口径一致）：
 *  - 列表契约只有游标分页（禁止 total），所以待办卡片展示"最新一页条目"，不伪造待办总数；
 *  - 举报列表没有服务端状态筛选（契约无该参数），PENDING 是本地筛出来的，必须标注；
 *  - 队列之间用 allSettled 隔离：一个队列 403/失败不拖垮整页，各自显示失败与重试。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet, Odometer,
} from '@element-plus/icons-vue'
import { me } from '../../api/auth'
import {
  statsOverview, listAdminContents, listAdminReports, listAdminVerifications,
  listSecondhandReviewQueue, listFeedback, listErrandRescueQueue,
  type AdminStatsOverview,
} from '../../api/admin'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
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

const { t } = useI18n()
const router = useRouter()

/** 待办卡片一次取几条：给概览扫一眼用的宽度，处理动作去各自的队列页做。 */
const QUEUE_LIMIT = 5
/** 举报没有服务端状态筛选：本地筛 PENDING 的取样窗口。 */
const REPORT_SAMPLE_LIMIT = 20

/** 契约 rangeDays：minimum 1, maximum 366。 */
const RANGE_OPTIONS: readonly number[] = [1, 7, 30, 90, 365]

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
  /** 本地筛选等必须让管理员看见的口径说明 */
  note: string
  errorText: string
}

const statsPhase = ref<Phase>('loading')
const statsErrorText = ref('')
const overview = ref<AdminStatsOverview | null>(null)
const rangeDays = ref(30)

const adminName = ref('')
const welcomeText = computed(() => {
  const base = t('admin.v2.overview.welcome', { name: adminName.value || t('admin.administrator') })
  return base
})

function go(path: string): void {
  void router.push(path)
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

function countText(value: number | undefined, absent: string): string {
  return value === undefined ? absent : String(value)
}

function scopeText(scope: AdminStatsOverview['scope']): string {
  return scope === 'PLATFORM' ? t('admin.v2.overview.scopePlatform') : t('admin.v2.overview.scopeCurrent')
}

async function reloadStats(): Promise<void> {
  statsPhase.value = 'loading'
  statsErrorText.value = ''
  try {
    overview.value = await statsOverview({ rangeDays: rangeDays.value })
    statsPhase.value = 'success'
  } catch (cause) {
    overview.value = null
    statsErrorText.value = describeLoadFailure(cause)
    statsPhase.value = 'error'
  }
}

// ── 待办队列：六路并行，彼此隔离 ───────────────────────────────
const VERIFICATION_TYPE_TEXT: Record<string, string> = {
  STUDENT_CARD: '学生证',
  ENROLLMENT_PROOF: '录取证明',
  OFFLINE_COUNTER: '线下柜台',
  EDU_EMAIL: '教育邮箱',
  ACADEMIC_NETWORK: '学信网',
}

const REPORT_REASON_TEXT: Record<string, string> = {
  SPAM: '垃圾广告',
  HARASSMENT: '骚扰',
  FRAUD: '欺诈',
  PRIVACY_LEAK: '隐私泄露',
  ILLEGAL: '违法违规',
  OTHER: '其他',
}

function makeQueue(key: string, title: string, path: string): QueueView {
  return { key, title, path, phase: 'loading', items: [], note: '', errorText: '' }
}

const queueContents = makeQueue('contents', t('admin.v2.overview.queueContents'), '/v2/contents')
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

async function reloadQueues(): Promise<void> {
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
    primary: `${REPORT_REASON_TEXT[row.reason] ?? row.reason} · ${row.targetType === 'COMMENT' ? '评论' : '内容'}`,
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

// 换窗口只重打指标；队列与窗口无关，不跟着抖动
watch(rangeDays, () => void reloadStats())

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
  { path: '/v2/settings/payment', icon: 'Wallet', title: t('admin.v2.overview.scPayment'), desc: t('admin.v2.overview.scPaymentDesc') },
]

const SHORTCUT_ICONS: Record<string, unknown> = {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet,
}

function iconOf(name: string): unknown {
  return SHORTCUT_ICONS[name] ?? Odometer
}

defineExpose({
  statsPhase, statsErrorText, overview, rangeDays, queues, reloadStats, reloadQueues, reloadAll,
  QUEUE_LIMIT, REPORT_SAMPLE_LIMIT, RANGE_OPTIONS, SHORTCUTS,
})

onMounted(async () => {
  void reloadAll()
  // 头像栏身份展示：失败不拦路（同 Layout 顶栏口径）
  try {
    const user = await me({ skipCache: true })
    adminName.value = user.nickname
  } catch {
    adminName.value = ''
  }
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
}

.v2-overview__range {
  width: 150px;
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
  color: var(--el-color-danger, #d03050);
}

/* ── KPI ── */
.v2-overview__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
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
  box-shadow: var(--feige-shadow-lg, 0 8px 24px rgba(15, 23, 42, 0.08));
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
  color: var(--el-color-danger, #d03050);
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
  background: var(--feige-primary-5);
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
  border-color: var(--feige-primary);
  box-shadow: 0 8px 24px rgba(var(--feige-primary-rgb), 0.12);
}

.v2-overview__shortcut-icon {
  color: var(--feige-primary);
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

/* ── 暗色适配 ── */
html.dark .v2-overview__kpi,
html.dark .v2-overview__shortcut {
  background: rgba(255, 255, 255, 0.03);
  border-color: rgba(255, 255, 255, 0.06);
}

html.dark .v2-overview__kpi-value,
html.dark .v2-overview__title,
html.dark .v2-overview__section-title,
html.dark .v2-overview__queue-title,
html.dark .v2-overview__queue-item-text,
html.dark .v2-overview__shortcut-title {
  color: #f0f1f3;
}
</style>
