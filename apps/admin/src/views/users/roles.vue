<template>
  <div>
    <div class="page-header">
      <h2>角色管理</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openDialog()"
      >
        新增角色
      </el-button>
    </div>

    <!-- 角色统计卡片 -->
    <el-row
      :gutter="16"
      style="margin-bottom: 16px"
    >
      <el-col
        v-for="role in roleStats"
        :key="role.id"
        :span="6"
      >
        <el-card shadow="hover">
          <div style="display: flex; align-items: center; justify-content: space-between">
            <div>
              <div style="font-size: 13px; color: #909399">
                {{ role.name }}
              </div>
              <div style="font-size: 28px; font-weight: 700; margin-top: 4px">
                {{ role.count }}
              </div>
            </div>
            <el-icon
              :size="32"
              :color="role.color"
            >
              <User />
            </el-icon>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 角色列表 -->
    <el-table
      v-loading="loading"
      :data="roles"
      stripe
      border
    >
      <el-table-column
        prop="name"
        label="角色名称"
        width="150"
      />
      <el-table-column
        prop="desc"
        label="描述"
        min-width="200"
      />
      <el-table-column
        prop="permissions"
        label="权限"
        min-width="300"
      >
        <template #default="{ row }">
          <el-tag
            v-for="perm in (row.permissions || [])"
            :key="perm"
            size="small"
            style="margin: 2px"
          >
            {{ perm }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="userCount"
        label="用户数"
        width="100"
      />
      <el-table-column
        label="操作"
        width="200"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            @click="openDialog(row)"
          >
            编辑
          </el-button>
          <el-button
            size="small"
            type="danger"
            :disabled="row.isSystem"
            @click="handleDelete(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog
      v-model="showDialog"
      :title="editingId ? '编辑角色' : '新增角色'"
      width="560px"
    >
      <el-form label-width="100px">
        <el-form-item label="角色名称">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input
            v-model="form.desc"
            type="textarea"
          />
        </el-form-item>
        <el-form-item label="权限配置">
          <el-checkbox-group v-model="form.permissions">
            <el-checkbox
              v-for="perm in allPermissions"
              :key="perm.value"
              :label="perm.value"
            >
              {{ perm.label }}
            </el-checkbox>
          </el-checkbox-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">
          取消
        </el-button>
        <el-button
          type="primary"
          @click="handleSave"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Plus, User } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'

const allPermissions = [
  { label: '查看数据看板', value: 'dashboard:view' },
  { label: '内容管理', value: 'content:manage' },
  { label: '内容审核', value: 'content:review' },
  { label: '用户管理', value: 'user:manage' },
  { label: '业务管理', value: 'business:manage' },
  { label: '页面编辑', value: 'pagebuilder:manage' },
  { label: '系统设置', value: 'settings:manage' },
  { label: '数据分析', value: 'data:view' },
]

// 角色定义（基于userType映射）
const roleDefinitions = [
  { id: '1', name: '超级管理员', desc: '拥有全部权限', userType: 3, permissions: allPermissions.map(p => p.value), isSystem: true, color: '#f56c6c' },
  { id: '2', name: '内容管理员', desc: '管理帖子、评论、板块', userType: 2, permissions: ['content:manage', 'content:review'], isSystem: false, color: '#e6a23c' },
  { id: '3', name: '运营人员', desc: '管理活动、公告、广告', userType: 1, permissions: ['business:manage', 'pagebuilder:manage'], isSystem: false, color: '#67c23a' },
  { id: '4', name: '普通用户', desc: '基础浏览权限', userType: 0, permissions: [], isSystem: true, color: '#909399' },
]

const roles = ref(roleDefinitions.map(r => ({ ...r, userCount: 0 })))
const roleStats = ref(roleDefinitions.map(r => ({ ...r, count: 0 })))
const loading = ref(false)
const showDialog = ref(false)
const editingId = ref('')
const form = reactive({ name: '', desc: '', permissions: [] as string[] })

// 从后端加载用户统计
const loadRoleStats = async () => {
  loading.value = true
  try {
    // 通过用户列表API获取各角色用户数
    const allUsers = await adminApi.getUsers({ page: 1, pageSize: 1 })
    const totalUsers = (allUsers as TableRecord).total || 0

    // 初始化统计
    const counts: Record<number, number> = { 0: 0, 1: 0, 2: 0, 3: 0 }

    // 分批查询各类型用户数量（每批100条）
    const pageSize = 100
    const pages = Math.ceil(totalUsers / pageSize)
    for (let p = 1; p <= pages; p++) {
      const res = await adminApi.getUsers({ page: p, pageSize })
      const list = res.list || []
      list.forEach((u: TableRecord) => {
        const userType = Number(u.userType ?? 0)
        counts[userType] = (counts[userType] || 0) + 1
      })
    }

    // 更新角色统计
    roles.value = roleDefinitions.map(r => ({
      ...r,
      userCount: counts[r.userType] || 0,
    }))
    roleStats.value = roleDefinitions.map(r => ({
      ...r,
      count: counts[r.userType] || 0,
    }))
  } catch (e) {
    console.error('加载角色统计失败:', e)
    ElMessage.error('加载角色统计失败')
  } finally {
    loading.value = false
  }
}

const openDialog = (row?: TableRecord) => {
  if (row) {
    editingId.value = row.id
    Object.assign(form, { name: row.name, desc: row.desc, permissions: row.permissions || [] })
  } else {
    editingId.value = ''
    Object.assign(form, { name: '', desc: '', permissions: [] })
  }
  showDialog.value = true
}

const handleSave = () => {
  if (!form.name) { ElMessage.warning('请输入角色名称'); return }
  // C17修复: 角色管理为只读视图（基于 JWT userType 映射），
  // 新增/编辑角色不会持久化到后端。显示明确提示而非假装成功。
  if (editingId.value) {
    ElMessage.warning('角色权限为系统内置映射，暂不支持前端修改。如需调整角色权限，请联系后端管理员。')
  } else {
    ElMessage.warning('当前系统角色基于 userType 字段映射，暂不支持自定义角色创建。')
  }
  showDialog.value = false
}

const handleDelete = async (row: TableRecord) => {
  // C17修复: 角色为系统内置，不支持删除
  ElMessage.warning(`角色"${row.name}"为系统内置角色，不支持删除。`)
}

onMounted(() => {
  loadRoleStats()
})
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
