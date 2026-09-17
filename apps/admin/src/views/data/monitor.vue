<template>
  <div>
    <div class="page-header">
      <h2>{{ t('系统监控') }}</h2>
      <div>
        <el-button
          :icon="Setting"
          @click="showThresholdDialog = true"
        >{{ t('告警阈值') }}</el-button>
        <el-button
          :icon="Refresh"
          @click="loadData"
        >{{ t('刷新') }}</el-button>
      </div>
    </div>

    <!-- B10修复: 全局告警横幅 -->
    <el-alert
      v-if="overallAlert === 'critical'"
      :title="t('严重告警：系统资源使用率已超过临界阈值，请立即处理！')"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: 16px"
    />
    <el-alert
      v-else-if="overallAlert === 'warning'"
      :title="t('警告：部分系统资源使用率已超过告警阈值，请关注。')"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 16px"
    />

    <el-row
      v-loading="loading"
      :gutter="16"
    >
      <el-col :span="6">
        <el-card shadow="hover" class="feige-glass-card feige-hover-lift">
          <el-statistic
            :title="t('CPU使用率')"
            :value="monitor.cpuUsage || 0"
            suffix="%"
            :value-style="{ color: getAlertColor(alerts.cpu) }"
          />
          <div v-if="alerts.cpu !== 'normal'" style="margin-top: 8px">
            <el-tag :type="alerts.cpu === 'critical' ? 'danger' : 'warning'" size="small">
              {{ alerts.cpu === 'critical' ? t('严重') : t('告警') }}
            </el-tag>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="feige-glass-card feige-hover-lift">
          <el-statistic
            :title="t('内存使用率')"
            :value="monitor.memUsage || 0"
            suffix="%"
            :value-style="{ color: getAlertColor(alerts.memory) }"
          />
          <div v-if="alerts.memory !== 'normal'" style="margin-top: 8px">
            <el-tag :type="alerts.memory === 'critical' ? 'danger' : 'warning'" size="small">
              {{ alerts.memory === 'critical' ? t('严重') : t('告警') }}
            </el-tag>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="feige-glass-card feige-hover-lift">
          <el-statistic
            :title="t('磁盘使用率')"
            :value="monitor.diskUsage || 0"
            suffix="%"
            :value-style="{ color: getAlertColor(alerts.disk) }"
          />
          <div v-if="alerts.disk !== 'normal'" style="margin-top: 8px">
            <el-tag :type="alerts.disk === 'critical' ? 'danger' : 'warning'" size="small">
              {{ alerts.disk === 'critical' ? t('严重') : t('告警') }}
            </el-tag>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="feige-glass-card feige-hover-lift">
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
            {{ t('JVM 内存详情') }}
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

    <!-- B10修复: 告警阈值配置对话框 -->
    <el-dialog
      v-model="showThresholdDialog"
      :title="t('告警阈值配置')"
      width="600px"
    >
      <el-alert
        :title="t('设置系统资源的告警和严重阈值，超过阈值时监控页面将显示告警标识。')"
        type="info"
        :closable="false"
        style="margin-bottom: 16px"
      />
      <el-form label-width="140px">
        <el-divider content-position="left">CPU 使用率</el-divider>
        <el-form-item :label="t('告警阈值 (%)')">
          <el-input-number v-model="thresholdForm.cpuWarn" :min="1" :max="99" :precision="1" />
        </el-form-item>
        <el-form-item :label="t('严重阈值 (%)')">
          <el-input-number v-model="thresholdForm.cpuCritical" :min="1" :max="100" :precision="1" />
        </el-form-item>

        <el-divider content-position="left">内存使用率</el-divider>
        <el-form-item :label="t('告警阈值 (%)')">
          <el-input-number v-model="thresholdForm.memWarn" :min="1" :max="99" :precision="1" />
        </el-form-item>
        <el-form-item :label="t('严重阈值 (%)')">
          <el-input-number v-model="thresholdForm.memCritical" :min="1" :max="100" :precision="1" />
        </el-form-item>

        <el-divider content-position="left">磁盘使用率</el-divider>
        <el-form-item :label="t('告警阈值 (%)')">
          <el-input-number v-model="thresholdForm.diskWarn" :min="1" :max="99" :precision="1" />
        </el-form-item>
        <el-form-item :label="t('严重阈值 (%)')">
          <el-input-number v-model="thresholdForm.diskCritical" :min="1" :max="100" :precision="1" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showThresholdDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          :loading="thresholdSaving"
          @click="saveThresholds"
        >{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, computed, onMounted, onUnmounted } from 'vue'
import { Refresh, Setting } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const monitor = reactive<TableRecord>({})
const aiStats = reactive<Record<string, number>>({})

// B10修复: 告警阈值和告警状态
const thresholds = reactive<Record<string, number>>({
  cpuWarn: 70, cpuCritical: 90,
  memWarn: 75, memCritical: 90,
  diskWarn: 80, diskCritical: 95,
})
const alerts = reactive<Record<string, string>>({
  cpu: 'normal', memory: 'normal', disk: 'normal', overall: 'normal',
})
const overallAlert = computed(() => alerts.overall || 'normal')
const showThresholdDialog = ref(false)
const thresholdSaving = ref(false)
const thresholdForm = reactive<Record<string, number>>({ ...thresholds })

const getAlertColor = (level: string): string => {
  if (level === 'critical') return '#ef4444'
  if (level === 'warning') return '#f59e0b'
  return '#10b981'
}

const formatBytes = (bytes?: number) => {
  if (!bytes || bytes === 0) return '0 B'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

// A23修复: 添加 loading 状态
// BUG-28修复: 请求序号守卫（页面有 30 秒自动刷新 + 手动刷新，防止旧响应覆盖新数据）
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const [monitorRes, aiRes] = await Promise.all([
      adminApi.getSystemMonitor(),
      adminApi.getAITokenStats(),
    ])
    if (currentSeq !== requestSeq) return
    // B10修复: 提取告警阈值和告警状态
    if (monitorRes.thresholds) {
      Object.assign(thresholds, monitorRes.thresholds)
      Object.assign(thresholdForm, monitorRes.thresholds)
    }
    if (monitorRes.alerts) {
      Object.assign(alerts, monitorRes.alerts)
    }
      // 移除 thresholds 和 alerts 后合并数值
      const { thresholds: _t, alerts: _a, ...metrics } = monitorRes
      // ADMIN-MONITOR-01 修复: 仅合并数值类型字段，防止非数值字段导致 el-statistic 渲染异常
      for (const [key, val] of Object.entries(metrics)) {
        if (typeof val === 'number' || (typeof val === 'string' && !isNaN(Number(val)))) {
          (monitor as Record<string, unknown>)[key] = Number(val)
        }
      }
    Object.assign(aiStats, aiRes)
  } catch (e) {
    console.error('监控数据加载失败', e)
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// B10修复: 保存告警阈值
const saveThresholds = async () => {
  // 验证：warn < critical
  if (thresholdForm.cpuWarn >= thresholdForm.cpuCritical) {
    ElMessage.warning(t('CPU告警阈值必须小于严重阈值'))
    return
  }
  if (thresholdForm.memWarn >= thresholdForm.memCritical) {
    ElMessage.warning(t('内存告警阈值必须小于严重阈值'))
    return
  }
  if (thresholdForm.diskWarn >= thresholdForm.diskCritical) {
    ElMessage.warning(t('磁盘告警阈值必须小于严重阈值'))
    return
  }
  thresholdSaving.value = true
  try {
    // FE-MON-02确认: 告警阈值通过 adminApi.updateAlertThresholds 调用后端 API 持久化，刷新页面不会丢失
    const res = await adminApi.updateAlertThresholds(thresholdForm)
    Object.assign(thresholds, res)
    ElMessage.success(t('告警阈值保存成功'))
    showThresholdDialog.value = false
    loadData()
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    thresholdSaving.value = false
  }
}

// FE-MON-01修复: 添加 30 秒自动刷新机制
let autoRefreshTimer: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  loadData()
  autoRefreshTimer = setInterval(loadData, 30000)
})
onUnmounted(() => {
  if (autoRefreshTimer) {
    clearInterval(autoRefreshTimer)
    autoRefreshTimer = null
  }
})
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
