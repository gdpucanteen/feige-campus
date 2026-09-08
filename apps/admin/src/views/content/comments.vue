<template>
  <CrudTable
    ref="crudRef"
    :title="t('评论管理')"
    :search-placeholder="t('搜索评论内容')"
    :fetch-fn="fetchComments"
  >
    <el-table-column
      prop="commentText"
      :label="t('评论内容')"
      min-width="300"
      show-overflow-tooltip
    />
    <el-table-column
      prop="userId"
      :label="t('用户ID')"
      width="120"
    />
    <el-table-column
      prop="contentId"
      :label="t('帖子ID')"
      width="120"
      show-overflow-tooltip
    />
    <el-table-column
      prop="upNum"
      :label="t('点赞')"
      width="80"
      sortable
    />
    <el-table-column
      prop="childrenNum"
      :label="t('回复数')"
      width="80"
      sortable
    />
    <el-table-column
      prop="commentState"
      :label="t('状态')"
      width="100"
    >
      <template #default="{ row }">
        <el-tag :type="stateType(row.commentState)">
          {{ stateText(row.commentState) }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="createTime"
      :label="t('发布时间')"
      width="180"
    />
    <el-table-column
      :label="t('操作')"
      width="200"
      fixed="right"
    >
      <template #default="{ row }">
        <el-button
          v-if="row.commentState !== 3"
          size="small"
          type="warning"
          @click="handleUpdateState(row, 3)"
        >{{ t('下架') }}</el-button>
        <el-button
          v-else
          size="small"
          type="success"
          @click="handleUpdateState(row, 0)"
        >{{ t('恢复') }}</el-button>
        <el-button
          size="small"
          type="danger"
          @click="handleDelete(row)"
        >{{ t('删除') }}</el-button>
      </template>
    </el-table-column>
  </CrudTable>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import CrudTable, { type PageResult } from '@/components/CrudTable.vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

interface CommentItem {
  commentId: string
  commentText: string
  userId: string
  contentId: string
  upNum: number
  childrenNum: number
  commentState: number
  createTime: string
}

const crudRef = ref<{ refresh: () => void; reset: () => void; loadData: () => void }>()

const stateType = (s: number) => ({ 0: 'success', 3: 'danger' } as const)[s] || 'info'
const stateText = (s: number) => ({ 0: t('正常'), 3: t('已下架') }[s] || t('未知'))

const fetchComments = async (params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<CommentItem>> => {
  const res = await adminApi.getComments({ ...params, keyword: params.keyword }) as unknown as { list: CommentItem[]; total: number }
  return { list: res?.list || [], total: res?.total || 0 }
}

// BUG-19修复: 补齐错误处理 — 接口失败时提示"操作失败"，不再静默产生 unhandledrejection
const handleUpdateState = async (row: TableRecord, state: number) => {
  try {
    await adminApi.updateCommentState(row.commentId, state)
    ElMessage.success(t('操作成功'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确认删除该评论？此操作不可撤销。'), t('删除评论'), { type: 'warning' })
    await adminApi.deleteComment(row.commentId)
    ElMessage.success(t('已删除'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('删除失败'))
  }
}
</script>
