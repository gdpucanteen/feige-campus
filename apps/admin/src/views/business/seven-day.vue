<template>
  <div>
    <div class="page-header">
      <h2>{{ t('七日情侣') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <!-- 管理端配对名单: GET /v1/admin/seven-day/couples（支持批次过滤，字段对齐 SevenDayCouple 实体） -->
    <div class="filter-bar" style="margin-bottom: 16px; display: flex; gap: 12px;">
      <el-input
        v-model="batchNum"
        clearable
        :placeholder="t('批次号')"
        style="width: 200px"
        @clear="handleFilter"
        @keyup.enter="handleFilter"
      >
        <template #append>
          <el-button :icon="Search" @click="handleFilter" />
        </template>
      </el-input>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="batchNum" :label="t('批次号')" width="140" show-overflow-tooltip />
      <el-table-column prop="boyNickname" :label="t('男方')" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">{{ row.boyNickname || row.boyUserId || '-' }}</template>
      </el-table-column>
      <el-table-column prop="girlNickname" :label="t('女方')" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">{{ row.girlNickname || row.girlUserId || '-' }}</template>
      </el-table-column>
      <el-table-column prop="squarePair" :label="t('配对来源')" width="120">
        <template #default="{ row }">
          <el-tag :type="Number(row.squarePair) === 1 ? 'warning' : 'info'" size="small">
            {{ Number(row.squarePair) === 1 ? t('心动广场') : t('系统配对') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('配对时间')" width="180" show-overflow-tooltip />
    </el-table>
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无配对记录')" />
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
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { socialFeatureApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
// 批次过滤
const batchNum = ref('')

// 筛选/页大小变化时重置到第一页
const handleFilter = () => {
  page.value = 1
  loadData()
}

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // schoolId 无需下发 — 非超管后端强制按 JWT 租户过滤，超管默认查看全量
    const res = await socialFeatureApi.adminSevenDayCouples({
      page: page.value,
      pageSize: pageSize.value,
      batchNum: batchNum.value.trim() || undefined,
    })
    if (currentSeq !== requestSeq) return
    tableData.value = (res?.list || []) as TableRecord[]
    total.value = Number(res?.total) || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
</style>
