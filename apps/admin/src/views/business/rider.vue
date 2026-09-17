<template>
  <div>
    <div class="page-header">
      <h2>{{ t('骑手管理') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <el-form
      :inline="true"
      style="margin-bottom: 12px"
    >
      <el-form-item :label="t('审核状态')">
        <el-select
          v-model="filterAudit"
          clearable
          :placeholder="t('全部')"
          style="width: 120px"
          @change="handleFilter"
        >
          <el-option
            :label="t('待审核')"
            :value="0"
          />
          <el-option
            :label="t('已通过')"
            :value="1"
          />
          <el-option
            :label="t('已拒绝')"
            :value="2"
          />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('封禁状态')">
        <el-select
          v-model="filterBanned"
          clearable
          :placeholder="t('全部')"
          style="width: 120px"
          @change="handleFilter"
        >
          <el-option
            :label="t('正常')"
            :value="0"
          />
          <el-option
            :label="t('已封禁')"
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
        :label="t('真实姓名')"
        width="100"
      />
      <el-table-column
        prop="studentId"
        :label="t('学号')"
        width="120"
      />
      <el-table-column
        prop="schoolId"
        :label="t('学校')"
        width="80"
      />
      <el-table-column
        prop="balance"
        :label="t('余额')"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ (row.balance || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="totalIncome"
        :label="t('累计收入')"
        width="100"
      >
        <template #default="{ row }">
          ¥{{ (row.totalIncome || 0).toFixed(2) }}
        </template>
      </el-table-column>
      <el-table-column
        prop="totalOrders"
        :label="t('完成订单')"
        width="80"
      />
      <el-table-column
        prop="rating"
        :label="t('评分')"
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
        :label="t('审核')"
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
        :label="t('状态')"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="row.isBanned === 1 ? 'danger' : 'success'">
            {{ row.isBanned === 1 ? t('封禁') : t('正常') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        :label="t('操作')"
        width="240"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-if="row.auditState === 0"
            size="small"
            type="success"
            @click="handleAudit(row, 1)"
          >{{ t('通过') }}</el-button>
          <el-button
            v-if="row.auditState === 0"
            size="small"
            type="danger"
            @click="handleAudit(row, 2)"
          >{{ t('拒绝') }}</el-button>
          <el-button
            size="small"
            :type="row.isBanned === 1 ? 'success' : 'warning'"
            @click="handleBan(row)"
          >
            {{ row.isBanned === 1 ? t('解封') : t('封禁') }}
          </el-button>
          <el-button
            size="small"
            @click="viewRecords(row)"
          >{{ t('流水') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无骑手数据')"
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
      :title="t('余额流水')"
      width="700px"
    >
      <el-table
        :data="records"
        stripe
      >
        <el-table-column
          prop="changeType"
          :label="t('类型')"
          width="100"
        >
          <template #default="{ row }">
            {{ { 1: t('接单收入'), 2: t('提现'), 3: t('退款扣除'), 4: t('管理员调整') }[row.changeType as number] || t('未知') }}
          </template>
        </el-table-column>
        <el-table-column
          prop="amount"
          :label="t('金额')"
          width="100"
        >
          <template #default="{ row }">
            <span :style="{ color: row.amount >= 0 ? '#10b981' : '#ef4444' }">
              {{ Number(row.amount || 0) >= 0 ? '+' : '' }}¥{{ Number(row.amount || 0).toFixed(2) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column
          prop="balanceAfter"
          :label="t('变动后余额')"
          width="120"
        >
          <template #default="{ row }">
            ¥{{ Number(row.balanceAfter || 0).toFixed(2) }}
          </template>
        </el-table-column>
        <el-table-column
          prop="description"
          :label="t('说明')"
          min-width="200"
          show-overflow-tooltip
        />
        <el-table-column
          prop="createTime"
          :label="t('时间')"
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
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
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
const auditText = (s: number) => ({ 0: t('待审核'), 1: t('已通过'), 2: t('已拒绝') }[s] || t('未知'))

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res: TableRecord = await riderApi.list({
      page: page.value,
      pageSize: pageSize.value,
      schoolId: authStore.schoolId,
      auditState: filterAudit.value,
      isBanned: filterBanned.value,
    })
    if (currentSeq !== requestSeq) return
    tableData.value = res.list || []
    total.value = res.total || 0
  } catch (e) {
    if (currentSeq !== requestSeq) return
    ElMessage.error((e as Error)?.message || t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleAudit = async (row: TableRecord, state: number) => {
  try {
    await riderApi.audit(row.id, state)
    ElMessage.success(state === 1 ? t('已通过') : t('已拒绝'))
    loadData()
  } catch (e) { ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

const handleBan = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`${t('确定')}${row.isBanned === 1 ? t('解封') : t('封禁')}${t('该骑手')}${t('吗？')}`, t('提示'), { type: 'warning' })
    await riderApi.toggleBan(row.id)
    ElMessage.success(t('操作成功'))
    loadData()
  } catch (e) {
    // BUG-21修复: 只静默处理用户取消；接口真实失败（网络/权限/后端校验）必须提示，
    // 否则封禁失败无任何反馈，对风控操作是危险的
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

const viewRecords = async (row: TableRecord) => {
  try {
    // A6修复: 传递骑手 userId 查询指定骑手的流水，而非查当前管理员的流水
    const res: TableRecord = await walletApi.records(1, 50, row.userId || row.id)
    records.value = res.list || []
    showRecords.value = true
  } catch {
    ElMessage.info(t('暂无流水数据'))
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
</style>
