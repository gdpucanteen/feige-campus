<template>
  <div class="v2-comp">
    <el-card>
      <template #header>
        <div class="v2-comp__bar">
          <span class="v2-comp__title">{{ t('admin.v2.compensation.title') }}</span>
          <el-button :disabled="list.busy.value" @click="refresh">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" show-icon class="v2-comp__alert"
                :title="t('admin.v2.compensation.note')" />

      <div class="v2-comp__filters">
        <el-select v-model="stateFilter" class="v2-comp__select" data-testid="comp-state-filter">
          <el-option :label="t('admin.v2.compensation.allStates')" value="" />
          <el-option v-for="value in STATES" :key="value" :value="value"
                     :label="compensationStateText(value)" />
        </el-select>
      </div>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-comp__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0"
           class="v2-comp__phase v2-comp__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.compensation.emptyText')" />

      <template v-else>
        <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" :fit="false"
                  scrollbar-always-on class="v2-comp__table">
          <el-table-column :label="t('admin.v2.compensation.colKind')" min-width="210">
            <template #default="{ row }"><code>{{ asRow(row).kind }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colSubject')" min-width="200">
            <template #default="{ row }">
              <div>{{ asRow(row).subjectType }}</div>
              <code class="v2-comp__code">…{{ tail(asRow(row).subjectId) }}</code>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colAmount')" width="130" align="right">
            <template #default="{ row }">
              {{ asRow(row).amountMinor == null ? '—' : formatMoneyMinor(asRow(row).amountMinor ?? 0, asRow(row).currency) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="stateTag(asRow(row).state)">{{ compensationStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colDetail')" min-width="260">
            <template #default="{ row }">
              <el-tooltip :content="asRow(row).detail ?? ''" placement="top" :show-after="300">
                <span class="v2-comp__detail">{{ truncate(asRow(row).detail) }}</span>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colOpenedAt')" width="170">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).openedAt) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.compensation.colActions')" width="270" fixed="right"
                           class-name="v2-comp__actions-col">
            <template #default="{ row }">
              <el-button size="small" plain :disabled="list.busy.value"
                         @click="openDetail(asRow(row))">{{ t('admin.v2.compensation.actionDetail') }}</el-button>
              <template v-if="isOpen(asRow(row))">
                <el-button size="small" type="success" :disabled="list.busy.value"
                           @click="resolve(asRow(row), true)">{{ t('admin.v2.compensation.actionApprove') }}</el-button>
                <el-button size="small" type="warning" :disabled="list.busy.value"
                           @click="resolve(asRow(row), false)">{{ t('admin.v2.compensation.actionReject') }}</el-button>
              </template>
              <!-- 红冲/重试/释放收进下拉：380px 固定列会盖住差异说明列，
                   且这三类都是纠偏或重操作，多一步确认反而更稳。 -->
              <el-dropdown v-if="overflowActions(asRow(row)).length > 0" trigger="click"
                           :disabled="list.busy.value" @command="rowCommand(asRow(row))">
                <el-button size="small">{{ t('admin.v2.common.moreActions') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-if="isOpen(asRow(row))" command="REVERSE"
                                      class="v2-comp__dropdown-danger">
                      {{ t('admin.v2.compensation.actionReverse') }}
                    </el-dropdown-item>
                    <el-dropdown-item v-if="asRow(row).subjectType === 'refund_order'" command="RETRY">
                      {{ t('admin.v2.compensation.actionRetry') }}
                    </el-dropdown-item>
                    <el-dropdown-item v-if="asRow(row).subjectType === 'refund_order'
                                         && asRow(row).kind === 'REFUND_RETRIES_EXHAUSTED'"
                                      command="RELEASE" class="v2-comp__dropdown-danger">
                      {{ t('admin.v2.compensation.actionRelease') }}
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-comp__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>

    <!-- P0-05：红冲原事件只能从"该工单差异主体在本校账本里真实落过的事件"中选择，不允许自由输入 -->
    <el-dialog v-model="reverseVisible" :title="t('admin.v2.compensation.actionReverse')" width="560px"
               :close-on-click-modal="false">
      <el-descriptions :column="1" border size="small">
        <el-descriptions-item :label="t('admin.v2.compensation.colSubject')">
          {{ reverseRow?.subjectType }} · {{ reverseRow?.subjectId }}
        </el-descriptions-item>
      </el-descriptions>
      <el-form label-position="top" class="v2-comp__reverse-form">
        <el-form-item :label="t('admin.v2.compensation.colOriginalEvent')">
          <el-select v-model="reverseOriginal" class="v2-comp__reverse-control">
            <el-option
              v-for="event in reverseCandidates"
              :key="event.businessEventId"
              :value="event.businessEventId"
              :label="`${event.businessEventId} · ${ledgerSourceTypeText(event.sourceType)} · ${formatMoneyMinor(event.amountMinor, event.currency)}`"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.compensation.colReason')">
          <el-input v-model="reverseReason" type="textarea" :rows="3" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="reversing" @click="reverseVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="danger" :disabled="reversing || !reverseOriginal" @click="confirmReverse">
          {{ t('admin.v2.compensation.confirmReverse') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 工单详情：列表行只带摘要，处置人/裁决意见/时间线要单条读取才有（GET /compensation-cases/{id}） -->
    <el-drawer v-model="detailVisible" :title="t('admin.v2.compensation.detailTitle')" size="520px">
      <div v-if="detailLoading" class="v2-comp__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="detailError" class="v2-comp__phase v2-comp__phase--error">
        <p>{{ detailError }}</p>
        <el-button @click="reloadDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-descriptions v-else-if="detailRow" :column="1" border size="small">
        <el-descriptions-item :label="t('admin.v2.compensation.colKind')"><code>{{ detailRow.kind }}</code></el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colSubject')">
          {{ detailRow.subjectType }} · {{ detailRow.subjectId }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colAmount')">
          {{ detailRow.amountMinor == null ? '—' : formatMoneyMinor(detailRow.amountMinor ?? 0, detailRow.currency) }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colState')">
          <el-tag :type="stateTag(detailRow.state)">{{ detailRow.state }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colAssignee')">
          {{ detailRow.assigneeId ? `…${tail(detailRow.assigneeId)}` : '—' }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colResolutionNote')">
          {{ detailRow.resolutionNote || '—' }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colDetail')">
          {{ detailRow.detail || '—' }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colOpenedAt')">
          {{ formatRfc3339(detailRow.openedAt) || '—' }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colUpdatedAt')">
          {{ formatRfc3339(detailRow.updatedAt) || '—' }}
        </el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.compensation.colVersion')">{{ detailRow.version }}</el-descriptions-item>
      </el-descriptions>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 资金补偿/差异工单（契约 AdminCompensationCase*）。
 *
 * 服务端事实：列表与裁决按管理员令牌租户收窄；裁决只改工单状态，资金修正必须走人工红冲，
 * 每一笔余额变动都能追溯到红冲分录。退款重试/释放与后台 worker 走同一条领域路径。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getAdminCompensationCase,
  listAdminCompensationCases,
  listAdminCompensationOriginalEvents,
  releaseAdminRefundReservation,
  resolveAdminCompensationCase,
  retryAdminRefund,
  reverseAdminCompensationCase,
  type AdminCompensationCase,
  type AdminCompensationCaseState,
} from '../../api/admin'
import { generateIdempotencyKey, V2ApiError } from '../../api/client'
import { COMPENSATION_STATE_DOMAIN, compensationStateText, formatMoneyMinor, formatRfc3339, ledgerSourceTypeText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type OriginalEvent = components['schemas']['AdminCompensationOriginalEvent']

const { t } = useI18n()
const STATES = COMPENSATION_STATE_DOMAIN

const stateFilter = ref<'' | AdminCompensationCaseState>('OPEN')

const list = useCursorList<AdminCompensationCase, { state?: AdminCompensationCaseState }>({
  fetchPage: (query) => listAdminCompensationCases(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
})
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): AdminCompensationCase {
  return row as AdminCompensationCase
}
function isOpen(row: AdminCompensationCase): boolean {
  return row.state === 'OPEN' || row.state === 'IN_REVIEW'
}
function stateTag(state: AdminCompensationCaseState): 'success' | 'warning' | 'info' | 'danger' {
  return state === 'OPEN' ? 'warning' : state === 'IN_REVIEW' ? 'info' : state === 'RESOLVED' ? 'success' : 'danger'
}
function tail(value: string | undefined): string {
  return value && value.length > 8 ? value.slice(-8) : (value ?? '')
}
function truncate(value: string | null | undefined): string {
  if (!value) return '—'
  return value.length <= 80 ? value : `${value.slice(0, 80)}…`
}

/**
 * 弹窗收处置文本：下界 2 与服务端同门槛；上界随调用方传入、与契约字段上限同源
 * （resolve note 1024 / release reason 500），超长在此拦下，不发出去等服务端 400。
 * tooLongText 缺省时返回 false 走 ElMessageBox 兜底文案——noteRequired 写死了
 * "2-1024"，不能错标到 500 上限的释放原因输入上。
 */
async function prompt(message: string, title: string, maxLength: number, tooLongText?: string): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(message, title, {
      inputType: 'textarea',
      inputValidator: (value: string) => {
        const text = String(value ?? '').trim()
        if (text.length < 2) return t('admin.v2.compensation.noteRequired')
        if (text.length > maxLength) return tooLongText ?? false
        return true
      },
    })
    return result.value?.trim() ?? null
  } catch {
    return null
  }
}

/**
 * 动作失败播报 + 409 就地重拉：409 = 工单已被他人处置/状态已推进，界面若停在陈旧行上，
 * 处置人对同一行再提交只会继续 409（orders/ratings 页同一口径，shared/errors 有同样注记）。
 */
async function surfaceOutcomeFailure(cause: unknown): Promise<void> {
  ElMessage.error(describeActionFailure(cause))
  if (cause instanceof V2ApiError && cause.httpStatus === 409) {
    await list.reload()
  }
}

async function resolve(row: AdminCompensationCase, approved: boolean): Promise<void> {
  const note = await prompt(t('admin.v2.compensation.notePrompt'),
    `${t('admin.v2.compensation.title')} · ${row.kind}`, 1024, t('admin.v2.compensation.noteRequired'))
  if (!note) return
  const outcome = await list.runAction(() => resolveAdminCompensationCase(row.id, {
    approved,
    note,
    expectedVersion: row.version,
  }))
  if (!outcome.ok) {
    await surfaceOutcomeFailure(outcome.cause)
    return
  }
  ElMessage.success(t('admin.v2.compensation.done'))
  await list.reload()
}

// ---------------------------------------------------------------- P0-05 人工红冲（候选事件选择）

const reverseVisible = ref(false)
const reverseRow = ref<AdminCompensationCase | null>(null)
const reverseCandidates = ref<OriginalEvent[]>([])
const reverseOriginal = ref('')
const reverseReason = ref('')
const reversing = ref(false)

/** 打开红冲：先向服务端取"该主体在本校账本里真实落过的事件"；无候选直接拒绝。 */
async function reverse(row: AdminCompensationCase): Promise<void> {
  if (!isOpen(row)) return
  try {
    const response = await listAdminCompensationOriginalEvents(row.id)
    reverseCandidates.value = response.items ?? []
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    return
  }
  if (reverseCandidates.value.length === 0) {
    ElMessage.warning(t('admin.v2.compensation.noOriginalEvents'))
    return
  }
  reverseRow.value = row
  reverseOriginal.value = reverseCandidates.value[0].businessEventId
  reverseReason.value = ''
  reverseVisible.value = true
}

async function confirmReverse(): Promise<void> {
  const row = reverseRow.value
  if (!row || reversing.value || !reverseOriginal.value) return
  const reason = reverseReason.value.trim()
  // 上界 500 与契约/服务端同源（此前写 512，会被服务端按超长拒绝）
  if (reason.length < 2 || reason.length > 500) {
    ElMessage.warning(t('admin.v2.compensation.noteRequired'))
    return
  }
  reversing.value = true
  try {
    const outcome = await list.runAction(() => reverseAdminCompensationCase(row.id, {
      originalBusinessEventId: reverseOriginal.value,
      reversalBusinessEventId: `admin-reversal:${generateIdempotencyKey()}`,
      reason,
    }))
    if (!outcome.ok) {
      await surfaceOutcomeFailure(outcome.cause)
      return
    }
    reverseVisible.value = false
    ElMessage.success(t('admin.v2.compensation.reverseDone'))
    await list.reload()
  } finally {
    reversing.value = false
  }
}

async function retryRefund(row: AdminCompensationCase): Promise<void> {
  const amount = formatMoneyMinor(row.amountMinor ?? 0, row.currency)
  try {
    await ElMessageBox.confirm(
      t('admin.v2.compensation.confirmRetry', { amount }),
      `${t('admin.v2.compensation.actionRetry')} · ${amount}`,
    )
  } catch {
    return
  }
  const outcome = await list.runAction(() => retryAdminRefund(row.subjectId))
  if (!outcome.ok) {
    await surfaceOutcomeFailure(outcome.cause)
    return
  }
  ElMessage.success(t('admin.v2.compensation.retryDone'))
  await list.reload()
}

async function releaseRefund(row: AdminCompensationCase): Promise<void> {
  const amount = formatMoneyMinor(row.amountMinor ?? 0, row.currency)
  const reason = await prompt(t('admin.v2.compensation.releaseReasonPrompt', { amount }),
    `${t('admin.v2.compensation.actionRelease')} · ${amount}`, 500)
  if (!reason) return
  const outcome = await list.runAction(() => releaseAdminRefundReservation(row.subjectId, { reason }))
  if (!outcome.ok) {
    await surfaceOutcomeFailure(outcome.cause)
    return
  }
  ElMessage.success(t('admin.v2.compensation.releaseDone'))
  await list.reload()
}

/** 面上保留「详情 + 裁决通过/驳回」，红冲与退款重试/释放进「更多操作」。 */
function overflowActions(row: AdminCompensationCase): string[] {
  const actions: string[] = []
  if (isOpen(row)) actions.push('REVERSE')
  if (row.subjectType === 'refund_order') actions.push('RETRY')
  if (row.subjectType === 'refund_order' && row.kind === 'REFUND_RETRIES_EXHAUSTED') actions.push('RELEASE')
  return actions
}

/** 下拉只认这三个命令，未知 command 不触发任何资金动作。 */
function rowCommand(row: AdminCompensationCase): (command: string) => void {
  return (command: string) => {
    if (command === 'REVERSE') void reverse(row)
    else if (command === 'RETRY') void retryRefund(row)
    else if (command === 'RELEASE') void releaseRefund(row)
  }
}

function refresh(): void {
  void list.reload()
}

// ---------------------------------------------------------------- 工单详情（单条读，带处置人与裁决意见）

const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detailRow = ref<AdminCompensationCase | null>(null)
const detailId = ref('')

async function openDetail(row: AdminCompensationCase): Promise<void> {
  detailId.value = row.id
  detailRow.value = null
  detailError.value = ''
  detailLoading.value = true
  detailVisible.value = true
  await reloadDetail()
}

async function reloadDetail(): Promise<void> {
  if (!detailId.value) return
  detailLoading.value = true
  detailError.value = ''
  try {
    detailRow.value = await getAdminCompensationCase(detailId.value)
  } catch (cause) {
    // 读失败就说读失败：不拿列表行冒充详情（列表行没有 assignee/resolutionNote/updatedAt）
    detailRow.value = null
    detailError.value = describeActionFailure(cause)
  } finally {
    detailLoading.value = false
  }
}

defineExpose({
  list,
  stateFilter,
  refresh,
  resolve,
  reverse,
  confirmReverse,
  retryRefund,
  releaseRefund,
  overflowActions,
  rowCommand,
  isOpen,
  stateTag,
  asRow,
  reverseVisible,
  reverseOriginal,
  reverseReason,
  reverseCandidates,
  reversing,
  openDetail,
  detailVisible,
  detailLoading,
  detailError,
  detailRow,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-comp__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-comp__title {
  font-weight: 600;
}
.v2-comp__alert {
  margin-bottom: 12px;
}
.v2-comp__filters {
  display: flex;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-comp__select {
  width: 200px;
}
.v2-comp__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-comp__phase--error {
  color: var(--feige-danger-text);
}
.v2-comp__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-comp__reverse-form {
  margin-top: 12px;
}
.v2-comp__reverse-control {
  width: 100%;
}
.v2-comp__code {
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
}
.v2-comp__detail {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 270px 单行：详情 + 通过/驳回留面上，红冲/重试/释放进「更多操作」。 */
.v2-comp__table :deep(.v2-comp__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-comp__table :deep(.v2-comp__actions-col .cell .el-button) {
  margin: 0 0 0 6px;
  padding: 5px 9px;
}
.v2-comp__table :deep(.v2-comp__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
</style>
