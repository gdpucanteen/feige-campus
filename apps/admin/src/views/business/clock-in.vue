<template>
  <div>
    <div class="page-header">
      <h2>{{ t('打卡管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="activityId" :label="t('活动ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="activityName" :label="t('活动名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="schoolId" :label="t('学校')" width="100" />
      <el-table-column prop="joinNum" :label="t('参与人数')" width="100" />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="startTime" :label="t('开始时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="endTime" :label="t('结束时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.state === 0" size="small" type="warning" @click="handleEnd(row.activityId)">{{ t('结束') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无打卡活动')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { operationApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

const stateText = (s: number) => ({ 0: t('进行中'), 1: t('已结束'), 2: t('已取消') }[s] || t('未知'))
const stateTagType = (s: number) => ({ 0: 'success', 1: 'info', 2: 'danger' } as const)[s] || 'info'

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await operationApi.signupList({ kind: 98, pageNum: page.value, pageSize: pageSize.value }) as TableRecord
    tableData.value = (res as TableRecord)?.list || (Array.isArray(res) ? res : [])
    total.value = (res as TableRecord)?.total || tableData.value.length
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

const handleEnd = async (activityId: string) => {
  try {
    await ElMessageBox.confirm(t('确定结束此打卡活动吗？'), t('提示'), { type: 'warning' })
    await operationApi.signupDelete(activityId)
    ElMessage.success(t('操作成功'))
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
