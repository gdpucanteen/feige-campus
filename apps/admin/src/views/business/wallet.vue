<template>
  <div>
    <div class="page-header">
      <h2>{{ t('钱包管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <!-- P2-9: 搜索/筛选栏 -->
    <el-form :inline="true" style="margin-bottom: 12px" @submit.prevent>
      <el-form-item :label="t('用户ID')">
        <el-input
          v-model="searchUserId"
          :placeholder="t('输入用户ID搜索')"
          clearable
          style="width: 200px"
          @keyup.enter="handleFilter"
          @clear="handleFilter"
        />
      </el-form-item>
      <el-form-item :label="t('变动类型')">
        <el-select v-model="searchChangeType" clearable :placeholder="t('全部')" style="width: 120px" @change="handleFilter">
          <el-option :label="t('收入')" value="income" />
          <el-option :label="t('支出')" value="expense" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="handleFilter">{{ t('搜索') }}</el-button>
      </el-form-item>
    </el-form>
    <el-table v-loading="loading" :data="filteredData" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="nickName" :label="t('昵称')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="changeType" :label="t('变动类型')" width="100">
        <template #default="{ row }">
          <el-tag :type="isIncome(row.changeType) ? 'success' : 'warning'">
            {{ isIncome(row.changeType) ? t('收入') : t('支出') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="amount" :label="t('金额')" width="100" />
      <el-table-column prop="balanceAfter" :label="t('变动后余额')" width="120" />
      <el-table-column prop="description" :label="t('描述')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('时间')" width="180" show-overflow-tooltip />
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
    <el-empty v-if="!loading && filteredData.length === 0" :description="t('暂无钱包流水')" />
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { walletApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// P2-9: 搜索/筛选状态
const searchUserId = ref('')
const searchChangeType = ref('')

// P2-9: 前端筛选 — 变动类型过滤（用户ID通过后端 targetUserId 参数查询）
const filteredData = computed(() => {
  if (!searchChangeType.value) return tableData.value
  return tableData.value.filter((row) => {
    const income = isIncome(row.changeType)
    return searchChangeType.value === 'income' ? income : !income
  })
})

const handleFilter = () => { page.value = 1; loadData() }

// ADMIN-WALLET-02修复: 安全的变动类型判断，处理数字和字符串两种格式
const isIncome = (changeType: unknown): boolean => {
  if (typeof changeType === 'number') return changeType >= 0
  if (typeof changeType === 'string') {
    const lower = changeType.toLowerCase()
    return lower === 'income' || lower === '收入' || lower === '0'
  }
  return false
}

const loadData = async () => {
  loading.value = true
  try {
    // ADMIN-WALLET-01修复: 添加类型校验，防止返回 null 或非预期格式
    // P2-9: 搜索时传 targetUserId 到后端
    const targetUserId = searchUserId.value.trim() || undefined
    const res = await walletApi.records(page.value, pageSize.value, targetUserId) as unknown
    const record = (res && typeof res === 'object' && 'list' in res) ? res as TableRecord : null
    tableData.value = Array.isArray(record?.list) ? record!.list : []
    total.value = (typeof record?.total === 'number' ? record!.total : tableData.value.length) || 0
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
</style>
