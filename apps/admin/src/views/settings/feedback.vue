<template>
  <div class="feedback-page">
    <div class="page-header">
      <h2>{{ t('用户反馈') }}</h2>
      <el-button :icon="Refresh" :loading="loading" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <el-form :inline="true" class="filters" @submit.prevent="loadData">
      <el-form-item :label="t('状态')">
        <el-select
          v-model="status"
          clearable
          :placeholder="t('全部状态')"
          style="width: 150px"
          @change="handleFilter"
        >
          <el-option :label="t('待处理')" value="pending" />
          <el-option :label="t('处理中')" value="processing" />
          <el-option :label="t('已解决')" value="resolved" />
          <el-option :label="t('已关闭')" value="closed" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button :icon="Search" type="primary" @click="loadData">{{ t('查询') }}</el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" label="ID" width="180" show-overflow-tooltip />
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="type" :label="t('类型')" width="110">
        <template #default="{ row }">
          <el-tag>{{ typeLabel(row.type) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="content" :label="t('反馈内容')" min-width="260" show-overflow-tooltip />
      <el-table-column prop="contact" :label="t('联系方式')" width="160" show-overflow-tooltip />
      <el-table-column prop="status" :label="t('状态')" width="110">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status)">{{ statusLabel(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" :label="t('提交时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="primary" @click="openReply(row)">{{ t('处理') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无反馈')" />
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      class="pagination"
      @current-change="loadData"
      @size-change="handleSizeChange"
    />

    <el-dialog v-model="dialogVisible" :title="t('处理反馈')" width="560px" destroy-on-close>
      <el-descriptions v-if="editing" :column="1" border class="detail">
        <el-descriptions-item :label="t('反馈内容')">{{ editing.content }}</el-descriptions-item>
        <el-descriptions-item :label="t('联系方式')">{{ editing.contact || t('未填写') }}</el-descriptions-item>
      </el-descriptions>
      <el-form v-if="editing" label-width="80px" class="reply-form">
        <el-form-item :label="t('状态')">
          <el-select v-model="replyForm.status" style="width: 220px">
            <el-option :label="t('待处理')" value="pending" />
            <el-option :label="t('处理中')" value="processing" />
            <el-option :label="t('已解决')" value="resolved" />
            <el-option :label="t('已关闭')" value="closed" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('回复')">
          <el-input v-model="replyForm.reply" type="textarea" :rows="5" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="saving" @click="saveReply">{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { feedbackApi, type AdminFeedback, type FeedbackStatus } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const saving = ref(false)
const status = ref<FeedbackStatus | undefined>()
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const tableData = ref<AdminFeedback[]>([])
const dialogVisible = ref(false)
const editing = ref<AdminFeedback | null>(null)
const replyForm = reactive<{ status: FeedbackStatus; reply: string }>({ status: 'pending', reply: '' })

const statusLabel = (value: unknown) => ({ pending: t('待处理'), processing: t('处理中'), resolved: t('已解决'), closed: t('已关闭') } as Record<string, string>)[String(value)] || t('未知')
const statusTagType = (value: unknown): 'warning' | 'primary' | 'success' | 'info' => ({ pending: 'warning', processing: 'primary', resolved: 'success', closed: 'info' } as Record<string, 'warning' | 'primary' | 'success' | 'info'>)[String(value)] || 'info'
const typeLabel = (value: unknown) => ({ bug: t('Bug'), suggestion: t('建议'), complaint: t('投诉'), other: t('其他') } as Record<string, string>)[String(value)] || t('其他')

const loadData = async () => {
  loading.value = true
  try {
    const result = await feedbackApi.list({ page: page.value, pageSize: pageSize.value, status: status.value })
    tableData.value = result?.list || []
    total.value = result?.total || 0
  } catch {
    tableData.value = []
    total.value = 0
    ElMessage.error(t('加载失败'))
  } finally {
    loading.value = false
  }
}

const handleFilter = () => { page.value = 1; loadData() }
const handleSizeChange = () => { page.value = 1; loadData() }

const openReply = (rawRow: unknown) => {
  const row = rawRow as AdminFeedback
  editing.value = row
  replyForm.status = (['pending', 'processing', 'resolved', 'closed'].includes(row.status) ? row.status : 'pending') as FeedbackStatus
  replyForm.reply = row.reply || ''
  dialogVisible.value = true
}

const saveReply = async () => {
  if (!editing.value) return
  saving.value = true
  try {
    await feedbackApi.update(editing.value.id, { status: replyForm.status, reply: replyForm.reply.trim() || undefined })
    ElMessage.success(t('保存成功'))
    dialogVisible.value = false
    await loadData()
  } catch {
    ElMessage.error(t('操作失败'))
  } finally {
    saving.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
.filters { margin-bottom: 12px; }
.pagination { margin-top: 16px; justify-content: flex-end; }
.detail { margin-bottom: 18px; }
</style>
