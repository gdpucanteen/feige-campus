<template>
  <div>
    <div class="page-header">
      <h2>{{ t('AI管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-row :gutter="16" style="margin-bottom: 16px">
      <el-col :span="6">
        <el-card shadow="hover">
          <template #header>{{ t('AI积分总额') }}</template>
          <div class="stat-value">{{ stats.totalTokens || 0 }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <template #header>{{ t('已使用积分') }}</template>
          <div class="stat-value">{{ stats.usedTokens || 0 }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <template #header>{{ t('剩余积分') }}</template>
          <div class="stat-value">{{ stats.remainingTokens || 0 }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <template #header>{{ t('调用次数') }}</template>
          <div class="stat-value">{{ stats.callCount || 0 }}</div>
        </el-card>
      </el-col>
    </el-row>
    <!-- BUG-24修复: 原表格借用 /v1/admin/users（User 实体）冒充 AI 用量明细，
         totalTokens/usedTokens 等字段在 User 中不存在，整表恒空且表头误导。
         后端仅有汇总接口 GET /v1/admin/ai-token/stats，无按用户统计接口，
         已移除假表格，仅保留汇总卡片。
         待主控处理: 后端补充按用户 AI 用量分页接口（如 GET /v1/admin/ai-token/usage）。 -->
    <el-alert type="warning" :closable="false">
      <template #title>
        {{ t('按用户的 AI 用量明细需要后端补充统计接口，当前仅展示系统级汇总数据。') }}
      </template>
    </el-alert>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const stats = ref<TableRecord>({})

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const statsRes = await adminApi.getAITokenStats()
    if (currentSeq !== requestSeq) return
    stats.value = statsRes as TableRecord
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
.stat-value { font-size: 28px; font-weight: 700; color: #409eff; }
</style>
