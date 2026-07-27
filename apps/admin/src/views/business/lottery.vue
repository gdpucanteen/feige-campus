<template>
  <div>
    <div class="page-header">
      <h2>{{ t('抽奖管理') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="lotteryId"
        :label="t('抽奖ID')"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="title"
        :label="t('活动标题')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="contentId"
        :label="t('关联帖子')"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="participantCount"
        :label="t('参与人数')"
        width="100"
      />
      <el-table-column
        prop="winnerCount"
        :label="t('中奖人数')"
        width="100"
      />
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">
            {{ stateText(row.state) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        :label="t('操作')"
        width="200"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-if="row.state === 0"
            size="small"
            type="success"
            @click="handleDraw(row.lotteryId)"
          >{{ t('开奖') }}</el-button>
          <el-button
            size="small"
            @click="handleViewPrizes(row.lotteryId)"
          >{{ t('查看奖项') }}</el-button>
          <el-button
            v-if="row.state === 0"
            size="small"
            type="danger"
            @click="handleCancel(row.lotteryId)"
          >{{ t('取消') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <!-- A10修复: 分页 -->
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="loadData"
      @current-change="loadData"
    />
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无抽奖活动')"
    />

    <el-dialog
      v-model="prizeDialog"
      :title="t('中奖名单')"
      width="560px"
    >
      <el-table
        :data="prizeList"
        border
      >
        <el-table-column
          prop="prizeName"
          :label="t('奖项')"
          width="120"
        />
        <el-table-column
          prop="winnerName"
          :label="t('中奖者')"
          min-width="120"
        />
        <el-table-column
          prop="winTime"
          :label="t('中奖时间')"
          width="180"
        />
      </el-table>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { lotteryApi, contentApi } from '@/api'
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

const stateText = (s: number) => ({ 0: t('进行中'), 1: t('已开奖'), 2: t('已取消') }[s] || t('未知'))
const stateTagType = (s: number) => ({ 0: 'success', 1: 'warning', 2: 'danger' } as const)[s] || 'info'

// A10修复: 通过内容接口搜索含抽奖标识的帖子，然后批量查询抽奖详情
const loadData = async () => {
  loading.value = true
  try {
    // 搜索包含"抽奖"关键词的帖子
    const res = await contentApi.search({ keyword: t('抽奖'), page: page.value, pageSize: pageSize.value })
    const contents = (res as TableRecord)?.list || []

    // 批量查询每个帖子的关联抽奖活动
    const lotteryItems: TableRecord[] = []
    for (const content of contents) {
      try {
        const lottery = await lotteryApi.detailByContent(content.contentId || content.id) as TableRecord
        if (lottery && lottery.lotteryId) {
          lotteryItems.push({
            lotteryId: lottery.lotteryId,
            title: content.title || lottery.title || t('未命名'),
            contentId: content.contentId || content.id,
            participantCount: lottery.participantCount || 0,
            winnerCount: lottery.winnerCount || 0,
            state: lottery.state ?? 0,
          })
        }
      } catch {
        // 该帖子无关联抽奖，跳过
      }
    }

    tableData.value = lotteryItems
    total.value = (res as TableRecord)?.total || lotteryItems.length
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

const handleDraw = async (lotteryId: string) => {
  try {
    await ElMessageBox.confirm(t('确定要手动开奖吗？此操作不可撤销。'), t('开奖确认'), { type: 'warning' })
    await lotteryApi.draw(lotteryId)
    ElMessage.success(t('开奖成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('开奖失败'))
  }
}

const handleViewPrizes = async (lotteryId: string) => {
  try {
    const res = await lotteryApi.prizes(lotteryId)
    prizeList.value = res as TableRecord[] || []
    prizeDialog.value = true
  } catch { ElMessage.error(t('加载奖项失败')) }
}

const handleCancel = async (lotteryId: string) => {
  try {
    await ElMessageBox.confirm(t('确定取消此抽奖活动吗？'), t('提示'), { type: 'warning' })
    await lotteryApi.cancel(lotteryId)
    ElMessage.success(t('已取消'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
