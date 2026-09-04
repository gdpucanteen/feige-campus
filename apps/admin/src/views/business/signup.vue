<template>
  <div>
    <div class="page-header">
      <h2>{{ t('报名活动管理') }}</h2>
      <el-space>
        <el-select
          v-model="filterKind"
          :placeholder="t('全部')"
          clearable
          style="width: 140px"
          @change="handleFilter"
        >
          <el-option
            :label="t('报名活动')"
            :value="0"
          />
          <el-option
            :label="t('公告')"
            :value="99"
          />
        </el-select>
        <el-select
          v-model="filterState"
          :placeholder="t('状态')"
          clearable
          style="width: 120px"
          @change="handleFilter"
        >
          <el-option
            :label="t('进行中')"
            :value="0"
          />
          <el-option
            :label="t('已结束')"
            :value="1"
          />
        </el-select>
        <el-button
          type="primary"
          :icon="Plus"
          @click="openCreateDialog"
        >{{ t('创建活动') }}</el-button>
      </el-space>
    </div>

    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="title"
        :label="t('活动名称')"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        prop="kind"
        :label="t('类型')"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="row.kind === 99 ? 'info' : 'success'">
            {{ row.kind === 99 ? t('公告') : t('报名') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="ownerName"
        :label="t('发起人')"
        width="100"
      />
      <el-table-column
        prop="signupCount"
        :label="t('报名人数')"
        width="100"
      />
      <el-table-column
        prop="startTime"
        :label="t('开始时间')"
        width="160"
      />
      <el-table-column
        prop="endTime"
        :label="t('结束时间')"
        width="160"
      />
      <el-table-column
        prop="state"
        :label="t('状态')"
        width="80"
      >
        <template #default="{ row }">
          <el-tag :type="row.state === 0 ? 'success' : 'info'">
            {{ row.state === 0 ? t('进行中') : t('已结束') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        :label="t('操作')"
        width="200"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            @click="viewDetail(row)"
          >{{ t('详情') }}</el-button>
          <el-button
            size="small"
            type="warning"
            @click="viewSignups(row)"
          >{{ t('报名名单') }}</el-button>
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
      :description="t('暂无报名活动')"
    />

    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
    />

    <!-- 创建活动对话框 -->
    <el-dialog
      v-model="showDialog"
      :title="t('创建活动')"
      width="600px"
    >
      <el-form
        :model="form"
        label-width="100px"
      >
        <el-form-item :label="t('活动名称')">
          <el-input
            v-model="form.title"
            :placeholder="t('请输入活动名称')"
          />
        </el-form-item>
        <el-form-item :label="t('活动类型')">
          <el-select
            v-model="form.kind"
            style="width: 100%"
          >
            <el-option
              :label="t('报名活动')"
              :value="0"
            />
            <el-option
              :label="t('公告')"
              :value="99"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('活动时间')">
          <el-date-picker
            v-model="form.dateRange"
            type="datetimerange"
            :range-separator="t('至')"
            :start-placeholder="t('开始时间')"
            :end-placeholder="t('结束时间')"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item :label="t('地点')">
          <el-input
            v-model="form.location"
            :placeholder="t('活动地点')"
          />
        </el-form-item>
        <el-form-item :label="t('人数上限')">
          <el-input-number
            v-model="form.maxCount"
            :min="0"
            placeholder="0"
          />
          <span style="margin-left: 8px; color: #999">{{ t('0 = 不限') }}</span>
        </el-form-item>
        <el-form-item :label="t('仅校友')">
          <el-switch v-model="form.alumniOnly" />
        </el-form-item>
        <el-form-item :label="t('活动描述')">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="4"
            :placeholder="t('活动描述')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          :loading="creating"
          @click="handleCreate"
        >{{ t('创建') }}</el-button>
      </template>
    </el-dialog>

    <!-- 报名名单对话框 -->
    <el-dialog
      v-model="showSignups"
      :title="t('报名名单')"
      width="600px"
    >
      <el-table
        :data="signupList"
        stripe
      >
        <el-table-column
          prop="nickName"
          :label="t('姓名')"
          width="120"
        />
        <el-table-column
          prop="phone"
          :label="t('手机号')"
          width="140"
        />
        <el-table-column
          prop="signupTime"
          :label="t('报名时间')"
        />
        <el-table-column
          prop="state"
          :label="t('状态')"
          width="80"
        >
          <template #default="{ row }">
            <el-tag :type="row.state === 1 ? 'success' : 'info'">
              {{ row.state === 1 ? t('已确认') : t('待确认') }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { operationApi } from '@/api'
import type { TableRecord } from '@/api'
import { useAuthStore } from '@/stores'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const showDialog = ref(false)
const showSignups = ref(false)
const signupList = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const filterKind = ref<number | undefined>(undefined)
const filterState = ref<number | undefined>(undefined)

const creating = ref(false)
const form = reactive({
  title: '',
  kind: 0,
  dateRange: [] as string[],
  location: '',
  maxCount: 0,
  alumniOnly: false,
  content: '',
})

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await operationApi.signupList({
      kind: filterKind.value,
      state: filterState.value,
      schoolId: authStore.schoolId,
      pageNum: page.value,
      pageSize: pageSize.value,
    }) as TableRecord
    tableData.value = Array.isArray(res?.list) ? res.list : (Array.isArray(res) ? res : [])
    total.value = res.total || tableData.value.length
  } catch (e) { ElMessage.error((e as Error)?.message || t('加载失败'))
  } finally {
    loading.value = false
  }
}

const openCreateDialog = () => {
  form.title = ''
  form.kind = 0
  form.dateRange = []
  form.location = ''
  form.maxCount = 0
  form.alumniOnly = false
  form.content = ''
  showDialog.value = true
}

const handleCreate = async () => {
  if (!form.title) {
    ElMessage.warning(t('请输入活动名称'))
    return
  }
  creating.value = true
  try {
    await operationApi.signupCreate({
      title: form.title,
      kind: form.kind,
      schoolId: authStore.schoolId,
      startTime: form.dateRange?.[0],
      endTime: form.dateRange?.[1],
      location: form.location,
      maxCount: form.maxCount,
      alumniOnly: form.alumniOnly ? 1 : 0,
      content: form.content,
    })
    ElMessage.success(t('创建成功'))
    showDialog.value = false
    loadData()
  } catch (e) { ElMessage.error((e as Error)?.message || t('创建失败'))
  } finally { creating.value = false }
}

const viewDetail = (row: TableRecord) => {
  ElMessageBox.alert(row.content || t('无描述'), row.title || t('活动详情'))
}

const viewSignups = async (row: TableRecord) => {
  try {
    // 通过活动详情获取报名信息
    const res = await operationApi.signupDetail(row.id || row.activityId) as TableRecord
    signupList.value = res.signups || res.signupList || []
    showSignups.value = true
  } catch {
    ElMessage.info(t('暂无报名数据'))
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确定删除该活动？'), t('提示'), { type: 'warning' })
    // A5修复: 原代码误调 courseDelete（课程删除），改为 signupDelete（报名活动删除）
    await operationApi.signupDelete(row.id || row.activityId)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch { // 用户取消删除操作，静默处理
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
