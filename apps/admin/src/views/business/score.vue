<template>
  <div>
    <div class="page-header">
      <h2>{{ t('积分管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="nickName" :label="t('昵称')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="changeType" :label="t('变动类型')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.changeType >= 0 ? 'success' : 'danger'">
            {{ row.changeType >= 0 ? t('增加') : t('消耗') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="score" :label="t('积分变动')" width="100" />
      <el-table-column prop="balance" :label="t('当前积分')" width="100" />
      <el-table-column prop="description" :label="t('描述')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('时间')" width="180" show-overflow-tooltip />
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadData"
    />
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无积分记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { scoreApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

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
    const res = await scoreApi.records({ page: page.value, pageSize: pageSize.value }) as TableRecord
    tableData.value = (res as TableRecord)?.list || []
    total.value = (res as TableRecord)?.total || tableData.value.length
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
