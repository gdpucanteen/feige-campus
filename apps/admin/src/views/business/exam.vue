<template>
  <div>
    <div class="page-header">
      <h2>{{ t('题库管理') }}</h2>
      <el-space>
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">{{ t('新增题目') }}</el-button>
      </el-space>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" :label="t('ID')" width="60" />
      <el-table-column prop="question" :label="t('题目')" min-width="200" show-overflow-tooltip />
      <el-table-column prop="options" :label="t('选项')" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <span>{{ formatOptions(row.options) }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="correctAnswer" :label="t('正确答案')" width="100" />
      <el-table-column prop="isActive" :label="t('启用状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.isActive === 1 ? 'success' : 'danger'">
            {{ row.isActive === 1 ? t('启用') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="170" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="handleEdit(row)">{{ t('编辑') }}</el-button>
          <el-button size="small" type="danger" @click="handleDelete(row)">{{ t('删除') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无题目')" />

    <!-- 编辑/新增对话框 -->
    <el-dialog v-model="editDialog" :title="editing ? t('编辑题目') : t('新增题目')" width="640px">
      <el-form :model="form" label-width="100px">
        <el-form-item :label="t('题目')">
          <el-input v-model="form.question" type="textarea" :rows="3" :placeholder="t('请输入题目内容')" />
        </el-form-item>
        <el-form-item :label="t('选项')">
          <el-input
            v-model="form.options"
            type="textarea"
            :rows="4"
            :placeholder="t('每行一个选项，格式: A.选项内容')"
          />
        </el-form-item>
        <el-form-item :label="t('正确答案')">
          <el-input v-model="form.correctAnswer" :placeholder="t('如: A')" style="width: 200px" />
        </el-form-item>
        <el-form-item :label="t('启用状态')">
          <el-switch v-model="form.isActive" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editDialog = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Refresh, Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { examineApi } from '@/api'
import type { TableRecord } from '@/api'
import { useAuthStore } from '@/stores'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

const editDialog = ref(false)
const editing = ref(false)
const saving = ref(false)
const form = reactive({
  id: '' as string | number,
  question: '',
  options: '',
  correctAnswer: '',
  isActive: 1,
})

const formatOptions = (options: string): string => {
  if (!options) return t('无')
  try {
    const parsed = JSON.parse(options)
    if (Array.isArray(parsed)) return parsed.join(' | ')
    return options
  } catch {
    return options
  }
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await examineApi.list({ page: page.value, pageSize: pageSize.value, schoolId: authStore.schoolId }) as TableRecord
    if (currentSeq !== requestSeq) return
    tableData.value = (res as TableRecord)?.list || []
    total.value = (res as TableRecord)?.total || tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const resetForm = () => {
  form.id = ''
  form.question = ''
  form.options = ''
  form.correctAnswer = ''
  form.isActive = 1
}

const openCreate = () => {
  editing.value = false
  resetForm()
  editDialog.value = true
}

const handleEdit = (row: TableRecord) => {
  editing.value = true
  form.id = row.id
  form.question = row.question || ''
  form.options = row.options || ''
  form.correctAnswer = row.correctAnswer || ''
  form.isActive = row.isActive ?? 1
  editDialog.value = true
}

const handleSave = async () => {
  if (!form.question) {
    ElMessage.warning(t('请输入题目内容'))
    return
  }
  saving.value = true
  try {
    if (editing.value && form.id) {
      await examineApi.update(String(form.id), {
        question: form.question,
        options: form.options,
        correctAnswer: form.correctAnswer,
        isActive: form.isActive,
        schoolId: authStore.schoolId,
      })
    } else {
      await examineApi.create({
        question: form.question,
        options: form.options,
        correctAnswer: form.correctAnswer,
        isActive: form.isActive,
        schoolId: authStore.schoolId,
      })
    }
    ElMessage.success(t('保存成功'))
    editDialog.value = false
    loadData()
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    saving.value = false
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确定删除该题目吗？'), t('提示'), { type: 'warning' })
    await examineApi.delete(String(row.id))
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

onMounted(loadData)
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
</style>
