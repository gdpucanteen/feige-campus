<template>
  <div
    v-loading="dashboardLoading"
    class="dashboard"
  >
    <div class="dashboard-header">
      <h2>{{ t('数据看板') }}</h2>
      <el-space>
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          :range-separator="t('至')"
          :start-placeholder="t('开始日期')"
          :end-placeholder="t('结束日期')"
          value-format="YYYY-MM-DD"
          @change="handleDateChange"
        />
        <el-button
          type="primary"
          :icon="Download"
          @click="handleExport"
        >{{ t('导出报表') }}</el-button>
      </el-space>
    </div>

    <!-- 统计卡片 -->
    <el-row
      :gutter="16"
      class="stats-row"
    >
      <el-col
        v-for="stat in stats"
        :key="stat.title"
        :xs="24"
        :sm="12"
        :lg="6"
      >
        <el-card
          shadow="hover"
          class="stat-card"
        >
          <div class="stat-content">
            <div
              class="stat-icon"
              :style="{ background: stat.color + '20', color: stat.color }"
            >
              <el-icon size="24">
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
                {{ stat.value }}{{ stat.suffix }}
              </div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 图表区 -->
    <el-row
      :gutter="16"
      style="margin-top: 16px"
    >
      <el-col
        :xs="24"
        :lg="16"
      >
        <el-card shadow="hover">
          <template #header>{{ t('近7天趋势') }}</template>
          <v-chart
            :option="trendOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
      <el-col
        :xs="24"
        :lg="8"
      >
        <el-card shadow="hover">
          <template #header>{{ t('板块分布') }}</template>
          <v-chart
            :option="pieOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
    </el-row>

    <!-- 最新帖子 -->
    <el-card
      shadow="hover"
      style="margin-top: 16px"
    >
      <template #header>{{ t('最新帖子') }}</template>
      <el-table
        :data="latestContents"
        size="default"
        stripe
      >
        <el-table-column
          prop="title"
          :label="t('标题')"
          min-width="200"
          show-overflow-tooltip
        />
        <el-table-column
          prop="plateName"
          :label="t('板块')"
          width="120"
        />
        <el-table-column
          prop="nickName"
          :label="t('作者')"
          width="120"
        />
        <el-table-column
          prop="upNum"
          :label="t('点赞')"
          width="80"
          sortable
        />
        <el-table-column
          prop="commentNum"
          :label="t('评论')"
          width="80"
          sortable
        />
        <el-table-column
          :label="t('状态')"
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
          :label="t('发布时间')"
          width="180"
        />
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, User, Document, ChatDotRound, Money } from '@element-plus/icons-vue'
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
const statsData = ref<Record<string, number>>({})
const trendData = ref<{ dates: string[]; posts: number[]; comments: number[]; newUsers: number[] }>({
  dates: [], posts: [], comments: [], newUsers: [],
})
const latestContents = ref<TableRecord[]>([])
const plateDist = ref<{ plateId: string; plateName: string; count: number }[]>([])

const stats = computed(() => [
  { title: t('日活用户'), value: statsData.value.dau ?? 0, suffix: t('人'), color: '#4f46e5', icon: User },
  { title: t('今日发帖'), value: statsData.value.todayPosts ?? 0, suffix: t('帖'), color: '#06b6d4', icon: Document },
  { title: t('今日评论'), value: statsData.value.todayComments ?? 0, suffix: t('条'), color: '#10b981', icon: ChatDotRound },
  { title: t('今日交易'), value: statsData.value.todayRevenue ?? 0, suffix: t('元'), color: '#f59e0b', icon: Money },
])

const trendOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: ['发帖数', '评论数', '新用户'] },
  grid: { left: '3%', right: '4%', bottom: '3%', containLabel: true },
  xAxis: { type: 'category', boundaryGap: false, data: trendData.value.dates.length ? trendData.value.dates : ['周一','周二','周三','周四','周五','周六','周日'] },
  yAxis: { type: 'value' },
  series: [
    { name: t('发帖数'), type: 'line', smooth: true, data: trendData.value.posts.length ? trendData.value.posts : [0,0,0,0,0,0,0], areaStyle: { opacity: 0.3 }, itemStyle: { color: '#4f46e5' } },
    { name: t('评论数'), type: 'line', smooth: true, data: trendData.value.comments.length ? trendData.value.comments : [0,0,0,0,0,0,0], areaStyle: { opacity: 0.3 }, itemStyle: { color: '#06b6d4' } },
    { name: t('新用户'), type: 'line', smooth: true, data: trendData.value.newUsers.length ? trendData.value.newUsers : [0,0,0,0,0,0,0], areaStyle: { opacity: 0.3 }, itemStyle: { color: '#10b981' } },
  ],
}))

const pieColors = ['#4f46e5', '#06b6d4', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#14b8a6', '#f97316', '#6366f1']

const pieOption = computed(() => ({
  tooltip: { trigger: 'item' },
  legend: { bottom: '5%', left: 'center' },
  series: [{
    type: 'pie', radius: ['40%', '70%'], avoidLabelOverlap: false,
    itemStyle: { borderRadius: 10, borderColor: '#fff', borderWidth: 2 },
    label: { show: false, position: 'center' },
    emphasis: { label: { show: true, fontSize: 18, fontWeight: 'bold' } },
    data: plateDist.value.length > 0
      ? plateDist.value.map((item, i) => ({ value: item.count, name: item.plateName, itemStyle: { color: pieColors[i % pieColors.length] } }))
      : [{ value: 0, name: t('暂无数据') }],
  }],
}))

const stateTagType = (state: number) => ({ 0: 'success', 1: 'warning', 2: 'danger', 3: 'info' } as const)[state] || 'info'
const stateText = (state: number) => ({ 0: t('正常'), 1: t('折叠'), 2: t('下架'), 3: t('待审') }[state] || t('未知'))

// A22修复: 实现CSV导出功能
const handleExport = () => {
  const rows: string[][] = []
  rows.push(['指标', '值'])
  stats.value.forEach(s => rows.push([s.title, String(s.value)]))
  rows.push([])
  rows.push(['日期', '发帖数', '评论数', '新用户'])
  const dates = trendData.value.dates
  for (let i = 0; i < dates.length; i++) {
    rows.push([dates[i], String(trendData.value.posts[i] || 0), String(trendData.value.comments[i] || 0), String(trendData.value.newUsers[i] || 0)])
  }
  rows.push([])
  rows.push(['板块', '帖子数'])
  plateDist.value.forEach(p => rows.push([p.plateName, String(p.count)]))

  const csv = '\uFEFF' + rows.map(r => r.map(c => `"${c.replace(/"/g, '""')}"`).join(',')).join('\n')
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = `dashboard_${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  URL.revokeObjectURL(link.href)
  ElMessage.success(t('导出成功'))
}

// A7修复: 日期范围变化时重新加载统计数据
const handleDateChange = async (val: [string, string] | null) => {
  if (!val) return
  try {
    const res = await adminApi.getDashboardStats({ startDate: val[0], endDate: val[1] })
    if (res) statsData.value = res
  } catch (e) {
    console.warn('按日期加载统计失败', e)
  }
}

onMounted(async () => {
  dashboardLoading.value = true
  // H1修复: 使用 Promise.allSettled 替代 Promise.all，单个接口失败不影响其他数据加载
  const [statsRes, trendRes, distRes] = await Promise.allSettled([
    adminApi.getDashboardStats(),
    adminApi.getDashboardTrend(7),
    adminApi.getPlateDistribution(),
  ])

  if (statsRes.status === 'fulfilled') statsData.value = statsRes.value
  if (trendRes.status === 'fulfilled') trendData.value = trendRes.value
  if (distRes.status === 'fulfilled') plateDist.value = distRes.value || []

  // 加载最新帖子（独立 try-catch，不阻塞仪表盘渲染）
  try {
    const contentsRes = await adminApi.getContents({ page: 1, pageSize: 5 })
    latestContents.value = contentsRes.list
  } catch (e) {
    console.warn('最新帖子加载失败', e)
  } finally {
    dashboardLoading.value = false
  }
})
</script>

<style scoped>
.dashboard-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.dashboard-header h2 { font-size: 20px; font-weight: 600; }
.stat-card { border-radius: 12px; }
.stat-content { display: flex; align-items: center; gap: 16px; }
.stat-icon { width: 56px; height: 56px; border-radius: 12px; display: flex; align-items: center; justify-content: center; }
.stat-info { flex: 1; }
.stat-title { font-size: 13px; color: #999; }
.stat-value { font-size: 24px; font-weight: 700; margin: 4px 0; }
</style>
