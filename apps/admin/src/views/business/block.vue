<template>
  <div>
    <div class="page-header">
      <h2>{{ t('拉黑管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" :label="t('记录ID')" width="120" show-overflow-tooltip />
      <el-table-column prop="userId" :label="t('拉黑发起人')" min-width="140" show-overflow-tooltip>
        <template #default="{ row }"><span>{{ row.userId || t('—') }}</span></template>
      </el-table-column>
      <el-table-column prop="targetId" :label="t('被拉黑用户')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="targetState" :label="t('状态')" width="100">
        <template #default="{ row }"><el-tag :type="row.targetState === 1 ? 'danger' : 'info'">{{ row.targetState === 1 ? t('已拉黑') : t('已解除') }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('拉黑时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="updateTime" :label="t('更新时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.targetState === 1" size="small" type="success" @click="handleUnblock(row.id)">{{ t('解除拉黑') }}</el-button>
        </template>
      </el-table-column>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无拉黑记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { blockApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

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
    const res = await blockApi.list({ page: page.value, pageSize: pageSize.value }) as TableRecord
    if (currentSeq !== requestSeq) return
    tableData.value = res?.list || []
    total.value = res?.total || tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleUnblock = async (recordId: string) => {
  if (!recordId) {
    ElMessage.warning(t('缺少拉黑记录ID'))
    return
  }
  try {
    await ElMessageBox.confirm(t('确定解除对该用户的拉黑吗？'), t('提示'), { type: 'warning' })
    await blockApi.unblock(recordId)
    ElMessage.success(t('已解除拉黑'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
</style>
