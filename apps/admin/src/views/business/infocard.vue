<template>
  <div>
    <div class="page-header">
      <h2>{{ t('信息卡片管理') }}</h2>
      <el-space>
        <el-input
          v-model="filterKeyword"
          :placeholder="t('搜索标题')"
          clearable
          style="width: 200px"
          @change="handleFilter"
        />
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
      </el-space>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" :label="t('卡片ID')" width="80" />
      <el-table-column prop="title" :label="t('标题')" min-width="160" show-overflow-tooltip />
      <el-table-column prop="content" :label="t('内容')" min-width="200" show-overflow-tooltip />
      <el-table-column prop="kind" :label="t('类型')" width="100">
        <template #default="{ row }">
          <el-tag :type="kindTagType(row.kind)">{{ kindText(row.kind) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="imageUrl" :label="t('图片')" width="80">
        <template #default="{ row }">
          <el-image
            v-if="row.imageUrl"
            :src="row.imageUrl"
            fit="cover"
            style="width: 40px; height: 40px; border-radius: 4px"
          />
          <span v-else>{{ t('无') }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="linkUrl" :label="t('跳转链接')" min-width="160" show-overflow-tooltip />
      <el-table-column prop="sort" :label="t('排序')" width="80" />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.state === 1 ? 'success' : 'danger'">
            {{ row.state === 1 ? t('启用') : t('禁用') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('操作')" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="handleEdit(row)">{{ t('编辑') }}</el-button>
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无信息卡片')" />

    <!-- 编辑对话框 -->
    <el-dialog v-model="editDialog" :title="editing ? t('编辑卡片') : t('新增卡片')" width="600px">
      <el-form :model="form" label-width="100px">
        <el-form-item :label="t('标题')">
          <el-input v-model="form.title" :placeholder="t('请输入卡片标题')" />
        </el-form-item>
        <el-form-item :label="t('内容')">
          <el-input v-model="form.content" type="textarea" :rows="3" :placeholder="t('请输入卡片内容')" />
        </el-form-item>
        <el-form-item :label="t('类型')">
          <el-select v-model="form.kind" style="width: 200px">
            <el-option :label="t('普通')" :value="0" />
            <el-option :label="t('通知')" :value="1" />
            <el-option :label="t('活动')" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('图片')">
          <el-input v-model="form.imageUrl" :placeholder="t('图片URL')" />
        </el-form-item>
        <el-form-item :label="t('跳转链接')">
          <el-input v-model="form.linkUrl" :placeholder="t('点击卡片跳转的链接')" />
        </el-form-item>
        <el-form-item :label="t('排序')">
          <el-input-number v-model="form.sort" :min="0" />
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
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { infocardApi } from '@/api'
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
const filterKeyword = ref('')

const editDialog = ref(false)
const editing = ref(false)
const saving = ref(false)
const form = reactive({
  id: '' as string | number,
  title: '',
  content: '',
  kind: 0,
  imageUrl: '',
  linkUrl: '',
  sort: 0,
  state: 1,
})

const kindText = (k: number) => ({ 0: t('普通'), 1: t('通知'), 2: t('活动') }[k] ?? t('其他'))
const kindTagType = (k: number) => ({ 0: 'primary', 1: 'warning', 2: 'success' } as const)[k] ?? 'info'

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await infocardApi.list({ schoolId: authStore.schoolId }) as TableRecord[]
    if (currentSeq !== requestSeq) return
    let list = (res || []) as TableRecord[]
    if (filterKeyword.value) {
      list = list.filter((item: TableRecord) =>
        (item.title || '').includes(filterKeyword.value) ||
        (item.content || '').includes(filterKeyword.value)
      )
    }
    total.value = list.length
    const start = (page.value - 1) * pageSize.value
    tableData.value = list.slice(start, start + pageSize.value)
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleEdit = (row: TableRecord) => {
  editing.value = true
  form.id = row.id
  form.title = row.title || ''
  form.content = row.content || ''
  form.kind = row.kind ?? 0
  form.imageUrl = row.imageUrl || ''
  form.linkUrl = row.linkUrl || ''
  form.sort = row.sort || 0
  form.state = row.state ?? 1
  editDialog.value = true
}

const handleSave = async () => {
  if (!form.title) {
    ElMessage.warning(t('请输入卡片标题'))
    return
  }
  saving.value = true
  try {
    if (editing.value && form.id) {
      await infocardApi.update(String(form.id), {
        title: form.title,
        content: form.content,
        kind: form.kind,
        imageUrl: form.imageUrl,
        linkUrl: form.linkUrl,
        sort: form.sort,
        state: form.state,
        schoolId: authStore.schoolId,
      })
    } else {
      await infocardApi.create({
        title: form.title,
        content: form.content,
        kind: form.kind,
        imageUrl: form.imageUrl,
        linkUrl: form.linkUrl,
        sort: form.sort,
        state: form.state,
        schoolId: authStore.schoolId,
      })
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

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确定删除该信息卡片吗？'), t('提示'), { type: 'warning' })
    await infocardApi.delete(String(row.id))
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
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
</style>
