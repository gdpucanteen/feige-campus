<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const filterState = ref(-1)
const filterSchoolId = ref(-1)
const filterKeyword = ref('')
const schools = ref<TableRecord[]>([])
let requestSeq = 0

// ADMIN-VERIFY-02修复: 使用 Map 查找学校名称，替代每次遍历
const schoolMap = new Map<number, string>()
const buildSchoolMap = () => {
  schoolMap.clear()
  for (const s of schools.value) {
    const id = Number(s.id ?? s.schoolId)
    const name = String(s.schoolName ?? s.name ?? '')
    if (id && name) schoolMap.set(id, name)
  }
}
const getSchoolName = (schoolId: unknown): string => {
  const id = Number(schoolId)
  return schoolMap.get(id) ?? '-'
}

// BUG-13修复: 后端 /v1/admin/certification/list 仅支持 page/pageSize/schoolId/state，
// 不存在 keyword 参数（原样忽略导致"假搜索"）。改为对当前页已加载数据按姓名/学号客户端过滤并明示。
const displayData = computed(() => {
  const kw = filterKeyword.value.trim().toLowerCase()
  if (!kw) return tableData.value
  return tableData.value.filter((row) => {
    const name = String(row.realName ?? '').toLowerCase()
    const stuNum = String(row.stuNum ?? '').toLowerCase()
    return name.includes(kw) || stuNum.includes(kw)
  })
})

const handleFilter = () => { page.value = 1; loadData() }

async function loadData() {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await adminApi.getVerifications({
      page: page.value,
      pageSize: pageSize.value,
      state: filterState.value >= 0 ? filterState.value : undefined,
      schoolId: filterSchoolId.value > 0 ? filterSchoolId.value : undefined,
    }) as unknown as { list?: TableRecord[]; total?: number } | null

    if (currentSeq !== requestSeq) return
    tableData.value = Array.isArray(res?.list) ? res!.list : []
    total.value = (typeof res?.total === 'number' ? res!.total : tableData.value.length) || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

/** 证件照使用记录维度的缓存键，避免 CDN/浏览器复用旧用户图片。 */
const verificationImageUrl = (row: TableRecord): string => {
  const raw = String(row.idCardUrl || '').trim()
  if (!raw) return ''
  const version = encodeURIComponent(String(row.updateTime || row.createTime || row.id || '1'))
  return `${raw}${raw.includes('?') ? '&' : '?'}verificationVersion=${version}`
}

const loadSchools = async () => {
  try {
    const res = await adminApi.getAllSchools() as unknown
    if (Array.isArray(res)) {
      schools.value = res as TableRecord[]
      buildSchoolMap()
    }
  } catch {
    schools.value = []
  }
}

// ADMIN-VERIFY-01修复: 通过认证前添加确认框
const handleApprove = (row: TableRecord) => {
  const id = String(row.id || '')
  if (!id) {
    ElMessage.warning(t('无法获取记录ID'))
    return
  }
  ElMessageBox.confirm(t('确认通过此认证申请？'), t('提示'), { type: 'warning' })
    .then(async () => {
      try {
        await adminApi.approveVerification(id)
        ElMessage.success(t('已通过'))
        loadData()
      } catch {
        ElMessage.error(t('操作失败'))
      }
    })
    .catch(() => { /* 用户取消 */ })
}

const handleReject = (row: TableRecord) => {
  const id = String(row.id || '')
  if (!id) {
    ElMessage.warning(t('无法获取记录ID'))
    return
  }
  ElMessageBox.prompt(t('请输入拒绝原因'), t('拒绝认证'), { type: 'warning' })
    .then(async ({ value }) => {
      try {
        await adminApi.rejectVerification(id, value)
        ElMessage.success(t('已拒绝'))
        loadData()
      } catch {
        ElMessage.error(t('操作失败'))
      }
    })
    .catch(() => { /* 用户取消 */ })
}

const stateText = (state: unknown): string => {
  const s = Number(state)
  const map: Record<number, string> = { 0: t('待审核'), 1: t('已通过'), 2: t('已拒绝') }
  return map[s] ?? t('未知')
}

const stateTagType = (state: unknown): 'success' | 'warning' | 'info' | 'danger' => {
  const s = Number(state)
  const map: Record<number, 'success' | 'warning' | 'info' | 'danger'> = {
    0: 'warning',
    1: 'success',
    2: 'danger',
  }
  return map[s] ?? 'info'
}

/** JSON clients may receive enum values as strings; keep action visibility aligned with stateText. */
const isPending = (state: unknown): boolean => state === 0 || state === '0'

onMounted(() => {
  loadSchools()
  loadData()
})
</script>

<template>
  <div>
    <div class="page-header">
      <h2>{{ t('学生认证审核') }}</h2>
      <div class="header-actions">
        <el-radio-group v-model="filterState" @change="handleFilter">
          <el-radio-button :value="-1">{{ t('全部') }}</el-radio-button>
          <el-radio-button :value="0">{{ t('待审核') }}</el-radio-button>
          <el-radio-button :value="1">{{ t('已通过') }}</el-radio-button>
          <el-radio-button :value="2">{{ t('已拒绝') }}</el-radio-button>
        </el-radio-group>
        <el-select
          v-model="filterSchoolId"
          clearable
          :placeholder="t('全部学校')"
          style="width: 180px; margin-left: 12px"
          @change="handleFilter"
        >
          <el-option :label="t('全部学校')" :value="-1" />
          <el-option
            v-for="school in schools"
            :key="school.id ?? school.schoolId"
            :label="String(school.schoolName ?? school.name ?? school.id ?? school.schoolId)"
            :value="Number(school.id ?? school.schoolId)"
          />
        </el-select>
        <el-input
          v-model="filterKeyword"
          :placeholder="t('本页筛选姓名/学号')"
          clearable
          style="width: 200px; margin-left: 12px"
          @keyup.enter="handleFilter"
        />
        <el-button type="primary" style="margin-left: 12px" @click="handleFilter">{{ t('查询') }}</el-button>
      </div>
    </div>

    <!-- BUG-13修复: 后端列表接口不支持 keyword 搜索，明确告知用户当前为"本页筛选" -->
    <el-alert
      v-if="filterKeyword.trim()"
      :title="t('搜索为当前页筛选（后端暂不支持关键字搜索），跨页数据请翻页后筛选')"
      type="info"
      :closable="false"
      show-icon
      class="mb-8"
    />

    <!-- 认证列表 -->
    <el-table v-loading="loading" :data="displayData" stripe border>
      <el-table-column prop="realName" :label="t('姓名')" width="120" show-overflow-tooltip />
      <!-- BUG-2修复: 对齐 UserSchool 实体真实字段名（原 studentId/idCardImage/submitTime 恒为空） -->
      <el-table-column prop="stuNum" :label="t('学号')" width="140" show-overflow-tooltip />
      <el-table-column prop="schoolName" :label="t('学校')" width="180" show-overflow-tooltip>
        <template #default="{ row }">
          {{ getSchoolName(row.schoolId) }}
        </template>
      </el-table-column>
      <el-table-column prop="idCardUrl" :label="t('证件照')" width="100">
        <template #default="{ row }">
          <el-image
            v-if="row.idCardUrl"
            :src="verificationImageUrl(row)"
            :preview-src-list="[verificationImageUrl(row)]"
            :preview-teleported="true"
            fit="cover"
            style="width: 60px; height: 60px; border-radius: 8px"
          />
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('提交时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="rejectReason" :label="t('驳回原因')" min-width="160" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="180" fixed="right">
        <template #default="{ row }">
          <template v-if="isPending(row.state)">
            <!-- ADMIN-VERIFY-01修复: 添加确认框 -->
            <el-button size="small" type="success" @click="handleApprove(row)">{{ t('通过') }}</el-button>
            <el-button size="small" type="danger" @click="handleReject(row)">{{ t('拒绝') }}</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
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
    <el-empty v-if="!loading && displayData.length === 0" :description="t('暂无认证申请')" />
  </div>
</template>

<style scoped>
.mb-8 { margin-bottom: 8px; }
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
  flex-wrap: wrap;
  gap: 12px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}
</style>
