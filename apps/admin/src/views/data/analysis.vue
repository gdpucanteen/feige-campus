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
    <el-row
      :gutter="16"
      style="margin-bottom: 16px"
    >
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('总用户数')"
            :value="stats.totalUsers || 0"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('总帖子数')"
            :value="stats.totalContents || 0"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('总评论数')"
            :value="stats.totalComments || 0"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('今日新增用户')"
            :value="stats.todayNewUsers || 0"
          />
        </el-card>
      </el-col>
    </el-row>

    <!-- 图表 -->
    <el-row :gutter="16">
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>{{ t('用户增长趋势') }}</template>
          <v-chart
            :option="userOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>{{ t('内容发布趋势') }}</template>
          <v-chart
            :option="contentOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
      <el-col
        :span="12"
        style="margin-top: 16px"
      >
        <el-card shadow="hover">
          <template #header>{{ t('评论趋势') }}</template>
          <v-chart
            :option="commentOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
      <el-col
        :span="12"
        style="margin-top: 16px"
      >
        <el-card shadow="hover">
          <template #header>{{ t('综合对比') }}</template>
          <v-chart
            :option="compareOption"
            style="height: 320px"
            autoresize
          />
        </el-card>
      </el-col>
    </el-row>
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

const { t } = useI18n()
use([CanvasRenderer, BarChart, LineChart, GridComponent, TooltipComponent, LegendComponent])

const loading = ref(false)
const days = ref(7)
const stats = reactive<Record<string, number>>({})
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

const userOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  // ADMIN-ANALYSIS-01修复: legend data 走 i18n
  legend: { data: [t('新增用户')] },
  xAxis: { type: 'category', data: trend.dates },
  yAxis: { type: 'value' },
  series: [{
    name: t('新增用户'), type: 'line', smooth: true, data: trend.newUsers,
    areaStyle: { opacity: 0.3 }, itemStyle: { color: '#4f46e5' },
  }],
}))

const contentOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  xAxis: { type: 'category', data: trend.dates },
  yAxis: { type: 'value' },
  series: [{
    type: 'bar', data: trend.posts, itemStyle: { color: '#10b981' },
  }],
}))

const commentOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  xAxis: { type: 'category', data: trend.dates },
  yAxis: { type: 'value' },
  series: [{
    type: 'line', smooth: true, data: trend.comments,
    areaStyle: { opacity: 0.3 }, itemStyle: { color: '#f59e0b' },
  }],
}))

const compareOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  // ADMIN-ANALYSIS-02修复: compareOption legend data 走 i18n
  legend: { data: [t('新增用户'), t('新增帖子'), t('新增评论')] },
  xAxis: { type: 'category', data: trend.dates },
  yAxis: { type: 'value' },
  series: [
    { name: t('新增用户'), type: 'bar', data: trend.newUsers, itemStyle: { color: '#4f46e5' } },
    { name: t('新增帖子'), type: 'bar', data: trend.posts, itemStyle: { color: '#10b981' } },
    { name: t('新增评论'), type: 'bar', data: trend.comments, itemStyle: { color: '#f59e0b' } },
  ],
}))

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
