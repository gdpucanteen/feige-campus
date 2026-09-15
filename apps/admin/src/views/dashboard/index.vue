<template>
  <div
    v-loading="dashboardLoading"
    class="dashboard"
  >
    <el-result
      v-if="dashboardError"
      icon="warning"
      :title="t('admin.dashboard.loadFailed')"
      :sub-title="dashboardError"
    >
      <template #extra>
        <el-button
          type="primary"
          @click="loadDashboard"
        >{{ t('admin.dashboard.retry') }}</el-button>
      </template>
    </el-result>
    <template v-else>
    <div class="dashboard-header">
      <h2>{{ t('admin.dashboard.title') }}</h2>
      <div class="dashboard-header__actions">
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          :range-separator="t('admin.dashboard.to')"
          :start-placeholder="t('admin.dashboard.startDate')"
          :end-placeholder="t('admin.dashboard.endDate')"
          value-format="YYYY-MM-DD"
          @change="handleDateChange"
        />
        <el-button
          type="primary"
          :icon="Download"
          @click="handleExport"
        >{{ t('admin.dashboard.exportReport') }}</el-button>
      </div>
    </div>

    <!-- 统计卡片 -->
    <div class="stats-grid">
      <div
        v-for="stat in stats"
        :key="stat.title"
        class="stat-card feige-hover-lift feige-glass-card"
      >
        <div class="stat-card__indicator" />
        <div class="stat-content">
          <div
            class="stat-icon"
            :style="{ background: `linear-gradient(135deg, ${stat.color}18, ${stat.color}30)` }"
          >
            <el-icon size="26">
              <component :is="stat.icon" />
            </el-icon>
          </div>
          <div class="stat-info">
            <div class="stat-title">
              {{ stat.title }}
            </div>
            <div
              class="stat-value"
              :style="{ color: stat.color }"
            >
              {{ stat.value }}<span class="stat-suffix">{{ stat.suffix }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 图表区 -->
    <div class="charts-grid">
      <el-card class="chart-card">
        <template #header>{{ t('admin.dashboard.trend7days') }}</template>
        <v-chart
          :option="trendOption"
          style="height: 340px"
          autoresize
        />
      </el-card>
      <el-card class="chart-card">
        <template #header>{{ t('admin.dashboard.plateDist') }}</template>
        <v-chart
          :option="pieOption"
          style="height: 340px"
          autoresize
        />
      </el-card>
    </div>

    <!-- 最新帖子 -->
    <el-card class="table-card">
      <template #header>{{ t('admin.dashboard.latestPosts') }}</template>
      <el-table
        :data="latestContents"
        size="default"
        class="dashboard-table"
      >
        <el-table-column
          prop="title"
          :label="t('admin.dashboard.title_')"
          min-width="200"
          show-overflow-tooltip
        />
        <el-table-column
          prop="plateName"
          :label="t('admin.dashboard.plate')"
          width="120"
        />
        <el-table-column
          :label="t('admin.dashboard.author')"
          width="120"
        >
          <!-- BUG-27修复: Content 实体无 nickName，回退显示 userId -->
          <template #default="{ row }">{{ row.nickName || row.userId || '-' }}</template>
        </el-table-column>
        <el-table-column
          prop="upNum"
          :label="t('admin.dashboard.upvote')"
          width="80"
          sortable
        />
        <el-table-column
          prop="commentNum"
          :label="t('admin.dashboard.comment')"
          width="80"
          sortable
        />
        <el-table-column
          :label="t('admin.dashboard.status')"
          width="100"
        >
          <template #default="{ row }">
            <el-tag :type="stateTagType(row.contentState)">
              {{ stateText(row.contentState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          prop="createTime"
          :label="t('admin.dashboard.publishTime')"
          width="180"
        />
      </el-table>
    </el-card>
    </template>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, User, Document, ChatDotRound, Money, WarningFilled, Warning, Timer } from '@element-plus/icons-vue'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { LineChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
use([CanvasRenderer, LineChart, PieChart, GridComponent, TooltipComponent, LegendComponent])

const dateRange = ref<[string, string] | null>(null)
const dashboardLoading = ref(false)
const dashboardError = ref<string | null>(null)
const statsData = ref<Record<string, number | string>>({})
const trendData = ref<{ dates: string[]; posts: number[]; comments: number[]; newUsers: number[] }>({
  dates: [], posts: [], comments: [], newUsers: [],
})
const latestContents = ref<TableRecord[]>([])
const plateDist = ref<{ plateId: string; plateName: string; count: number }[]>([])

const stats = computed(() => [
  { title: t('admin.dashboard.dau'), value: statsData.value.dau ?? 0, suffix: t('admin.dashboard.unitPerson'), color: '#4f46e5', icon: User },
  { title: t('admin.dashboard.todayPosts'), value: statsData.value.todayPosts ?? 0, suffix: t('admin.dashboard.unitPost'), color: '#06b6d4', icon: Document },
  { title: t('admin.dashboard.todayComments'), value: statsData.value.todayComments ?? 0, suffix: t('admin.dashboard.unitComment'), color: '#10b981', icon: ChatDotRound },
  { title: t('admin.dashboard.todayRevenue'), value: statsData.value.todayRevenue ?? 0, suffix: t('admin.dashboard.unitYuan'), color: '#f59e0b', icon: Money },
  // P2: 健康度指标（治理闭环可观测）
  { title: t('待审核帖子'), value: statsData.value.pendingReviewContents ?? 0, suffix: t('条'), color: '#ef4444', icon: WarningFilled },
  { title: t('待处理举报'), value: statsData.value.pendingInforms ?? 0, suffix: t('条'), color: '#f97316', icon: Warning },
  { title: t('人审队列积压'), value: statsData.value.manualReviewQueueDepth ?? 0, suffix: t('条'), color: '#8b5cf6', icon: Timer },
])

const trendOption = computed(() => ({
  tooltip: {
    trigger: 'axis',
    backgroundColor: 'rgba(255, 255, 255, 0.92)',
    borderColor: 'rgba(0, 0, 0, 0.06)',
    borderWidth: 1,
    padding: [12, 16],
    textStyle: { color: '#1d2939', fontSize: 13 },
    extraCssText: 'border-radius: 10px; box-shadow: 0 8px 24px -4px rgba(16,24,40,0.12); backdrop-filter: blur(12px);',
  },
  legend: {
    data: [t('admin.dashboard.postsCount'), t('admin.dashboard.commentsCount'), t('admin.dashboard.newUsers')],
    textStyle: { color: '#98a2b3', fontSize: 13 },
    icon: 'roundRect',
    itemWidth: 12,
    itemHeight: 4,
    itemGap: 24,
  },
  grid: { left: '3%', right: '4%', bottom: '3%', top: '12%', containLabel: true },
  xAxis: {
    type: 'category',
    boundaryGap: false,
    data: trendData.value.dates.length ? trendData.value.dates : [t('admin.dashboard.mon'),t('admin.dashboard.tue'),t('admin.dashboard.wed'),t('admin.dashboard.thu'),t('admin.dashboard.fri'),t('admin.dashboard.sat'),t('admin.dashboard.sun')],
    axisLine: { lineStyle: { color: 'rgba(16,24,40,0.06)' } },
    axisLabel: { color: '#98a2b3', fontSize: 12 },
    axisTick: { show: false },
  },
  yAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: 'rgba(16,24,40,0.04)', type: 'dashed' } },
    axisLabel: { color: '#98a2b3', fontSize: 12 },
    axisLine: { show: false },
    axisTick: { show: false },
  },
  series: [
    {
      name: t('admin.dashboard.postsCount'), type: 'line', smooth: 0.4,
      data: trendData.value.posts.length ? trendData.value.posts : [0,0,0,0,0,0,0],
      lineStyle: { width: 2.5, color: '#4f46e5' },
      areaStyle: {
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(79, 70, 229, 0.20)' },
            { offset: 1, color: 'rgba(79, 70, 229, 0.01)' },
          ],
        },
      },
      itemStyle: { color: '#4f46e5' },
      showSymbol: false,
    },
    {
      name: t('admin.dashboard.commentsCount'), type: 'line', smooth: 0.4,
      data: trendData.value.comments.length ? trendData.value.comments : [0,0,0,0,0,0,0],
      lineStyle: { width: 2.5, color: '#06b6d4' },
      areaStyle: {
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(6, 182, 212, 0.15)' },
            { offset: 1, color: 'rgba(6, 182, 212, 0.01)' },
          ],
        },
      },
      itemStyle: { color: '#06b6d4' },
      showSymbol: false,
    },
    {
      name: t('admin.dashboard.newUsers'), type: 'line', smooth: 0.4,
      data: trendData.value.newUsers.length ? trendData.value.newUsers : [0,0,0,0,0,0,0],
      lineStyle: { width: 2.5, color: '#10b981' },
      areaStyle: {
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(16, 185, 129, 0.15)' },
            { offset: 1, color: 'rgba(16, 185, 129, 0.01)' },
          ],
        },
      },
      itemStyle: { color: '#10b981' },
      showSymbol: false,
    },
  ],
}))

const pieColors = ['#4f46e5', '#06b6d4', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#14b8a6', '#f97316', '#6366f1']

const pieOption = computed(() => ({
  tooltip: {
    trigger: 'item',
    backgroundColor: 'rgba(255, 255, 255, 0.92)',
    borderColor: 'rgba(0, 0, 0, 0.06)',
    borderWidth: 1,
    padding: [12, 16],
    textStyle: { color: '#1d2939', fontSize: 13 },
    extraCssText: 'border-radius: 10px; box-shadow: 0 8px 24px -4px rgba(16,24,40,0.12); backdrop-filter: blur(12px);',
  },
  legend: {
    bottom: '5%',
    left: 'center',
    textStyle: { color: '#98a2b3', fontSize: 12 },
    icon: 'circle',
    itemWidth: 8,
    itemHeight: 8,
    itemGap: 16,
  },
  series: [{
    type: 'pie', radius: ['42%', '72%'], avoidLabelOverlap: false,
    itemStyle: { borderRadius: 12, borderColor: '#fff', borderWidth: 3 },
    label: { show: false, position: 'center' },
    emphasis: {
      label: { show: true, fontSize: 17, fontWeight: 'bold', color: '#1d2939' },
      itemStyle: { shadowBlur: 12, shadowColor: 'rgba(0,0,0,0.10)' },
    },
    data: plateDist.value.length > 0
      ? plateDist.value.map((item, i) => ({ value: item.count, name: item.plateName, itemStyle: { color: pieColors[i % pieColors.length] } }))
      : [{ value: 0, name: t('admin.dashboard.noData') }],
    animationType: 'scale',
    animationEasing: 'cubicBezier(0.34, 1.56, 0.64, 1)',
  }],
}))

// BUG-11修复: 对齐后端 ContentState 枚举 — 0正常/1折叠/2待审核(PENDING_REVIEW)/3已下架(TAKEN_DOWN)
// 原映射把 2(待审核)显示为红色"下架"、3(已下架)显示为灰色"待审核"，完全颠倒
const stateTagType = (state: number) => ({ 0: 'success', 1: 'warning', 2: 'warning', 3: 'danger' } as const)[state] || 'info'
const stateText = (state: number) => ({ 0: t('admin.dashboard.stateNormal'), 1: t('admin.dashboard.stateFolded'), 2: t('admin.dashboard.statePending'), 3: t('admin.dashboard.stateOffline') }[state] || t('admin.dashboard.stateUnknown'))

const handleExport = () => {
  const rows: string[][] = []
  rows.push([t('admin.dashboard.indicator'), t('admin.dashboard.value')])
  stats.value.forEach(s => rows.push([s.title, String(s.value)]))
  rows.push([])
  rows.push([t('admin.dashboard.date'), t('admin.dashboard.postsCount'), t('admin.dashboard.commentsCount'), t('admin.dashboard.newUsers')])
  const dates = trendData.value.dates
  for (let i = 0; i < dates.length; i++) {
    rows.push([dates[i], String(trendData.value.posts[i] || 0), String(trendData.value.comments[i] || 0), String(trendData.value.newUsers[i] || 0)])
  }
  rows.push([])
  rows.push([t('admin.dashboard.plate'), t('admin.dashboard.postCount')])
  plateDist.value.forEach(p => rows.push([p.plateName, String(p.count)]))

  const csv = '\uFEFF' + rows.map(r => r.map(c => `"${c.replace(/"/g, '""')}"`).join(',')).join('\n')
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = `dashboard_${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  // ADMIN-DASHBOARD-01修复 + Bug #18: 延迟释放 URL 10秒，确保大文件下载完成
  const href = link.href
  setTimeout(() => URL.revokeObjectURL(href), 10000)
  ElMessage.success(t('admin.dashboard.exportSuccess'))
}

const handleDateChange = async (val: [string, string] | null) => {
  if (!val) return
  try {
    const res = await adminApi.getDashboardStats({ startDate: val[0], endDate: val[1] })
    // ADMIN-DASHBOARD-02修复: 校验返回值类型，避免 null/空对象导致属性访问异常
    if (res && typeof res === 'object' && Object.keys(res).length > 0) {
      statsData.value = res
    } else {
      ElMessage.warning(t('admin.dashboard.noData') || '暂无数据')
    }
  } catch (e) {
    ElMessage.error(t('admin.dashboard.loadByDateFailed'))
    console.error('按日期加载统计失败:', e)
  }
}

const loadDashboard = async () => {
  dashboardLoading.value = true
  dashboardError.value = null
  const [statsRes, trendRes, distRes] = await Promise.allSettled([
    adminApi.getDashboardStats(),
    adminApi.getDashboardTrend(7),
    adminApi.getPlateDistribution(),
  ])

  let failedCount = 0
  if (statsRes.status === 'fulfilled') {
    statsData.value = statsRes.value
  } else {
    failedCount++
  }
  if (trendRes.status === 'fulfilled') {
    trendData.value = trendRes.value
  } else {
    failedCount++
  }
  if (distRes.status === 'fulfilled') {
    plateDist.value = distRes.value || []
  } else {
    failedCount++
  }

  if (failedCount === 3) {
    dashboardError.value = t('admin.dashboard.networkError')
    dashboardLoading.value = false
    return
  }

  try {
    const contentsRes = await adminApi.getContents({ page: 1, pageSize: 5 })
    latestContents.value = contentsRes.list
  } catch (e) {
    console.error('最新帖子加载失败:', e)
  } finally {
    dashboardLoading.value = false
  }
}

onMounted(loadDashboard)
</script>

<style scoped>
/* ─── 页头 ──────────────────────────────────────────── */
.dashboard-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--feige-space-6);
}

.dashboard-header h2 {
  font-size: 24px;
  font-weight: 700;
  color: var(--feige-text-primary);
  letter-spacing: -0.5px;
}

.dashboard-header__actions {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3);
}

/* ─── 统计卡片网格 ──────────────────────────────────── */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: var(--feige-space-5);
  margin-bottom: var(--feige-space-6);
}

@media (max-width: 1200px) {
  .stats-grid { grid-template-columns: repeat(2, 1fr); }
}

@media (max-width: 640px) {
  .stats-grid { grid-template-columns: 1fr; }
}

/* ─── 统计卡片 ──────────────────────────────────────── */
.stat-card {
  position: relative;
  overflow: hidden;
  padding: var(--feige-space-6);
}

.stat-card__indicator {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--feige-primary), var(--feige-primary-light));
  opacity: 0;
  transition: opacity var(--feige-duration-normal) var(--feige-ease-default);
}

.stat-card:hover .stat-card__indicator {
  opacity: 1;
}

.stat-content {
  display: flex;
  align-items: flex-start;
  gap: var(--feige-space-5);
}

.stat-icon {
  width: 60px;
  height: 60px;
  border-radius: var(--feige-radius-lg);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.stat-info {
  flex: 1;
  min-width: 0;
}

.stat-title {
  font-size: 13px;
  color: var(--feige-text-secondary);
  font-weight: 500;
  margin-bottom: var(--feige-space-1);
}

.stat-value {
  font-size: 28px;
  font-weight: 700;
  letter-spacing: -0.5px;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}

.stat-suffix {
  font-size: 14px;
  font-weight: 500;
  margin-left: 2px;
  opacity: 0.7;
}

/* ─── 图表区 ──────────────────────────────────────────── */
.charts-grid {
  display: grid;
  grid-template-columns: 2fr 1fr;
  gap: var(--feige-space-5);
  margin-bottom: var(--feige-space-5);
}

@media (max-width: 1024px) {
  .charts-grid { grid-template-columns: 1fr; }
}

.chart-card {
  border-radius: var(--feige-radius-xl);
  overflow: hidden;
}

.chart-card :deep(.el-card__header) {
  font-size: 15px;
  font-weight: 600;
  padding: var(--feige-space-5) var(--feige-space-6);
}

.chart-card :deep(.el-card__body) {
  padding: var(--feige-space-4) var(--feige-space-6) var(--feige-space-6);
}

/* ─── 帖子表格 ──────────────────────────────────────── */
.table-card {
  border-radius: var(--feige-radius-xl);
  overflow: hidden;
}

.dashboard-table {
  --el-table-border: none;
}

.dashboard-table :deep(.el-table__header-wrapper th.el-table__cell) {
  background: rgba(16, 24, 40, 0.02);
}

/* ─── 暗色适配 ───────────────────────────────────────── */
html.dark .dashboard-header h2 {
  color: #f0f1f3;
}

html.dark .stat-title {
  color: #8b95a5;
}

html.dark .dashboard-table :deep(.el-table__header-wrapper th.el-table__cell) {
  background: rgba(255, 255, 255, 0.03);
}
</style>
