<template>
  <div>
    <div class="page-header">
      <h2>{{ t('学校管理') }}</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openCreate"
      >{{ t('添加学校') }}</el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="schoolId"
        label="ID"
        width="60"
      />
      <el-table-column
        prop="schoolName"
        :label="t('学校名称')"
        min-width="180"
      />
      <el-table-column
        prop="appId"
        :label="t('微信AppID')"
        width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="schoolState"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.schoolState === 0 ? 'success' : 'danger'">
            {{ row.schoolState === 0 ? t('正常') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('创建时间')"
        width="180"
      />
      <!-- A12修复: 添加编辑/删除操作 -->
      <el-table-column
        :label="t('操作')"
        width="160"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            @click="handleEdit(row)"
          >{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleDelete(row)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-dialog
      v-model="showDialog"
      :title="editingId ? t('编辑学校') : t('添加学校')"
      width="480px"
    >
      <el-form
        :model="form"
        label-width="100px"
      >
        <el-form-item
          :label="t('学校名称')"
          required
        >
          <el-input v-model="form.schoolName" />
        </el-form-item>
        <el-form-item :label="t('微信AppID')">
          <el-input v-model="form.appId" />
        </el-form-item>
        <el-form-item :label="t('状态')">
          <el-switch
            v-model="form.schoolState"
            :active-value="0"
            :inactive-value="1"
            :active-text="t('正常')"
            :inactive-text="t('禁用')"
          />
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
import { ref, reactive, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { contentApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const showDialog = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({ schoolName: '', appId: '', schoolState: 0 })

const loadData = async () => {
  loading.value = true
  try {
    // ADMIN-SCHOOLS-02修复: 添加数组校验，防止 null 或非数组导致渲染崩溃
    const res = await contentApi.getSchools()
    tableData.value = Array.isArray(res) ? res as TableRecord[] : []
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

// A12修复: 新建时重置编辑状态
const openCreate = () => {
  editingId.value = null
  Object.assign(form, { schoolName: '', appId: '', schoolState: 0 })
  showDialog.value = true
}

// A12修复: 编辑学校
const handleEdit = (row: TableRecord) => {
  editingId.value = row.schoolId != null ? Number(row.schoolId) : null
  Object.assign(form, { schoolName: row.schoolName || '', appId: row.appId || '', schoolState: row.schoolState ?? 0 })
  showDialog.value = true
}

// C11修复: 后端暂无学校CRUD接口，保存/删除操作给出明确提示
const handleSave = async () => {
  if (!form.schoolName) { ElMessage.warning(t('请输入学校名称')); return }
  ElMessage.warning(t('后端暂未提供学校创建/编辑接口，请联系后端开发人员添加 SchoolController CRUD 端点后再启用此功能。'))
  showDialog.value = false
}

// C11修复: 后端暂无学校删除接口
const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要删除学校「${escapeHtml(row.schoolName)}」吗？此操作不可恢复。`, t('删除确认'), { type: 'warning' })
    ElMessage.warning(t('后端暂未提供学校删除接口，请联系后端开发人员添加对应端点。'))
  } catch {
    // 用户取消，静默处理
  }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
