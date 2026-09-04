<template>
  <div class="crud-table">
    <!-- 页头：标题 + 搜索 + 额外操作按钮 -->
    <div class="crud-header">
      <div class="crud-header__left">
        <h2>{{ title }}</h2>
      </div>
      <div class="crud-header__right">
        <slot name="header-extra" />
        <el-input
          v-if="searchable"
          v-model="keyword"
          :placeholder="searchPlaceholder"
          class="crud-search"
          clearable
          @clear="handleSearch"
          @keyup.enter="handleSearch"
        >
          <template #append>
            <el-button
              :icon="Search"
              @click="handleSearch"
            />
          </template>
        </el-input>
      </div>
    </div>

    <!-- 表格：圆角容器 -->
    <div class="crud-table-wrapper">
      <el-table
        v-loading="loading"
        :data="tableData"
        class="crud-el-table"
      >
        <slot />
      </el-table>
    </div>

    <!-- 分页 -->
    <div
      v-if="showPagination"
      class="crud-pagination"
    >
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :layout="paginationLayout"
        :page-sizes="pageSizes"
        @current-change="loadData"
        @size-change="handleSizeChange"
      />
    </div>
  </div>
</template>

<script setup lang="ts" generic="T extends Record<string, any>">
import { ref, onMounted, type Ref } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

/** 分页查询结果类型 */
export interface PageResult<T> {
  list: T[]
  total: number
}

/** CrudTable Props */
const props = withDefaults(defineProps<{
  /** 页面标题 */
  title: string
  /** 数据加载函数 */
  fetchFn: (params: { page: number; pageSize: number; keyword?: string }) => Promise<PageResult<T>>
  /** 搜索框占位文本 */
  searchPlaceholder?: string
  /** 是否显示搜索框 */
  searchable?: boolean
  /** 是否显示分页 */
  showPagination?: boolean
  /** 分页布局 */
  paginationLayout?: string
  /** 可选每页条数 */
  pageSizes?: number[]
  /** 加载失败提示文案 */
  errorMsg?: string
}>(), {
  searchPlaceholder: '搜索',
  searchable: true,
  showPagination: true,
  paginationLayout: 'total, sizes, prev, pager, next',
  pageSizes: () => [10, 20, 50, 100],
  errorMsg: '加载失败',
})

const loading = ref(false)
const tableData = ref<T[]>([]) as Ref<T[]>
const keyword = ref('')
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)

// 请求序号守卫，防止慢旧响应覆盖新响应
let requestSeq = 0

/** 加载数据 */
const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await props.fetchFn({
      page: page.value,
      pageSize: pageSize.value,
      keyword: keyword.value || undefined,
    })
    if (currentSeq !== requestSeq) return
    tableData.value = res.list
    total.value = res.total
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(props.errorMsg)
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

/** size-change 时重置到第一页 */
const handleSizeChange = () => {
  page.value = 1
  loadData()
}

/** 搜索（重置到第一页） */
const handleSearch = () => {
  page.value = 1
  loadData()
}

/** 刷新（保持当前页） */
const refresh = () => loadData()

/** 重置并刷新 */
const reset = () => {
  keyword.value = ''
  page.value = 1
  loadData()
}

onMounted(loadData)

defineExpose({ refresh, reset, loadData })
</script>

<style scoped>
/* ─── 页头 ──────────────────────────────────────────── */
.crud-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--feige-space-5);
}

.crud-header__left {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3);
}

.crud-header__right {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3);
}

.crud-header h2 {
  font-size: 24px;
  font-weight: 700;
  color: var(--feige-text-primary);
  letter-spacing: -0.5px;
}

/* ─── 搜索框 ────────────────────────────────────────── */
.crud-search {
  width: 280px;
}

.crud-search :deep(.el-input__wrapper) {
  border-radius: var(--feige-radius-lg) !important;
  height: 40px;
}

.crud-search :deep(.el-input-group__append) {
  background: transparent;
  border-radius: 0 var(--feige-radius-lg) var(--feige-radius-lg) 0 !important;
  box-shadow: none !important;
}

.crud-search :deep(.el-input-group__append .el-button) {
  border-radius: 0 var(--feige-radius-lg) var(--feige-radius-lg) 0;
}

/* ─── 表格容器 ──────────────────────────────────────── */
.crud-table-wrapper {
  border-radius: var(--feige-radius-lg);
  overflow: hidden;
  border: 1px solid var(--feige-border-color);
  background: #fff;
}

.crud-el-table {
  --el-table-border: none;
}

.crud-el-table :deep(.el-table__header-wrapper th.el-table__cell) {
  background: rgba(16, 24, 40, 0.02);
}

/* ─── 分页 ──────────────────────────────────────────── */
.crud-pagination {
  display: flex;
  justify-content: flex-end;
  padding: var(--feige-space-4) var(--feige-space-2) 0;
}

/* ─── 暗色适配 ───────────────────────────────────────── */
html.dark .crud-header h2 {
  color: #f0f1f3;
}

html.dark .crud-table-wrapper {
  background: rgba(255, 255, 255, 0.03);
  border-color: rgba(255, 255, 255, 0.06);
}

html.dark .crud-el-table :deep(.el-table__header-wrapper th.el-table__cell) {
  background: rgba(255, 255, 255, 0.03);
}
</style>
