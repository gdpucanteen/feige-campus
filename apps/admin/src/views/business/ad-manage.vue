<template>
  <div>
    <div class="page-header">
      <h2>{{ t('广告管理') }}</h2>
      <el-space>
        <el-input
          v-model="filterPosition"
          :placeholder="t('展示位置筛选')"
          clearable
          style="width: 180px"
          @change="handleFilter"
        />
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
      </el-space>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" :label="t('广告ID')" width="80" />
      <el-table-column prop="title" :label="t('广告标题')" min-width="160" show-overflow-tooltip />
      <el-table-column prop="imageUrl" :label="t('广告图片')" width="100">
        <template #default="{ row }">
          <el-image
            v-if="row.imageUrl"
            :src="row.imageUrl"
            :preview-src-list="[row.imageUrl]"
            fit="cover"
            style="width: 60px; height: 40px; border-radius: 4px"
          />
          <span v-else>{{ t('无') }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="linkUrl" :label="t('跳转链接')" min-width="160" show-overflow-tooltip />
      <el-table-column prop="showPosition" :label="t('展示位置')" width="120" show-overflow-tooltip />
      <el-table-column prop="sort" :label="t('排序')" width="80" />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.state === 1 ? 'success' : 'danger'">
            {{ row.state === 1 ? t('启用') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="startTime" :label="t('开始时间')" width="170" show-overflow-tooltip />
      <el-table-column prop="endTime" :label="t('结束时间')" width="170" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="180" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="handleEdit(row)">{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            :type="row.state === 1 ? 'warning' : 'success'"
            @click="handleToggleState(row)"
          >{{ row.state === 1 ? t('禁用') : t('启用') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无广告数据')" />

    <!-- 编辑对话框 -->
    <el-dialog v-model="editDialog" :title="editing ? t('编辑广告') : t('新增广告')" width="600px">
      <el-form :model="form" label-width="100px">
        <el-form-item :label="t('广告标题')">
          <el-input v-model="form.title" :placeholder="t('请输入广告标题')" />
        </el-form-item>
        <!-- ADMIN-ADV-01修复: 支持图片上传组件与手动 URL 输入双模式，降低拼 URL 出错率 -->
        <el-form-item :label="t('广告图片')">
          <el-input v-model="form.imageUrl" :placeholder="t('请输入图片URL或上传')">
            <template #append>
              <el-upload
                :show-file-list="false"
                :before-upload="handleUploadImage"
                accept="image/*"
              >
                <el-button :icon="Upload" size="small">{{ t('上传') }}</el-button>
              </el-upload>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item :label="t('跳转链接')">
          <el-input v-model="form.linkUrl" :placeholder="t('请输入跳转链接')" />
        </el-form-item>
        <el-form-item :label="t('展示位置')">
          <el-input v-model="form.showPosition" :placeholder="t('如: home_banner, detail_banner')" />
        </el-form-item>
        <el-form-item :label="t('排序')">
          <el-input-number v-model="form.sort" :min="0" />
        </el-form-item>
        <el-form-item :label="t('时间范围')">
          <el-date-picker
            v-model="form.dateRange"
            type="datetimerange"
            :range-separator="t('至')"
            :start-placeholder="t('开始时间')"
            :end-placeholder="t('结束时间')"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('状态')">
          <el-switch v-model="form.state" :active-value="1" :inactive-value="0" />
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
import { Refresh, Upload } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { advertisementApi, ossApi } from '@/api'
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
const filterPosition = ref('')

const editDialog = ref(false)
const editing = ref(false)
const saving = ref(false)
const form = reactive({
  id: '',
  title: '',
  imageUrl: '',
  linkUrl: '',
  showPosition: '',
  sort: 0,
  dateRange: [] as string[],
  state: 1,
})

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await advertisementApi.list({
      schoolId: authStore.schoolId,
      state: undefined,
      page: page.value,
      pageSize: pageSize.value,
    }) as TableRecord
    const data = res as TableRecord
    tableData.value = data?.list || []
    total.value = data?.total || tableData.value.length
    // 前端过滤展示位置（后端未支持 showPosition 筛选）
    if (filterPosition.value) {
      tableData.value = tableData.value.filter((item: TableRecord) =>
        (item.showPosition || '').includes(filterPosition.value)
      )
      total.value = tableData.value.length
    }
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    loading.value = false
  }
}

// ADMIN-ADV-01修复: 图片上传处理函数，上传成功后自动填充 imageUrl
const handleUploadImage = async (file: File) => {
  try {
    const res = await ossApi.uploadImage(file, 'advertisement') as unknown as string
    if (res) {
      form.imageUrl = res
      ElMessage.success(t('上传成功'))
    } else {
      ElMessage.error(t('上传失败，未返回URL'))
    }
  } catch {
    ElMessage.error(t('上传失败'))
  }
  return false // 阻止 el-upload 默认上传行为
}

const handleEdit = (row: TableRecord) => {
  editing.value = true
  form.id = row.id || ''
  form.title = row.title || ''
  form.imageUrl = row.imageUrl || ''
  form.linkUrl = row.linkUrl || ''
  form.showPosition = row.showPosition || ''
  form.sort = row.sort || 0
  form.dateRange = [row.startTime || '', row.endTime || ''].filter(Boolean)
  form.state = row.state ?? 1
  editDialog.value = true
}

const handleSave = async () => {
  if (!form.title) {
    ElMessage.warning(t('请输入广告标题'))
    return
  }
  saving.value = true
  try {
    const payload: TableRecord = {
      title: form.title,
      imageUrl: form.imageUrl,
      linkUrl: form.linkUrl,
      showPosition: form.showPosition,
      sort: form.sort,
      startTime: form.dateRange?.[0],
      endTime: form.dateRange?.[1],
      state: form.state,
      schoolId: authStore.schoolId,
    }
    if (editing.value && form.id) {
      await advertisementApi.update(String(form.id), payload)
    } else {
      await advertisementApi.create(payload)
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

const handleToggleState = async (row: TableRecord) => {
  try {
    await advertisementApi.update(String(row.id), {
      ...row,
      state: row.state === 1 ? 0 : 1,
    })
    ElMessage.success(t('操作成功'))
    loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确定删除该广告吗？'), t('提示'), { type: 'warning' })
    if (row.id) {
      await advertisementApi.delete(String(row.id))
    }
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
  font-size: 20px;
  font-weight: 600;
}
</style>
