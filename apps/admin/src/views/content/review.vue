<template>
  <div>
    <div class="page-header">
      <h2>{{ t('内容审核') }}</h2>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="title"
        :label="t('标题')"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="nickName"
        :label="t('发布者')"
        width="120"
      />
      <el-table-column
        prop="informNum"
        :label="t('举报次数')"
        width="100"
        sortable
      />
      <el-table-column
        prop="contentState"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.contentState === 3 ? 'warning' : 'info'">
            {{ row.contentState === 3 ? t('待审') : t('已审') }}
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
            size="small"
            type="success"
            @click="handleApprove(row)"
          >{{ t('通过') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleReject(row)"
          >{{ t('驳回') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无待审核内容')"
    />
    <!-- A9修复: 添加分页 -->
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[20, 50, 100]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadData"
    />
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await adminApi.getContents({ page: page.value, pageSize: pageSize.value, state: 3 })
    tableData.value = res?.list || []
    total.value = res?.total || 0
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}
// A9修复: 添加确认框防止误操作
const handleApprove = async (row: TableRecord) => {
  try {
    // ADMIN-REVIEW-01修复: 确认框文案走 i18n 而非模板字符串拼接
    await ElMessageBox.confirm(t('确定通过帖子「{title}」的审核吗？', { title: escapeHtml(String(row.title ?? '')) }), t('审核确认'), { type: 'success' })
    await adminApi.updateContentState(row.contentId, 0)
    ElMessage.success(t('已通过'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}
// A9修复: 添加确认框防止误操作
const handleReject = async (row: TableRecord) => {
  try {
    // ADMIN-REVIEW-01修复: 确认框文案走 i18n 而非模板字符串拼接
    await ElMessageBox.confirm(t('确定驳回帖子「{title}」的审核吗？', { title: escapeHtml(String(row.title ?? '')) }), t('审核确认'), { type: 'warning' })
    await adminApi.updateContentState(row.contentId, 2)
    ElMessage.success(t('已驳回'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}
onMounted(loadData)
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
