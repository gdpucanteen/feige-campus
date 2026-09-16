<template>
  <div>
    <div class="page-header">
      <h2>{{ t('板块管理') }}</h2>
      <el-space>
        <el-select
          v-model="schoolId"
          :placeholder="t('选择学校')"
          style="width: 200px"
          @change="handleFilter"
        >
          <el-option
            v-for="s in schools"
            :key="s.schoolId"
            :label="s.schoolName"
            :value="s.schoolId"
          />
        </el-select>
        <el-button
          type="primary"
          :icon="Plus"
          :disabled="!schoolId"
          @click="openCreate"
        >{{ t('新建板块') }}</el-button>
      </el-space>
    </div>
    <el-table
      v-loading="loading"
      :data="tableData"
      stripe
      border
    >
      <el-table-column
        prop="plateId"
        :label="t('板块ID')"
        width="280"
        show-overflow-tooltip
      />
      <el-table-column
        prop="plateName"
        :label="t('板块名称')"
        min-width="120"
      />
      <el-table-column
        prop="schoolId"
        :label="t('学校ID')"
        width="80"
      />
      <el-table-column
        prop="cateId"
        :label="t('分类')"
        width="80"
      />
      <el-table-column
        prop="plateState"
        :label="t('状态')"
        width="90"
      >
        <template #default="{ row }">
          <el-tag :type="plateStateType(row.plateState)" size="small">
            {{ plateStateText(row.plateState) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="createTime"
        :label="t('创建时间')"
        width="180"
      />
      <!-- A19修复: 添加编辑/删除操作列 -->
      <el-table-column
        :label="t('操作')"
        width="280"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            size="small"
            type="primary"
            @click="handleEdit(row)"
          >{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            @click="openModerators(row)"
          >{{ t('版主') }}</el-button>
          <el-button
            v-if="Number(row.plateState) === 2"
            size="small"
            type="success"
            @click="handlePlateState(row, 0)"
          >{{ t('通过') }}</el-button>
          <el-button
            v-if="Number(row.plateState) === 2"
            size="small"
            type="warning"
            @click="handlePlateState(row, 3)"
          >{{ t('驳回') }}</el-button>
          <el-button
            size="small"
            type="danger"
            @click="handleDelete(row)"
          >{{ t('删除') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      layout="total, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @current-change="loadData"
    />
    <el-dialog
      v-model="showDialog"
      :title="editingId ? t('编辑板块') : t('新建板块')"
      width="480px"
    >
      <el-form
        :model="form"
        label-width="80px"
      >
        <el-form-item :label="t('板块名称')">
          <el-input v-model="form.plateName" />
          <div class="form-item-hint">{{ t('提示：板块名含"失物/招领/寻物"时，小程序端自动启用失物招领结构化发帖模板（丢失/捡到分类）') }}</div>
        </el-form-item>
        <el-form-item :label="t('学校ID')">
          <el-input-number
            v-model="form.schoolId"
            :min="1"
          />
        </el-form-item>
        <el-form-item :label="t('分类ID')">
          <el-input-number
            v-model="form.cateId"
            :min="0"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDialog = false">{{ t('取消') }}</el-button>
        <el-button
          type="primary"
          :loading="saving"
          @click="handleSave"
        >{{ t('保存') }}</el-button>
      </template>
    </el-dialog>

    <!-- P2-16b: 版主管理弹窗 -->
    <el-dialog
      v-model="showModDialog"
      :title="t('版主管理') + ' — ' + (modPlate?.plateName || '')"
      width="520px"
    >
      <div class="mod-appoint-row">
        <el-input
          v-model="modUserIdInput"
          :placeholder="t('输入用户ID任命版主')"
          style="flex: 1; margin-right: 8px"
        />
        <el-button
          type="primary"
          :loading="modSaving"
          @click="handleAppoint"
        >{{ t('任命') }}</el-button>
      </div>
      <el-table :data="moderators" size="small" border max-height="320">
        <el-table-column prop="userId" :label="t('用户ID')" min-width="180" show-overflow-tooltip />
        <el-table-column prop="nickName" :label="t('昵称')" min-width="120" />
        <el-table-column :label="t('类型')" width="90">
          <template #default="{ row }">
            <el-tag :type="row.isCreator ? 'success' : 'info'" size="small">
              {{ row.isCreator ? t('创建者') : t('任命') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('操作')" width="80">
          <template #default="{ row }">
            <el-button
              v-if="!row.isCreator"
              size="small"
              type="danger"
              plain
              @click="handleRemoveMod(row)"
            >{{ t('移除') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="form-item-hint" style="margin-top: 8px">{{ t('创建者天然拥有版主权限；任命版主可在小程序端对本板块帖子执行置顶/加精/折叠/删除') }}</div>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { plateApi, contentApi, adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'
import { escapeHtml } from '@/utils/frontend-helpers'
// P2: 使用 Store 替代直接读 localStorage
import { useAuthStore } from '@/stores'

const { t } = useI18n()
// P2: 从 Store 获取 schoolId
const authStore = useAuthStore()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const showDialog = ref(false)
const schoolId = ref<number>(0)
const schools = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const form = reactive({ plateName: '', schoolId: 0, cateId: 0 })
const editingId = ref('')
const saving = ref(false)

const loadSchools = async () => {
  try {
    schools.value = await contentApi.getSchools() as TableRecord[]
    if (schools.value.length > 0) {
      // P2: 从 Store 获取 schoolId，替代直接读 localStorage
      // authStore.schoolId 默认值为 1，始终为有效数字
      schoolId.value = authStore.schoolId || (schools.value[0].schoolId as number)
      loadData()
    }
  } catch { ElMessage.error(t('加载学校列表失败')) }
}

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  if (!schoolId.value) return
  loading.value = true
  try {
    const res = await plateApi.page({ schoolId: schoolId.value, page: page.value, pageSize: pageSize.value })
    tableData.value = (res?.list || []) as TableRecord[]
    total.value = res?.total || 0
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

// A19修复: 新建时重置编辑状态
const openCreate = () => {
  editingId.value = ''
  Object.assign(form, { plateName: '', schoolId: schoolId.value, cateId: 0 })
  showDialog.value = true
}

// A19修复: 添加编辑功能
const handleEdit = (row: TableRecord) => {
  editingId.value = row.plateId
  Object.assign(form, { plateName: row.plateName, schoolId: row.schoolId, cateId: row.cateId || 0 })
  showDialog.value = true
}

// P2-16b: 版主管理
const showModDialog = ref(false)
const modPlate = ref<TableRecord | null>(null)
const moderators = ref<TableRecord[]>([])
const modUserIdInput = ref('')
const modSaving = ref(false)

// P2: 自建板块审批（plateState: 0正常/2待审核/3已驳回）
const plateStateType = (s?: number) => ((s ?? 0) === 0 ? 'success' : (s ?? 0) === 2 ? 'warning' : 'danger')
const plateStateText = (s?: number) => ((s ?? 0) === 0 ? t('正常') : (s ?? 0) === 2 ? t('待审核') : t('已驳回'))

const handlePlateState = async (row: TableRecord, state: number) => {
  try {
    if (state === 3) {
      await ElMessageBox.confirm(t('驳回后该板块将不可见，确定驳回吗？'), t('驳回板块'), { type: 'warning' })
    }
    await adminApi.updatePlateState(String(row.plateId), state)
    ElMessage.success(state === 0 ? t('已通过，板块上线') : t('已驳回'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

const openModerators = async (row: TableRecord) => {
  modPlate.value = row
  modUserIdInput.value = ''
  showModDialog.value = true
  await loadModerators()
}

const loadModerators = async () => {
  if (!modPlate.value) return
  try {
    moderators.value = (await adminApi.getPlateModerators(String(modPlate.value.plateId))) as TableRecord[]
  } catch (e) {
    ElMessage.error((e as Error)?.message || t('加载失败'))
    moderators.value = []
  }
}

const handleAppoint = async () => {
  const uid = modUserIdInput.value.trim()
  if (!uid || !modPlate.value) { ElMessage.warning(t('请输入用户ID')); return }
  modSaving.value = true
  try {
    await adminApi.appointPlateModerator(String(modPlate.value.plateId), uid)
    ElMessage.success(t('已任命'))
    modUserIdInput.value = ''
    loadModerators()
  } catch (e) {
    ElMessage.error((e as Error)?.message || t('操作失败'))
  } finally {
    modSaving.value = false
  }
}

const handleRemoveMod = async (row: TableRecord) => {
  if (!modPlate.value) return
  try {
    await ElMessageBox.confirm(t('确定移除该版主吗？'), t('移除版主'), { type: 'warning' })
    await adminApi.removePlateModerator(String(modPlate.value.plateId), String(row.userId))
    ElMessage.success(t('已移除'))
    loadModerators()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error((e as Error)?.message || t('操作失败'))
  }
}

// A19修复: 统一保存（新建或编辑）
const handleSave = async () => {
  if (!form.plateName) { ElMessage.warning(t('请输入板块名称')); return }
  saving.value = true
  try {
    if (editingId.value) {
      await plateApi.update(editingId.value, { ...form, schoolId: schoolId.value })
      ElMessage.success(t('更新成功'))
    } else {
      await plateApi.create({ ...form, schoolId: schoolId.value })
      ElMessage.success(t('创建成功'))
    }
    showDialog.value = false
    editingId.value = ''
    loadData()
  } catch { ElMessage.error(t('操作失败')) } finally { saving.value = false }
}

// A19修复: 添加删除功能
const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(`确定要删除板块「${escapeHtml(row.plateName)}」吗？`, t('删除确认'), { type: 'warning' })
    await plateApi.delete(row.plateId)
    ElMessage.success(t('删除成功'))
    loadData()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(t('删除失败'))
  }
}

onMounted(loadSchools)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; } .form-item-hint { font-size: 12px; color: #999; line-height: 1.5; margin-top: 4px; }</style>
