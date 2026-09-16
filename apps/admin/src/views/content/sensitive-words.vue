<template>
  <div>
    <!-- 页头 -->
    <div class="page-header">
      <div class="page-header__left">
        <h2>{{ t('敏感词管理') }}</h2>
      </div>
      <div class="page-header__right">
        <el-select
          v-model="filterCategory"
          :placeholder="t('全部分类')"
          clearable
          style="width: 140px"
          @change="handleSearch"
        >
          <el-option
            v-for="opt in categoryOptions"
            :key="opt.value"
            :label="t(opt.label)"
            :value="opt.value"
          />
        </el-select>
        <el-select
          v-model="filterState"
          :placeholder="t('全部状态')"
          clearable
          style="width: 120px"
          @change="handleSearch"
        >
          <el-option :label="t('启用')" :value="0" />
          <el-option :label="t('禁用')" :value="1" />
        </el-select>
        <el-input
          v-model="keyword"
          :placeholder="t('搜索敏感词')"
          style="width: 240px"
          clearable
          @clear="handleSearch"
          @keyup.enter="handleSearch"
        >
          <template #append>
            <el-button :icon="Search" @click="handleSearch" />
          </template>
        </el-input>
        <el-button type="primary" :icon="Plus" @click="showAddDialog">
          {{ t('新增敏感词') }}
        </el-button>
        <el-button type="success" :icon="Upload" @click="showBatchDialog">
          {{ t('批量导入') }}
        </el-button>
      </div>
    </div>

    <!-- 表格 -->
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="word" :label="t('敏感词')" min-width="200" show-overflow-tooltip />
      <el-table-column prop="category" :label="t('分类')" width="120">
        <template #default="{ row }">
          <el-tag :type="categoryTagType(row.category)">
            {{ categoryLabel(row.category) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.state === 0 ? 'success' : 'info'">
            {{ row.state === 0 ? t('启用') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" />
      <el-table-column prop="updateTime" :label="t('更新时间')" width="180" />
      <el-table-column :label="t('操作')" width="200" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.state === 0"
            size="small"
            type="warning"
            @click="handleToggleState(row as SensitiveWordItem, 1)"
          >{{ t('禁用') }}</el-button>
          <el-button
            v-else
            size="small"
            type="success"
            @click="handleToggleState(row as SensitiveWordItem, 0)"
          >{{ t('启用') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleDelete(row as SensitiveWordItem)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, sizes, prev, pager, next"
      :page-sizes="[10, 20, 50, 100]"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
      @size-change="handleSizeChange"
    />

    <!-- 新增/编辑弹窗 -->
    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? t('编辑敏感词') : t('新增敏感词')"
      width="500px"
    >
      <el-form :model="form" label-width="80px">
        <el-form-item :label="t('敏感词')">
          <el-input v-model="form.word" :placeholder="t('请输入敏感词')" />
        </el-form-item>
        <el-form-item :label="t('分类')">
          <el-select v-model="form.category" :placeholder="t('选择分类')" style="width: 100%">
            <el-option
              v-for="opt in categoryOptions"
              :key="opt.value"
              :label="t(opt.label)"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('状态')">
          <el-radio-group v-model="form.state">
            <el-radio :value="0">{{ t('启用') }}</el-radio>
            <el-radio :value="1">{{ t('禁用') }}</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">
          {{ t('确定') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 批量导入弹窗 -->
    <el-dialog
      v-model="batchDialogVisible"
      :title="t('批量导入敏感词')"
      width="600px"
    >
      <el-form :model="batchForm" label-width="80px">
        <el-form-item :label="t('分类')">
          <el-select v-model="batchForm.category" :placeholder="t('选择分类')" style="width: 100%">
            <el-option
              v-for="opt in categoryOptions"
              :key="opt.value"
              :label="t(opt.label)"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('词列表')">
          <el-input
            v-model="batchForm.wordsText"
            type="textarea"
            :rows="10"
            :placeholder="t('每行一个敏感词')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchDialogVisible = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="handleBatchSubmit">
          {{ t('导入') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Plus, Upload } from '@element-plus/icons-vue'
import { adminApi } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

interface SensitiveWordItem {
  id: string
  word: string
  category: string
  state: number
  createTime: string
  updateTime: string
}

const categoryOptions = [
  { value: 'political', label: '政治' },
  { value: 'adult', label: '色情' },
  { value: 'violence', label: '暴力' },
  { value: 'spam', label: '广告' },
  { value: 'privacy', label: '隐私' },
  { value: 'other', label: '其他' },
]

const categoryLabel = (cat: string): string => {
  const found = categoryOptions.find(o => o.value === cat)
  return found ? t(found.label) : t('其他')
}

const categoryTagType = (cat: string): 'danger' | 'warning' | 'info' | 'success' | 'primary' => {
  const map: Record<string, 'danger' | 'warning' | 'info' | 'success' | 'primary'> = {
    political: 'danger',
    adult: 'danger',
    violence: 'warning',
    spam: 'info',
    privacy: 'warning',
    other: 'primary',
  }
  return map[cat] || 'primary'
}

// 表格数据
const loading = ref(false)
const tableData = ref<SensitiveWordItem[]>([])
const keyword = ref('')
const filterCategory = ref('')
const filterState = ref<number | ''>('')
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const params: Record<string, string | number | boolean | undefined> = {
      page: page.value,
      pageSize: pageSize.value,
    }
    if (keyword.value) params.keyword = keyword.value
    if (filterCategory.value) params.category = filterCategory.value
    if (filterState.value !== '') params.state = filterState.value

    const res = await adminApi.getSensitiveWords(params as { page: number; pageSize: number; keyword?: string; category?: string; state?: number })
    if (currentSeq !== requestSeq) return
    const data = res as unknown as { list: SensitiveWordItem[]; total: number }
    tableData.value = data.list || []
    total.value = data.total || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleSizeChange = () => {
  page.value = 1
  loadData()
}

const handleSearch = () => {
  page.value = 1
  loadData()
}

// 新增/编辑
const dialogVisible = ref(false)
const editingId = ref('')
const submitting = ref(false)
const form = ref({ word: '', category: 'other', state: 0 })

const showAddDialog = () => {
  editingId.value = ''
  form.value = { word: '', category: 'other', state: 0 }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!form.value.word.trim()) {
    ElMessage.warning(t('敏感词不能为空'))
    return
  }
  submitting.value = true
  try {
    if (editingId.value) {
      await adminApi.updateSensitiveWord(editingId.value, { ...form.value })
    } else {
      await adminApi.addSensitiveWord({ ...form.value })
    }
    ElMessage.success(t('操作成功'))
    dialogVisible.value = false
    loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  } finally {
    submitting.value = false
  }
}

// 启用/禁用
const handleToggleState = async (row: SensitiveWordItem, state: number) => {
  try {
    await adminApi.updateSensitiveWord(row.id, { state })
    ElMessage.success(t('操作成功'))
    loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

// 删除
const handleDelete = async (row: SensitiveWordItem) => {
  await ElMessageBox.confirm(t('确认删除该敏感词？'), t('删除'), { type: 'warning' })
  try {
    await adminApi.deleteSensitiveWord(row.id)
    ElMessage.success(t('已删除'))
    loadData()
  } catch {
    ElMessage.error(t('删除失败'))
  }
}

// 批量导入
const batchDialogVisible = ref(false)
const batchForm = ref({ category: 'other', wordsText: '' })

const showBatchDialog = () => {
  batchForm.value = { category: 'other', wordsText: '' }
  batchDialogVisible.value = true
}

const handleBatchSubmit = async () => {
  const words = batchForm.value.wordsText
    .split('\n')
    .map(w => w.trim())
    .filter(w => w.length > 0)

  if (words.length === 0) {
    ElMessage.warning(t('请输入至少一个敏感词'))
    return
  }

  submitting.value = true
  try {
    const count = await adminApi.batchImportSensitiveWords({
      words,
      category: batchForm.value.category,
    })
    ElMessage.success(t('成功导入') + ` ${count} ` + t('个敏感词'))
    batchDialogVisible.value = false
    loadData()
  } catch {
    ElMessage.error(t('导入失败'))
  } finally {
    submitting.value = false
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
.page-header__left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.page-header__right {
  display: flex;
  align-items: center;
  gap: 12px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
</style>
