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
    <!-- 管理端按用户用量: GET /v1/admin/ai-token/usage（userId/昵称模糊搜索，字段对齐后端 usage Map） -->
    <el-card shadow="never">
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center">
          <span>{{ t('按用户用量明细') }}</span>
          <el-input
            v-model="keyword"
            clearable
            :placeholder="t('搜索用户ID/昵称')"
            style="width: 220px"
            @clear="handleFilter"
            @keyup.enter="handleFilter"
          >
            <template #append>
              <el-button :icon="Search" @click="handleFilter" />
            </template>
          </el-input>
        </div>
      </template>
      <el-table v-loading="usageLoading" :data="usageData" stripe border>
        <el-table-column prop="userId" :label="t('用户ID')" width="180" show-overflow-tooltip />
        <el-table-column prop="nickname" :label="t('昵称')" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.nickname || '-' }}</template>
        </el-table-column>
        <el-table-column prop="balance" :label="t('余额')" width="120" />
        <el-table-column prop="totalRecharge" :label="t('累计充值')" width="120" />
        <el-table-column prop="totalConsume" :label="t('累计消费')" width="120" />
        <el-table-column prop="updateTime" :label="t('更新时间')" width="180" show-overflow-tooltip />
      </el-table>
      <el-empty v-if="!usageLoading && usageData.length === 0" :description="t('暂无用量数据')" />
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        style="margin-top: 16px; justify-content: flex-end"
        @size-change="handleFilter"
        @current-change="loadUsage"
      />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const stats = ref<TableRecord>({})

// 管理端按用户用量分页（AITokenUsageRow）
const usageLoading = ref(false)
const usageData = ref<TableRecord[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0
let usageSeq = 0

const loadUsage = async () => {
  const currentSeq = ++usageSeq
  usageLoading.value = true
  try {
    const res = await adminApi.getAITokenUsage({ page: page.value, pageSize: pageSize.value, keyword: keyword.value.trim() || undefined })
    if (currentSeq !== usageSeq) return
    usageData.value = (res?.list || []) as TableRecord[]
    total.value = Number(res?.total) || 0
  } catch {
    if (currentSeq !== usageSeq) return
    ElMessage.error(t('加载失败'))
    usageData.value = []
    total.value = 0
  } finally {
    if (currentSeq === usageSeq) usageLoading.value = false
  }
}

// 搜索/页大小变化时重置到第一页
const handleFilter = () => {
  page.value = 1
  loadUsage()
}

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
  await loadUsage()
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
.stat-value { font-size: 28px; font-weight: 700; color: #409eff; }
</style>
