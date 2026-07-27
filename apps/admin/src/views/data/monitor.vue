<template>
  <div>
    <div class="page-header">
      <h2>{{ t('系统监控') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <el-row
      v-loading="loading"
      :gutter="16"
    >
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('CPU使用率')"
            :value="monitor.cpuUsage || 0"
            suffix="%"
            :value-style="{ color: (monitor.cpuUsage || 0) > 80 ? '#ef4444' : '#10b981' }"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('内存使用率')"
            :value="monitor.memUsage || 0"
            suffix="%"
            :value-style="{ color: (monitor.memUsage || 0) > 80 ? '#ef4444' : '#10b981' }"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('磁盘使用率')"
            :value="monitor.diskUsage || 0"
            suffix="%"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('在线用户')"
            :value="monitor.onlineUsers || 0"
            :suffix="t('人')"
          />
        </el-card>
      </el-col>
    </el-row>
    <el-row
      v-loading="loading"
      :gutter="16"
      style="margin-top: 16px"
    >
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>
            JVM 内存详情
          </template>
          <el-descriptions
            :column="1"
            border
          >
            <el-descriptions-item :label="t('JVM最大内存')">
              {{ formatBytes(monitor.jvmMaxMemory) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('JVM已分配')">
              {{ formatBytes(monitor.jvmTotalMemory) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('JVM空闲')">
              {{ formatBytes(monitor.jvmFreeMemory) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('JVM已用')">
              {{ formatBytes((monitor.jvmTotalMemory || 0) - (monitor.jvmFreeMemory || 0)) }}
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>
            AI Token 统计
          </template>
          <el-descriptions
            :column="1"
            border
          >
            <el-descriptions-item :label="t('总用户数')">
              {{ aiStats.totalUsers || 0 }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('今日消耗')">
              {{ aiStats.todayConsumed || 0 }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('今日充值')">
              {{ aiStats.todayRecharged || 0 }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('总Token数')">
              {{ aiStats.totalTokens || 0 }}
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { adminApi } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const monitor = reactive<Record<string, number>>({})
const aiStats = reactive<Record<string, number>>({})

const formatBytes = (bytes?: number) => {
  if (!bytes || bytes === 0) return '0 B'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

// A23修复: 添加 loading 状态
const loadData = async () => {
  loading.value = true
  try {
    const [monitorRes, aiRes] = await Promise.all([
      adminApi.getSystemMonitor(),
      adminApi.getAITokenStats(),
    ])
    Object.assign(monitor, monitorRes)
    Object.assign(aiStats, aiRes)
  } catch (e) {
    console.error('监控数据加载失败', e)
  } finally {
    loading.value = false
  }
}
onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
