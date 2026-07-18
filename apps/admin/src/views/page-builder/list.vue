<template>
  <div>
    <div class="page-header">
      <h2>PC端装修</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="goEditor()"
      >
        新建页面
      </el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="pageName"
        label="页面名称"
        min-width="150"
      />
      <el-table-column
        prop="pageKey"
        label="页面标识"
        width="150"
      />
      <el-table-column
        prop="pageType"
        label="类型"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ typeText(row.pageType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="status"
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? '已发布' : '草稿' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="updateTime"
        label="更新时间"
        width="180"
      />
      <el-table-column
        label="操作"
        width="280"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            :icon="Edit"
            @click="goEditor(row.id)"
          >
            编辑
          </el-button>
          <el-button
            v-if="row.status !== 1"
            size="small"
            type="success"
            @click="handlePublish(row)"
          >
            发布
          </el-button>
          <el-button
            size="small"
            type="danger"
            :icon="Delete"
            @click="handleDelete(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Edit, Delete } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { pageBuilderApi } from '@/api'
import type { TableRecord } from '@/api'

const router = useRouter()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])

const typeText = (t: number) => ({ 0: '首页', 1: '自定义页', 2: '活动页' }[t] || '自定义')

const loadData = async () => {
  loading.value = true
  try { tableData.value = (await pageBuilderApi.list()) as TableRecord[] } catch { ElMessage.error('加载失败') } finally { loading.value = false }
}

const goEditor = (id?: string) => router.push(id ? `/page-builder/editor/${id}` : '/page-builder/create')

const handlePublish = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要发布页面 "${row.pageName}" 吗？发布后小程序将立即生效。`, '发布确认', { type: 'warning' })
    await pageBuilderApi.publish(row.id)
    ElMessage.success('发布成功')
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('发布失败')
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要删除页面 "${row.pageName}" 吗？`, '删除确认', { type: 'warning' })
    await pageBuilderApi.delete(row.id)
    ElMessage.success('删除成功')
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('删除失败')
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
