<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { announcementApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
// FE-ANN-02修复: 引入富文本编辑器替代 textarea
import RichTextEditor from '@/views/page-builder/rich-text-editor.vue'

const { t } = useI18n()
const loading = ref(false)
const submitting = ref(false)
const tableData = ref<TableRecord[]>([])
const showDialog = ref(false)
const editingId = ref('')
const editingState = ref<number | null>(null)
const formRef = ref<FormInstance>()
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const form = reactive({ title: '', type: 1, content: '', state: 0 })

const loadData = async () => {
  loading.value = true
  try {
    const res = await announcementApi.adminList({ page: page.value, pageSize: pageSize.value })
    tableData.value = (res.list || []) as TableRecord[]
    total.value = res.total || 0
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

const openDialog = (row?: TableRecord) => {
  if (row) {
    editingId.value = String(row.id ?? '')
    editingState.value = Number(row.state ?? 0)
    Object.assign(form, { title: row.title, type: row.type, content: row.content, state: row.state })
  } else {
    editingId.value = ''
    editingState.value = null
    Object.assign(form, { title: '', type: 1, content: '', state: 0 })
  }
  showDialog.value = true
}

const handleSubmit = async () => {
  if (!form.title) { ElMessage.warning(t('请输入标题')); return }
  if (!form.content) { ElMessage.warning(t('请输入内容')); return }
  submitting.value = true
  try {
    // A4修复: 编辑时调 update，新增时调 create
    if (editingId.value) {
      await announcementApi.update(editingId.value, form)
      if (editingState.value !== form.state) {
        if (form.state === 1) await announcementApi.publish(editingId.value)
        else if (form.state === 2) await announcementApi.unpublish(editingId.value)
      }
    } else {
      const created = await announcementApi.create(form)
      if (form.state === 1 && created.id) await announcementApi.publish(created.id)
    }
    ElMessage.success(editingId.value ? t('更新成功') : t('发布成功'))
    showDialog.value = false
    loadData()
  } catch { ElMessage.error(t('操作失败')) } finally { submitting.value = false }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定删除公告"${escapeHtml(row.title)}"吗？`, t('删除确认'), { type: 'warning' })
    await announcementApi.delete(String(row.id ?? ''))
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

onMounted(loadData)
</script>
<template>
  <div>
    <div class="page-header">
      <h2>{{ t('公告管理') }}</h2>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openDialog()"
      >{{ t('发布公告') }}</el-button>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="title"
        :label="t('标题')"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column
        prop="type"
        :label="t('类型')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag>{{ row.type === 1 ? t('系统') : t('活动') }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="100"
      >
        <template #default="{ row }">
          <el-tag :type="row.state === 1 ? 'success' : 'info'">
            {{ row.state === 1 ? t('已发布') : row.state === 2 ? t('已下架') : t('草稿') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('发布时间')"
        width="180"
      />
      <el-table-column
        :label="t('操作')"
        width="200"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            @click="openDialog(row)"
          >{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleDelete(row)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty
      v-if="!loading && tableData.length === 0"
      :description="t('暂无公告')"
    />
    <div style="margin-top: 16px; text-align: right">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        @current-change="loadData"
      />
    </div>

    <el-dialog
      v-model="showDialog"
      :title="editingId ? t('编辑公告') : t('发布公告')"
      width="560px"
    >
      <el-form
        ref="formRef"
        label-width="80px"
        :model="form"
      >
        <el-form-item
          :label="t('标题')"
          required
        >
          <el-input v-model="form.title" />
        </el-form-item>
        <el-form-item :label="t('类型')">
          <el-select v-model="form.type">
            <el-option
              :label="t('系统公告')"
              :value="1"
            /><el-option
              :label="t('活动公告')"
              :value="2"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          :label="t('内容')"
          required
        >
          <!-- FE-ANN-02修复: 将 textarea 替换为富文本编辑器，支持 HTML 格式公告 -->
        <RichTextEditor
          v-model="form.content"
          :placeholder="t('请输入公告内容...')"
        />
        </el-form-item>
        <el-form-item :label="t('状态')">
          <el-select v-model="form.state">
            <el-option
              :label="t('已发布')"
              :value="1"
            /><el-option
              :label="t('草稿')"
              :value="0"
              :disabled="Boolean(editingId) && editingState !== 0"
            /><el-option
              :label="t('已下架')"
              :value="2"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          :loading="submitting"
          @click="handleSubmit"
        >
          {{ editingId ? t('更新') : t('发布') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
