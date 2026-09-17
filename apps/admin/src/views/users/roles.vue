<template>
  <div>
    <div class="page-header">
      <h2>{{ t('角色管理') }}</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openDialog()"
      >{{ t('新增角色') }}</el-button>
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
        :label="t('角色名称')"
        width="150"
      />
      <el-table-column
        prop="desc"
        :label="t('描述')"
        min-width="200"
      />
      <el-table-column
        prop="permissions"
        :label="t('权限')"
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
        :label="t('用户数')"
        width="100"
      />
      <el-table-column
        :label="t('操作')"
        width="200"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            @click="openDialog(row)"
          >{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            type="danger"
            :disabled="row.isSystem"
            @click="handleDelete(row)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog
      v-model="showDialog"
      :title="editingId ? t('编辑角色') : t('新增角色')"
      width="560px"
    >
      <el-form label-width="100px">
        <el-form-item :label="t('角色名称')">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item :label="t('描述')">
          <el-input
            v-model="form.desc"
            type="textarea"
          />
        </el-form-item>
        <el-form-item :label="t('权限配置')">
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
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          @click="handleSave"
        >{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted, computed } from 'vue'
import { Plus, User } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import type { User as UserType } from '@/api/types'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const allPermissions = [
  { label: t('查看数据看板'), value: 'dashboard:view' },
  { label: t('内容管理'), value: 'content:manage' },
  { label: t('内容审核'), value: 'content:review' },
  { label: t('用户管理'), value: 'user:manage' },
  { label: t('业务管理'), value: 'business:manage' },
  { label: t('页面编辑'), value: 'pagebuilder:manage' },
  { label: t('系统设置'), value: 'settings:manage' },
  { label: t('数据分析'), value: 'data:view' },
]

// ADMIN-ROLES-03修复: roleDefinitions 改为 computed，确保 t() 在 i18n 就绪后才调用
// 原实现: 在 setup 顶层直接调用 t()，i18n 可能未初始化完成导致翻译缺失
const roleDefinitions = computed(() => [
  { id: '1', name: t('超级管理员'), desc: t('拥有全部权限'), userType: 3, permissions: allPermissions.map(p => p.value), isSystem: true, color: '#f56c6c' },
  { id: '2', name: t('内容管理员'), desc: t('管理帖子、评论、板块'), userType: 2, permissions: ['content:manage', 'content:review'], isSystem: false, color: '#e6a23c' },
  { id: '3', name: t('运营人员'), desc: t('管理活动、公告、广告'), userType: 1, permissions: ['business:manage', 'pagebuilder:manage'], isSystem: false, color: '#67c23a' },
  { id: '4', name: t('普通用户'), desc: t('基础浏览权限'), userType: 0, permissions: [], isSystem: true, color: '#909399' },
])

const roles = ref<TableRecord[]>([])
const roleStats = ref<TableRecord[]>([])
const loading = ref(false)
const showDialog = ref(false)
const editingId = ref('')
const form = reactive({ name: '', desc: '', permissions: [] as string[] })

// ADMIN-ROLES-01修复: 从后端加载用户统计
// 原实现串行分批查询所有用户来统计角色数量，用户量大时（10000+）需要 100 次串行请求
// 优化为并行分批查询，最多 5 个并发请求，减少总等待时间
const loadRoleStats = async () => {
  loading.value = true
  try {
    // 先获取总数
    const allUsers = await adminApi.getUsers({ page: 1, pageSize: 1 })
    const totalUsers = allUsers.total || 0

    // 初始化统计
    const counts: Record<number, number> = { 0: 0, 1: 0, 2: 0, 3: 0 }

    // ADMIN-ROLES-01修复: 并行分批查询，最多 5 个并发
    const pageSize = 100
    const pages = Math.ceil(totalUsers / pageSize)
    const MAX_CONCURRENT = 5

    for (let start = 1; start <= pages; start += MAX_CONCURRENT) {
      const batch: number[] = []
      for (let p = start; p < start + MAX_CONCURRENT && p <= pages; p++) {
        batch.push(p)
      }
      const results = await Promise.all(
        batch.map(p => adminApi.getUsers({ page: p, pageSize }).catch(() => ({ list: [] })))
      )
      results.forEach(res => {
        const list = res.list || []
        list.forEach((u: UserType) => {
          const userType = Number(u.userType ?? 0)
          counts[userType] = (counts[userType] || 0) + 1
        })
      })
    }

    // 更新角色统计
    roles.value = roleDefinitions.value.map(r => ({
      ...r,
      userCount: counts[r.userType] || 0,
    }))
    roleStats.value = roleDefinitions.value.map(r => ({
      ...r,
      count: counts[r.userType] || 0,
    }))
  } catch (e) {
    console.error('加载角色统计失败:', e)
    ElMessage.error(t('加载角色统计失败'))
  } finally {
    loading.value = false
  }
}

const openDialog = (row?: TableRecord) => {
  if (row) {
    editingId.value = String(row.id ?? '')
    Object.assign(form, { name: row.name, desc: row.desc, permissions: row.permissions || [] })
  } else {
    editingId.value = ''
    Object.assign(form, { name: '', desc: '', permissions: [] })
  }
  showDialog.value = true
}

const handleSave = () => {
  if (!form.name) { ElMessage.warning(t('请输入角色名称')); return }
  // C17修复: 角色管理为只读视图（基于 JWT userType 映射），
  // 新增/编辑角色不会持久化到后端。显示明确提示而非假装成功。
  if (editingId.value) {
    ElMessage.warning(t('角色权限为系统内置映射，暂不支持前端修改。如需调整角色权限，请联系后端管理员。'))
  } else {
    ElMessage.warning(t('当前系统角色基于 userType 字段映射，暂不支持自定义角色创建。'))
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
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
