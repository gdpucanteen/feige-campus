<template>
  <CrudTable
    ref="crudRef"
    :title="t('帖子列表')"
    :search-placeholder="t('搜索帖子标题')"
    :fetch-fn="fetchContents"
  >
    <el-table-column
      prop="title"
      :label="t('标题')"
      min-width="200"
      show-overflow-tooltip
    />
    <el-table-column
      prop="nickName"
      :label="t('作者')"
      width="120"
    />
    <el-table-column
      prop="upNum"
      :label="t('点赞')"
      width="80"
      sortable
    />
    <el-table-column
      prop="commentNum"
      :label="t('评论')"
      width="80"
      sortable
    />
    <el-table-column
      prop="readNum"
      :label="t('阅读')"
      width="80"
      sortable
    />
    <el-table-column
      prop="contentState"
      :label="t('状态')"
      width="100"
    >
      <template #default="{ row }">
        <el-tag :type="stateType(row.contentState)">
          {{ stateText(row.contentState) }}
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
      width="240"
      fixed="right"
    >
      <template #default="{ row }">
        <el-button
          size="small"
          @click="handleFold(row)"
        >{{ t('折叠') }}</el-button>
        <el-button
          size="small"
          type="warning"
          @click="handleState(row, 2)"
        >{{ t('下架') }}</el-button>
        <el-button
          size="small"
          type="success"
          @click="handleState(row, 0)"
        >{{ t('恢复') }}</el-button>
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
interface ContentItem {
  contentId: string
  title: string
  nickName?: string
  upNum?: number
  commentNum?: number
  readNum?: number
  contentState?: number
  createTime?: string
}

const crudRef = ref<{ refresh: () => void; reset: () => void; loadData: () => void }>()

const stateType = (s: number) => ({ 0: 'success', 1: 'warning', 2: 'danger', 3: 'info' } as const)[s] || 'info'
const stateText = (s: number) => ({ 0: t('正常'), 1: t('折叠'), 2: t('下架'), 3: t('待审') }[s] || t('未知'))

const fetchContents = async (params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<ContentItem>> => {
  const res = await adminApi.getContents(params)
  return { list: res.list, total: res.total }
}

const handleFold = async (row: TableRecord) => {
  const { value } = await ElMessageBox.prompt(t('请输入折叠原因'), t('折叠帖子'), { type: 'warning' })
  await adminApi.foldContent(row.contentId, value)
  ElMessage.success(t('已折叠'))
  crudRef.value?.refresh()
}

const handleState = async (row: TableRecord, state: number) => {
  await adminApi.updateContentState(row.contentId, state)
  ElMessage.success(t('操作成功'))
  crudRef.value?.refresh()
}
</script>
