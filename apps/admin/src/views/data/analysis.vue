<template>
  <div v-loading="loading">
    <div class="page-header">
      <h2>{{ t('数据报表') }}</h2>
      <el-space>
        <el-radio-group
          v-model="days"
          @change="loadData"
        >
          <el-radio-button :value="7">{{ t('近7天') }}</el-radio-button>
          <el-radio-button :value="14">{{ t('近14天') }}</el-radio-button>
          <el-radio-button :value="30">{{ t('近30天') }}</el-radio-button>
        </el-radio-group>
        <el-button
          :icon="Refresh"
          @click="loadData"
        >{{ t('刷新') }}</el-button>
      </el-space>
    </div>

    <!-- 统计卡片 -->
    <div class="stats-grid">
      <div
        v-for="card in statCards"
        :key="card.title"
        class="stat-card feige-hover-lift feige-glass-card"
      >
        <div class="stat-title">
          {{ card.title }}
        </div>
        <div class="stat-value">
          {{ card.value }}
        </div>
      </div>
    </div>

    <!-- 图表 -->
    <div class="charts-grid">
      <el-card class="chart-card">
        <template #header>{{ t('用户增长趋势') }}</template>
        <v-chart
          :option="userOption"
          style="height: 320px"
          autoresize
        />
      </el-card>
      <el-card class="chart-card">
        <template #header>{{ t('内容发布趋势') }}</template>
        <v-chart
          :option="contentOption"
          style="height: 320px"
          autoresize
        />
      </el-card>
      <el-card class="chart-card">
        <template #header>{{ t('评论趋势') }}</template>
        <v-chart
          :option="commentOption"
          style="height: 320px"
          autoresize
        />
      </el-card>
      <el-card class="chart-card">
        <template #header>{{ t('综合对比') }}</template>
        <v-chart
          :option="compareOption"
          style="height: 320px"
          autoresize
        />
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { adminApi } from '@/api'
import { useI18n } from 'vue-i18n'
import { useAppStore } from '@/stores'
import {
  appleTooltip,
  appleLegend,
  appleCategoryAxis,
  appleValueAxis,
  appleLine,
  chartPalette,
} from '@/utils/chart-theme'

const { t } = useI18n()
const appStore = useAppStore()
use([CanvasRenderer, BarChart, LineChart, GridComponent, TooltipComponent, LegendComponent])

const loading = ref(false)
const days = ref(7)
/**
 * 与 AdminDashboardServiceImpl 往 map 里 put 的键一一对应。
 * 原来这里是 Record<string, number> —— 读一个不存在的键（曾经写的 totalContents）
 * 在 tsc 与 vitest 两边都不报错，卡片就静默显示 0；换成具名键后打错即编译失败。
 */
type DashboardStats = {
  dau: number
  todayPosts: number
  todayComments: number
  todayRevenue: string
  totalUsers: number
  totalPosts: number
  totalComments: number
  todayNewUsers: number
  pendingReviewContents: number
  pendingInforms: number
  manualReviewQueueDepth: number
}
const stats = reactive<Partial<DashboardStats>>({})
const trend = reactive<{ dates: string[]; posts: number[]; comments: number[]; newUsers: number[] }>({
  dates: [], posts: [], comments: [], newUsers: [],
})

// BUG-28修复: 请求序号守卫，防止快速切换天数时慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const [statsData, trendData] = await Promise.all([
      adminApi.getDashboardStats(),
      adminApi.getDashboardTrend(days.value),
    ])
    if (currentSeq !== requestSeq) return
    Object.assign(stats, statsData)
    Object.assign(trend, trendData)
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('数据加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const statCards = computed(() => [
  { title: t('总用户数'), value: stats.totalUsers || 0 },
  { title: t('总帖子数'), value: stats.totalPosts || 0 },
  { title: t('总评论数'), value: stats.totalComments || 0 },
  { title: t('今日新增用户'), value: stats.todayNewUsers || 0 },
])

const userOption = computed(() => ({
  tooltip: { ...appleTooltip(appStore.isDark), trigger: 'axis' },
  legend: { ...appleLegend(appStore.isDark), data: [t('新增用户')] },
  grid: { left: '3%', right: '4%', bottom: '3%', top: '14%', containLabel: true },
  xAxis: appleCategoryAxis(trend.dates, appStore.isDark),
  yAxis: appleValueAxis(appStore.isDark),
  series: [appleLine(t('新增用户'), trend.newUsers, chartPalette.primary, chartPalette.primaryRgb)],
}))

const contentOption = computed(() => ({
  tooltip: { ...appleTooltip(appStore.isDark), trigger: 'axis' },
  grid: { left: '3%', right: '4%', bottom: '3%', top: '10%', containLabel: true },
  xAxis: appleCategoryAxis(trend.dates, appStore.isDark),
  yAxis: appleValueAxis(appStore.isDark),
  series: [{
    type: 'bar', data: trend.posts,
    itemStyle: { color: chartPalette.green, borderRadius: [6, 6, 0, 0] },
    barMaxWidth: 24,
  }],
}))

const commentOption = computed(() => ({
  tooltip: { ...appleTooltip(appStore.isDark), trigger: 'axis' },
  grid: { left: '3%', right: '4%', bottom: '3%', top: '10%', containLabel: true },
  xAxis: appleCategoryAxis(trend.dates, appStore.isDark),
  yAxis: appleValueAxis(appStore.isDark),
  series: [{
    ...appleLine('', trend.comments, chartPalette.amber, chartPalette.amberRgb),
    name: undefined,
  }],
}))

const compareOption = computed(() => ({
  tooltip: { ...appleTooltip(appStore.isDark), trigger: 'axis' },
  legend: { ...appleLegend(appStore.isDark), data: [t('新增用户'), t('新增帖子'), t('新增评论')] },
  grid: { left: '3%', right: '4%', bottom: '3%', top: '14%', containLabel: true },
  xAxis: appleCategoryAxis(trend.dates, appStore.isDark),
  yAxis: appleValueAxis(appStore.isDark),
  series: [
    { name: t('新增用户'), type: 'bar', data: trend.newUsers, itemStyle: { color: chartPalette.primary, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 14 },
    { name: t('新增帖子'), type: 'bar', data: trend.posts, itemStyle: { color: chartPalette.green, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 14 },
    { name: t('新增评论'), type: 'bar', data: trend.comments, itemStyle: { color: chartPalette.amber, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 14 },
  ],
}))

onMounted(loadData)
</script>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--feige-space-6);
}

.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  color: var(--feige-text-primary);
  letter-spacing: -0.5px;
}

/* ─── 统计卡片 ──────────────────────────────────────── */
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

.stat-card {
  padding: var(--feige-space-5) var(--feige-space-6);
}

.stat-title {
  font-size: 13px;
  color: var(--feige-text-secondary);
  font-weight: 500;
  margin-bottom: var(--feige-space-2);
}

.stat-value {
  font-size: 28px;
  font-weight: 700;
  color: var(--feige-text-primary);
  letter-spacing: -0.5px;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}

/* ─── 图表网格 ──────────────────────────────────────── */
.charts-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: var(--feige-space-5);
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

/* ─── 暗色适配 ───────────────────────────────────────── */
html.dark .page-header h2 {
  color: #f0f1f3;
}

html.dark .stat-title {
  color: #8b95a5;
}

html.dark .stat-value {
  color: #f0f1f3;
}
</style>
