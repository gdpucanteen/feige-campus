<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { informApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const filters = reactive({
  state: undefined as number | undefined,
  keyword: '',
})

// ADMIN-REPORTS-01修复: 类型安全改进，使用 unknown 参数 + Number() 转换
const stateTagType = (state: unknown): 'success' | 'warning' | 'info' | 'danger' => {
  const s = Number(state)
  const map: Record<number, 'success' | 'warning' | 'info' | 'danger'> = { 0: 'warning', 1: 'success', 2: 'danger' }
  return map[s] ?? 'info'
}
const stateText = (state: unknown): string => {
  const s = Number(state)
  const map: Record<number, string> = { 0: t('待处理'), 1: t('已处理'), 2: t('已驳回') }
  return map[s] ?? t('未知')
}
const informTypeText = (type: unknown): string => {
  const val = Number(type)
  const map: Record<number, string> = { 0: t('垃圾广告'), 1: t('色情低俗'), 2: t('违法违规'), 3: t('人身攻击'), 4: t('其他') }
  return map[val] ?? t('其他')
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await informApi.page({ page: page.value, pageSize: pageSize.value, state: filters.state })
    if (currentSeq !== requestSeq) return
    tableData.value = (res?.list || []) as TableRecord[]
    total.value = res?.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// ADMIN-REPORTS-01修复: 确认框使用完整的 i18n 句子
const handleProcess = (row: TableRecord, state: number) => {
  const action = state === 1 ? t('admin.reportActionApprove') : t('admin.reportActionReject')
  // BUG-23修复: 原键"确定要{action}此举报吗？"不存在于语言包，占位符按字面显示；
  // 改用 admin.reportHandleConfirm（已补入语言包，含 {action} 插值）
  ElMessageBox.confirm(t('admin.reportHandleConfirm', { action }), t('提示'), { type: 'warning' })
    .then(async () => {
      try {
        await informApi.handle(row.informId, state)
        ElMessage.success(t('处理成功'))
        loadData()
      } catch { ElMessage.error(t('处理失败')) }
    })
    .catch(() => { /* 用户取消 */ })
}

onMounted(loadData)
</script>
<template>
  <div>
    <div class="page-header">
      <h2>{{ t('举报管理') }}</h2>
      <el-space>
        <el-select
          v-model="filters.state"
          :placeholder="t('全部状态')"
          clearable
          style="width: 140px"
          @change="handleFilter"
        >
          <el-option
            :label="t('待处理')"
            :value="0"
          />
          <el-option
            :label="t('已处理')"
            :value="1"
          />
          <el-option
            :label="t('已驳回')"
            :value="2"
          />
        </el-select>
        <el-button
          :icon="Refresh"
          @click="loadData"
        >{{ t('刷新') }}</el-button>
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
        :label="t('举报ID')"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="contentId"
        :label="t('被举报内容')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="userId"
        :label="t('举报人')"
        width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="informType"
        :label="t('类型')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ informTypeText(row.informType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="informReason"
        :label="t('举报理由')"
        min-width="200"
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
        prop="createTime"
        :label="t('举报时间')"
        width="180"
      />
      <el-table-column
        :label="t('操作')"
        width="180"
        fixed="right"
      >
        <template #default="{ row }">
          <template v-if="row.state === 0">
            <el-button
              size="small"
              type="success"
              @click="handleProcess(row, 1)"
            >{{ t('通过') }}</el-button>
            <el-button
              size="small"
              type="danger"
              @click="handleProcess(row, 2)"
            >{{ t('驳回') }}</el-button>
          </template>
          <span
            v-else
            style="color: #999"
          >{{ t('已处理') }}</span>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
      @size-change="handleFilter"
    />
  </div>
</template>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
