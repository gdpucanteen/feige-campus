<template>
  <div>
    <div class="page-header">
      <h2>{{ t('板块管理') }}</h2>
      <el-space>
        <el-select
          v-model="schoolId"
          :placeholder="t('选择学校')"
          style="width: 200px"
          @change="handleFilter"
        >
          <el-option
            v-for="s in schools"
            :key="s.schoolId"
            :label="s.schoolName"
            :value="s.schoolId"
          />
        </el-select>
        <el-button
          type="primary"
          :icon="Plus"
          :disabled="!schoolId"
          @click="openCreate"
        >{{ t('新建板块') }}</el-button>
      </el-space>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="plateId"
        :label="t('板块ID')"
        width="280"
        show-overflow-tooltip
      />
      <el-table-column
        prop="plateName"
        :label="t('板块名称')"
        min-width="120"
      />
      <el-table-column
        prop="schoolId"
        :label="t('学校ID')"
        width="80"
      />
      <el-table-column
        prop="cateId"
        :label="t('分类')"
        width="80"
      />
      <el-table-column
        prop="createTime"
        :label="t('创建时间')"
        width="180"
      />
      <!-- A19修复: 添加编辑/删除操作列 -->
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
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
    />
    <el-dialog
      v-model="showDialog"
      :title="editingId ? t('编辑板块') : t('新建板块')"
      width="480px"
    >
      <el-form
        :model="form"
        label-width="80px"
      >
        <el-form-item :label="t('板块名称')">
          <el-input v-model="form.plateName" />
          <div class="form-item-hint">{{ t('提示：板块名含"失物/招领/寻物"时，小程序端自动启用失物招领结构化发帖模板（丢失/捡到分类）') }}</div>
        </el-form-item>
        <el-form-item :label="t('学校ID')">
          <el-input-number
            v-model="form.schoolId"
            :min="1"
          />
        </el-form-item>
        <el-form-item :label="t('分类ID')">
          <el-input-number
            v-model="form.cateId"
            :min="0"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          :loading="saving"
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
import { plateApi, contentApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
// P2: 使用 Store 替代直接读 localStorage
import { useAuthStore } from '@/stores'

const { t } = useI18n()
// P2: 从 Store 获取 schoolId
const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const showDialog = ref(false)
const schoolId = ref<number>(0)
const schools = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const form = reactive({ plateName: '', schoolId: 0, cateId: 0 })
const editingId = ref('')
const saving = ref(false)

const loadSchools = async () => {
  try {
    schools.value = await contentApi.getSchools() as TableRecord[]
    if (schools.value.length > 0) {
      // P2: 从 Store 获取 schoolId，替代直接读 localStorage
      // authStore.schoolId 默认值为 1，始终为有效数字
      schoolId.value = authStore.schoolId || (schools.value[0].schoolId as number)
      loadData()
    }
  } catch { ElMessage.error(t('加载学校列表失败')) }
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  if (!schoolId.value) return
  loading.value = true
  try {
    const res = await plateApi.page({ schoolId: schoolId.value, page: page.value, pageSize: pageSize.value })
    tableData.value = (res?.list || []) as TableRecord[]
    total.value = res?.total || 0
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

// A19修复: 新建时重置编辑状态
const openCreate = () => {
  editingId.value = ''
  Object.assign(form, { plateName: '', schoolId: schoolId.value, cateId: 0 })
  showDialog.value = true
}

// A19修复: 添加编辑功能
const handleEdit = (row: TableRecord) => {
  editingId.value = row.plateId
  Object.assign(form, { plateName: row.plateName, schoolId: row.schoolId, cateId: row.cateId || 0 })
  showDialog.value = true
}

// A19修复: 统一保存（新建或编辑）
const handleSave = async () => {
  if (!form.plateName) { ElMessage.warning(t('请输入板块名称')); return }
  saving.value = true
  try {
    if (editingId.value) {
      await plateApi.update(editingId.value, { ...form, schoolId: schoolId.value })
      ElMessage.success(t('更新成功'))
    } else {
      await plateApi.create({ ...form, schoolId: schoolId.value })
      ElMessage.success(t('创建成功'))
    }
    showDialog.value = false
    editingId.value = ''
    loadData()
  } catch { ElMessage.error(t('操作失败')) } finally { saving.value = false }
}

// A19修复: 添加删除功能
const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要删除板块「${escapeHtml(row.plateName)}」吗？`, t('删除确认'), { type: 'warning' })
    await plateApi.delete(row.plateId)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

onMounted(loadSchools)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; } .form-item-hint { font-size: 12px; color: #999; line-height: 1.5; margin-top: 4px; }</style>
