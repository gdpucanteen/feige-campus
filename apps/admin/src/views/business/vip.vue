<template>
  <div>
    <div class="page-header">
      <h2>{{ t('VIP管理') }}</h2>
      <el-space>
        <el-select
          v-model="filterState"
          :placeholder="t('状态')"
          clearable
          style="width: 120px"
          @change="handleFilter"
        >
          <el-option :label="t('全部')" :value="-1" />
          <el-option :label="t('未生效')" :value="0" />
          <el-option :label="t('生效中')" :value="1" />
          <el-option :label="t('已过期')" :value="2" />
        </el-select>
        <el-select
          v-model="filterVipType"
          :placeholder="t('会员类型')"
          clearable
          style="width: 120px"
          @change="handleFilter"
        >
          <el-option :label="t('全部')" :value="-1" />
          <el-option :label="t('月卡')" :value="1" />
          <el-option :label="t('季卡')" :value="2" />
          <el-option :label="t('年卡')" :value="3" />
        </el-select>
        <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
      </el-space>
    </div>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="id" :label="t('记录ID')" width="120" show-overflow-tooltip />
      <el-table-column prop="userId" :label="t('用户ID')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="vipType" :label="t('会员类型')" width="100">
        <template #default="{ row }">
          <el-tag :type="vipTypeTagType(row.vipType)">{{ vipTypeText(row.vipType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="startTime" :label="t('开始时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="expireTime" :label="t('到期时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="state" :label="t('状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTagType(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('创建时间')" width="180" show-overflow-tooltip />
      <el-table-column :label="t('操作')" width="120" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.state !== 2"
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
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadData"
    />
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无VIP记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { vipApi } from '@/api'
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
const filterState = ref<number>(-1)
const filterVipType = ref<number>(-1)

const stateText = (s: number) => ({ 0: t('未生效'), 1: t('生效中'), 2: t('已过期') }[s] ?? t('未知'))
const stateTagType = (s: number) => ({ 0: 'info', 1: 'success', 2: 'danger' } as const)[s] ?? 'info'
const vipTypeText = (t2: number) => ({ 1: t('月卡'), 2: t('季卡'), 3: t('年卡') }[t2] ?? t('未知'))
const vipTypeTagType = (t2: number) => ({ 1: 'primary', 2: 'success', 3: 'warning' } as const)[t2] ?? 'info'

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    const res = await vipApi.list({
      schoolId: authStore.schoolId,
      state: filterState.value >= 0 ? filterState.value : undefined,
      vipType: filterVipType.value >= 0 ? filterVipType.value : undefined,
      page: page.value,
      pageSize: pageSize.value,
    }) as TableRecord
    if (currentSeq !== requestSeq) return
    const data = res as TableRecord
    tableData.value = data?.list || []
    total.value = data?.total || tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await ElMessageBox.confirm(t('确定删除该VIP记录吗？'), t('提示'), { type: 'warning' })
    await vipApi.delete(String(row.id))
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
