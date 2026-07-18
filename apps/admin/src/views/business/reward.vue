<template>
  <div>
    <div class="page-header">
      <h2>悬赏管理</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >
        刷新
      </el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="rewardId"
        label="悬赏ID"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="contentId"
        label="关联帖子"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="amount"
        label="悬赏金额"
        width="120"
      >
        <template #default="{ row }">
          <span style="color:#ff4d4f;font-weight:bold">¥{{ row.amount || 0 }}</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="publisherName"
        label="发布者"
        width="120"
      />
      <el-table-column
        prop="answerName"
        label="回答者"
        width="120"
      />
      <el-table-column
        prop="state"
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">
            {{ stateText(row.state) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        label="创建时间"
        width="180"
      />
      <el-table-column
        label="操作"
        width="120"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-if="row.state === 0"
            size="small"
            type="success"
            @click="handleFinish(row.rewardId)"
          >
            完成
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <!-- A11修复: 添加分页 -->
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
      description="暂无悬赏记录"
    />
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { rewardApi, contentApi } from '@/api'
import type { TableRecord } from '@/api'

const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

const stateText = (s: number) => ({ 0: '进行中', 1: '已完成', 2: '已取消' }[s] || '未知')
const stateTagType = (s: number) => ({ 0: 'success', 1: 'info', 2: 'danger' } as const)[s] || 'info'

// A11修复: 通过内容搜索含"悬赏"关键词的帖子，再批量查询悬赏详情
const loadData = async () => {
  loading.value = true
  try {
    const res = await contentApi.search({ keyword: '悬赏', page: page.value, pageSize: pageSize.value })
    const contents = (res as TableRecord)?.list || []

    const rewardItems: TableRecord[] = []
    for (const content of contents) {
      try {
        const reward = await rewardApi.getByContent(content.contentId || content.id) as TableRecord
        if (reward && reward.rewardId) {
          rewardItems.push({
            rewardId: reward.rewardId,
            contentId: content.contentId || content.id,
            amount: reward.amount || 0,
            publisherName: content.nickName || reward.publisherName || '未知',
            answerName: reward.answerName || '-',
            state: reward.state ?? 0,
            createTime: content.createTime,
          })
        }
      } catch {
        // 该帖子无关联悬赏，跳过
      }
    }

    tableData.value = rewardItems
    total.value = (res as TableRecord)?.total || rewardItems.length
  } catch {
    ElMessage.error('加载失败')
    tableData.value = []
  } finally {
    loading.value = false
  }
}

const handleFinish = async (rewardId: string) => {
  try {
    await ElMessageBox.confirm('确定完成此悬赏吗？', '提示', { type: 'warning' })
    await rewardApi.finish(rewardId)
    ElMessage.success('已完成')
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('操作失败')
  }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
