<template>
  <div>
    <!-- 页头：标题 + 搜索 + 额外操作按钮 -->
    <div class="page-header">
      <div class="page-header__left">
        <h2>{{ title }}</h2>
      </div>
      <div class="page-header__right">
        <slot name="header-extra" />
        <el-input
          v-if="searchable"
          v-model="keyword"
          :placeholder="searchPlaceholder"
          style="width: 240px"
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

    <!-- 表格：列由父组件通过默认插槽定义 -->
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <slot />
    </el-table>

    <!-- 分页 -->
    <el-pagination
      v-if="showPagination"
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :layout="paginationLayout"
      :page-sizes="pageSizes"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
      @size-change="loadData"
    />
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

/** 加载数据 */
const loadData = async () => {
  loading.value = true
  try {
    const res = await props.fetchFn({
      page: page.value,
      pageSize: pageSize.value,
      keyword: keyword.value || undefined,
    })
    tableData.value = res.list
    total.value = res.total
  } catch {
    ElMessage.error(props.errorMsg)
  } finally {
    loading.value = false
  }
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
  font-size: 20px;
  font-weight: 600;
}
</style>
