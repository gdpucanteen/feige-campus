<template>
  <div>
    <div class="page-header">
      <h2>{{ t('打卡管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- BUG-4修复: 字段对齐 ClockInActivity 实体（id/activityName/schoolId/state/totalDays） -->
      <el-table-column prop="id" :label="t('活动ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="activityName" :label="t('活动名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="schoolId" :label="t('学校')" width="100" />
      <el-table-column prop="totalDays" :label="t('打卡天数')" width="100" />
      <el-table-column prop="rewardAmount" :label="t('奖励金额')" width="100">
        <template #default="{ row }">¥{{ Number(row.rewardAmount || 0).toFixed(2) }}</template>
      </el-table-column>
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button v-if="Number(row.state) === 1" size="small" type="warning" @click="handleEnd(row.id)">{{ t('结束') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无打卡活动')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clockInApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])

// BUG-4修复: ClockInActivity.state — 0未开始/1进行中/2已结束（原 0进行中/1已结束/2已取消 全部错位）
const stateText = (s: unknown) => {
  const n = Number(s)
  return ({ 0: t('未开始'), 1: t('进行中'), 2: t('已结束') } as Record<number, string>)[n] || t('未知')
}
const stateTagType = (s: unknown) => ({ 0: 'info', 1: 'success', 2: 'info' } as const)[Number(s)] || 'info'

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // BUG-4修复: 原先 signupList({kind:98}) 的数据源不存在（kind 无 98）；
    // 改用打卡活动专用接口。后端 /v1/clock-in/activity/list 仅支持 schoolId 筛选，
    // 返回 List<ClockInActivity>（服务端固定只返回 state=1 进行中），不是分页结构
    const res = await clockInApi.getList()
    if (currentSeq !== requestSeq) return
    if (Array.isArray(res)) {
      tableData.value = res as TableRecord[]
    } else {
      const record = res as TableRecord
      tableData.value = (record?.list || record?.records || []) as TableRecord[]
    }
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleEnd = async (activityId: string) => {
  try {
    await ElMessageBox.confirm(t('确定结束此打卡活动吗？'), t('提示'), { type: 'warning' })
    // BUG-4修复: 原 signupDelete 是删除活动而非结束；改用 PUT 更新 state=2(已结束)
    await clockInApi.update(activityId, { state: 2 })
    ElMessage.success(t('操作成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
</style>
