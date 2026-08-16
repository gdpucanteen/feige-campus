﻿<template>
  <div>
    <div class="page-header">
      <h2>{{ t('课程管理') }}</h2>
      <div class="header-actions">
        <el-select
          v-model="selectedSchoolId"
          :placeholder="t('选择校区')"
          style="width: 180px; margin-right: 12px"
          @change="handleFilter"
        >
          <el-option
            v-for="school in schools"
            :key="school.id"
            :label="school.schoolName || school.name || String(school.id)"
            :value="Number(school.id)"
          />
        </el-select>
        <el-upload :show-file-list="false" :before-upload="handleBeforeUpload" accept=".xlsx,.xls">
          <el-button type="primary" :icon="Upload">{{ t('导入Excel') }}</el-button>
        </el-upload>
      </div>
    </div>
    <el-table v-loading="loading" :data="pagedData" stripe border>
      <el-table-column prop="id" :label="t('课程ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="courseName" :label="t('课程名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="courseCode" :label="t('课程代码')" width="120" show-overflow-tooltip />
      <el-table-column prop="teacherName" :label="t('教师')" width="120" show-overflow-tooltip />
      <el-table-column prop="location" :label="t('地点')" width="140" show-overflow-tooltip />
      <el-table-column prop="weekDay" :label="t('星期')" width="80" />
      <el-table-column :label="t('节次')" width="100">
        <template #default="{ row }">
          {{ row.sectionStart }}-{{ row.sectionEnd }}
        </template>
      </el-table-column>
      <el-table-column :label="t('周次')" width="100">
        <template #default="{ row }">
          {{ row.startWeek }}-{{ row.endWeek }}
        </template>
      </el-table-column>
      <el-table-column prop="credits" :label="t('学分')" width="80" />
      <el-table-column prop="courseType" :label="t('类型')" width="80" />
      <el-table-column :label="t('操作')" width="100" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="danger" @click="handleDelete(row.id)">{{ t('删除') }}</el-button>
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
      @size-change="onPageChange"
      @current-change="onPageChange"
    />
    <el-empty v-if="!loading && pagedData.length === 0" :description="t('暂无课程数据')" />
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Upload } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { courseImportApi, operationApi, adminApi } from '@/api'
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

// 校区筛选器
const schools = ref<TableRecord[]>([])
const selectedSchoolId = ref<number>(authStore.schoolId || 1)

// 客户端分页（后端 course/list 不支持分页参数）
const pagedData = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return tableData.value.slice(start, start + pageSize.value)
})

const loadSchools = async () => {
  try {
    const res = await adminApi.getAllSchools()
    schools.value = res as TableRecord[]
  } catch {
    schools.value = []
  }
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    // 使用选中的校区 ID，不再硬编码 0
    const res = await operationApi.courseList(selectedSchoolId.value) as unknown as TableRecord[]
    tableData.value = Array.isArray(res) ? res : ((res as TableRecord)?.list || [])
    total.value = tableData.value.length
    page.value = 1
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

const onPageChange = () => {
  // 客户端分页，无需重新请求
}

const handleBeforeUpload = async (file: File) => {
  // ADMIN-COURSE-01修复: 添加文件校验和完整异常捕获
  const isValidType = file.name.endsWith('.xlsx') || file.name.endsWith('.xls')
  if (!isValidType) {
    ElMessage.error(t('仅支持 .xlsx 和 .xls 格式'))
    return false
  }
  // 文件大小限制 10MB
  if (file.size > 10 * 1024 * 1024) {
    ElMessage.error(t('文件大小不能超过10MB'))
    return false
  }
  try {
    await courseImportApi.importExcel(file)
    ElMessage.success(t('导入成功'))
    loadData()
  } catch (e: unknown) {
    // ADMIN-COURSE-01修复: 捕获并展示具体错误信息
    const errorMsg = e instanceof Error ? e.message : String(e)
    ElMessage.error(t('导入失败') + ': ' + errorMsg)
  }
  return false // 阻止默认上传行为
}

const handleDelete = async (courseId: string) => {
  try {
    await ElMessageBox.confirm(t('确定删除此课程吗？'), t('提示'), { type: 'warning' })
    await operationApi.courseDelete(courseId)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

onMounted(() => {
  loadSchools()
  loadData()
})
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
.header-actions { display: flex; align-items: center; }
</style>
