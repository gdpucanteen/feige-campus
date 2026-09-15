<template>
  <CrudTable
    ref="crudRef"
    :title="t('用户列表')"
    :search-placeholder="t('搜索用户昵称')"
    :fetch-fn="fetchUsers"
  >
    <el-table-column
      prop="userId"
      :label="t('用户ID')"
      width="280"
      show-overflow-tooltip
    />
    <el-table-column
      :label="t('头像')"
      width="70"
    >
      <template #default="{ row }">
        <el-avatar
          :size="36"
          :src="row.avatarUrl || undefined"
        >
          {{ row.nickName?.[0] }}
        </el-avatar>
      </template>
    </el-table-column>
    <el-table-column
      prop="nickName"
      :label="t('昵称')"
      min-width="120"
    />
    <el-table-column
      prop="userType"
      :label="t('类型')"
      width="80"
    >
      <template #default="{ row }">
        <el-tag :type="row.userType >= 3 ? 'danger' : 'info'">
          {{ row.userType >= 3 ? t('管理员') : t('普通用户') }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="scores"
      :label="t('积分')"
      width="80"
      sortable
    />
    <el-table-column
      prop="creditScore"
      :label="t('信用分')"
      width="110"
      sortable
    >
      <template #default="{ row }">
        <el-tag :type="creditType(row.creditScore)" size="small">
          {{ row.creditScore ?? 80 }} · {{ creditText(row.creditScore) }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="userState"
      :label="t('状态')"
      width="100"
    >
      <template #default="{ row }">
        <el-tag :type="row.userState === 0 ? 'success' : row.userState === 1 ? 'warning' : 'danger'">
          {{ row.userState === 0 ? t('正常') : row.userState === 1 ? t('禁言') : t('封禁') }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="lastLoginTime"
      :label="t('最后登录')"
      width="180"
    />
    <el-table-column
      prop="createTime"
      :label="t('注册时间')"
      width="180"
    />
    <el-table-column
      :label="t('操作')"
      width="280"
      fixed="right"
    >
      <template #default="{ row }">
        <el-button
          size="small"
          :type="row.userState === 2 ? 'success' : 'danger'"
          @click="handleStateChange(row)"
        >
          {{ row.userState === 2 ? t('解封') : t('封禁') }}
        </el-button>
        <el-button
          size="small"
          @click="handleMute(row)"
        >
          {{ row.userState === 1 ? t('解除禁言') : t('禁言') }}
        </el-button>
        <!-- P2: 官方账号开关 -->
        <el-button
          size="small"
          :type="Number(row.isOfficial) === 1 ? 'warning' : 'primary'"
          plain
          @click="handleOfficial(row)"
        >
          {{ Number(row.isOfficial) === 1 ? t('取消官方') : t('设为官方') }}
        </el-button>
      </template>
    </el-table-column>
  </CrudTable>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import CrudTable, { type PageResult } from '@/components/CrudTable.vue'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'

const { t } = useI18n()
interface UserItem {
  userId: string
  headimgUrl?: string
  nickName: string
  userType?: number
  scores?: number
  userState?: number
  lastLoginTime?: string
  createTime?: string
}

const crudRef = ref<{ refresh: () => void; reset: () => void; loadData: () => void }>()

const fetchUsers = async (params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<UserItem>> => {
  const res = await adminApi.getUsers(params)
  return { list: res?.list || [], total: res?.total || 0 }
}

// P2-8b: 信用分等级展示（与后端 UserCreditService 阈值一致）
const creditType = (s?: number) => ((s ?? 80) >= 80 ? 'success' : (s ?? 80) >= 50 ? 'warning' : 'danger')
const creditText = (s?: number) => ((s ?? 80) >= 80 ? t('良好') : (s ?? 80) >= 50 ? t('观察') : t('受限'))

// P2: 官方账号开关
const handleOfficial = async (row: TableRecord) => {
  const official = Number(row.isOfficial) !== 1
  try {
    await adminApi.setUserOfficial(String(row.userId), official)
    ElMessage.success(official ? t('已设为官方账号') : t('已取消官方账号'))
    crudRef.value?.refresh()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const handleStateChange = async (row: TableRecord) => {
  const newState = row.userState === 2 ? 0 : 2
  try {
    await ElMessageBox.confirm(`确定要${newState === 2 ? t('封禁') : t('解封')}用户 "${escapeHtml(row.nickName)}" 吗？`, t('提示'), { type: 'warning' })
    await adminApi.updateUserState(String(row.userId), newState)
    ElMessage.success(t('操作成功'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('操作失败'))
  }
}

const handleMute = async (row: TableRecord) => {
  // BUG-10修复: 禁言同属处罚性操作，与 handleStateChange 对齐 — 补充确认框与 try/catch，
  // 失败时给出错误提示且不刷新列表（原实现失败静默，用户误以为已禁言）
  const newState = row.userState === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(`确定要${newState === 1 ? t('禁言') : t('解除禁言')}用户 "${escapeHtml(row.nickName)}" 吗？`, t('提示'), { type: 'warning' })
    await adminApi.updateUserState(String(row.userId), newState)
    ElMessage.success(t('操作成功'))
    crudRef.value?.refresh()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(t('操作失败'))
  }
}
</script>
