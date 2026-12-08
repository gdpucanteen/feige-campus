<template>
  <div class="v2-sla-tasks">
    <el-card>
      <template #header>
        <div class="v2-sla-tasks__bar">
          <span class="v2-sla-tasks__title">{{ t('admin.v2.errandSla.title') }}</span>
          <el-button :disabled="list.busy.value" @click="refresh">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-sla-tasks__note">
        {{ t('admin.v2.errandSla.note') }}
      </p>

      <div class="v2-sla-tasks__filters">
        <el-select v-model="statusFilter" class="v2-sla-tasks__select">
          <el-option :label="t('admin.v2.common.allStates')" value="" />
          <el-option v-for="value in ERRAND_SLA_STATUS_DOMAIN" :key="value" :value="value"
                     :label="slaStatusText(value)" />
        </el-select>
        <el-select v-model="layerFilter" class="v2-sla-tasks__select">
          <el-option :label="t('admin.v2.errandSla.allLayers')" value="" />
          <el-option v-for="value in ERRAND_SLA_LAYER_DOMAIN" :key="value" :value="value"
                     :label="slaLayerText(value)" />
        </el-select>
        <el-select v-model="kindFilter" class="v2-sla-tasks__kind" filterable>
          <el-option :label="t('admin.v2.errandSla.allKinds')" value="" />
          <el-option v-for="value in ERRAND_SLA_KIND_DOMAIN" :key="value" :value="value"
                     :label="slaKindText(value)" />
        </el-select>
      </div>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-sla-tasks__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-sla-tasks__phase v2-sla-tasks__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.errandSla.empty')" />

      <template v-else>
        <el-table scrollbar-always-on :data="list.rows.value" class="v2-sla-tasks__table">
          <el-table-column :label="t('admin.v2.errandSla.colOrderId')" fixed="left" width="165">
            <template #default="{ row }"><router-link :title="asRow(row).orderId" :to="{ name: 'V2Errand', query: { orderId: asRow(row).orderId } }">{{ asRow(row).orderId?.slice(-12) ?? '—' }}</router-link></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandSla.colDueAt')" min-width="170">
            <template #default="{ row }">
              <span :class="dueTone(asRow(row), nowTick)">
                {{ formatRfc3339(asRow(row).dueAt) || '—' }}
                <template v-if="asRow(row).status === 'OPEN' && asRow(row).dueAt">
                  （{{ remainingText(asRow(row).dueAt, nowTick) }}）
                </template>
              </span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandSla.colOwner')" min-width="175">
            <template #default="{ row }"><div :title="asRow(row).owner ?? undefined">{{ asRow(row).ownerDisplayName ?? asRow(row).owner?.slice(-12) ?? '—' }}</div>
              <small>{{ t('admin.v2.slaTasks.firstResponse') }}: {{ formatRfc3339(asRow(row).firstRespondedAt) || '—' }}</small><br>
              <small>{{ t('admin.v2.slaTasks.nextFollowUp') }}: {{ formatRfc3339(asRow(row).nextFollowUpAt) || '—' }}</small></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandSla.colKind')" width="150">
            <template #default="{ row }">{{ slaKindText(asRow(row).kind) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandSla.colLayer')" width="90">
            <template #default="{ row }">
              <el-tag :type="slaLayerTag(asRow(row).layer)">{{ slaLayerText(asRow(row).layer) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="slaStatusTag(asRow(row).status)">{{ slaStatusText(asRow(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandSla.colResult')" min-width="150">
            <template #default="{ row }">{{ asRow(row).result ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="195" fixed="right">
            <template #default="{ row }">
              <el-button link @click="showHistory(asRow(row))">{{ t('admin.v2.slaTasks.history') }}</el-button>
              <el-button v-if="asRow(row).status === 'OPEN'" size="small" :disabled="submitting"
                         @click="beginHandling(asRow(row))">{{ t(asRow(row).owner ? 'admin.v2.slaTasks.followUp' : 'admin.v2.slaTasks.claim') }}</el-button>
              <el-button size="small" type="warning"
                         :disabled="submitting || asRow(row).status !== 'OPEN'"
                         @click="closeTask(asRow(row))">{{ t('admin.v2.errandSla.closeTaskBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-sla-tasks__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>

      <!-- 开单入口：任务通常从订单处置上下文创建；这里保留一个折叠的最小入口（同单同类型服务端幂等去重） -->
      <el-collapse class="v2-sla-tasks__create">
        <el-collapse-item name="create" :title="t('admin.v2.errandSla.createPanelTitle')">
          <div class="v2-sla-tasks__create-form">
            <el-input v-model="createOrderId" class="v2-sla-tasks__order" :disabled="creating || !!pendingCreate"
                      :placeholder="t('admin.v2.errandSla.orderIdPlaceholder')" />
            <el-select v-model="createKind" class="v2-sla-tasks__select" :disabled="creating || !!pendingCreate">
              <el-option v-for="value in ERRAND_SLA_KIND_DOMAIN" :key="value" :value="value"
                         :label="slaKindText(value)" />
            </el-select>
            <el-select v-model="createLayer" class="v2-sla-tasks__select" :disabled="creating || !!pendingCreate">
              <el-option v-for="value in ERRAND_SLA_LAYER_DOMAIN" :key="value" :value="value"
                         :label="slaLayerText(value)" />
            </el-select>
            <el-date-picker v-model="createDueAt" class="v2-sla-tasks__due" :disabled="creating || !!pendingCreate"
                            type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ"
                            :placeholder="t('admin.v2.errandSla.dueAtPlaceholder')" />
            <el-button type="primary" :loading="creating" @click="submitCreate">{{ t(pendingCreate ? 'admin.v2.common.retry' : 'admin.v2.errandSla.createTaskBtn') }}</el-button>
          </div>
          <p v-if="pendingCreate && !creating" class="v2-sla-tasks__note" role="status">{{ t('admin.v2.slaTasks.createUnconfirmed') }}</p>
          <p class="v2-sla-tasks__note">
            {{ t('admin.v2.errandSla.createNote') }}
          </p>
        </el-collapse-item>
      </el-collapse>
      <el-drawer v-model="historyOpen" :title="t('admin.v2.slaTasks.history')" size="min(640px, 95vw)">
        <p>{{ historyTask?.orderId }}</p>
        <p v-if="historyReason">{{ t('admin.v2.slaTasks.currentReason') }}: {{ blockReasonText(historyReason) }}</p>
        <article v-for="round in historyRows" :key="round.id" class="v2-sla-round">
          <strong>{{ slaStatusText(round.status) }} · v{{ round.version }}</strong>
          <p>{{ t('admin.v2.errandSla.colOwner') }}: {{ round.ownerDisplayName ?? '—' }} {{ round.owner }}</p>
          <p>{{ t('admin.v2.slaTasks.firstResponse') }}: {{ formatRfc3339(round.firstRespondedAt) || '—' }}</p>
          <p>{{ t('admin.v2.slaTasks.nextFollowUp') }}: {{ formatRfc3339(round.nextFollowUpAt) || '—' }}</p>
          <p>{{ t('admin.v2.errandSla.colDueAt') }}: {{ formatRfc3339(round.dueAt) || '—' }}</p>
          <p>{{ t('admin.v2.errandSla.colResult') }}: {{ round.result ?? '—' }}</p>
        </article>
        <el-button v-if="historyTask && (historyBusy || historyFailed || historyCursor)" :loading="historyBusy"
          @click="showHistory(historyTask, !!historyCursor)">{{ t(historyFailed ? 'admin.v2.common.retry' : 'admin.v2.common.loadMore') }}</el-button>
      </el-drawer>
      <el-dialog v-model="handlingVisible" :title="t('admin.v2.slaTasks.handling')" width="560px" :close-on-click-modal="false" @closed="handlingFocus.restore()">
        <el-form label-position="top">
          <el-radio-group v-model="handlingAction" :disabled="submitting">
            <el-radio-button v-if="!handlingRow?.owner" value="claim">{{ t('admin.v2.slaTasks.claim') }}</el-radio-button>
            <el-radio-button v-if="handlingRow?.owner" value="transfer">{{ t('admin.v2.slaTasks.transfer') }}</el-radio-button>
            <el-radio-button v-if="handlingRow?.owner" value="followUp">{{ t('admin.v2.slaTasks.followUp') }}</el-radio-button>
            <el-radio-button value="cancelRound">{{ t('admin.v2.slaTasks.cancelRound') }}</el-radio-button>
          </el-radio-group>
          <el-form-item v-if="handlingAction === 'transfer'" :label="t('admin.v2.slaTasks.target')">
            <el-select v-model="targetOwner" filterable remote clearable :loading="ownersBusy" :remote-method="searchOwners"
                       :placeholder="t('admin.v2.slaTasks.target')">
              <el-option v-for="owner in ownerOptions" :key="owner.id" :value="owner.id"
                         :label="`${owner.displayName ?? '—'} · ${owner.id}`" />
              <template v-if="ownerCursor || ownersFailed" #footer><el-button :loading="ownersBusy"
                @click.stop="searchOwners(ownerQuery, !!ownerCursor)">{{ t(ownersFailed ? 'admin.v2.common.retry' : 'admin.v2.common.loadMore') }}</el-button></template>
            </el-select></el-form-item>
          <el-form-item v-if="handlingAction === 'followUp'" :label="t('admin.v2.slaTasks.nextFollowUp')"><el-date-picker v-model="nextFollowUp" type="datetime" /></el-form-item>
          <el-form-item :label="t('admin.v2.slaTasks.reason')"><el-input v-model="handlingReason" type="textarea" maxlength="500" show-word-limit /></el-form-item>
        </el-form>
        <template #footer><el-button type="primary" :disabled="!validHandling" :loading="submitting" @click="submitHandling">{{ t('admin.v2.slaTasks.save') }}</el-button></template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿救援队列（SLA 任务，契约 ErrandSlaTaskPage）。
 *
 * 服务端事实（出处 packages/api-contract/openapi.yaml，读码核对）：
 *  - GET /admin/errand/sla-tasks：status/layer/kind 三枚筛选全部服务端消费（改条件必须重打服务端，
 *    useCursorList 的 server 模式），按到期升序 keyset 游标。
 *  - POST close：body 只有 { result }（处置结论 2~500，审计必填）；只有 OPEN 可关闭，
 *    终态再动 409 —— 本页对 409 明说"已被他人处置"并就地刷新，不让管理员对着旧行反复点。
 *  - POST 开任务：body 必填 kind + layer（layer 只能升不能降），dueAt/owner 可选；
 *    同单同 kind 幂等去重，页面不承诺"新建"还是"命中既有"（去重旗标在响应头，客户端拿不到）。
 *  - 到期着色只对 OPEN 行有意义：已过期红、1 小时内橙；"现在"取浏览器时钟（60s 一跳），
 *    列表行没有 serverTime，页面顶部已声明仅供参考。
 */
import { useRoute } from 'vue-router'
import { computed, onActivated, onDeactivated, onMounted, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  claimErrandSlaTask, transferErrandSlaTask, followUpErrandSlaTask, cancelErrandSlaTask,
  closeErrandSlaTask,
  createErrandSlaTask,
  listErrandSlaHistory, listErrandSlaOwnerCandidates, type ErrandOwnerCandidate, listErrandSlaTasks,
} from '../../api/admin'
import { generateIdempotencyKey, V2ApiError } from '../../api/client'
import {
  blockReasonText, ERRAND_SLA_KIND_DOMAIN,
  ERRAND_SLA_LAYER_DOMAIN,
  ERRAND_SLA_STATUS_DOMAIN,
  formatRfc3339,
  isRfc3339,
  isUuidV7,
  remainingText,
  type TagType,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type SlaKind = Schemas['ErrandSlaTaskKind']
type SlaLayer = Schemas['ErrandSlaLayer']
type SlaStatus = Schemas['ErrandSlaTaskStatus']
type SlaRow = Schemas['AdminErrandSlaTaskRow']

const { t } = useI18n()

const SLA_KIND_KEY: Record<SlaKind, string> = {
  ACCEPT_OVERDUE: 'kindAcceptOverdue',
  DELIVERY_OVERDUE: 'kindDeliveryOverdue',
  AUTO_COMPLETE_BLOCK: 'kindAutoCompleteBlock',
  LOCATION_STALE: 'kindLocationStale',
  RECEIPT_LOCKED: 'kindReceiptLocked',
  DISPUTE_IDLE: 'kindDisputeIdle',
  ACCEPT_DUE_SOON: 'kindAcceptDueSoon',
  PICKUP_OVERDUE: 'kindPickupOverdue',
  PAYMENT_UNCONFIRMED: 'kindPaymentUnconfirmed',
  REFUND_UNCONFIRMED: 'kindRefundUnconfirmed',
  HANDOFF_INTERRUPTED: 'kindHandoffInterrupted',
  SOURCE_ABNORMAL: 'kindSourceAbnormal',
  DISPUTE_OPEN: 'kindDisputeOpen',
  CUSTOM: 'kindCustom',
}
const SLA_LAYER_KEY: Record<SlaLayer, string> = { WARN: 'layerWarn', BREACH: 'layerBreach', CRITICAL: 'layerCritical' }
const SLA_LAYER_TAG: Record<SlaLayer, TagType> = { WARN: 'warning', BREACH: 'danger', CRITICAL: 'danger' }
const SLA_STATUS_KEY: Record<SlaStatus, string> = {
  OPEN: 'statusOpen',
  DONE: 'statusDone',
  CANCELLED: 'statusCancelled',
}
const SLA_STATUS_TAG: Record<SlaStatus, TagType> = { OPEN: 'primary', DONE: 'success', CANCELLED: 'info' }

function slaKindText(kind: SlaKind): string {
  return t(`admin.v2.slaTasks.${SLA_KIND_KEY[kind]}`)
}
function slaLayerText(layer: SlaLayer): string {
  return t(`admin.v2.slaTasks.${SLA_LAYER_KEY[layer]}`)
}
function slaLayerTag(layer: SlaLayer): TagType {
  return SLA_LAYER_TAG[layer]
}
function slaStatusText(status: SlaStatus): string {
  return t(`admin.v2.slaTasks.${SLA_STATUS_KEY[status]}`)
}
function slaStatusTag(status: SlaStatus): TagType {
  return SLA_STATUS_TAG[status]
}

/** 到期着色（展示口径）：仅 OPEN 行参与；已过期红、1 小时内橙，其余不着色。 */
function dueTone(row: SlaRow, now: number): '' | 'is-overdue' | 'is-soon' {
  if (row.status !== 'OPEN' || !row.dueAt) return ''
  const millis = Date.parse(row.dueAt) - now
  if (!Number.isFinite(millis)) return ''
  if (millis <= 0) return 'is-overdue'
  if (millis < 3_600_000) return 'is-soon'
  return ''
}

// ---------------------------------------------------------------- 队列（服务端筛选 + 游标）

interface SlaFilters {
  status?: SlaStatus
  layer?: SlaLayer
  kind?: SlaKind
}

const statusFilter = ref<'' | SlaStatus>('')
const layerFilter = ref<'' | SlaLayer>('')
const kindFilter = ref<'' | SlaKind>('')

const list = useCursorList<SlaRow, SlaFilters>({
  fetchPage: (query) => listErrandSlaTasks(query),
  filter: () => ({
    status: statusFilter.value === '' ? undefined : statusFilter.value,
    layer: layerFilter.value === '' ? undefined : layerFilter.value,
    kind: kindFilter.value === '' ? undefined : kindFilter.value,
  }),
})

/** 三枚筛选都进了服务端查询 ⇒ 改任何一枚都要重新打服务端（游标属于旧条件）。 */
watch([statusFilter, layerFilter, kindFilter], () => void list.reload())

function refresh(): void {
  void list.reload()
}

function asRow(row: unknown): SlaRow {
  return row as SlaRow
}

// ---------------------------------------------------------------- 到期倒计时（浏览器时钟，仅参考）

/** 60 秒一跳只驱动重渲染；换算在 format.ts 的 remainingText 纯函数里。ticker 只推 nowTick，
 *  绝不 reload——否则管理员翻页后会被定时刷新打回第一页。首屏加载单独走下方 onMounted。 */
const nowTick = ref(Date.now())
let ticker: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  ticker = setInterval(() => { nowTick.value = Date.now() }, 60_000)
})
onMounted(() => {
  void list.reload()
})
onUnmounted(() => {
  if (ticker !== null) clearInterval(ticker)
})

// ---------------------------------------------------------------- 关单（处置结论必填，409 就地刷新）

const submitting = ref(false)

async function closeTask(row: SlaRow): Promise<void> {
  if (submitting.value) return
  if (row.status !== 'OPEN') {
    ElMessage.warning(t('admin.v2.slaTasks.closeOnlyOpen'))
    return
  }
  let result: string
  try {
    const answer = await ElMessageBox.prompt(
      t('admin.v2.slaTasks.closePrompt'),
      t('admin.v2.slaTasks.closeTitle', { kind: slaKindText(row.kind), orderId: row.orderId }),
      {
        type: 'warning',
        confirmButtonText: t('admin.v2.slaTasks.confirmClose'),
        cancelButtonText: t('admin.v2.slaTasks.cancel'),
        inputPlaceholder: t('admin.v2.slaTasks.closeInputPlaceholder'),
        inputPattern: /^[\s\S]{2,500}$/,
        inputErrorMessage: t('admin.v2.slaTasks.closeInputError'),
      },
    )
    result = (answer.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (result.length < 2 || result.length > 500) {
    ElMessage.warning(t('admin.v2.slaTasks.closeTooShort'))
    return
  }
  submitting.value = true
  try {
    const receipt = await closeErrandSlaTask(row.id, { expectedVersion: row.version, result })
    ElMessage.success(receipt.state === 'NO_OP'
      ? t('admin.v2.slaTasks.closeNoop')
      : t('admin.v2.slaTasks.closed', { auditId: receipt.auditLogId }))
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error(t('admin.v2.slaTasks.closeConflict'))
      await list.reload()
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    submitting.value = false
  }
}

// ---------------------------------------------------------------- 按订单开任务（折叠入口）

const handlingFocus = useDialogFocusReturn()
const handlingVisible = ref(false)
const handlingRow = ref<SlaRow>()
const handlingAction = ref<'claim' | 'transfer' | 'followUp' | 'cancelRound'>('claim')
const historyOpen = ref(false)
type HistoryTarget = Pick<SlaRow, 'id' | 'orderId'>
const historyTask = ref<HistoryTarget>()
const historyRows = ref<SlaRow[]>([])
const historyReason = ref('')
const historyCursor = ref<string | null>(null)
const historyBusy = ref(false)
const historyFailed = ref(false)
let historyRequest = 0
async function showHistory(row: HistoryTarget, more = false) {
  const sequence = ++historyRequest
  historyTask.value = row
  historyOpen.value = historyBusy.value = true
  historyFailed.value = false
  if (!more) { historyRows.value = []; historyReason.value = ''; historyCursor.value = null }
  try {
    const page = await listErrandSlaHistory(row.id, { limit: 20, ...(more && historyCursor.value ? { cursor: historyCursor.value } : {}) })
    if (sequence !== historyRequest) return
    historyReason.value = page.blockReason
    historyRows.value = more ? [...historyRows.value, ...page.items] : page.items
    historyCursor.value = page.nextCursor ?? null
  } catch { if (sequence === historyRequest) historyFailed.value = true }
  finally { if (sequence === historyRequest) historyBusy.value = false }
}
const route = useRoute()
const pageActive = ref(true)
onActivated(() => { pageActive.value = true })
onDeactivated(() => { pageActive.value = false })
watch(() => pageActive.value && route?.name === 'V2ErrandSlaTasks'
  ? [route.query.taskId, route.query.orderId] : [], ([taskId, orderId]) => {
  if (typeof taskId === 'string' && isUuidV7(taskId) && typeof orderId === 'string' && isUuidV7(orderId))
    void showHistory({ id: taskId, orderId })
}, { immediate: true, flush: 'post' })
const ownerOptions = ref<ErrandOwnerCandidate[]>([])
const ownerQuery = ref('')
const ownerCursor = ref<string | null>(null)
const ownersBusy = ref(false)
const ownersFailed = ref(false)
let ownerRequest = 0
async function searchOwners(q: string, more = false) {
  const sequence = ++ownerRequest
  ownerQuery.value = q
  if (!more) { ownerOptions.value = []; ownerCursor.value = null }
  ownersBusy.value = true
  ownersFailed.value = false
  try {
    const page = await listErrandSlaOwnerCandidates({ q, limit: 20, ...(more && ownerCursor.value ? { cursor: ownerCursor.value } : {}) })
    if (sequence !== ownerRequest) return
    ownerOptions.value = more ? [...ownerOptions.value, ...page.items] : page.items
    ownerCursor.value = page.nextCursor ?? null
  } catch { if (sequence === ownerRequest) ownersFailed.value = true }
  finally { if (sequence === ownerRequest) ownersBusy.value = false }
}
const targetOwner = ref('')
const handlingReason = ref('')
const nextFollowUp = ref<Date>()
const validHandling = computed(() => handlingReason.value.trim().length >= 2 &&
  (handlingAction.value !== 'transfer' || isUuidV7(targetOwner.value.trim())) &&
  (handlingAction.value !== 'followUp' || !!nextFollowUp.value))
function beginHandling(row: SlaRow) {
  handlingFocus.remember()
  handlingRow.value = row
  handlingAction.value = row.owner ? 'followUp' : 'claim'
  targetOwner.value = handlingReason.value = ''
  nextFollowUp.value = undefined
  handlingVisible.value = true
}
async function submitHandling() {
  const row = handlingRow.value
  if (!row || !validHandling.value || submitting.value) return
  const body = { expectedVersion: row.version, reason: handlingReason.value.trim() }
  submitting.value = true
  try {
    switch (handlingAction.value) {
      case 'claim': await claimErrandSlaTask(row.id, body); break
      case 'transfer': await transferErrandSlaTask(row.id, { ...body, targetOwner: targetOwner.value.trim() }); break
      case 'followUp': await followUpErrandSlaTask(row.id, { ...body, nextFollowUpAt: nextFollowUp.value!.toISOString() }); break
      case 'cancelRound': await cancelErrandSlaTask(row.id, body); break
    }
    handlingVisible.value = false
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      handlingVisible.value = false
      ElMessage.error(t('admin.v2.slaTasks.closeConflict'))
      await list.reload()
    } else ElMessage.error(describeActionFailure(cause))
  } finally { submitting.value = false }
}

const createOrderId = ref('')
const createKind = ref<SlaKind>('CUSTOM')
const createLayer = ref<SlaLayer>('WARN')
const createDueAt = ref('')
const creating = ref(false)
const pendingCreate = ref<{
  orderId: string
  body: Schemas['ErrandSlaTaskCreateRequest']
  idempotencyKey: string
}>()

function prepareCreate(): { ok: true; orderId: string; body: Schemas['ErrandSlaTaskCreateRequest'] }
  | { ok: false; warning: string } {
  const orderId = createOrderId.value.trim()
  if (!isUuidV7(orderId)) return { ok: false as const, warning: t('admin.v2.slaTasks.orderIdInvalid') }
  const body: Schemas['ErrandSlaTaskCreateRequest'] = { kind: createKind.value, layer: createLayer.value }
  const dueAt = createDueAt.value.trim()
  if (dueAt !== '') {
    if (!isRfc3339(dueAt)) {
      return { ok: false as const, warning: t('admin.v2.slaTasks.dueAtInvalid') }
    }
    body.dueAt = dueAt
  }
  return { ok: true as const, orderId, body }
}

async function submitCreate(): Promise<void> {
  if (creating.value) return
  if (!pendingCreate.value) {
    const prepared = prepareCreate()
    if (!prepared.ok) {
      ElMessage.warning(prepared.warning)
      return
    }
    pendingCreate.value = { orderId: prepared.orderId, body: prepared.body, idempotencyKey: generateIdempotencyKey() }
  }
  const intent = pendingCreate.value
  creating.value = true
  try {
    const row = await createErrandSlaTask(intent.orderId, intent.body, { idempotencyKey: intent.idempotencyKey })
    pendingCreate.value = undefined
    // 去重旗标（X-Errand-Task-Deduped）在响应头里，客户端读不到：如实说"服务端幂等去重"，不承诺新建
    ElMessage.success(t('admin.v2.slaTasks.createConfirmed', { status: slaStatusText(row.status) }))
    createOrderId.value = ''
    createDueAt.value = ''
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && (cause.httpStatus === 400 || cause.httpStatus === 422)) {
      pendingCreate.value = undefined
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    creating.value = false
  }
}

defineExpose({
  list,
  statusFilter,
  layerFilter,
  kindFilter,
  refresh,
  nowTick,
  dueTone,
  slaKindText,
  slaLayerText,
  slaLayerTag,
  slaStatusText,
  slaStatusTag,
  submitting,
  historyRows, showHistory, historyReason, ownerOptions, searchOwners, closeTask, beginHandling, submitHandling, handlingReason, handlingVisible, handlingAction, targetOwner, nextFollowUp,
  createOrderId,
  createKind,
  createLayer,
  createDueAt,
  creating,
  prepareCreate,
  submitCreate,
  describeLoadFailure,
})
</script>

<style scoped>
.v2-sla-tasks__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-sla-tasks__title {
  font-weight: 600;
}
.v2-sla-tasks__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sla-tasks__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-sla-tasks__select {
  width: 160px;
}
.v2-sla-tasks__kind {
  width: 220px;
}
.v2-sla-tasks__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-sla-tasks__phase--error {
  color: var(--feige-danger-text);
}
.v2-sla-tasks__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-sla-tasks__create {
  margin-top: 16px;
  border-top: 1px solid var(--feige-border-color);
}
.v2-sla-tasks__create-form {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.v2-sla-tasks__order {
  width: 320px;
}
.v2-sla-tasks__due {
  width: 340px;
}
.is-overdue {
  color: var(--feige-danger-text);
  font-weight: 600;
}
.is-soon {
  color: var(--feige-warning-text);
  font-weight: 600;
}
</style>
