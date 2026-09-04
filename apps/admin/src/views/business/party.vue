<template>
  <div>
    <div class="page-header">
      <h2>{{ t('组局管理') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <!-- FE-PARTY-03修复: 添加搜索框 + 状态筛选，管理员可按标题或状态过滤组局列表 -->
    <div class="filter-bar" style="margin-bottom: 16px; display: flex; gap: 12px;">
      <el-input
        v-model="keyword"
        :placeholder="t('搜索活动标题')"
        style="width: 240px"
        clearable
        @clear="handleFilter"
        @keyup.enter="handleFilter"
      >
        <template #append>
          <el-button :icon="Search" @click="handleFilter" />
        </template>
      </el-input>
      <el-select
        v-model="filterState"
        :placeholder="t('状态')"
        clearable
        style="width: 120px"
        @change="handleFilter"
      >
        <el-option :label="t('全部')" :value="-1" />
        <el-option :label="t('进行中')" :value="0" />
        <el-option :label="t('已结束')" :value="1" />
        <el-option :label="t('已取消')" :value="2" />
      </el-select>
    </div>
    <el-table
      v-loading="loading"
      :data="filteredData"
      stripe
      border
    >
      <el-table-column
        prop="title"
        :label="t('活动标题')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="ownerName"
        :label="t('发起人')"
        width="120"
      />
      <el-table-column
        prop="joinCount"
        :label="t('参与人数')"
        width="100"
      />
      <el-table-column
        prop="maxCount"
        :label="t('上限')"
        width="80"
      />
      <el-table-column
        prop="startTime"
        :label="t('开始时间')"
        width="180"
      />
      <el-table-column
        prop="location"
        :label="t('地点')"
        min-width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">
            {{ stateText(row.state) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        :label="t('操作')"
        width="120"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="danger"
            @click="handleCancel(row.id)"
          >{{ t('关闭') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div style="margin-top: 16px; text-align: right">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        @current-change="loadData"
      />
    </div>
  </div>
</template>
<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { partyApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
// FE-PARTY-03修复: 搜索关键词和状态筛选
const keyword = ref('')
const filterState = ref(-1)

const stateText = (s: number) => ({ 0: t('进行中'), 1: t('已结束'), 2: t('已取消') }[s] || t('未知'))
const stateTagType = (s: number) => ({ 0: 'success', 1: 'info', 2: 'danger' } as const)[s] || 'info'

// FE-PARTY-03修复: 前端过滤搜索关键词和状态
const filteredData = computed(() => {
  let result = tableData.value
  if (keyword.value.trim()) {
    const kw = keyword.value.trim().toLowerCase()
    result = result.filter((r: TableRecord) => {
      const title = String(r.title || '').toLowerCase()
      return title.includes(kw)
    })
  }
  if (filterState.value >= 0) {
    result = result.filter((r: TableRecord) => Number(r.state) === filterState.value)
  }
  return result
})

// FE-PARTY-03修复: 筛选变化时重置到第一页
const handleFilter = () => {
  page.value = 1
  loadData()
}

const loadData = async () => {
  loading.value = true
  try {
    const res: TableRecord = await partyApi.list({ page: page.value, pageSize: pageSize.value })
    tableData.value = res.list || []
    total.value = res.total || 0
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

const handleCancel = async (id: string) => {
  try {
    await ElMessageBox.confirm(t('确定关闭此组局吗？'), t('提示'), { type: 'warning' })
    await partyApi.updateStatus(id, 1)
    ElMessage.success(t('已关闭'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
