<template>
  <div>
    <div class="page-header">
      <h2>{{ t('跑腿管理') }}</h2>
      <el-input
        v-model="keyword"
        :placeholder="t('搜索订单')"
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
        :label="t('费用')"
        width="80"
      >
        <template #default="{ row }">
          ¥{{ row.orderCost?.toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="publisherId"
        :label="t('发布者')"
        width="180"
        show-overflow-tooltip
      />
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
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无跑腿订单')"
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
const orderStateText = (s: number) => ({ 0: t('待接单'), 1: t('已接单'), 2: t('进行中'), 3: t('已完成'), 4: t('已取消'), 5: t('申诉中') }[s] || t('未知'))
const loadData = async () => {
  loading.value = true
  try {
    const res = await adminApi.getErrands({ page: page.value, pageSize: pageSize.value, keyword: keyword.value || undefined })
    tableData.value = res.list
    total.value = res.total
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}
onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
