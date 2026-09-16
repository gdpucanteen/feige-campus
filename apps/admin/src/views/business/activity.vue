<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { activityApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const filterState = ref<number>(-1)

const detailDialog = ref(false)
const detailData = ref<TableRecord>({})
const participantDialog = ref(false)
const participantList = ref<TableRecord[]>([])
// ADMIN-ACTIVITY-01修复: 前端分页控制
const participantPage = ref(1)
const participantPageSize = ref(10)
const participantTotal = computed(() => participantList.value.length)
const pagedParticipantList = computed(() => {
  const start = (participantPage.value - 1) * participantPageSize.value
  return participantList.value.slice(start, start + participantPageSize.value)
})
const onParticipantSizeChange = () => { participantPage.value = 1 }

const stateText = (state: unknown): string => {
  const s = Number(state)
  const map: Record<number, string> = { 0: t('进行中'), 1: t('已结束'), 2: t('已取消') }
  return map[s] ?? t('未知')
}
const stateTagType = (state: unknown): 'success' | 'warning' | 'info' | 'danger' => {
  const s = Number(state)
  const map: Record<number, 'success' | 'warning' | 'info' | 'danger'> = { 0: 'success', 1: 'info', 2: 'danger' }
  return map[s] ?? 'info'
}
const kindText = (kind: unknown): string => {
  const k = Number(kind)
  const map: Record<number, string> = { 0: t('报名活动'), 1: t('打卡活动'), 99: t('公告') }
  return map[k] ?? t('其他')
}
const kindTagType = (kind: unknown): 'success' | 'warning' | 'info' => {
  const k = Number(kind)
  const map: Record<number, 'success' | 'warning' | 'info'> = { 0: 'success', 1: 'warning' }
  return map[k] ?? 'info'
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await activityApi.adminList({
      state: filterState.value >= 0 ? filterState.value : undefined,
      page: page.value,
      pageSize: pageSize.value,
    }) as TableRecord
    if (currentSeq !== requestSeq) return
    const data = res as TableRecord
    tableData.value = data?.list || data?.records || (Array.isArray(res) ? res as TableRecord[] : [])
    total.value = data?.total || tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const viewDetail = async (row: TableRecord) => {
  try {
    // BUG-2修复: 主键字段是 id（SignUpActivity 实体），不是 activityId
    const res = await activityApi.detail(row.id) as TableRecord
    detailData.value = res || row
    detailDialog.value = true
  } catch {
    detailData.value = row
    detailDialog.value = true
  }
}

const viewParticipants = async (row: TableRecord) => {
  try {
    // BUG-2修复: 用 row.id 请求；返回 SignUpInfoVO（name/maskedPhone/state/createTime）
    // ADMIN-ACTIVITY-01修复: 后端可能不支持分页，前端做分页
    const res = await activityApi.getParticipants(row.id, { page: 1, pageSize: 100 }) as TableRecord
    participantList.value = (res?.list || res?.records || (Array.isArray(res) ? res : [])) as TableRecord[]
    participantPage.value = 1 // ADMIN-ACTIVITY-01修复: 重置到第一页
    participantDialog.value = true
  } catch {
    ElMessage.info(t('暂无报名数据'))
    participantList.value = []
    participantDialog.value = true
  }
}

const handleDelete = async (activityId: string) => {
  try {
    // BUG-2修复: 后端无"取消活动"接口，activityApi.cancel 实际是 DELETE 删除接口，
    // 按钮语义改为"删除"，避免误导管理员以为只是取消
    await ElMessageBox.confirm(t('确定删除此活动吗？删除后不可恢复。'), t('提示'), { type: 'warning' })
    // 调用管理端删除活动接口
    await activityApi.cancel(activityId)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

onMounted(loadData)
</script>

<template>
  <div>
    <div class="page-header">
      <h2>{{ t('活动管理') }}</h2>
      <el-space>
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
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
      </el-space>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- BUG-2修复: 列绑定对齐 SignUpActivity 实体（id/title/ownerId/currentCount/quota/deadline） -->
      <el-table-column prop="id" :label="t('活动ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="title" :label="t('活动名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="ownerId" :label="t('发起人')" width="140" show-overflow-tooltip />
      <el-table-column prop="kind" :label="t('类型')" width="100">
        <template #default="{ row }">
          <el-tag :type="kindTagType(row.kind)">{{ kindText(row.kind) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="currentCount" :label="t('报名人数')" width="100" />
      <el-table-column prop="quota" :label="t('人数上限')" width="100">
        <template #default="{ row }">{{ Number(row.quota) > 0 ? row.quota : t('不限') }}</template>
      </el-table-column>
      <el-table-column prop="deadline" :label="t('报名截止')" width="170" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('创建时间')" width="170" show-overflow-tooltip />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('操作')" width="220" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="viewDetail(row)">{{ t('详情') }}</el-button>
          <el-button size="small" type="warning" @click="viewParticipants(row)">{{ t('参与者') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleDelete(row.id)"
          >{{ t('删除') }}</el-button>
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
      @size-change="handleFilter"
      @current-change="loadData"
    />
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无活动数据')" />

    <!-- 活动详情对话框 -->
    <el-dialog v-model="detailDialog" :title="t('活动详情')" width="600px">
      <el-descriptions :column="2" border>
        <el-descriptions-item :label="t('活动ID')">{{ detailData.id }}</el-descriptions-item>
        <el-descriptions-item :label="t('活动名称')">{{ detailData.title }}</el-descriptions-item>
        <el-descriptions-item :label="t('发起人')">{{ detailData.ownerId }}</el-descriptions-item>
        <el-descriptions-item :label="t('类型')">{{ kindText(detailData.kind) }}</el-descriptions-item>
        <el-descriptions-item :label="t('报名截止')">{{ detailData.deadline || t('无') }}</el-descriptions-item>
        <el-descriptions-item :label="t('创建时间')">{{ detailData.createTime }}</el-descriptions-item>
        <el-descriptions-item :label="t('人数上限')">{{ Number(detailData.quota) > 0 ? detailData.quota : t('不限') }}</el-descriptions-item>
        <el-descriptions-item :label="t('已报名')">{{ detailData.currentCount }}</el-descriptions-item>
        <el-descriptions-item :label="t('状态')">{{ stateText(detailData.state) }}</el-descriptions-item>
        <el-descriptions-item :label="t('仅校友')">{{ Number(detailData.alumniOnly) === 1 ? t('是') : t('否') }}</el-descriptions-item>
        <el-descriptions-item :label="t('活动描述')" :span="2">{{ detailData.content || t('无描述') }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>

    <!-- 参与者列表对话框 -->
    <el-dialog v-model="participantDialog" :title="t('参与者列表')" width="600px">
      <el-table :data="pagedParticipantList" stripe border>
        <!-- BUG-2修复: 对齐 SignUpInfoVO 字段 name/maskedPhone/createTime/state -->
        <el-table-column prop="name" :label="t('姓名')" width="120" />
        <el-table-column prop="maskedPhone" :label="t('手机号')" width="140" show-overflow-tooltip />
        <el-table-column prop="createTime" :label="t('报名时间')" min-width="160" />
        <el-table-column prop="state" :label="t('状态')" width="100">
          <template #default="{ row }">
            <el-tag :type="Number(row.state) === 1 ? 'success' : 'info'">
              {{ Number(row.state) === 1 ? t('已通过') : t('已报名') }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="participantList.length === 0" :description="t('暂无报名记录')" />
      <!-- ADMIN-ACTIVITY-01修复: 添加分页控件，避免一次性渲染大量参与者 -->
      <el-pagination
        v-if="participantTotal > participantPageSize"
        v-model:current-page="participantPage"
        :page-size="participantPageSize"
        :total="participantTotal"
        layout="prev, pager, next"
        style="margin-top: 12px; justify-content: flex-end"
        @size-change="onParticipantSizeChange"
      />
    </el-dialog>
  </div>
</template>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
</style>
