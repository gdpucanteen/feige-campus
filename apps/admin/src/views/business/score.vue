<template>
  <div>
    <div class="page-header">
      <h2>{{ t('积分管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>
    <el-table v-loading="loading" :data="tableData" stripe border>
      <!-- BUG-9修复: 对齐 ScoreRecord 实体字段（userId/actionType/changeNum/newScore） -->
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <!-- BUG-27修复: ScoreRecord 无 nickName 字段，回退显示 userId -->
      <el-table-column :label="t('昵称')" min-width="140" show-overflow-tooltip>
        <template #default="{ row }">{{ row.nickName || row.userId || '-' }}</template>
      </el-table-column>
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
import { Refresh } from '@element-plus/icons-vue'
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

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

// BUG-9修复: 对齐后端 SCORE_RULES 事件类型
const actionTypeText = (type: unknown): string => {
  const n = Number(type)
  const map: Record<number, string> = {
    1: t('发帖'), 2: t('评论'), 3: t('被赞'), 4: t('每日活跃'),
    5: t('被关注'), 6: t('签到'), 8: t('支付返积分'), 9: t('邀请新用户'),
  }
  return map[n] ?? t('其他')
}

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // 注意: /v1/score/records 为用户端接口，按 JWT 当前用户过滤（ScoreRecordController），
    // 管理员只能看到自己的积分流水。待主控处理: 后端补充管理端积分流水接口
    // （如 GET /v1/admin/score/records，带 userId 筛选与全量分页）后再对接。
    const res = await scoreApi.records({ page: page.value, pageSize: pageSize.value }) as TableRecord
    if (currentSeq !== requestSeq) return
    tableData.value = (res?.list || res?.records || []) as TableRecord[]
    total.value = Number(res?.total) || tableData.value.length
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    tableData.value = []
  } finally {
    if (currentSeq === requestSeq) loading.value = false
  }
}

onMounted(loadData)
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; }
.page-header h2 { font-size: 20px; font-weight: 600; }
</style>
