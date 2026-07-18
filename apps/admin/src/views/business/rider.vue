<template>
  <div>
    <div class="page-header">
      <h2>骑手管理</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >
        刷新
      </el-button>
    </div>
    <el-form
      :inline="true"
      style="margin-bottom: 12px"
    >
      <el-form-item label="审核状态">
        <el-select
          v-model="filterAudit"
          clearable
          placeholder="全部"
          style="width: 120px"
          @change="loadData"
        >
          <el-option
            label="待审核"
            :value="0"
          />
          <el-option
            label="已通过"
            :value="1"
          />
          <el-option
            label="已拒绝"
            :value="2"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="封禁状态">
        <el-select
          v-model="filterBanned"
          clearable
          placeholder="全部"
          style="width: 120px"
          @change="loadData"
        >
          <el-option
            label="正常"
            :value="0"
          />
          <el-option
            label="已封禁"
            :value="1"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="realName"
        label="真实姓名"
        width="100"
      />
      <el-table-column
        prop="studentId"
        label="学号"
        width="120"
      />
      <el-table-column
        prop="schoolId"
        label="学校"
        width="80"
      />
      <el-table-column
        prop="balance"
        label="余额"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ (row.balance || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="totalIncome"
        label="累计收入"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ (row.totalIncome || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="totalOrders"
        label="完成订单"
        width="80"
      />
      <el-table-column
        prop="rating"
        label="评分"
        width="80"
      >
        <template #default="{ row }">
          <el-tag type="warning">
            {{ (row.rating || 5).toFixed(1) }}★
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="auditState"
        label="审核"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="auditTagType(row.auditState)">
            {{ auditText(row.auditState) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="isBanned"
        label="状态"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="row.isBanned === 1 ? 'danger' : 'success'">
            {{ row.isBanned === 1 ? '封禁' : '正常' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="240"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-if="row.auditState === 0"
            size="small"
            type="success"
            @click="handleAudit(row, 1)"
          >
            通过
          </el-button>
          <el-button
            v-if="row.auditState === 0"
            size="small"
            type="danger"
            @click="handleAudit(row, 2)"
          >
            拒绝
          </el-button>
          <el-button
            size="small"
            :type="row.isBanned === 1 ? 'success' : 'warning'"
            @click="handleBan(row)"
          >
            {{ row.isBanned === 1 ? '解封' : '封禁' }}
          </el-button>
          <el-button
            size="small"
            @click="viewRecords(row)"
          >
            流水
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      description="暂无骑手数据"
    />

    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
    />

    <!-- 余额流水对话框 -->
    <el-dialog
      v-model="showRecords"
      title="余额流水"
      width="700px"
    >
      <el-table
        :data="records"
        stripe
      >
        <el-table-column
          prop="changeType"
          label="类型"
          width="100"
        >
          <template #default="{ row }">
            {{ { 1: '接单收入', 2: '提现', 3: '退款扣除', 4: '管理员调整' }[row.changeType as number] || '未知' }}
          </template>
        </el-table-column>
        <el-table-column
          prop="amount"
          label="金额"
          width="100"
        >
          <template #default="{ row }">
            <span :style="{ color: row.amount >= 0 ? '#10b981' : '#ef4444' }">
              {{ row.amount >= 0 ? '+' : '' }}¥{{ row.amount?.toFixed(2) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column
          prop="balanceAfter"
          label="变动后余额"
          width="120"
        >
          <template #default="{ row }">
            ¥{{ row.balanceAfter?.toFixed(2) }}
          </template>
        </el-table-column>
        <el-table-column
          prop="description"
          label="说明"
          min-width="200"
          show-overflow-tooltip
        />
        <el-table-column
          prop="createTime"
          label="时间"
          width="160"
        />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { riderApi, walletApi } from '@/api'
import type { TableRecord } from '@/api'
import { useAuthStore } from '@/stores'

const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const showRecords = ref(false)
const records = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const filterAudit = ref<number | undefined>(undefined)
const filterBanned = ref<number | undefined>(undefined)

const auditTagType = (s: number) => ({ 0: 'warning', 1: 'success', 2: 'danger' } as const)[s] || 'info'
const auditText = (s: number) => ({ 0: '待审核', 1: '已通过', 2: '已拒绝' }[s] || '未知')

const loadData = async () => {
  loading.value = true
  try {
    const res: TableRecord = await riderApi.list({
      page: page.value,
      pageSize: pageSize.value,
      schoolId: authStore.schoolId,
      auditState: filterAudit.value,
      isBanned: filterBanned.value,
    })
    tableData.value = res.list || []
    total.value = res.total || 0
  } catch (e) { ElMessage.error((e as Error)?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

const handleAudit = async (row: TableRecord, state: number) => {
  try {
    await riderApi.audit(row.id, state)
    ElMessage.success(state === 1 ? '已通过' : '已拒绝')
    loadData()
  } catch (e) { ElMessage.error((e as Error).message || '操作失败')
  }
}

const handleBan = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定${row.isBanned === 1 ? '解封' : '封禁'}该骑手？`, '提示', { type: 'warning' })
    await riderApi.toggleBan(row.id)
    ElMessage.success('操作成功')
    loadData()
  } catch { // 用户取消封禁/解封操作，静默处理
  }
}

const viewRecords = async (row: TableRecord) => {
  try {
    // A6修复: 传递骑手 userId 查询指定骑手的流水，而非查当前管理员的流水
    const res: TableRecord = await walletApi.records(1, 50, row.userId || row.id)
    records.value = res.list || []
    showRecords.value = true
  } catch {
    ElMessage.info('暂无流水数据')
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
