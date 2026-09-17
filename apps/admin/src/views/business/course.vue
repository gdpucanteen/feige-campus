<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh, Upload } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { operationApi, courseImportApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const keyword = ref('')
const page = ref(1)
const pageSize = ref(20)
const schoolId = ref(0)

// BUG-18修复: 查询按钮 — 关键词为客户端过滤，重置到第一页即可生效
const handleFilter = () => { page.value = 1 }

// 客户端关键词过滤
const filteredData = computed(() => {
  if (!keyword.value) return tableData.value
  const kw = keyword.value.toLowerCase()
  return tableData.value.filter((item: TableRecord) =>
    String(item.courseName || '').toLowerCase().includes(kw) ||
    String(item.teacherName || '').toLowerCase().includes(kw)
  )
})

// BUG-18修复: 分页器原来只改 page 变量、表格从不切片（纯装饰）；
// 增加切片实现真分页，并监听页码/条数变化
const pagedData = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredData.value.slice(start, start + pageSize.value)
})
const handlePageChange = () => { /* v-model 已更新 page */ }
const handleSizeChange = () => { page.value = 1 }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await operationApi.courseAdminList({ schoolId: schoolId.value || undefined, keyword: keyword.value || undefined, page: 1, pageSize: 100 })
    if (currentSeq !== requestSeq) return
    tableData.value = Array.isArray(res?.list) ? res.list as TableRecord[] : []
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

// ADMIN-COURSE-01修复: before-upload 添加文件类型/大小校验，异常完整捕获
const handleBeforeUpload = async (file: File) => {
  // 文件类型校验
  const fileName = file.name.toLowerCase()
  if (!fileName.endsWith('.xls') && !fileName.endsWith('.xlsx')) {
    ElMessage.error(t('仅支持 Excel 文件 (.xls, .xlsx)'))
    return false
  }
  // 文件大小校验（最大 10MB）
  if (file.size > 10 * 1024 * 1024) {
    ElMessage.error(t('文件大小不能超过 10MB'))
    return false
  }
  try {
    ElMessage.info(t('正在导入课表...'))
    const res = await courseImportApi.importExcel(file)
    const count = Array.isArray(res) ? res.length : 0
    ElMessage.success(t('成功导入') + count + t('门课程'))
    await loadData()
  } catch (e) {
    // ADMIN-COURSE-01修复: catch 中展示具体错误信息
    const msg = e instanceof Error ? e.message : t('导入失败')
    ElMessage.error(msg)
  }
  // 返回 false 阻止 el-upload 默认上传行为
  return false
}

const handleUploadError = (err: Error) => {
  ElMessage.error(t('上传失败') + ': ' + err.message)
}

const handleDelete = (row: TableRecord) => {
  const courseId = String(row.id || row.courseId || '')
  if (!courseId) {
    ElMessage.warning(t('无法获取课程ID'))
    return
  }
  ElMessageBox.confirm(t('确认删除此课程？'), t('提示'), { type: 'warning' })
    .then(async () => {
      try {
        await operationApi.courseDelete(courseId)
        ElMessage.success(t('删除成功'))
        loadData()
      } catch {
        ElMessage.error(t('删除失败'))
      }
    })
    .catch(() => { /* 用户取消 */ })
}

const weekDayText = (day: unknown): string => {
  const d = Number(day)
  const map: Record<number, string> = { 1: t('周一'), 2: t('周二'), 3: t('周三'), 4: t('周四'), 5: t('周五'), 6: t('周六'), 7: t('周日') }
  return map[d] ?? '-'
}

onMounted(loadData)
</script>

<template>
  <div>
    <div class="page-header">
      <h2>{{ t('课程管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <!-- 工具栏 -->
    <div class="toolbar">
      <el-input v-model="keyword" :placeholder="t('搜索课程名称/教师')" clearable style="width: 280px" @keyup.enter="handleFilter" />
      <el-button type="primary" @click="handleFilter">{{ t('查询') }}</el-button>
      <!-- ADMIN-COURSE-01修复: before-upload 中添加完整校验和错误捕获 -->
      <el-upload
        :show-file-list="false"
        :before-upload="handleBeforeUpload"
        :on-error="handleUploadError"
        accept=".xls,.xlsx"
      >
        <el-button type="success" :icon="Upload">{{ t('Excel导入课表') }}</el-button>
      </el-upload>
    </div>

    <!-- 课程表格 -->
    <el-table v-loading="loading" :data="pagedData" stripe border>
      <el-table-column prop="courseName" :label="t('课程名称')" min-width="180" show-overflow-tooltip />
      <el-table-column prop="courseCode" :label="t('课程代码')" width="140" show-overflow-tooltip />
      <el-table-column prop="teacherName" :label="t('教师')" width="120" show-overflow-tooltip />
      <el-table-column prop="credits" :label="t('学分')" width="80" />
      <el-table-column prop="courseType" :label="t('课程类型')" width="120" show-overflow-tooltip />
      <el-table-column prop="weekDay" :label="t('星期')" width="80">
        <template #default="{ row }">
          {{ weekDayText(row.weekDay) }}
        </template>
      </el-table-column>
      <el-table-column :label="t('节次')" width="100">
        <template #default="{ row }">
          {{ row.sectionStart }}-{{ row.sectionEnd }}
        </template>
      </el-table-column>
      <el-table-column prop="location" :label="t('教室')" width="120" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="100" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="danger" @click="handleDelete(row)">{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 客户端分页 -->
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="filteredData.length"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="handlePageChange"
      @size-change="handleSizeChange"
    />
    <el-empty v-if="!loading && filteredData.length === 0" :description="t('暂无课程数据')" />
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
.toolbar {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  align-items: center;
}
</style>
