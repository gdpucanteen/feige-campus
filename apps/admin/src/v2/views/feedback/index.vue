<template>
  <div class="v2-feedback">
    <el-card>
      <template #header>
        <div class="v2-feedback__bar">
          <span class="v2-feedback__title">反馈工单（V2）</span>
          <el-select v-model="stateFilter" class="v2-feedback__select">
            <el-option label="全部状态" value="" />
            <el-option label="待处理" value="OPEN" />
            <el-option label="处理中" value="IN_PROGRESS" />
            <el-option label="已解决" value="RESOLVED" />
            <el-option label="已驳回" value="REJECTED" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-feedback__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-feedback__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-feedback__phase v2-feedback__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校没有反馈工单" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-feedback__table">
          <el-table-column label="工单 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="类别" width="110">
            <template #default="{ row }">{{ feedbackCategoryText(asRow(row).category) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="feedbackStateTag(asRow(row).state)">{{ feedbackStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="内容" min-width="180">
            <template #default="{ row }">
              <span v-if="asRow(row).content">{{ asRow(row).content }}</span>
              <span v-else class="v2-feedback__absent">管理端列表不下发正文</span>
            </template>
          </el-table-column>
          <el-table-column label="提交人" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).submitterUserId) }}</template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column label="创建时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column label="回复时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).repliedAt) || '未回复' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="240" fixed="right">
            <template #default="{ row }">
              <el-button
                size="small"
                :disabled="list.busy.value || asRow(row).state !== 'OPEN'"
                @click="openAction(asRow(row), 'IN_PROGRESS')"
              >受理</el-button>
              <el-button
                size="small"
                type="success"
                :disabled="list.busy.value || !closable(asRow(row))"
                @click="openAction(asRow(row), 'RESOLVED')"
              >结单</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-feedback__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <p class="v2-feedback__dialog-fact">
        工单 {{ activeRow?.id }} · {{ feedbackCategoryText(activeRow?.category) }} ·
        当前 {{ feedbackStateText(activeRow?.state) }} · 提交于 {{ formatRfc3339(activeRow?.createdAt) }}
      </p>
      <el-alert class="v2-feedback__alert" type="warning" :closable="false" :title="REPLY_NOTICE" />
      <el-alert v-if="STATE_NOTICE" class="v2-feedback__alert" type="info" :closable="false" :title="STATE_NOTICE" />
      <el-form>
        <el-form-item label="处置说明（必填，≤4000 字）">
          <el-input v-model="reply" type="textarea" :rows="4" maxlength="4000" placeholder="写清依据与处置动作；当前该文本只在请求里过境，不落库、用户不可见" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">确认</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：用户反馈工单（Admin 端）。
 *
 * 两条服务端事实直接决定了本页的形状（出处登记在 shared/capability.ts）：
 *  - `reply` 文本当前**没有落点**（FeedbackTicket 无回复列），服务端只用它做非空校验，
 *    真正生效的是状态迁移。所以说明框保留（契约必填）但顶部放警示，并且绝不显示成
 *    "已回复用户"——那会让管理员以为用户收到了。
 *  - `state=RESOLVED` 与 `REJECTED` 在服务端收敛到同一个 `closeFeedback`，
 *    因此本页只提供一个「结单」动作，不做"已解决/已驳回"两个看起来不同的按钮。
 * 受理只对 OPEN 工单开放；结单对 OPEN 与 IN_PROGRESS 开放（服务端终审）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { listFeedback, replyFeedback } from '../../api/admin'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import {
  feedbackCategoryText,
  feedbackStateTag,
  feedbackStateText,
  formatRfc3339,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type FeedbackRow = Schemas['Feedback']
type FeedbackState = Schemas['FeedbackReplyRequest']['state']

const REPLY_NOTICE = capabilityNotice('POST /api/v2/admin/feedback#reply') ?? ''
const STATE_NOTICE = capabilityNotice('POST /api/v2/admin/feedback#state') ?? ''

const stateFilter = ref('')

/** 登记表是唯一开关：服务端补上这条筛选后删掉登记条目，本地筛选与口径说明会一起撤掉，不会留下"看起来在筛"的空壳。 */
const LOCAL_FILTER = capabilityGap('GET /api/v2/admin/feedback#state') !== undefined

const list = useCursorList<FeedbackRow, { state?: Schemas['Feedback']['state'] }>({
  fetchPage: (query) => listFeedback(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : (stateFilter.value as Schemas['Feedback']['state']) }),
  local: LOCAL_FILTER ? (row, filter) => !filter.state || row.state === filter.state : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 state 过滤，只作用于已加载行）' : undefined,
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): FeedbackRow {
  return row as FeedbackRow
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

function closable(row: FeedbackRow): boolean {
  return row.state === 'OPEN' || row.state === 'IN_PROGRESS'
}

const dialogVisible = ref(false)
const activeRow = ref<FeedbackRow | null>(null)
const activeState = ref<FeedbackState | null>(null)
const reply = ref('')

const dialogTitle = computed(() => (activeState.value === 'IN_PROGRESS' ? '受理工单（V2）' : '结单（V2）'))

function openAction(row: FeedbackRow, state: FeedbackState): void {
  const allowed = state === 'IN_PROGRESS' ? row.state === 'OPEN' : closable(row)
  if (!allowed) {
    ElMessage.warning('当前状态下不可执行该操作')
    return
  }
  activeRow.value = row
  activeState.value = state
  reply.value = ''
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const state = activeState.value
  if (!row || !state || list.phase.value === 'submitting') return
  const text = reply.value.trim()
  if (text === '') {
    ElMessage.warning('处置说明不能为空（服务端非空校验）')
    return
  }
  if (text.length > 4000) {
    ElMessage.warning('处置说明最长 4000 个字符')
    return
  }
  const body: Schemas['FeedbackReplyRequest'] = { feedbackId: row.id, reply: text, state }
  const result = await list.runAction(() => replyFeedback(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeState.value = null
  // 只说"状态已推进"：回复正文没有落点，说"已回复"就是假事实。
  ElMessage.success(`工单状态已推进为 ${feedbackStateText(result.value.state)}（处置说明当前不落库）`)
  await list.reload()
}

defineExpose({
  LOCAL_FILTER,
  list,
  stateFilter,
  dialogVisible,
  activeRow,
  activeState,
  reply,
  closable,
  shortId,
  openAction,
  confirm,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-feedback__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-feedback__title {
  font-weight: 600;
}
.v2-feedback__select {
  width: 140px;
}
.v2-feedback__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-feedback__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-feedback__phase--error {
  color: #d03050;
}
.v2-feedback__absent {
  color: #a8abb2;
  font-size: 12px;
}
.v2-feedback__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-feedback__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-feedback__alert {
  margin-bottom: 12px;
}
</style>
