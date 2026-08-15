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
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="nickname" :label="t('昵称')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="totalTokens" :label="t('总额')" width="100" />
      <el-table-column prop="usedTokens" :label="t('已用')" width="100" />
      <el-table-column prop="remainingTokens" :label="t('剩余')" width="100" />
      <el-table-column prop="callCount" :label="t('调用次数')" width="100" />
      <el-table-column prop="updateTime" :label="t('更新时间')" width="180" show-overflow-tooltip />
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadData"
    />
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无AI使用记录')" />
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
const tableData = ref<TableRecord[]>([])
const stats = ref<TableRecord>({})
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const [statsRes] = await Promise.all([
      adminApi.getAITokenStats(),
    ])
    stats.value = statsRes as TableRecord
    // AI Token 统计接口返回汇总数据，列表暂用 admin users 接口展示
    try {
      const usersRes = await adminApi.getUsers({ page: page.value, pageSize: pageSize.value }) as TableRecord
      tableData.value = (usersRes as TableRecord)?.list || []
      total.value = (usersRes as TableRecord)?.total || tableData.value.length
    } catch {
      tableData.value = []
      total.value = 0
    }
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
.stat-value { font-size: 28px; font-weight: 700; color: #409eff; }
</style>
