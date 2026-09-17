<template>
  <div>
    <div class="page-header">
      <h2>{{ t('积分管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <!-- 管理端接口 GET /v1/admin/score/records 支持 userId(精确)/actionType(事件类型) 过滤 -->
    <div class="filter-bar" style="margin-bottom: 16px; display: flex; gap: 12px;">
      <el-input
        v-model="filterUserId"
        :placeholder="t('用户ID')"
        clearable
        style="width: 200px"
        @clear="handleFilter"
        @keyup.enter="handleFilter"
      />
      <el-select
        v-model="filterActionType"
        :placeholder="t('变动类型')"
        clearable
        style="width: 140px"
        @change="handleFilter"
      >
        <el-option v-for="(label, val) in actionTypes" :key="val" :label="label" :value="Number(val)" />
      </el-select>
      <el-button :icon="Search" @click="handleFilter">{{ t('搜索') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- 管理端接口对齐 ScoreRecord 实体字段（userId/actionType/changeNum/newScore/relatedId/createTime） -->
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="actionType" :label="t('变动类型')" width="100">
        <template #default="{ row }">{{ actionTypeText(row.actionType) }}</template>
      </el-table-column>
      <el-table-column prop="changeNum" :label="t('积分变动')" width="100">
        <template #default="{ row }">
          <el-tag :type="Number(row.changeNum) >= 0 ? 'success' : 'danger'">
            {{ Number(row.changeNum) >= 0 ? '+' : '' }}{{ row.changeNum }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="newScore" :label="t('变动后积分')" width="100" />
      <el-table-column prop="relatedId" :label="t('关联对象')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="createTime" :label="t('时间')" width="180" show-overflow-tooltip />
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
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无积分记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { scoreApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
// 管理端过滤参数: userId(精确)/actionType(事件类型)
const filterUserId = ref('')
const filterActionType = ref<number | undefined>(undefined)

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-9修复: 对齐后端 SCORE_RULES 事件类型
const actionTypes: Record<number, string> = {
  1: t('发帖'), 2: t('评论'), 3: t('被赞'), 4: t('每日活跃'),
  5: t('被关注'), 6: t('签到'), 8: t('支付返积分'), 9: t('邀请新用户'),
}
const actionTypeText = (type: unknown): string => actionTypes[Number(type)] ?? t('其他')

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // 管理端跨用户积分流水: GET /v1/admin/score/records（ScoreRecord 实体分页）
    // schoolId 无需下发 — 非超管后端强制按 JWT 租户过滤，超管默认查看全量
    // 注意: el-select clearable 清空后可能为 ''，统一归一化为 undefined
    const actionType = typeof filterActionType.value === 'number' ? filterActionType.value : undefined
    const res = await scoreApi.adminRecords({
      page: page.value,
      pageSize: pageSize.value,
      userId: filterUserId.value.trim() || undefined,
      actionType,
    })
    if (currentSeq !== requestSeq) return
    tableData.value = (res?.list || []) as TableRecord[]
    total.value = Number(res?.total) || 0
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
    total.value = 0
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }
</style>
