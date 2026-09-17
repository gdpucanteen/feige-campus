<template>
  <div>
    <div class="page-header">
      <h2>{{ t('运营配置') }}</h2>
      <div class="header-actions">
        <el-input
          v-model="filterKeyword"
          :placeholder="t('搜索配置键')"
          style="width: 200px; margin-right: 8px"
          clearable
          @clear="loadData"
          @keyup.enter="loadData"
        />
        <el-select
          v-model="filterSchoolId"
          :placeholder="t('选择校区')"
          style="width: 180px; margin-right: 8px"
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
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
        <el-button type="success" :icon="Plus" @click="openCreate">{{ t('新增配置') }}</el-button>
      </div>
    </div>

    <el-table v-loading="loading" :data="filteredData" border stripe>
      <el-table-column prop="configKey" :label="t('配置键')" width="240" show-overflow-tooltip />
      <el-table-column prop="configValue" :label="t('配置值')" show-overflow-tooltip>
        <template #default="{ row }">
          <span v-if="isJson(row.configValue)" class="json-badge">JSON</span>
          {{ truncate(row.configValue, 100) }}
        </template>
      </el-table-column>
      <el-table-column prop="schoolId" :label="t('校区')" width="100">
        <template #default="{ row }">
          {{ row.schoolId || t('全局') }}
        </template>
      </el-table-column>
      <el-table-column prop="description" :label="t('描述')" width="200" show-overflow-tooltip />
      <el-table-column prop="updateTime" :label="t('更新时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="150" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(row)">{{ t('编辑') }}</el-button>
          <el-button size="small" type="danger" @click="handleDelete(row)">{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-empty v-if="!loading && filteredData.length === 0" :description="t('暂无配置数据')" />

    <!-- 新增/编辑对话框 -->
    <el-dialog
      v-model="showDialog"
      :title="editing.id ? t('编辑配置') : t('新增配置')"
      width="640px"
      @close="resetForm"
    >
      <el-form ref="formRef" :model="editing" :rules="formRules" label-width="100px">
        <el-form-item :label="t('配置键')" prop="configKey">
          <el-input
            v-model="editing.configKey"
            :disabled="!!editing.id"
            :placeholder="t('如: site_name, share.config.post')"
          />
        </el-form-item>
        <el-form-item :label="t('配置值')" prop="configValue">
          <el-input
            v-model="editing.configValue"
            type="textarea"
            :rows="6"
            :placeholder="t('支持纯文本或 JSON')"
          />
          <div v-if="jsonError" class="json-error">{{ jsonError }}</div>
        </el-form-item>
        <el-form-item :label="t('校区')">
          <el-select
            v-model="editing.schoolId"
            :placeholder="t('选择校区（留空=全局默认）')"
            clearable
            style="width: 100%"
          >
            <el-option
              v-for="school in schools"
              :key="String(school.id)"
              :label="String(school.schoolName ?? school.name ?? school.id)"
              :value="Number(school.id)"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('描述')">
          <el-input v-model="editing.description" :placeholder="t('配置用途说明')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { Refresh, Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { bbsConfigApi, adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const saving = ref(false)
const tableData = ref<TableRecord[]>([])
const schools = ref<TableRecord[]>([])
const filterKeyword = ref('')
const filterSchoolId = ref<number | undefined>(undefined)
const showDialog = ref(false)
const formRef = ref<FormInstance>()
const jsonError = ref('')

interface ConfigEditForm {
  id: string
  configKey: string
  configValue: string
  schoolId: number | undefined
  description: string
}

const editing = reactive<ConfigEditForm>({
  id: '',
  configKey: '',
  configValue: '',
  schoolId: undefined,
  description: '',
})

const formRules: FormRules = {
  configKey: [{ required: true, message: t('请输入配置键'), trigger: 'blur' }],
  configValue: [{ required: true, message: t('请输入配置值'), trigger: 'blur' }],
}

const filteredData = computed(() => {
  if (!filterKeyword.value) return tableData.value
  const kw = filterKeyword.value.toLowerCase()
  return tableData.value.filter(
    (item) =>
      String(item.configKey || '').toLowerCase().includes(kw) ||
      String(item.description || '').toLowerCase().includes(kw),
  )
})

const isJson = (val: unknown): boolean => {
  if (typeof val !== 'string') return false
  const trimmed = val.trim()
  return trimmed.startsWith('{') || trimmed.startsWith('[')
}

const truncate = (val: unknown, max: number): string => {
  const str = String(val ?? '')
  return str.length > max ? str.substring(0, max) + '...' : str
}

const loadSchools = async () => {
  try {
    const res = await adminApi.getAllSchools()
    schools.value = res as TableRecord[]
  } catch {
    schools.value = []
  }
}

// P1修复: 筛选变化时重新加载数据
const handleFilter = () => { loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await bbsConfigApi.list(
      filterSchoolId.value !== undefined
        ? { schoolId: filterSchoolId.value }
        : undefined,
    )
    tableData.value = (res as TableRecord[]) || []
  } catch {
    ElMessage.error(t('加载配置失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

const resetForm = () => {
  editing.id = ''
  editing.configKey = ''
  editing.configValue = ''
  editing.schoolId = undefined
  editing.description = ''
  jsonError.value = ''
}

const openCreate = () => {
  resetForm()
  showDialog.value = true
}

const openEdit = (row: TableRecord) => {
  resetForm()
  // Restrict assignment to editable fields to avoid injecting server-only properties.
  editing.id = String(row.id ?? '')
  editing.configKey = String(row.configKey ?? '')
  editing.configValue = String(row.configValue ?? '')
  editing.schoolId = row.schoolId !== null && row.schoolId !== undefined ? Number(row.schoolId) : undefined
  editing.description = String(row.description ?? '')
  showDialog.value = true
}

const validateJson = (val: string): boolean => {
  jsonError.value = ''
  if (!isJson(val)) return true
  try {
    JSON.parse(val)
    return true
  } catch (e) {
    jsonError.value = t('JSON 格式错误') + ': ' + (e as Error).message
    return false
  }
}

const handleSave = async () => {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (!valid) return

    // JSON 值校验
    if (!validateJson(editing.configValue)) return

    saving.value = true
    try {
      await bbsConfigApi.save({
        configKey: editing.configKey,
        configValue: editing.configValue,
        schoolId: editing.schoolId,
        description: editing.description || undefined,
      })
      ElMessage.success(t('保存成功'))
      showDialog.value = false
      loadData()
    } catch {
      ElMessage.error(t('保存失败'))
    } finally {
      saving.value = false
    }
  })
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(
      t('确认删除配置 {key}?', { key: row.configKey }),
      t('提示'),
      { type: 'warning' },
    )
    await bbsConfigApi.delete(String(row.configKey ?? ''), row.schoolId ? { schoolId: Number(row.schoolId) } : undefined)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch {
    // cancelled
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
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
.header-actions {
  display: flex;
  align-items: center;
}
.json-badge {
  display: inline-block;
  padding: 1px 6px;
  margin-right: 4px;
  background: var(--el-color-primary-light-8);
  color: var(--el-color-primary);
  border-radius: 3px;
  font-size: 12px;
  font-weight: 600;
}
.json-error {
  color: var(--el-color-danger);
  font-size: 12px;
  margin-top: 4px;
}
</style>
