<template>
  <div>
    <div class="page-header">
      <h2>{{ t('学校管理') }}</h2>
      <div class="header-actions">
        <el-input
          v-model="keyword"
          class="search-input"
          clearable
          :placeholder="t('搜索学校名称或AppID')"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
        <el-button type="primary" :icon="Plus" @click="openCreate">{{ t('添加学校') }}</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="schoolId" label="ID" width="80" />
      <el-table-column prop="schoolName" :label="t('学校名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="appId" :label="t('微信AppID')" min-width="200" show-overflow-tooltip />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="Number(row.state) === 0 ? 'success' : 'danger'">
            {{ Number(row.state) === 0 ? t('正常') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" />
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="primary" @click="handleEdit(row)">{{ t('编辑') }}</el-button>
          <el-button size="small" type="danger" @click="handleDelete(row)">{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @current-change="handlePageChange"
        @size-change="handleSizeChange"
      />
    </div>

    <el-dialog v-model="showDialog" :title="editingId === null ? t('添加学校') : t('编辑学校')" width="480px">
      <el-form :model="form" label-width="100px">
        <el-form-item :label="t('学校名称')" required>
          <el-input v-model="form.schoolName" maxlength="100" show-word-limit />
        </el-form-item>
        <el-form-item :label="t('微信AppID')">
          <el-input v-model="form.appId" maxlength="100" />
        </el-form-item>
        <el-form-item :label="t('状态')">
          <el-switch
            v-model="form.state"
            :active-value="0"
            :inactive-value="1"
            :active-text="t('正常')"
            :inactive-text="t('禁用')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSave">{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { adminApi } from '@/api'
import { useI18n } from 'vue-i18n'

interface SchoolRow {
  schoolId: number
  schoolName: string
  appId?: string
  state?: number
  createTime?: string
}

interface SchoolForm {
  schoolName: string
  appId: string
  state: number
}

const { t } = useI18n()
const loading = ref(false)
const submitting = ref(false)
const tableData = ref<SchoolRow[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const showDialog = ref(false)
const editingId = ref<number | null>(null)
const form = reactive<SchoolForm>({ schoolName: '', appId: '', state: 0 })

const resetForm = () => {
  editingId.value = null
  form.schoolName = ''
  form.appId = ''
  form.state = 0
}

const loadData = async () => {
  loading.value = true
  try {
    const response = await adminApi.getSchools({
      page: page.value,
      pageSize: pageSize.value,
      keyword: keyword.value.trim() || undefined,
    })
    const payload = response as unknown as { list?: unknown; records?: unknown; total?: unknown } | null
    const rows = Array.isArray(payload)
      ? payload
      : Array.isArray(payload?.list)
        ? payload.list
        : Array.isArray(payload?.records)
          ? payload.records
          : []
    tableData.value = rows.filter((row): row is SchoolRow => {
      if (!row || typeof row !== 'object') return false
      const value = row as Partial<SchoolRow>
      return Number.isFinite(Number(value.schoolId)) && typeof value.schoolName === 'string'
    }).map((row) => ({
      ...row,
      schoolId: Number(row.schoolId),
      state: Number(row.state ?? 0),
    }))
    total.value = Number(payload && !Array.isArray(payload) ? payload.total : tableData.value.length) || 0
  } catch {
    tableData.value = []
    total.value = 0
    ElMessage.error(t('加载失败'))
  } finally {
    loading.value = false
  }
}

const handleSearch = () => {
  page.value = 1
  void loadData()
}

const handlePageChange = (nextPage: number) => {
  page.value = nextPage
  void loadData()
}

const handleSizeChange = (nextSize: number) => {
  pageSize.value = nextSize
  page.value = 1
  void loadData()
}

const openCreate = () => {
  resetForm()
  showDialog.value = true
}

const handleEdit = (row: Record<string, unknown>) => {
  const id = Number(row.schoolId)
  if (!Number.isInteger(id) || id <= 0) return
  editingId.value = id
  form.schoolName = String(row.schoolName ?? '')
  form.appId = String(row.appId ?? '')
  form.state = Number(row.state ?? 0) === 0 ? 0 : 1
  showDialog.value = true
}

const handleSave = async () => {
  const schoolName = form.schoolName.trim()
  if (!schoolName) {
    ElMessage.warning(t('请输入学校名称'))
    return
  }
  submitting.value = true
  try {
    const data = { schoolName, appId: form.appId.trim(), state: form.state === 0 ? 0 : 1 }
    if (editingId.value === null) {
      await adminApi.createSchool(data)
      ElMessage.success(t('创建成功'))
    } else {
      await adminApi.updateSchool(editingId.value, data)
      ElMessage.success(t('更新成功'))
    }
    showDialog.value = false
    await loadData()
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    submitting.value = false
  }
}

const handleDelete = async (row: Record<string, unknown>) => {
  const id = Number(row.schoolId)
  if (!Number.isInteger(id) || id <= 0) return
  try {
    await ElMessageBox.confirm(
      t('确认删除学校 {name}？', { name: String(row.schoolName ?? '') }),
      t('删除确认'),
      { type: 'warning' },
    )
    await adminApi.deleteSchool(id)
    ElMessage.success(t('删除成功'))
    if (tableData.value.length === 1 && page.value > 1) page.value -= 1
    await loadData()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(t('删除失败'))
  }
}

onMounted(() => { void loadData() })
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; gap: 16px; margin-bottom: 16px; }
.page-header h2 { margin: 0; font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
.header-actions { display: flex; align-items: center; gap: 12px; }
.search-input { width: 260px; }
.pagination-wrap { display: flex; justify-content: flex-end; padding: 16px 0; }
@media (max-width: 768px) {
  .page-header { align-items: stretch; flex-direction: column; }
  .header-actions { flex-wrap: wrap; }
  .search-input { flex: 1; min-width: 180px; }
}
</style>
