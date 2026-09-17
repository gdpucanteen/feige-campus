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
        :label="t('发布者')"
        width="120"
      >
        <!-- BUG-27修复: Content 实体无 nickName，回退显示 userId -->
        <template #default="{ row }">{{ row.nickName || row.userId || '-' }}</template>
      </el-table-column>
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
        <template #default>
          <el-tag type="warning">{{ t('待审核') }}</el-tag>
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

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // 状态码对齐 ContentState 枚举: 2=待审核
    const res = await adminApi.getContents({ page: page.value, pageSize: pageSize.value, state: 2 })
    if (currentSeq !== requestSeq) return
    tableData.value = res?.list || []
    total.value = res?.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}
// A9修复: 添加确认框防止误操作
const handleApprove = async (row: TableRecord) => {
  try {
    // BUG-23修复: 原以整句中文为键，语言包无此键导致占位符按字面显示；
    // 改用语言包已有键 content.reviewPassConfirm（含 {title} 插值）
    await ElMessageBox.confirm(t('content.reviewPassConfirm', { title: escapeHtml(String(row.title ?? '')) }), t('审核确认'), { type: 'success' })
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
    // BUG-23修复: 同上，改用 content.reviewRejectConfirm
    await ElMessageBox.confirm(t('content.reviewRejectConfirm', { title: escapeHtml(String(row.title ?? '')) }), t('审核确认'), { type: 'warning' })
    // 驳回=已下架（ContentState.TAKEN_DOWN=3），不可再留在待审核列表
    await adminApi.updateContentState(row.contentId, 3)
    ElMessage.success(t('已驳回'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}
onMounted(loadData)
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
