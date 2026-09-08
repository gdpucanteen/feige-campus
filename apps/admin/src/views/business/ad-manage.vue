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
          <el-tag :type="Number(row.state) === 1 ? 'success' : 'danger'">
            {{ Number(row.state) === 1 ? t('启用') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="170" show-overflow-tooltip />
      <!-- BUG-5修复: Advertisement 实体无 startTime/endTime 字段，移除恒空的时间列 -->
      <el-table-column :label="t('操作')" width="180" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="handleEdit(row)">{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            :type="Number(row.state) === 1 ? 'warning' : 'success'"
            @click="handleToggleState(row)"
          >{{ Number(row.state) === 1 ? t('禁用') : t('启用') }}</el-button>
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
        <!-- BUG-5修复: Advertisement 实体/AdvDTO 无 startTime/endTime，移除时间范围输入避免"假保存" -->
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
  state: 1,
})

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await advertisementApi.list({
      schoolId: authStore.schoolId,
      state: undefined,
      page: page.value,
      pageSize: pageSize.value,
    }) as TableRecord
    if (currentSeq !== requestSeq) return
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
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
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
  // 后端 Advertisement 已补 imageUrl/linkUrl/sort/state 别名字段（读侧），编辑回显直接可用
  form.imageUrl = row.imageUrl || ''
  form.linkUrl = row.linkUrl || ''
  form.showPosition = row.showPosition || ''
  form.sort = row.sort || 0
  form.state = Number(row.state ?? 1) === 1 ? 1 : 0
  editDialog.value = true
}

const handleSave = async () => {
  if (!form.title) {
    ElMessage.warning(t('请输入广告标题'))
    return
  }
  saving.value = true
  try {
    // BUG-5修复: 同时携带别名字段（imageUrl/linkUrl/sort/state，AdvDTO 同步后生效）
    // 与规范字段（imageUrls/advOrder/advState，当前 AdvDTO 生效），确保任何一侧先落地都不丢字段
    const payload: TableRecord = {
      title: form.title,
      imageUrl: form.imageUrl,
      imageUrls: form.imageUrl,
      linkUrl: form.linkUrl,
      showPosition: form.showPosition,
      sort: form.sort,
      advOrder: form.sort,
      state: form.state,
      advState: form.state,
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
    // BUG-5修复: state(别名)/advState(规范字段)同步切换；不盲发整行避免旧 advState 覆盖
    const next = Number(row.state ?? row.advState) === 1 ? 0 : 1
    await advertisementApi.update(String(row.id), {
      title: row.title,
      imageUrl: row.imageUrl,
      imageUrls: row.imageUrls,
      linkUrl: row.linkUrl,
      showPosition: row.showPosition,
      sort: row.sort,
      advOrder: row.advOrder,
      state: next,
      advState: next,
      schoolId: row.schoolId,
      kind: row.kind,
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
