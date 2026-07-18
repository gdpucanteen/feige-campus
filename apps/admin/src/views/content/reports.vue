<template>
  <div>
    <div class="page-header">
      <h2>举报管理</h2>
      <el-space>
        <el-select
          v-model="filters.state"
          placeholder="全部状态"
          clearable
          style="width: 140px"
          @change="loadData"
        >
          <el-option
            label="待处理"
            :value="0"
          />
          <el-option
            label="已处理"
            :value="1"
          />
          <el-option
            label="已驳回"
            :value="2"
          />
        </el-select>
        <el-button
          :icon="Refresh"
          @click="loadData"
        >
          刷新
        </el-button>
      </el-space>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="informId"
        label="举报ID"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="contentId"
        label="被举报内容"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="userId"
        label="举报人"
        width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="informType"
        label="类型"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ informTypeText(row.informType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="informReason"
        label="举报理由"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="state"
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">
            {{ stateText(row.state) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        label="举报时间"
        width="180"
      />
      <el-table-column
        label="操作"
        width="180"
        fixed="right"
      >
        <template #default="{ row }">
          <template v-if="row.state === 0">
            <el-button
              size="small"
              type="success"
              @click="handleProcess(row, 1)"
            >
              通过
            </el-button>
            <el-button
              size="small"
              type="danger"
              @click="handleProcess(row, 2)"
            >
              驳回
            </el-button>
          </template>
          <span
            v-else
            style="color: #999"
          >已处理</span>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
      @size-change="loadData"
    />
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { informApi } from '@/api'
import type { TableRecord } from '@/api'

const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const filters = reactive({ state: undefined as number | undefined })

const stateTagType = (s: number) => ({ 0: 'warning', 1: 'success', 2: 'danger' } as const)[s] || 'info'
const stateText = (s: number) => ({ 0: '待处理', 1: '已通过', 2: '已驳回' }[s] || '未知')
const informTypeText = (t: number) => ({ 0: '垃圾广告', 1: '色情低俗', 2: '违法违规', 3: '人身攻击', 4: '其他' }[t] || '其他')

const loadData = async () => {
  loading.value = true
  try {
    const res = await informApi.page({ page: page.value, pageSize: pageSize.value, state: filters.state })
    tableData.value = res.list as TableRecord[]
    total.value = res.total
  } catch { ElMessage.error('加载失败') } finally { loading.value = false }
}

const handleProcess = async (row: TableRecord, state: number) => {
  await ElMessageBox.confirm(`确定要${state === 1 ? '通过' : '驳回'}此举报吗？`, '提示', { type: 'warning' })
  try {
    await informApi.handle(row.informId, state)
    ElMessage.success('处理成功')
    loadData()
  } catch { ElMessage.error('处理失败') }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
