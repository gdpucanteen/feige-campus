<template>
  <div>
    <div class="page-header">
      <h2>{{ t('二手交易') }}</h2>
      <el-input
        v-model="keyword"
        :placeholder="t('搜索商品')"
        style="width: 240px"
        clearable
        @clear="loadData"
        @keyup.enter="loadData"
      >
        <template #append>
          <el-button
            :icon="Search"
            @click="loadData"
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
        :label="t('价格')"
        width="80"
      >
        <template #default="{ row }">
          ¥{{ row.orderCost?.toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="viewCount"
        :label="t('浏览')"
        width="80"
        sortable
      />
      <el-table-column
        prop="orderState"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ stateText(row.orderState) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('发布时间')"
        width="180"
      />
      <el-table-column
        :label="t('操作')"
        width="160"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="warning"
            @click="handleStatus(row, 3)"
          >{{ t('下架') }}</el-button>
          <el-button
            size="small"
            type="success"
            @click="handleStatus(row, 0)"
          >{{ t('上架') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无二手交易记录')"
    />
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
    />
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { secondhandApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const stateText = (s: number) => ({ 0: t('在售'), 1: t('已预订'), 2: t('已售出'), 3: t('已下架') }[s] || t('未知'))
const loadData = async () => {
  loading.value = true
  try {
    const res = await secondhandApi.list({ page: page.value, size: pageSize.value, keyword: keyword.value || undefined })
    tableData.value = res.list as TableRecord[]
    total.value = res.total
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}
// A14修复: 状态变更添加确认框，防止误操作
const handleStatus = async (row: TableRecord, status: number) => {
  const action = status === 3 ? t('下架') : t('上架')
  try {
    await ElMessageBox.confirm(`${t('确定要')}${action}${t('商品')}"${escapeHtml(row.orderTitle)}"${t('吗？')}`, `${action}${t('确认')}`, { type: 'warning' })
    await secondhandApi.updateStatus(row.orderId || row.id, status)
    ElMessage.success(t('操作成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}
onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
