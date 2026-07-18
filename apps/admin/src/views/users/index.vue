<template>
  <CrudTable
    ref="crudRef"
    title="用户列表"
    search-placeholder="搜索用户昵称"
    :fetch-fn="fetchUsers"
  >
    <el-table-column
      prop="userId"
      label="用户ID"
      width="280"
      show-overflow-tooltip
    />
    <el-table-column
      label="头像"
      width="70"
    >
      <template #default="{ row }">
        <el-avatar
          :size="36"
          :src="row.headimgUrl || undefined"
        >
          {{ row.nickName?.[0] }}
        </el-avatar>
      </template>
    </el-table-column>
    <el-table-column
      prop="nickName"
      label="昵称"
      min-width="120"
    />
    <el-table-column
      prop="userType"
      label="类型"
      width="80"
    >
      <template #default="{ row }">
        <el-tag :type="row.userType >= 3 ? 'danger' : 'info'">
          {{ row.userType >= 3 ? '管理员' : '普通用户' }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="scores"
      label="积分"
      width="80"
      sortable
    />
    <el-table-column
      prop="userState"
      label="状态"
      width="100"
    >
      <template #default="{ row }">
        <el-tag :type="row.userState === 0 ? 'success' : row.userState === 1 ? 'warning' : 'danger'">
          {{ row.userState === 0 ? '正常' : row.userState === 1 ? '禁言' : '封禁' }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column
      prop="lastLoginTime"
      label="最后登录"
      width="180"
    />
    <el-table-column
      prop="createTime"
      label="注册时间"
      width="180"
    />
    <el-table-column
      label="操作"
      width="200"
      fixed="right"
    >
      <template #default="{ row }">
        <el-button
          size="small"
          :type="row.userState === 2 ? 'success' : 'danger'"
          @click="handleStateChange(row)"
        >
          {{ row.userState === 2 ? '解封' : '封禁' }}
        </el-button>
        <el-button
          size="small"
          @click="handleMute(row)"
        >
          {{ row.userState === 1 ? '解除禁言' : '禁言' }}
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
  return { list: res.list, total: res.total }
}

const handleStateChange = async (row: TableRecord) => {
  const newState = row.userState === 2 ? 0 : 2
  await ElMessageBox.confirm(`确定要${newState === 2 ? '封禁' : '解封'}用户 "${row.nickName}" 吗？`, '提示', { type: 'warning' })
  await adminApi.updateUserState(row.userId, newState)
  ElMessage.success('操作成功')
  crudRef.value?.refresh()
}

const handleMute = async (row: TableRecord) => {
  const newState = row.userState === 1 ? 0 : 1
  await adminApi.updateUserState(row.userId, newState)
  ElMessage.success('操作成功')
  crudRef.value?.refresh()
}
</script>
