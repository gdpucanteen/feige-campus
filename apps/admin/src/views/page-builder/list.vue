<template>
  <div>
    <div class="page-header">
      <h2>{{ t('页面装修') }}</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="goEditor()"
      >{{ t('新建页面') }}</el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="pageName"
        :label="t('页面名称')"
        min-width="150"
      />
      <el-table-column
        prop="pageKey"
        :label="t('页面标识')"
        width="150"
      />
      <el-table-column
        prop="pageType"
        :label="t('类型')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ typeText(row.pageType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="status"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? t('已发布') : t('草稿') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="updateTime"
        :label="t('更新时间')"
        width="180"
      />
      <el-table-column
        :label="t('操作')"
        width="340"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            :icon="Edit"
            @click="goEditor(row.id)"
          >{{ t('编辑') }}</el-button>
          <el-button
            v-if="row.status !== 1"
            size="small"
            type="success"
            @click="handlePublish(row)"
          >{{ t('发布') }}</el-button>
          <el-button
            size="small"
            type="warning"
            plain
            :icon="CopyDocument"
            @click="handleDuplicate(row)"
          >{{ t('复制') }}</el-button>
          <el-button
            size="small"
            type="danger"
            :icon="Delete"
            @click="handleDelete(row)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Edit, Delete, CopyDocument } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { pageBuilderApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
import { parsePageSchema } from '@feige/page-renderer-schema'

const { t } = useI18n()
const router = useRouter()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])

const typeText = (val: number) => ({ 0: t('首页'), 1: t('自定义页'), 2: t('活动页') }[val] || t('自定义'))

const loadData = async () => {
  loading.value = true
  try { tableData.value = (await pageBuilderApi.list()) as TableRecord[] } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

const goEditor = (id?: string) => router.push(id ? `/page-builder/editor/${id}` : '/page-builder/create')

const handlePublish = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要发布页面 "${escapeHtml(row.pageName)}" 吗？发布后小程序将立即生效。`, t('发布确认'), { type: 'warning' })
    const pageId = String(row.id ?? '')
    if (typeof pageBuilderApi.publishVersion === 'function') {
      await pageBuilderApi.publishVersion(pageId, {
        expectedVersion: typeof row.version === 'number' ? row.version : undefined,
        revisionId: row.draftVersionId ? String(row.draftVersionId) : undefined,
      })
    } else {
      await pageBuilderApi.publish(pageId)
    }
    ElMessage.success(t('发布成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('发布失败'))
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要删除页面 "${escapeHtml(row.pageName)}" 吗？`, t('删除确认'), { type: 'warning' })
    await pageBuilderApi.delete(String(row.id ?? ''))
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

/**
 * P1-6: 页面复制 — 读源页 detail 的 schema，走 saveDraft 创建新页。
 * 仅组合现有接口（draft + detail），无需新后端能力。
 */
const handleDuplicate = async (row: TableRecord) => {
  const sourceId = String(row.id ?? '')
  if (!sourceId) return
  try {
    const source = await pageBuilderApi.detail(sourceId) as TableRecord
    // schema 校验后再复制，避免把坏数据带进新页面
    const parsed = parsePageSchema(String(source.schema || '[]'))
    if (!parsed.ok) {
      ElMessage.error(t('源页面数据校验失败，无法复制'))
      return
    }
    const suffix = Date.now().toString(36).slice(-4)
    await pageBuilderApi.saveDraft({
      pageName: `${source.pageName || t('未命名页面')}${t('副本')}`,
      pageKey: `${source.pageKey || 'page'}_copy_${suffix}`,
      pageType: Number(source.pageType ?? 0),
      schema: JSON.stringify(parsed.schema),
    })
    ElMessage.success(t('页面已复制'))
    loadData()
  } catch {
    ElMessage.error(t('复制失败'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
</style>
