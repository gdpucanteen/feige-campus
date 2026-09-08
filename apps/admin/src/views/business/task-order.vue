<template>
  <div>
    <div class="page-header">
      <h2>{{ t('任务订单管理') }}</h2>
      <el-space>
        <el-input
          v-model="keyword"
          clearable
          :placeholder="t('搜索关键词')"
          style="width: 200px"
          @keyup.enter="loadData"
          @clear="loadData"
        />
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
        prop="orderId"
        :label="t('订单ID')"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="title"
        :label="t('任务标题')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="publisherName"
        :label="t('发布者')"
        width="120"
      />
      <el-table-column
        prop="accepterName"
        :label="t('接单者')"
        width="120"
      />
      <el-table-column
        prop="amount"
        :label="t('金额')"
        width="100"
      >
        <template #default="{ row }">
          <span style="color:#ff4d4f">¥{{ row.amount || 0 }}</span>
        </template>
      </el-table-column>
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
        :label="t('创建时间')"
        width="180"
      />
      <el-table-column
        :label="t('操作')"
        width="160"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-if="Number(row.state) === 1"
            size="small"
            type="success"
            @click="handleFinish(row.orderId || row.id)"
          >{{ t('完成') }}</el-button>
          <el-button
            v-if="Number(row.state) === 0 || Number(row.state) === 1"
            size="small"
            type="danger"
            @click="handleCancel(row.orderId || row.id)"
          >{{ t('取消') }}</el-button>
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
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { taskOrderApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const keyword = ref('')

// BUG-6修复: 对齐后端 TaskOrderState 枚举 — 0待接单/1已接取/3已完成/10已取消
const stateText = (s: unknown) => {
  const n = Number(s)
  return ({ 0: t('待接单'), 1: t('进行中'), 3: t('已完成'), 10: t('已取消') } as Record<number, string>)[n] || t('未知')
}
const stateTagType = (s: unknown) => ({ 0: 'info', 1: 'success', 3: 'warning', 10: 'danger' } as const)[Number(s)] || 'info'

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res: TableRecord = await taskOrderApi.list({ page: page.value, pageSize: pageSize.value, keyword: keyword.value || undefined })
    if (currentSeq !== requestSeq) return
    tableData.value = res.list || []
    total.value = res.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// 注意: 后端暂无管理端任务订单状态接口，finish/cancel 为用户端接口
// （TaskOrderServiceImpl 校验 order.publisherId == JWT userId），管理员操作他人订单会 403。
// 待主控处理: 后端补充 PUT /v1/admin/task-order/{id}/state 或为这两端点放行 ROLE_ADMIN。
const handleFinish = async (orderId: string) => {
  try {
    await ElMessageBox.confirm(t('确定完成此订单吗？'), t('提示'), { type: 'warning' })
    await taskOrderApi.finish(orderId)
    ElMessage.success(t('已完成'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

const handleCancel = async (orderId: string) => {
  try {
    await ElMessageBox.confirm(t('确定取消此订单吗？'), t('提示'), { type: 'warning' })
    await taskOrderApi.cancel(orderId)
    ElMessage.success(t('已取消'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
