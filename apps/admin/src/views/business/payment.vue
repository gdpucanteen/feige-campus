<template>
  <div>
    <div class="page-header">
      <h2>{{ t('支付/财务') }}</h2>
      <el-button :icon="Download" :disabled="tableData.length === 0" @click="exportCsv">
        {{ t('导出CSV') }}
      </el-button>
    </div>
    <el-row :gutter="16" style="margin-bottom: 16px">
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('今日收入')"
            :value="Number(stats.todayIncome) || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('今日支出')"
            :value="Number(stats.todayExpense) || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('待处理退款')"
            :value="Number(stats.pendingRefunds) || 0"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            :title="t('本月总额')"
            :value="Number(stats.monthTotal) || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
    </el-row>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- BUG-1修复: 后端返回 PayRecord 实体，字段为 orderNum/payState/orderType/payKind -->
      <el-table-column
        prop="orderNum"
        :label="t('订单号')"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="orderType"
        :label="t('类型')"
        min-width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="amount"
        :label="t('金额')"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ Number(row.amount || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="payType"
        :label="t('支付方式')"
        width="100"
      />
      <el-table-column
        prop="payState"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="payStateTagType(row.payState)">
            {{ payStateText(row.payState) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('时间')"
        width="180"
      />
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无支付记录')"
    />
    <div style="display:flex;justify-content:flex-end;margin-top:16px">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="handleFilter"
        @current-change="loadData"
      />
    </div>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Download } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
// P1修复: 金额统计后端返回 BigDecimal 字符串，需转为 number 供 el-statistic 使用
const stats = reactive<Record<string, number | string>>({})
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-1修复: 对齐后端 PayState 枚举 — 0待支付/1已支付/3退款中/4已退款/5已提现
const payStateText = (state: unknown): string => {
  const s = Number(state)
  const map: Record<number, string> = { 0: t('待支付'), 1: t('已支付'), 3: t('退款中'), 4: t('已退款'), 5: t('已提现') }
  return map[s] ?? t('未知')
}
const payStateTagType = (state: unknown): 'success' | 'warning' | 'info' | 'danger' => {
  const s = Number(state)
  const map: Record<number, 'success' | 'warning' | 'info' | 'danger'> = { 0: 'warning', 1: 'success', 3: 'warning', 4: 'info', 5: 'info' }
  return map[s] ?? 'info'
}

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const [listResult, statsResult] = await Promise.allSettled([
      adminApi.getPayments({ page: page.value, pageSize: pageSize.value }),
      adminApi.getPaymentStats(),
    ])
    if (currentSeq !== requestSeq) return
    if (listResult.status === 'fulfilled') {
      tableData.value = Array.isArray(listResult.value.list) ? listResult.value.list : []
      total.value = listResult.value.total || 0
    } else {
      tableData.value = []
      total.value = 0
      ElMessage.error(t('加载失败'))
    }
    if (statsResult.status === 'fulfilled') {
      Object.assign(stats, {
        todayIncome: Number(statsResult.value.todayIncome) || 0,
        todayExpense: Number(statsResult.value.todayExpense) || 0,
        pendingRefunds: Number(statsResult.value.pendingRefunds) || 0,
        monthTotal: Number(statsResult.value.monthTotal) || 0,
      })
    }
  } catch { ElMessage.error(t('加载失败')) } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const exportCsv = () => {
  if (tableData.value.length === 0) {
    ElMessage.warning(t('暂无数据可导出'))
    return
  }
  const header = ['订单号', '类型', '金额', '支付方式', '状态', '时间']
  const rows = tableData.value.map(row => [
    row.orderNum,
    row.orderType,
    Number(row.amount || 0).toFixed(2),
    row.payType,
    payStateText(row.payState),
    row.createTime,
  ])
  const csv = [header, ...rows]
    .map(row => row.map(value => `"${String(value ?? '').replaceAll('"', '""')}"`).join(','))
    .join('\n')
  const url = URL.createObjectURL(new Blob([`\uFEFF${csv}`], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `payment-${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  URL.revokeObjectURL(url)
  ElMessage.success(t('导出成功'))
}
onMounted(loadData)
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
