<template>
  <div class="v2-feedback">
    <el-card>
      <template #header>
        <div class="v2-feedback__bar">
          <span class="v2-feedback__title">{{ t('admin.v2.feedback.title') }}</span>
          <el-select v-model="stateFilter" class="v2-feedback__select">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in FEEDBACK_STATE_DOMAIN" :key="value" :value="value"
                       :label="feedbackStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-feedback__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-feedback__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-feedback__phase v2-feedback__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.feedback.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-feedback__table">
          <el-table-column :label="t('admin.v2.feedback.colId')" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colCategory')" width="110">
            <template #default="{ row }">{{ feedbackCategoryText(asRow(row).category) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="feedbackStateTag(asRow(row).state)">{{ feedbackStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colContent')" min-width="180">
            <template #default="{ row }">
              <span v-if="asRow(row).content">{{ asRow(row).content }}</span>
              <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.contentAbsent') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colSubmitter')" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).submitterUserId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.feedback.colRepliedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).repliedAt) || t('admin.v2.feedback.notReplied') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="300" fixed="right">
            <template #default="{ row }">
              <el-button
                size="small"
                plain
                @click="openDetail(asRow(row))"
              >{{ t('admin.v2.feedback.view') }}</el-button>
              <el-button
                size="small"
                :disabled="list.busy.value || asRow(row).state !== 'OPEN'"
                @click="openAction(asRow(row), 'IN_PROGRESS')"
              >{{ t('admin.v2.feedback.accept') }}</el-button>
              <el-button
                size="small"
                type="success"
                :disabled="list.busy.value || !closable(asRow(row))"
                @click="openAction(asRow(row), 'RESOLVED')"
              >{{ t('admin.v2.feedback.close') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-feedback__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 工单详情（M2）：列表不解密正文，处置前按 id 取一次；回复只读展示，写回复仍走处置弹窗 -->
    <el-dialog v-model="detailVisible" :title="t('admin.v2.feedback.detailTitle')" width="560px">
      <p v-if="detailLoading" class="v2-feedback__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="detailError" class="v2-feedback__phase--error">{{ detailError }}</p>
      <template v-else-if="detailRow">
        <p class="v2-feedback__dialog-fact">
          {{ detailRow.id }} · {{ feedbackCategoryText(detailRow.category) }} ·
          {{ feedbackStateText(detailRow.state) }} · {{ formatRfc3339(detailRow.createdAt) }}
        </p>
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.feedback.colContent')">
            <span v-if="detailRow.content">{{ detailRow.content }}</span>
            <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.contentAbsent') }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.feedback.detailReply')">
            <span v-if="detailRow.reply">{{ detailRow.reply }}</span>
            <span v-else class="v2-feedback__absent">{{ t('admin.v2.feedback.notReplied') }}</span>
          </el-descriptions-item>
        </el-descriptions>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <p class="v2-feedback__dialog-fact">
        {{ t('admin.v2.feedback.dialogTicket') }} {{ activeRow?.id }} · {{ feedbackCategoryText(activeRow?.category) }} ·
        {{ t('admin.v2.ratings.dialogCurrent') }} {{ feedbackStateText(activeRow?.state) }} · {{ t('admin.v2.feedback.dialogSubmittedAt') }} {{ formatRfc3339(activeRow?.createdAt) }}
      </p>
      <el-alert v-if="REPLY_NOTICE" class="v2-feedback__alert" type="warning" :closable="false" :title="REPLY_NOTICE" />
      <el-alert v-if="STATE_NOTICE" class="v2-feedback__alert" type="info" :closable="false" :title="STATE_NOTICE" />
      <el-form>
        <el-form-item :label="t('admin.v2.feedback.labelReply')">
          <el-input v-model="reply" type="textarea" :rows="4" maxlength="4000" :placeholder="t('admin.v2.feedback.replyPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.feedback.confirmAction') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：用户反馈工单（Admin 端）。
 *
 * 服务端事实决定了本页的形状（出处登记在 shared/capability.ts）：
 *  - `reply` 文本**有落点**（V36 起 feedback_ticket 补了 reply / replied_at /
 *    idempotency_key 三格，见 V2AdminOperationController#replyFeedback），列表的
 *    「回复时间」列（`repliedAt`）就是它的可见证据。所以文案按"回复已保存"说。
 *    （2026-10-12 全维度审查修正：此前本页一直写着"处置说明当前不落库"，与
 *    同页渲染的 repliedAt 列自相矛盾，会诱导管理员敷衍填写回复。）
 *  - `state=RESOLVED` 与 `REJECTED` 在服务端收敛到同一个 `closeFeedback`，
 *    因此本页只提供一个「结单」动作，不做"已解决/已驳回"两个看起来不同的按钮。
 * 受理只对 OPEN 工单开放；结单对 OPEN 与 HANDLING 开放（服务端终审）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { listFeedback, getFeedbackDetail, replyFeedback } from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import {
  FEEDBACK_STATE_DOMAIN,
  feedbackCategoryText,
  feedbackStateTag,
  feedbackStateText,
  formatRfc3339,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type FeedbackRow = Schemas['Feedback']
type FeedbackState = Schemas['FeedbackReplyRequest']['state']

const { t } = useI18n()

const REPLY_NOTICE = capabilityNotice('POST /api/v2/admin/feedback#reply') ?? ''
const STATE_NOTICE = capabilityNotice('POST /api/v2/admin/feedback#state') ?? ''
// REPLY_NOTICE 摘除登记后即为 ''：两个 alert 都由 v-if 把守，登记复活才会重新出现，
// 不会出现"空警告条"。保留这行是为了让"回复是否有落点"这件事仍然只有 capability.ts
// 一个事实源，页面不自带第二套判断。

const stateFilter = ref<'' | Schemas['Feedback']['state']>('')

const list = useCursorList<FeedbackRow, { state?: Schemas['Feedback']['state'] }>({
  fetchPage: (query) => listFeedback(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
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
  // 未受理（OPEN）与已受理（HANDLING）都能直接结单：FeedbackTicket#close 只要求不是 CLOSED
  return row.state === 'OPEN' || row.state === 'HANDLING'
}

const dialogVisible = ref(false)
const activeRow = ref<FeedbackRow | null>(null)
const activeState = ref<FeedbackState | null>(null)
const reply = ref('')

// 工单详情（M2）：管理列表只有 id/category/state，正文与已有回复按 id 单独取。
const detailVisible = ref(false)
const detailRow = ref<FeedbackRow | null>(null)
const detailLoading = ref(false)
const detailError = ref('')

async function openDetail(row: FeedbackRow): Promise<void> {
  detailVisible.value = true
  detailRow.value = null
  detailError.value = ''
  detailLoading.value = true
  try {
    detailRow.value = await getFeedbackDetail(row.id)
  } catch (cause) {
    detailError.value = `${t('admin.v2.feedback.detailFailed')}：${describeLoadFailure(cause)}`
  } finally {
    detailLoading.value = false
  }
}

const dialogTitle = computed(() => (activeState.value === 'IN_PROGRESS' ? t('admin.v2.feedback.acceptTicket') : t('admin.v2.feedback.closeTicket')))

function openAction(row: FeedbackRow, state: FeedbackState): void {
  const allowed = state === 'IN_PROGRESS' ? row.state === 'OPEN' : closable(row)
  if (!allowed) {
    ElMessage.warning(t('admin.v2.feedback.stateNotActionable'))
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
    ElMessage.warning(t('admin.v2.feedback.noteRequired'))
    return
  }
  if (text.length > 4000) {
    ElMessage.warning(t('admin.v2.feedback.noteMaxLength'))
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
  // 回复正文自 V36 起落 feedback_ticket.reply_ciphertext（列表的「回复时间」列即证据），
  // 因此这里如实说"已保存并随状态推进"；旧文案"（处置说明当前不落库）"是假事实。
  ElMessage.success(t('admin.v2.feedback.advanced', { state: feedbackStateText(result.value.state) }))
  await list.reload()
}

defineExpose({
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
  detailVisible,
  detailRow,
  detailLoading,
  detailError,
  openDetail,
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
