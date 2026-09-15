<template>
  <CrudTable
    ref="crudRef"
    :title="t('话题管理')"
    :search-placeholder="t('搜索话题名称')"
    :fetch-fn="fetchTopics"
  >
    <el-table-column prop="name" :label="t('话题名')" min-width="180">
      <template #default="{ row }">
        #{{ row.name }}
        <el-tag v-if="row.isOfficial === 1" type="warning" size="small" style="margin-left: 6px">{{ t('官方') }}</el-tag>
        <el-tag v-if="row.state === 1" type="danger" size="small" style="margin-left: 6px">{{ t('已停用') }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column prop="postCount" :label="t('帖子数')" width="110" sortable />
    <el-table-column prop="subscribeCount" :label="t('订阅数')" width="110" sortable />
    <el-table-column prop="createTime" :label="t('创建时间')" width="180" />
    <el-table-column :label="t('操作')" width="260" fixed="right">
      <template #default="{ row }">
        <el-button
          size="small"
          :type="row.isOfficial === 1 ? 'warning' : 'success'"
          @click="handleOfficial(row)"
        >{{ row.isOfficial === 1 ? t('取消官方') : t('设为官方') }}</el-button>
        <el-button
          size="small"
          :type="row.state === 1 ? 'info' : 'danger'"
          plain
          @click="handleState(row)"
        >{{ row.state === 1 ? t('启用') : t('停用') }}</el-button>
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
const crudRef = ref<{ refresh: () => void }>()

const fetchTopics = async (params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<Record<string, unknown>>> => {
  const res = await adminApi.getTopics(params)
  return { list: res?.list || [], total: res?.total || 0 }
}

// P2: 官方标记 — 运营手工策展话题（迎新/毕业季等）
const handleOfficial = async (row: TableRecord) => {
  const official = row.isOfficial !== 1
  try {
    await adminApi.setTopicOfficial(String(row.id), official)
    ElMessage.success(official ? t('已设为官方话题') : t('已取消官方'))
    crudRef.value?.refresh()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const handleState = async (row: TableRecord) => {
  const disable = row.state !== 1
  try {
    if (disable) {
      await ElMessageBox.confirm(t('停用后话题将不在前端露出，确定停用吗？'), t('停用话题'), { type: 'warning' })
    }
    await adminApi.setTopicState(String(row.id), disable ? 1 : 0)
    ElMessage.success(disable ? t('已停用') : t('已启用'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}
</script>
