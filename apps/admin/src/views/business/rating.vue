<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { ratingApi, getCurrentSchoolId } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const keyword = ref('')
const categoryId = ref<number | undefined>(undefined)
const categories = ref<TableRecord[]>([])

// 评分详情弹窗
const scoreDialogVisible = ref(false)
const scoreLoading = ref(false)
const scoreList = ref<TableRecord[]>([])
const currentObjectId = ref('')

const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

async function loadData() {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // ADMIN-RATING-01修复: 使用服务端分页，不再全量加载
    // BUG-14修复: 原硬编码 schoolId:0 与 JWT 校验冲突（学校管理员恒 403），改取当前登录学校
    const res = await ratingApi.objectList({
      schoolId: getCurrentSchoolId(),
      categoryId: categoryId.value,
      keyword: keyword.value || undefined,
      page: page.value,
      pageSize: pageSize.value,
    }) as unknown as { list?: TableRecord[]; total?: number } | null

    if (currentSeq !== requestSeq) return
    tableData.value = Array.isArray(res?.list) ? res!.list : []
    total.value = (typeof res?.total === 'number' ? res!.total : tableData.value.length) || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const loadCategories = async () => {
  try {
    // BUG-14修复: 同上，schoolId 与 JWT 对齐
    const res = await ratingApi.categoryList(getCurrentSchoolId()) as unknown
    categories.value = Array.isArray(res) ? res as TableRecord[] : []
  } catch {
    categories.value = []
  }
}

const viewScores = (row: TableRecord) => {
  currentObjectId.value = String(row.objectId || row.id || '')
  scoreDialogVisible.value = true
}

const loadScores = async () => {
  if (!currentObjectId.value) return
  scoreLoading.value = true
  try {
    const res = await ratingApi.scoreList(Number(currentObjectId.value)) as unknown
    scoreList.value = Array.isArray(res) ? res as TableRecord[] : []
  } catch {
    ElMessage.error(t('加载评分详情失败'))
    scoreList.value = []
  } finally {
    scoreLoading.value = false
  }
}

const formatScore = (val: unknown): string => {
  const n = Number(val)
  return isNaN(n) ? '-' : n.toFixed(1)
}

const scoreTagType = (val: unknown): 'success' | 'warning' | 'info' | 'danger' => {
  const n = Number(val)
  if (isNaN(n)) return 'info'
  if (n >= 4) return 'success'
  if (n >= 3) return 'warning'
  if (n > 0) return 'danger'
  return 'info'
}

onMounted(() => {
  loadCategories()
  loadData()
})
</script>

<template>
  <div>
    <div class="page-header">
      <h2>{{ t('评分管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <!-- 筛选 -->
    <div class="filter-bar">
      <el-select v-model="categoryId" :placeholder="t('选择分类')" clearable style="width: 200px" @change="handleFilter">
        <el-option v-for="cat in categories" :key="cat.categoryId" :label="cat?.name ?? t('未知')" :value="cat.categoryId" />
      </el-select>
      <el-input v-model="keyword" :placeholder="t('搜索评分对象')" clearable style="width: 260px" @keyup.enter="handleFilter" />
      <el-button type="primary" @click="handleFilter">{{ t('查询') }}</el-button>
    </div>

    <!-- 评分对象表格 -->
    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="objectName" :label="t('对象名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="categoryName" :label="t('分类')" width="140" show-overflow-tooltip />
      <el-table-column prop="averageScore" :label="t('平均分')" width="100">
        <template #default="{ row }">
          <el-tag :type="scoreTagType(row.averageScore)">{{ formatScore(row.averageScore) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="ratingCount" :label="t('评分人数')" width="100" />
      <el-table-column prop="likeCount" :label="t('点赞数')" width="100" />
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="viewScores(row)">{{ t('查看评分') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无评分对象')" />

    <!-- 评分详情弹窗 -->
    <el-dialog v-model="scoreDialogVisible" :title="t('评分详情')" width="700px" @open="loadScores">
      <el-table v-loading="scoreLoading" :data="scoreList" stripe max-height="400">
        <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
        <el-table-column prop="score" :label="t('评分')" width="80">
          <template #default="{ row }">
            <el-rate v-model="row.score" disabled />
          </template>
        </el-table-column>
        <el-table-column prop="comment" :label="t('评论')" min-width="200" show-overflow-tooltip />
        <el-table-column prop="likeCount" :label="t('点赞')" width="80" />
        <el-table-column prop="createTime" :label="t('时间')" width="180" show-overflow-tooltip />
      </el-table>
    </el-dialog>
  </div>
</template>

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
.filter-bar {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
}
</style>
