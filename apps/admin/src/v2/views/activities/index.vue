<template>
  <div class="v2-activities">
    <el-card>
      <template #header>
        <div class="v2-activities__bar">
          <span class="v2-activities__title">活动（V2）</span>
          <el-select v-model="stateFilter" class="v2-activities__select">
            <el-option label="全部状态" value="" />
            <el-option label="草稿" value="DRAFT" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已下线" value="OFFLINE" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
          <el-tooltip :content="CREATE_NOTICE">
            <el-button type="primary" disabled>新建活动</el-button>
          </el-tooltip>
        </div>
      </template>

      <p class="v2-activities__note">{{ CREATE_NOTICE }}</p>
      <p v-if="list.localNote.value" class="v2-activities__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-activities__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-activities__phase v2-activities__phase--error">
        <p>{{ list.errorText.value }}</p>
        <!-- 真进程复现：这条列表路由在任何已提交 schema 上都必然 500，重试不会改变结果 -->
        <p v-if="LIST_NOTICE" class="v2-activities__note">{{ LIST_NOTICE }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校还没有活动" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-activities__table">
          <el-table-column label="活动 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="标题" min-width="150">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="报名 / 名额" width="120">
            <template #default="{ row }">{{ optional(asRow(row).signedUpCount) }} / {{ optional(asRow(row).capacity) }}</template>
          </el-table-column>
          <el-table-column label="票价" width="110">
            <template #default="{ row }">{{ ticketText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column label="开始 / 结束" min-width="230">
            <template #default="{ row }">
              {{ formatRfc3339(asRow(row).startsAt) }} → {{ formatRfc3339(asRow(row).endsAt) }}
            </template>
          </el-table-column>
          <el-table-column label="地点" min-width="120">
            <template #default="{ row }">{{ optional(asRow(row).location) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-activities__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：活动列表（Admin 端，只读）。
 *
 * `POST /api/v2/admin/activities` 恒 503（活动管理用例未落地，登记在 shared/capability.ts）；
 * 报名/签到/开奖/结算四个动作文档里列了，但契约没有任何对应路由，也没有事实源列，
 * 所以这一页不做那四个按钮——挂上去只会产生必然失败的点击。
 * 票价 0 是"免费活动"的事实（契约注明 0 表示免费），与"未下发"分开显示。
 * 真进程冒烟（2026-09-20）补一条：`GET /api/v2/admin/activities` 自己也是必然 500
 * （投影引用 activity.created_at，schema 里没有这一列），所以本页在修好之前只会停在错误态。
 */
import { onMounted, ref, watch } from 'vue'
import { listActivities } from '../../api/admin'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import { formatMoneyMinor, formatRfc3339, maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type ActivityRow = Schemas['Activity']

const CREATE_NOTICE = capabilityNotice('POST /api/v2/admin/activities') ?? ''
const LIST_NOTICE = capabilityNotice('GET /api/v2/admin/activities') ?? ''

const stateFilter = ref('')

/** 登记表是唯一开关：服务端补上这条筛选后删掉登记条目，本地筛选与口径说明会一起撤掉，不会留下"看起来在筛"的空壳。 */
const LOCAL_FILTER = capabilityGap('GET /api/v2/admin/activities#state') !== undefined

const list = useCursorList<ActivityRow, { state?: string }>({
  fetchPage: (query) => listActivities(query),
  filter: () => ({ state: stateFilter.value || undefined }),
  local: LOCAL_FILTER ? (row, filter) => !filter.state || row.state === filter.state : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 state 过滤，只作用于已加载行）' : undefined,
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): ActivityRow {
  return row as ActivityRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? '未下发' : String(value)
}

/** 0 与"没下发"是两件事：0 = 免费活动（契约注明），缺字段 = 管理端行视图无此事实。 */
function ticketText(row: ActivityRow): string {
  if (row.ticketAmountMinor === undefined) return '未下发'
  return row.ticketAmountMinor === 0 ? '免费' : formatMoneyMinor(row.ticketAmountMinor, row.currency)
}

defineExpose({ list, stateFilter, optional, ticketText, CREATE_NOTICE, LIST_NOTICE, LOCAL_FILTER })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-activities__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-activities__title {
  font-weight: 600;
}
.v2-activities__select {
  width: 140px;
}
.v2-activities__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-activities__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-activities__phase--error {
  color: #d03050;
}
.v2-activities__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
</style>
