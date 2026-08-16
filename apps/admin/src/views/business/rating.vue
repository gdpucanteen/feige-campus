﻿<template>
  <div>
    <div class="page-header">
      <h2>{{ t('评分管理') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <el-form
      :inline="true"
      style="margin-bottom: 12px"
    >
      <el-form-item :label="t('学校')">
        <el-input-number
          v-model="schoolId"
          :min="1"
          @change="handleFilter"
        />
      </el-form-item>
      <el-form-item :label="t('分类')">
        <el-select
          v-model="categoryId"
          clearable
          :placeholder="t('全部分类')"
          style="width: 160px"
          @change="handleFilter"
        >
          <el-option
            v-for="cat in categories"
            :key="cat.id"
            :label="cat.name"
            :value="cat.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item :label="t('关键词')">
        <el-input
          v-model="keyword"
          clearable
          :placeholder="t('搜索')"
          style="width: 160px"
          @clear="loadData"
          @keyup.enter="loadData"
        />
      </el-form-item>
    </el-form>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="name"
        :label="t('名称')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="categoryName"
        :label="t('分类')"
        width="120"
      />
      <el-table-column
        prop="avgScore"
        :label="t('平均分')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag type="warning">
            {{ (row.avgScore || 0).toFixed(1) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="scoreCount"
        :label="t('评分数')"
        width="100"
      />
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="row.state === 0 ? 'success' : 'danger'">
            {{ row.state === 0 ? t('正常') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无评分数据')"
    />
    <!-- ADMIN-RATING-01修复: 改为服务端分页 -->
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
      @size-change="handlePageSizeChange"
    />
  </div>
</template>
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { ratingApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
// P2: 使用 Store 替代直接读 localStorage
import { useAuthStore } from '@/stores'

const { t } = useI18n()
// P2: 从 Store 获取 schoolId，替代直接读 localStorage
const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const schoolId = ref(authStore.schoolId || 1)
const categoryId = ref<number | undefined>(undefined)
const keyword = ref('')
const categories = ref<TableRecord[]>([])

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }
const handlePageSizeChange = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    // 先加载分类
    if (categories.value.length === 0) {
      categories.value = (await ratingApi.categoryList(schoolId.value)) as TableRecord[] || []
    }
    const res = await ratingApi.objectList({ schoolId: schoolId.value, categoryId: categoryId.value, keyword: keyword.value || undefined, page: page.value, pageSize: pageSize.value })
    const data = res as { list: TableRecord[]; total: number } | TableRecord[]
    // 兼容旧版返回数组格式
    if (Array.isArray(data)) {
      tableData.value = data
      total.value = data.length
    } else {
      tableData.value = data.list || []
      total.value = data.total || 0
    }
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 20px; font-weight: 600; }</style>
