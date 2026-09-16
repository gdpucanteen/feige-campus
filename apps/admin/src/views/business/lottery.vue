<template>
  <div>
    <div class="page-header">
      <h2>{{ t('抽奖管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="lotteryId" :label="t('抽奖ID')" width="120" show-overflow-tooltip />
      <el-table-column prop="title" :label="t('活动标题')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="contentId" :label="t('关联帖子')" width="120" show-overflow-tooltip />
      <el-table-column prop="currentParticipants" :label="t('参与人数')" width="100" />
      <el-table-column prop="totalWinnerCount" :label="t('中奖人数')" width="100" />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }"><el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag></template>
      </el-table-column>
      <el-table-column :label="t('操作')" width="200" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.state === 0" size="small" type="success" @click="handleDraw(row.lotteryId)">{{ t('开奖') }}</el-button>
          <el-button size="small" @click="handleViewPrizes(row.lotteryId)">{{ t('查看奖项') }}</el-button>
          <el-button v-if="row.state === 0" size="small" type="danger" @click="handleCancel(row.lotteryId)">{{ t('取消') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无抽奖活动')" />
    <el-dialog v-model="prizeDialog" :title="t('奖项列表')" width="560px">
      <el-table :data="pagedPrizeList" border>
        <!-- BUG-26修复: GET /v1/lottery/prizes 返回 LotteryPrize 实体，
             无 winnerName/winTime 字段，改为奖项维度展示 -->
        <el-table-column prop="prizeName" :label="t('奖项')" width="140" />
        <el-table-column prop="prizeLevel" :label="t('奖项等级')" width="100" />
        <el-table-column prop="currentWinnerCount" :label="t('已中奖人数')" width="110" />
        <el-table-column prop="winnerCount" :label="t('中奖名额')" width="100" />
      </el-table>
      <el-pagination
        v-if="prizeTotal > prizePageSize"
        v-model:current-page="prizePage"
        :page-size="prizePageSize"
        :total="prizeTotal"
        layout="prev, pager, next"
        style="margin-top: 12px; justify-content: flex-end"
      />
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { lotteryApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const prizeDialog = ref(false)
const prizeList = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const prizePage = ref(1)
const prizePageSize = 10
const prizeTotal = computed(() => prizeList.value.length)
const pagedPrizeList = computed(() => {
  const start = (prizePage.value - 1) * prizePageSize
  return prizeList.value.slice(start, start + prizePageSize)
})

const stateText = (s: number) => ({ 0: t('进行中'), 1: t('已开奖'), 2: t('已取消') }[s] || t('未知'))
const stateTagType = (s: number) => ({ 0: 'success', 1: 'warning', 2: 'danger' } as const)[s] || 'info'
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
    const res = await lotteryApi.adminList({ page: page.value, pageSize: pageSize.value })
    if (currentSeq !== requestSeq) return
    const result = res as unknown as { list?: TableRecord[]; total?: number }
    tableData.value = result?.list || []
    total.value = result?.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleDraw = async (lotteryId: string) => {
  try {
    await ElMessageBox.confirm(t('确定要手动开奖吗？此操作不可撤销。'), t('开奖确认'), { type: 'warning' })
    await lotteryApi.adminDraw(lotteryId)
    ElMessage.success(t('开奖成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('开奖失败'))
  }
}

const handleViewPrizes = async (lotteryId: string) => {
  try {
    const res = await lotteryApi.prizes(lotteryId)
    prizeList.value = Array.isArray(res) ? res as TableRecord[] : []
    prizePage.value = 1
    prizeDialog.value = true
  } catch {
    ElMessage.error(t('加载奖项失败'))
  }
}

const handleCancel = async (lotteryId: string) => {
  try {
    await ElMessageBox.confirm(t('确定取消此抽奖活动吗？'), t('提示'), { type: 'warning' })
    await lotteryApi.adminCancel(lotteryId)
    ElMessage.success(t('已取消'))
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
