<template>
  <div>
    <div class="page-header">
      <h2>{{ t('跑腿管理') }}</h2>
      <el-input
        v-model="keyword"
        :placeholder="t('搜索订单')"
        style="width: 240px"
        clearable
        @clear="handleSearch"
        @keyup.enter="handleSearch"
      >
        <template #append>
          <el-button
            :icon="Search"
            @click="handleSearch"
          />
        </template>
      </el-input>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="orderTitle"
        :label="t('标题')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="orderKind"
        :label="t('类型')"
        width="100"
      />
      <el-table-column
        prop="orderCost"
        :label="t('费用')"
        width="80"
      >
        <template #default="{ row }">
          ¥{{ Number(row.orderCost || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <!-- ADMIN-ERRAND-02修复: 显示发布者昵称而非裸 ID，回退到 publisherId -->
      <el-table-column
        :label="t('发布者')"
        width="180"
        show-overflow-tooltip
      >
        <template #default="{ row }">{{ row.publisherName || row.publisherId || '-' }}</template>
      </el-table-column>
      <el-table-column
        prop="orderState"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ orderStateText(row.orderState) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('创建时间')"
        width="180"
      />
      <!-- FE-ERRAND-01修复: 添加操作列，支持查看订单详情 -->
      <el-table-column
        :label="t('操作')"
        width="100"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="handleViewDetail(row)">
            {{ t('详情') }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <!-- FE-ERRAND-01修复: 订单详情弹窗 -->
    <el-dialog
      v-model="detailVisible"
      :title="t('订单详情')"
      width="600px"
    >
      <el-descriptions v-if="detailRow" :column="1" border>
        <el-descriptions-item :label="t('标题')">{{ detailRow.orderTitle }}</el-descriptions-item>
        <el-descriptions-item :label="t('类型')">{{ detailRow.orderKind }}</el-descriptions-item>
        <el-descriptions-item :label="t('费用')">¥{{ Number(detailRow.orderCost || 0).toFixed(2) }}</el-descriptions-item>
        <!-- ADMIN-ERRAND-02修复: 详情中也显示昵称，回退到 ID -->
<el-descriptions-item :label="t('发布者')">{{ detailRow.publisherName || detailRow.publisherId || '-' }}</el-descriptions-item>
        <el-descriptions-item :label="t('状态')">{{ orderStateText(detailRow.orderState) }}</el-descriptions-item>
        <el-descriptions-item :label="t('创建时间')">{{ detailRow.createTime }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无跑腿订单')"
    />
<el-pagination
v-model:current-page="page"
v-model:page-size="pageSize"
:total="total"
:page-sizes="[10, 20, 50, 100]"
layout="total, sizes, prev, pager, next"
style="margin-top: 16px; justify-content: flex-end"
@current-change="loadData"
@size-change="onSizeChange"
/>
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
// BUG-15修复: 对齐后端 ErrandOrderState 枚举 — 0待支付/1已支付/2已接单/5已完成/7申诉中/10已取消/99异常
const orderStateText = (s: unknown) => {
  const n = Number(s)
  return ({ 0: t('待支付'), 1: t('已支付'), 2: t('已接单'), 5: t('已完成'), 7: t('申诉中'), 10: t('已取消'), 99: t('异常') } as Record<number, string>)[n] || t('未知')
}

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await adminApi.getErrands({ page: page.value, pageSize: pageSize.value, keyword: keyword.value || undefined })
    if (currentSeq !== requestSeq) return
    tableData.value = res?.list || []
    total.value = res?.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// BUG-16修复: 搜索时重置页码，避免停留在旧页码导致结果错位/误判为空
const handleSearch = () => {
  page.value = 1
  loadData()
}
onMounted(loadData)

// FE-ERRAND-02修复: 添加 page-sizes 选择器，切换每页条数时重置到第一页
const onSizeChange = () => {
  page.value = 1
  loadData()
}

// FE-ERRAND-01修复: 订单详情查看
const detailVisible = ref(false)
const detailRow = ref<TableRecord | null>(null)
const handleViewDetail = (row: TableRecord) => {
  detailRow.value = row
  detailVisible.value = true
}
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
