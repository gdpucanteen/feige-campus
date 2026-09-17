<template>
  <div>
    <div class="page-header">
      <h2>{{ t('热帖库管理') }}</h2>
      <span class="page-header__hint">{{ t('热帖库中的帖子会被随机推荐给本校用户（去重推送）') }}</span>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="title" :label="t('标题')" min-width="220" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.title || t('(帖子已删除)') }}
        </template>
      </el-table-column>
      <el-table-column prop="contentId" :label="t('帖子ID')" width="200" show-overflow-tooltip />
      <el-table-column prop="weight" :label="t('权重')" width="90" sortable />
      <el-table-column prop="upNum" :label="t('点赞')" width="90" sortable />
      <el-table-column prop="createTime" :label="t('加入时间')" width="180" />
      <el-table-column :label="t('操作')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="danger" @click="handleRemove(row)">{{ t('移出热帖库') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && tableData.length === 0" :description="t('热帖库为空，可在帖子列表中将优质帖加入热帖库')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<Record<string, unknown>[]>([])

const loadData = async () => {
  loading.value = true
  try {
    const res = await adminApi.getHotPostLibrary()
    tableData.value = res || []
  } catch {
    ElMessage.error(t('加载失败'))
  } finally {
    loading.value = false
  }
}

const handleRemove = async (row: Record<string, unknown>) => {
  try {
    await ElMessageBox.confirm(t('确定将该帖子移出热帖库吗？'), t('操作确认'), { type: 'warning' })
    await adminApi.setHotPostActive(String(row.id), false)
    ElMessage.success(t('已移出'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { margin-bottom: 16px; display: flex; align-items: baseline; gap: 12px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
.page-header__hint { font-size: 12px; color: #999; }
</style>
