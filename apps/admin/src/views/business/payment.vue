<template>
  <div>
    <div class="page-header">
      <h2>支付/财务</h2>
    </div>
    <el-row
      :gutter="16"
      style="margin-bottom: 16px"
    >
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            title="今日收入"
            :value="stats.todayIncome || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            title="今日支出"
            :value="stats.todayExpense || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            title="待处理退款"
            :value="stats.pendingRefunds || 0"
          />
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <el-statistic
            title="本月总额"
            :value="stats.monthTotal || 0"
            prefix="¥"
            :precision="2"
          />
        </el-card>
      </el-col>
    </el-row>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="orderNumber"
        label="订单号"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="title"
        label="商品"
        min-width="150"
        show-overflow-tooltip
      />
      <el-table-column
        prop="amount"
        label="金额"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ row.amount?.toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="payType"
        label="支付方式"
        width="100"
      />
      <el-table-column
        prop="state"
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.state === 1 ? 'success' : 'warning'">
            {{ row.state === 1 ? '已支付' : '待支付' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        label="时间"
        width="180"
      />
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      description="暂无支付记录"
    />
    <div style="display:flex;justify-content:flex-end;margin-top:16px">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="loadData"
        @current-change="loadData"
      />
    </div>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const stats = reactive<Record<string, number>>({})
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const loadData = async () => {
  loading.value = true
  try {
    const [list, s] = await Promise.all([adminApi.getPayments({ page: page.value, pageSize: pageSize.value }), adminApi.getPaymentStats()])
    tableData.value = list.list; total.value = list.total || 0; Object.assign(stats, s)
  } catch { ElMessage.error('加载失败') } finally { loading.value = false }
}
onMounted(loadData)
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
