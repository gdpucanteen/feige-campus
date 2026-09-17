<template>
  <div>
    <div class="page-header">
      <h2>{{ t('悬赏管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- BUG-8修复: 对齐 Reward 实体字段（id/rewardState），原 rewardId/state 恒空 -->
      <el-table-column prop="id" :label="t('悬赏ID')" width="120" show-overflow-tooltip />
      <el-table-column prop="contentId" :label="t('关联帖子')" width="120" show-overflow-tooltip />
      <el-table-column prop="userId" :label="t('发布者')" width="140" show-overflow-tooltip />
      <el-table-column prop="answerId" :label="t('回答者')" width="140" show-overflow-tooltip />
      <el-table-column prop="rewardState" :label="t('状态')" width="100">
        <template #default="{ row }"><el-tag :type="stateTagType(row.rewardState)">{{ stateText(row.rewardState) }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="endTime" :label="t('结束时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" />
      <el-table-column :label="t('操作')" width="180" fixed="right">
        <template #default="{ row }">
          <el-button v-if="Number(row.rewardState) === 0" size="small" type="success" @click="handleAudit(row.id || row.rewardId)">{{ t('审核通过') }}</el-button>
          <!-- 结赏: 管理端专用接口 PUT /v1/admin/reward/{id}/settle（仅已领取1可结赏） -->
          <el-button v-if="Number(row.rewardState) === 1" size="small" type="warning" @click="handleSettle(row.id || row.rewardId)">{{ t('结赏') }}</el-button>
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

// BUG-8修复: 对齐后端悬赏状态 — 0=进行中(ACTIVE)/1=已领取/2=已完成/3=已取消
// （AdminRewardController STATE_ACTIVE=0/STATE_CANCELLED=3，RewardServiceImpl finish 1→2）
const stateText = (s: unknown) => {
  const n = Number(s)
  return ({ 0: t('进行中'), 1: t('已领取'), 2: t('已完成'), 3: t('已取消') } as Record<number, string>)[n] || t('未知')
}
const stateTagType = (s: unknown) => ({ 0: 'success', 1: 'warning', 2: 'info', 3: 'danger' } as const)[Number(s)] || 'info'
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
    const res = await rewardApi.adminList({ page: page.value, pageSize: pageSize.value })
    if (currentSeq !== requestSeq) return
    const data = res as unknown as { list?: TableRecord[]; total?: number } | null
    tableData.value = Array.isArray(data?.list) ? data.list : []
    total.value = typeof data?.total === 'number' ? data.total : tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// BUG-8修复: 原"完成"调用用户端 finish 接口（校验悬赏发布者本人），管理员恒 403。
// 管理端可用操作为审核: PUT /v1/admin/reward/{id}/audit?approved=true（仅记录审核，不改状态）。
const handleAudit = async (rewardId: string) => {
  try {
    await ElMessageBox.confirm(t('确定通过此悬赏的审核吗？'), t('提示'), { type: 'success' })
    await rewardApi.adminAudit(rewardId, true)
    ElMessage.success(t('审核通过'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// 管理端结赏: PUT /v1/admin/reward/{id}/settle（状态流转与正常结赏一致: 1→2 记录endTime，幂等）。
// 仅已领取(1)的悬赏可结赏，非法流转由后端状态机校验并返回错误信息。
const handleSettle = async (rewardId: string) => {
  try {
    await ElMessageBox.confirm(t('确定为此悬赏结赏吗？'), t('提示'), { type: 'warning' })
    await rewardApi.adminSettle(rewardId)
    ElMessage.success(t('已结赏'))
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
