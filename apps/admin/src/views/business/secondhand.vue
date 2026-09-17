<template>
  <div>
    <div class="page-header">
      <h2>{{ t('二手交易') }}</h2>
      <div class="page-header__actions">
        <el-radio-group v-model="activeTab" style="margin-right: 12px">
          <el-radio-button value="list">{{ t('商品列表') }}</el-radio-button>
          <el-radio-button value="dashboard">{{ t('运营看板') }}</el-radio-button>
          <el-radio-button value="arbitration">{{ t('纠纷仲裁') }}</el-radio-button>
        </el-radio-group>
      </div>
    </div>

    <!-- 商品列表 Tab -->
    <div v-if="activeTab === 'list'">
      <div class="filter-bar">
        <el-select v-model="filterStatus" :placeholder="t('状态筛选')" style="width: 120px" @change="handleFilter">
          <el-option :label="t('全部')" :value="-1" />
          <el-option :label="t('在售')" :value="0" />
          <el-option :label="t('已预订')" :value="1" />
          <el-option :label="t('已售出')" :value="2" />
          <el-option :label="t('已下架')" :value="3" />
          <el-option :label="t('待审核')" :value="4" />
        </el-select>
        <el-input v-model="keyword" :placeholder="t('搜索商品')" style="width: 240px" clearable @clear="handleFilter" @keyup.enter="handleFilter">
          <template #append><el-button :icon="Search" @click="handleFilter" /></template>
        </el-input>
      </div>
      <el-table v-loading="loading" :data="tableData" stripe border>
        <el-table-column prop="orderTitle" :label="t('标题')" min-width="180" show-overflow-tooltip />
        <el-table-column prop="orderKind" :label="t('类型')" width="100" />
        <el-table-column prop="orderCost" :label="t('价格')" width="80">
          <template #default="{ row }">¥{{ Number(row.orderCost || 0).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column prop="readNum" :label="t('浏览')" width="80" sortable />
        <el-table-column prop="orderState" :label="t('状态')" width="100">
          <template #default="{ row }">
            <el-tag :type="stateTagType(row.orderState)">{{ stateText(row.orderState) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="escrowState" :label="t('担保状态')" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.escrowState != null" :type="escrowTagType(row.escrowState)" size="small">{{ escrowText(row.escrowState) }}</el-tag>
            <span v-else style="color: #ccc">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" :label="t('发布时间')" width="180" />
        <el-table-column :label="t('操作')" width="300" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="warning" @click="handleStatus(row, 3)">{{ t('下架') }}</el-button>
            <el-button size="small" type="success" @click="handleStatus(row, 0)">{{ t('上架') }}</el-button>
            <!-- 管理端删除: DELETE /v1/admin/secondhand/{id}（在途担保订单返回 80001/404 并展示后端 message） -->
            <el-button size="small" type="danger" @click="handleDelete(row)">{{ t('删除') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无二手交易记录')" />
      <el-pagination v-model:current-page="page" v-model:page-size="pageSize" :total="total" layout="total, prev, pager, next" style="margin-top: 16px; justify-content: flex-end" @current-change="loadData" />
    </div>

    <!-- 运营看板 Tab -->
    <div v-if="activeTab === 'dashboard'">
      <!-- P2: 结算模式切换 -->
      <el-card shadow="hover" style="margin-bottom: 16px">
        <div class="settlement-card">
          <div class="settlement-card__info">
            <div class="settlement-card__title">{{ t('货款结算模式') }}</div>
            <div class="settlement-card__hint">{{ t('平台代持=货款由平台担保后钱包打款；微信分账=支付即冻结、确认后分账直达卖家（需商户号开通分账并提额至100%）；电商收付通=需卖家完成二级商户进件，未进件自动降级平台代持') }}</div>
          </div>
          <div class="settlement-card__ctrl">
            <el-radio-group v-model="settlementMode">
              <el-radio-button value="PLATFORM_ESCROW">{{ t('平台代持') }}</el-radio-button>
              <el-radio-button value="PROFIT_SHARING">{{ t('微信分账') }}</el-radio-button>
              <el-radio-button value="ECOMMERCE_PAY">{{ t('电商收付通') }}</el-radio-button>
            </el-radio-group>
            <el-button
              type="primary"
              :loading="settlementSaving"
              :disabled="settlementMode === settlementModeSaved"
              style="margin-left: 12px"
              @click="handleSaveSettlementMode"
            >{{ t('保存') }}</el-button>
          </div>
        </div>
      </el-card>
      <el-row v-loading="dashboardLoading" :gutter="16">
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card">
              <div class="stat-card__num">{{ dashboardData.todayPublished || 0 }}</div>
              <div class="stat-card__label">{{ t('今日发布') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card">
              <div class="stat-card__num">{{ dashboardData.weekPublished || 0 }}</div>
              <div class="stat-card__label">{{ t('本周发布') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card">
              <div class="stat-card__num">¥{{ dashboardData.gmv || 0 }}</div>
              <div class="stat-card__label">{{ t('成交GMV') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card">
              <div class="stat-card__num">{{ dashboardData.totalDeals || 0 }}</div>
              <div class="stat-card__label">{{ t('完成交易') }}</div>
            </div>
          </el-card>
        </el-col>
      </el-row>
      <el-row :gutter="16" style="margin-top: 16px">
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card stat-card--warning">
              <div class="stat-card__num">¥{{ dashboardData.escrowAmount || 0 }}</div>
              <div class="stat-card__label">{{ t('担保中金额') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card stat-card--warning">
              <div class="stat-card__num">{{ dashboardData.escrowCount || 0 }}</div>
              <div class="stat-card__label">{{ t('担保中订单') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card stat-card--danger">
              <div class="stat-card__num">{{ dashboardData.refundPending || 0 }}</div>
              <div class="stat-card__label">{{ t('退款申请中') }}</div>
            </div>
          </el-card>
        </el-col>
        <el-col :span="6">
          <el-card shadow="hover">
            <div class="stat-card">
              <div class="stat-card__num">{{ dashboardData.disputeRate || 0 }}%</div>
              <div class="stat-card__label">{{ t('纠纷率') }}</div>
            </div>
          </el-card>
        </el-col>
      </el-row>
      <el-row :gutter="16" style="margin-top: 16px">
        <el-col :span="12">
          <el-card shadow="hover">
            <template #header>{{ t('在途资金监控') }}</template>
            <div v-loading="escrowLoading">
              <el-descriptions :column="2" border>
                <el-descriptions-item :label="t('担保中总金额')">¥{{ escrowData.totalEscrow || 0 }}</el-descriptions-item>
                <el-descriptions-item :label="t('担保中订单数')">{{ escrowData.escrowCount || 0 }}</el-descriptions-item>
                <el-descriptions-item :label="t('退款中总金额')">¥{{ escrowData.totalRefundPending || 0 }}</el-descriptions-item>
                <el-descriptions-item :label="t('退款中订单数')">{{ escrowData.refundPendingCount || 0 }}</el-descriptions-item>
              </el-descriptions>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </div>

    <!-- 纠纷仲裁 Tab -->
    <div v-if="activeTab === 'arbitration'">
      <el-table v-loading="arbitrationLoading" :data="arbitrationData" stripe border>
        <el-table-column prop="orderTitle" :label="t('商品')" min-width="180" show-overflow-tooltip />
        <el-table-column prop="orderCost" :label="t('金额')" width="100">
          <template #default="{ row }">¥{{ Number(row.orderCost || 0).toFixed(2) }}</template>
        </el-table-column>
        <el-table-column prop="escrowState" :label="t('担保状态')" width="100">
          <template #default="{ row }">
            <el-tag :type="escrowTagType(row.escrowState)" size="small">{{ escrowText(row.escrowState) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="appealReason" :label="t('退款原因')" min-width="200" show-overflow-tooltip />
        <el-table-column prop="appealTime" :label="t('申请时间')" width="180" />
        <el-table-column :label="t('操作')" width="200" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="success" @click="handleForceRelease(row)">{{ t('强制放款') }}</el-button>
            <el-button size="small" type="danger" @click="handleForceRefund(row)">{{ t('强制退款') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!arbitrationLoading && arbitrationData.length === 0" :description="t('暂无纠纷订单')" />
      <el-pagination v-model:current-page="arbPage" v-model:page-size="arbPageSize" :total="arbTotal" layout="total, prev, pager, next" style="margin-top: 16px; justify-content: flex-end" @current-change="loadArbitration" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * P0-9修复 + P2/P3升级: 管理后台二手交易页
 * 1. 商品列表: 全状态分页/强制下架 (P0-9)
 * 2. 运营看板: 日/周发布/GMV/担保中金额/纠纷率 (P2)
 * 3. 纠纷仲裁: 退款纠纷列表/强制放款/强制退款 (P2)
 * 4. 在途资金监控: 担保中/退款中金额 (P3)
 */
import { ref, onMounted, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { secondhandApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'

const { t } = useI18n()
const activeTab = ref<'list' | 'dashboard' | 'arbitration'>('list')

// === 商品列表 ===
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const keyword = ref('')
const filterStatus = ref(-1)
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)

const stateText = (s: number) => ({ 0: t('在售'), 1: t('已预订'), 2: t('已售出'), 3: t('已下架'), 4: t('待审核') }[s] || t('未知'))
type TagType = 'primary' | 'success' | 'warning' | 'info' | 'danger'
const stateTagType = (s: number): TagType => ({ 0: 'success', 1: 'warning', 2: 'info', 3: 'danger', 4: 'warning' }[s] as TagType) || 'info'
const escrowText = (s: number) => ({ 0: t('待确认'), 1: t('已放款'), 2: t('已退款'), 3: t('退款申请中'), 4: t('仲裁中') }[s] || t('未知'))
const escrowTagType = (s: number): TagType => ({ 0: 'warning', 1: 'success', 2: 'danger', 3: 'warning', 4: 'danger' }[s] as TagType) || 'info'

// BUG-17修复: 筛选/搜索时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // The admin endpoint names the page-size parameter `size`; sending the
    // frontend-only `pageSize` silently falls back to the backend default.
    const res = await secondhandApi.list({ page: page.value, size: pageSize.value, status: filterStatus.value, keyword: keyword.value || undefined })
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

const handleStatus = async (row: TableRecord, status: number) => {
  const action = status === 3 ? t('下架') : t('上架')
  try {
    await ElMessageBox.confirm(`${t('确定要')}${action}${t('商品')}"${escapeHtml(row.orderTitle)}"${t('吗？')}`, `${action}${t('确认')}`, { type: 'warning' })
    // FE-SH-01修复: 统一使用 orderId 字段名，添加 null 检查
    const orderId = row.orderId || row.id
    if (!orderId) {
      ElMessage.error(t('订单ID缺失'))
      return
    }
    await secondhandApi.updateStatus(orderId, status)
    ElMessage.success(t('操作成功'))
    loadData()
  } catch (e) { if (e !== 'cancel') ElMessage.error(t('操作失败')) }
}

// 管理端删除商品: DELETE /v1/admin/secondhand/{id}。
// 在途担保中的订单后端返回 80001/404（ApiError.message 即后端原始提示），需展示给管理员。
const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`${t('确定删除商品')}"${escapeHtml(row.orderTitle)}"${t('吗？删除后不可恢复')}`, t('删除确认'), { type: 'warning' })
    const orderId = row.orderId || row.id
    if (!orderId) {
      ElMessage.error(t('订单ID缺失'))
      return
    }
    await secondhandApi.adminDelete(orderId)
    ElMessage.success(t('已删除'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// === 运营看板 ===
const dashboardLoading = ref(false)
const dashboardData = ref<Record<string, number>>({})
const escrowLoading = ref(false)
const escrowData = ref<Record<string, number>>({})

// P2: 结算模式切换
const settlementMode = ref('PLATFORM_ESCROW')
const settlementModeSaved = ref('PLATFORM_ESCROW')
const settlementSaving = ref(false)

const loadSettlementMode = async () => {
  try {
    const mode = await secondhandApi.getSettlementMode()
    if (mode) {
      settlementMode.value = mode
      settlementModeSaved.value = mode
    }
  } catch { /* ignore */ }
}

const handleSaveSettlementMode = async () => {
  settlementSaving.value = true
  try {
    const saved = await secondhandApi.setSettlementMode(settlementMode.value)
    settlementModeSaved.value = saved || settlementMode.value
    ElMessage.success(t('结算模式已切换'))
  } catch (e) {
    ElMessage.error((e as Error)?.message || t('操作失败'))
  } finally {
    settlementSaving.value = false
  }
}

const loadDashboard = async () => {
  dashboardLoading.value = true
  try { dashboardData.value = await secondhandApi.dashboard() || {} } catch { /* ignore */ } finally { dashboardLoading.value = false }
  escrowLoading.value = true
  try { escrowData.value = await secondhandApi.escrowFund() || {} } catch { /* ignore */ } finally { escrowLoading.value = false }
}

// === 纠纷仲裁 ===
const arbitrationLoading = ref(false)
const arbitrationData = ref<TableRecord[]>([])
const arbPage = ref(1)
const arbPageSize = ref(10)
const arbTotal = ref(0)

// BUG-28修复: 请求序号守卫（仲裁列表独立计数）
let arbitrationSeq = 0

const loadArbitration = async () => {
  const currentSeq = ++arbitrationSeq
  arbitrationLoading.value = true
  try {
    // BUG-17修复: 仲裁接口后端读 @RequestParam size（原传 pageSize 被忽略，走默认值）
    const res = await secondhandApi.getArbitrationList({ page: arbPage.value, size: arbPageSize.value })
    if (currentSeq !== arbitrationSeq) return
    arbitrationData.value = (res?.list || []) as TableRecord[]
    arbTotal.value = res?.total || 0
  } catch {
    if (currentSeq !== arbitrationSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === arbitrationSeq) arbitrationLoading.value = false
  }
}

const handleForceRelease = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`${t('确认强制放款给卖家？金额')}¥${Number(row.orderCost || 0).toFixed(2)}`, t('强制放款'), { type: 'warning' })
    await secondhandApi.forceRelease(row.id)
    ElMessage.success(t('已强制放款'))
    loadArbitration()
  } catch (e) { if (e !== 'cancel') ElMessage.error(t('操作失败')) }
}

const handleForceRefund = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`${t('确认强制退款给买家？金额')}¥${Number(row.orderCost || 0).toFixed(2)}`, t('强制退款'), { type: 'warning' })
    await secondhandApi.forceRefund(row.id)
    ElMessage.success(t('已强制退款'))
    loadArbitration()
  } catch (e) { if (e !== 'cancel') ElMessage.error(t('操作失败')) }
}

// Tab 切换时加载数据
watch(activeTab, (tab) => {
  if (tab === 'dashboard') { loadDashboard(); loadSettlementMode() }
  if (tab === 'arbitration') loadArbitration()
})

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
.filter-bar { display: flex; gap: 12px; margin-bottom: 16px; }
.stat-card { text-align: center; padding: 12px 0; }
.settlement-card { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.settlement-card__title { font-size: 15px; font-weight: 600; margin-bottom: 4px; }
.settlement-card__hint { font-size: 12px; color: #999; max-width: 520px; line-height: 1.5; }
.settlement-card__ctrl { display: flex; align-items: center; flex-shrink: 0; }
.stat-card__num { font-size: 32px; font-weight: 700; color: #409eff; }
.stat-card__label { font-size: 14px; color: #909399; margin-top: 4px; }
.stat-card--warning .stat-card__num { color: #e6a23c; }
.stat-card--danger .stat-card__num { color: #f56c6c; }
</style>
