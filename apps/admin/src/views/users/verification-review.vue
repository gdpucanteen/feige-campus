﻿<template>
  <div>
    <div class="page-header">
      <h2>{{ t('学生认证审核') }}</h2>
      <div class="header-actions">
        <el-radio-group v-model="filterState" @change="handleFilter">
          <el-radio-button :value="-1">{{ t('全部') }}</el-radio-button>
          <el-radio-button :value="0">{{ t('待审核') }}</el-radio-button>
          <el-radio-button :value="1">{{ t('已通过') }}</el-radio-button>
          <el-radio-button :value="2">{{ t('已拒绝') }}</el-radio-button>
        </el-radio-group>
        <el-input
          v-model="filterKeyword"
          :placeholder="t('搜索姓名/学号')"
          style="width: 200px; margin-left: 12px"
          clearable
          @clear="loadData"
          @keyup.enter="loadData"
        />
        <el-select
          v-model="filterSchoolId"
          :placeholder="t('选择校区')"
          style="width: 160px; margin-left: 12px"
          clearable
          @change="handleFilter"
        >
          <el-option
            v-for="school in schools"
            :key="String(school.id)"
            :label="String(school.schoolName ?? school.name ?? school.id)"
            :value="Number(school.id)"
          />
        </el-select>
        <el-button :icon="Refresh" style="margin-left: 12px" @click="loadData">{{ t('刷新') }}</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="tableData" border stripe>
      <el-table-column prop="realName" :label="t('真实姓名')" width="120" />
      <el-table-column prop="stuNum" :label="t('学号')" width="140" show-overflow-tooltip />
      <el-table-column :label="t('校区')" width="120">
        <template #default="{ row }">
          {{ getSchoolName(row.schoolId) }}
        </template>
      </el-table-column>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column :label="t('认证状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateLabel(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="rejectReason" :label="t('驳回原因')" width="200" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('提交时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="180" fixed="right">
        <template #default="{ row }">
          <template v-if="row.state === 0">
            <el-button size="small" type="success" @click="handleApprove(row)">{{ t('通过') }}</el-button>
            <el-button size="small" type="danger" @click="openRejectDialog(row)">{{ t('驳回') }}</el-button>
          </template>
          <span v-else class="text-muted">{{ t('已处理') }}</span>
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

    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无认证记录')" />

    <!-- 驳回原因对话框 -->
    <el-dialog v-model="showRejectDialog" :title="t('驳回认证')" width="480px">
      <el-form label-width="80px">
        <el-form-item :label="t('姓名')">
          <span>{{ rejectingRow?.realName }}</span>
        </el-form-item>
        <el-form-item :label="t('学号')">
          <span>{{ rejectingRow?.stuNum }}</span>
        </el-form-item>
        <el-form-item :label="t('驳回原因')" required>
          <el-input
            v-model="rejectReason"
            type="textarea"
            :rows="3"
            :placeholder="t('请输入驳回原因')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showRejectDialog = false">{{ t('取消') }}</el-button>
        <el-button type="danger" :loading="rejecting" :disabled="!rejectReason.trim()" @click="handleReject">
          {{ t('确认驳回') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// 筛选条件
const filterState = ref(0) // 默认待审核
const filterKeyword = ref('')
const filterSchoolId = ref<number | undefined>(undefined)
const schools = ref<TableRecord[]>([])

// 驳回对话框
const showRejectDialog = ref(false)
const rejectingRow = ref<TableRecord | null>(null)
const rejectReason = ref('')
const rejecting = ref(false)

const stateLabel = (state: number): string => {
  switch (state) {
    case 0: return t('待审核')
    case 1: return t('已通过')
    case 2: return t('已拒绝')
    default: return t('未知')
  }
}

const stateTagType = (state: number): 'warning' | 'success' | 'danger' | 'info' => {
  switch (state) {
    case 0: return 'warning'
    case 1: return 'success'
    case 2: return 'danger'
    default: return 'info'
  }
}

const getSchoolName = (schoolId: number): string => {
  const school = schools.value.find((s) => Number(s.id) === schoolId)
  const name = school?.schoolName ?? school?.name
  return typeof name === 'string' ? name : String(schoolId)
}

const loadSchools = async () => {
  try {
    const res = await adminApi.getAllSchools()
    schools.value = res as TableRecord[]
  } catch {
    schools.value = []
  }
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const params: TableRecord = {
      page: page.value,
      pageSize: pageSize.value,
    }
    if (filterState.value >= 0) params.state = filterState.value
    if (filterKeyword.value) params.keyword = filterKeyword.value
    if (filterSchoolId.value !== undefined) params.schoolId = filterSchoolId.value

    const res = await adminApi.getVerifications(params)
    tableData.value = (res.list || []) as TableRecord[]
    total.value = res.total || 0
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

const handleApprove = async (row: TableRecord) => {
  // ADMIN-VERIFY-01修复: 添加确认框防止误点击
  try {
    await ElMessageBox.confirm(t('确定通过此认证申请吗？'), t('提示'), { type: 'warning' })
  } catch { return }
  try {
    await adminApi.approveVerification(String(row.id))
    ElMessage.success(t('已通过认证'))
    loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const openRejectDialog = (row: TableRecord) => {
  rejectingRow.value = row
  rejectReason.value = ''
  showRejectDialog.value = true
}

const handleReject = async () => {
  if (!rejectingRow.value || !rejectReason.value.trim()) return
  rejecting.value = true
  try {
    await adminApi.rejectVerification(String(rejectingRow.value.id), rejectReason.value.trim())
    ElMessage.success(t('已驳回认证'))
    showRejectDialog.value = false
    loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  } finally {
    rejecting.value = false
  }
}

onMounted(() => {
  loadSchools()
  loadData()
})
</script>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 20px;
  font-weight: 600;
}
.header-actions {
  display: flex;
  align-items: center;
}
.text-muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
</style>
