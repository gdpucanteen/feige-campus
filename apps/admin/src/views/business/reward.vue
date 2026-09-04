<template>
  <div>
    <div class="page-header">
      <h2>{{ t('悬赏管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="rewardId" :label="t('悬赏ID')" width="120" show-overflow-tooltip />
      <el-table-column prop="contentId" :label="t('关联帖子')" width="120" show-overflow-tooltip />
      <el-table-column prop="amount" :label="t('悬赏金额')" width="120">
        <template #default="{ row }"><span style="color:#ff4d4f;font-weight:bold">¥{{ row.amount || 0 }}</span></template>
      </el-table-column>
      <el-table-column prop="publisherName" :label="t('发布者')" width="120" />
      <el-table-column prop="answerName" :label="t('回答者')" width="120" />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }"><el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" />
      <el-table-column :label="t('操作')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.state === 0" size="small" type="success" @click="handleFinish(row.rewardId)">{{ t('完成') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无悬赏记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { rewardApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

const stateText = (s: number) => ({ 0: t('进行中'), 1: t('已完成'), 2: t('已取消') }[s] || t('未知'))
const stateTagType = (s: number) => ({ 0: 'success', 1: 'info', 2: 'danger' } as const)[s] || 'info'
const handleFilter = () => {
  page.value = 1
  loadData()
}

const loadData = async () => {
  loading.value = true
  try {
    const res = await rewardApi.adminList({ page: page.value, pageSize: pageSize.value })
    const data = res as unknown as { list?: TableRecord[]; total?: number } | null
    tableData.value = Array.isArray(data?.list) ? data.list : []
    total.value = typeof data?.total === 'number' ? data.total : tableData.value.length
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

const handleFinish = async (rewardId: string) => {
  try {
    await ElMessageBox.confirm(t('确定完成此悬赏吗？'), t('提示'), { type: 'warning' })
    await rewardApi.finish(rewardId)
    ElMessage.success(t('已完成'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
