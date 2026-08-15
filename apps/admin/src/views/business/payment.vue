<template>
  <div>
    <div class="page-header">
      <h2>{{ t('支付/财务') }}</h2>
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
      <el-table-column
        prop="orderNumber"
        :label="t('订单号')"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="title"
        :label="t('商品')"
        min-width="150"
        show-overflow-tooltip
      />
      <el-table-column
        prop="amount"
        :label="t('金额')"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ row.amount?.toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="payType"
        :label="t('支付方式')"
        width="100"
      />
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.state === 1 ? 'success' : 'warning'">
            {{ row.state === 1 ? t('已支付') : t('待支付') }}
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

const loadData = async () => {
  loading.value = true
  try {
    const [list, s] = await Promise.all([adminApi.getPayments({ page: page.value, pageSize: pageSize.value }), adminApi.getPaymentStats()])
    tableData.value = list.list; total.value = list.total || 0; Object.assign(stats, s)
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}
onMounted(loadData)
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
