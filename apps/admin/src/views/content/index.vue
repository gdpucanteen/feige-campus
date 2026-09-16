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
      :label="t('作者')"
      width="120"
    >
      <!-- BUG-27修复: Content 实体无 nickName，回退显示 userId -->
      <template #default="{ row }">{{ row.nickName || row.userId || '-' }}</template>
    </el-table-column>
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
      width="480"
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
          type="primary"
          plain
          @click="handleAddHotPost(row)"
        >{{ t('热帖') }}</el-button>
        <el-button
          v-if="Number(row.contentState) !== 3"
          size="small"
          type="warning"
          @click="handleState(row, 3)"
        >{{ t('下架') }}</el-button>
        <el-button
          v-else
          size="small"
          type="success"
          @click="handleState(row, 0)"
        >{{ t('恢复') }}</el-button>
        <el-button
          size="small"
          type="danger"
          plain
          @click="handleDelete(row)"
        >{{ t('删除') }}</el-button>
      </template>
    </el-table-column>
  </CrudTable>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi, contentApi } from '@/api'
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

// 状态码对齐后端 ContentState 枚举: 0正常/1折叠/2待审核/3已下架
const stateType = (s: number) => ({ 0: 'success', 1: 'warning', 2: 'warning', 3: 'danger' } as const)[s] || 'info'
const stateText = (s: number) => ({ 0: t('正常'), 1: t('折叠'), 2: t('待审核'), 3: t('已下架') }[s] || t('未知'))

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

// P0-9: 加入热帖库（运营干预热榜），权重越高越优先推荐
const handleAddHotPost = async (row: TableRecord) => {
  try {
    const { value } = await ElMessageBox.prompt(t('请输入热帖权重（0-1000，越大越优先）'), t('加入热帖库'), {
      type: 'success',
      inputValue: '1',
      inputPattern: /^\d+$/,
      inputErrorMessage: t('请输入数字'),
    })
    await adminApi.addHotPost(row.contentId, Number(value) || 1)
    ElMessage.success(t('已加入热帖库'))
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// P2: 删除帖子（走 /v1/admin 前缀，不可逆需确认）
const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(
      t('确定删除帖子「{title}」吗？删除后不可恢复。', { title: String(row.title ?? row.contentId) }),
      t('删除帖子'),
      { type: 'error', confirmButtonText: t('删除'), confirmButtonClass: 'el-button--danger' },
    )
    await contentApi.delete(String(row.contentId))
    ElMessage.success(t('已删除'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// P1-6: 置顶/取消置顶 — row.isTop 是 number(0/1)，需正确转换为 boolean
// BUG-20修复: 补 try/catch，失败时提示而非静默
const handleToggleTop = async (row: TableRecord) => {
  try {
    const isTop = Number(row.isTop) !== 1
    await adminApi.toggleTop(row.contentId, isTop)
    ElMessage.success(isTop ? t('已置顶') : t('已取消置顶'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// P1-6: 加精/取消加精 — row.isSpecial 是 number(0/1)，需正确转换为 boolean
// BUG-20修复: 补 try/catch，失败时提示而非静默
const handleToggleSpecial = async (row: TableRecord) => {
  try {
    const isSpecial = Number(row.isSpecial) !== 1
    await adminApi.toggleSpecial(row.contentId, isSpecial)
    ElMessage.success(isSpecial ? t('已加精') : t('已取消加精'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}
</script>
