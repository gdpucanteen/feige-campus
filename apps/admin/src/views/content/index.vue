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
      :label="t('标记')"
      width="120"
    >
      <template #default="{ row }">
        <el-tag v-if="row.isTop" type="danger" size="small">{{ t('置顶') }}</el-tag>
        <el-tag v-if="row.isSpecial" type="warning" size="small" style="margin-left: 4px">{{ t('精华') }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="createTime"
      :label="t('发布时间')"
      width="180"
    />
    <el-table-column
      :label="t('操作')"
      width="360"
      fixed="right"
    >
      <template #default="{ row }">
        <el-button
          size="small"
          :type="row.isTop ? 'danger' : 'primary'"
          @click="handleToggleTop(row)"
        >{{ row.isTop ? t('取消置顶') : t('置顶') }}</el-button>
        <el-button
          size="small"
          :type="row.isSpecial ? 'warning' : 'success'"
          @click="handleToggleSpecial(row)"
        >{{ row.isSpecial ? t('取消加精') : t('加精') }}</el-button>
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
  isTop?: number
  isSpecial?: number
  createTime?: string
}

const crudRef = ref<{ refresh: () => void; reset: () => void; loadData: () => void }>()

const stateType = (s: number) => ({ 0: 'success', 1: 'warning', 2: 'danger', 3: 'info' } as const)[s] || 'info'
const stateText = (s: number) => ({ 0: t('正常'), 1: t('折叠'), 2: t('下架'), 3: t('待审') }[s] || t('未知'))

const fetchContents = async (params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<ContentItem>> => {
  const res = await adminApi.getContents(params)
  return { list: res?.list || [], total: res?.total || 0 }
}

const handleFold = async (row: TableRecord) => {
  try {
    const { value } = await ElMessageBox.prompt(t('请输入折叠原因'), t('折叠帖子'), { type: 'warning' })
    await adminApi.foldContent(row.contentId, value)
    ElMessage.success(t('已折叠'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

const handleState = async (row: TableRecord, state: number) => {
  try {
    await adminApi.updateContentState(row.contentId, state)
    ElMessage.success(t('操作成功'))
    crudRef.value?.refresh()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

// P1-6: 置顶/取消置顶 — row.isTop 是 number(0/1)，需正确转换为 boolean
const handleToggleTop = async (row: TableRecord) => {
  const isTop = Number(row.isTop) !== 1
  await adminApi.toggleTop(row.contentId, isTop)
  ElMessage.success(isTop ? t('已置顶') : t('已取消置顶'))
  crudRef.value?.refresh()
}

// P1-6: 加精/取消加精 — row.isSpecial 是 number(0/1)，需正确转换为 boolean
const handleToggleSpecial = async (row: TableRecord) => {
  const isSpecial = Number(row.isSpecial) !== 1
  await adminApi.toggleSpecial(row.contentId, isSpecial)
  ElMessage.success(isSpecial ? t('已加精') : t('已取消加精'))
  crudRef.value?.refresh()
}
</script>
