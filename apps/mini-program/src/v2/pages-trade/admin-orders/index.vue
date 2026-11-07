<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-ado feige-page">
    <view class="v2-ado__topbar">
      <view class="v2-ado__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-ado__back-icon" /></view>
      <text class="v2-ado__title">{{ t('mini.adminOrders.title') }}</text>
      <view class="v2-ado__topbar-spacer" />
    </view>

    <!-- me() 失败：证明不了身份也证伪不了，按错误态如实展示（绝不把它说成"无权访问"） -->
    <feige-error-phase v-if="accessError" :text="accessError" kind="error" @retry="init" />

    <!-- 非管理员：如实提示无权访问，不伪造空列表、也不再发任何管理请求 -->
    <view v-else-if="accessChecked && !isAdminViewer" class="feige-phase">
      <view class="feige-phase__icon"><view class="feige-i feige-i-shield-gray" /></view>
      <text class="v2-ado__denied-title">{{ t('mini.adminOrders.noAccessTitle') }}</text>
      <text class="v2-ado__denied-body">{{ t('mini.adminOrders.noAccessBody') }}</text>
    </view>

    <view v-else-if="accessChecked" class="v2-ado__body">
      <!-- 业务 tab（bizType 进 SQL，切 tab 重新打服务端，与 PC 端同一筛选口径） -->
      <view class="v2-ado__tabs">
        <view
          class="v2-ado__tab"
          :class="{ 'v2-ado__tab--active': tab === 'SECONDHAND' }"
          @tap="switchTab('SECONDHAND')"
        >{{ t('mini.enums.data.secondhand') }}</view>
        <view
          class="v2-ado__tab"
          :class="{ 'v2-ado__tab--active': tab === 'ERRAND' }"
          @tap="switchTab('ERRAND')"
        >{{ t('mini.enums.data.errand') }}</view>
        <view class="v2-ado__filter feige-press" @tap="stateSheetVisible = true">
          <text>{{ stateFilterLabel }}</text>
          <view class="feige-i feige-i-chevron-grayLight v2-ado__filter-icon" />
        </view>
      </view>

      <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.common.loading') }}</text></view>
      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
      <view v-else-if="state === 'empty'" class="feige-phase">
        <view class="feige-phase__icon"><view class="feige-i feige-i-receipt-gray" /></view>
        <text class="v2-ado__empty-text">{{ t('mini.adminOrders.empty') }}</text>
      </view>

      <template v-else>
        <view v-for="item in items" :key="item.orderId" class="v2-ado__card">
          <view class="v2-ado__row">
            <text class="v2-ado__order-id feige-num">{{ shortId(item.orderId) }}</text>
            <text class="v2-ado__badge" :class="stateBadgeClass(item.state)">{{ stateLabel(item.state) }}</text>
          </view>
          <view class="v2-ado__row v2-ado__row--sub">
            <text class="v2-ado__amount feige-num">{{ formatMoney(item.amountMinor, item.currency) }}</text>
            <text v-if="item.refundedAmountMinor !== undefined" class="v2-ado__refunded feige-num">
              {{ t('mini.adminOrders.refundedLabel') }} {{ formatMoney(item.refundedAmountMinor, item.currency) }}
            </text>
          </view>
          <view class="v2-ado__row v2-ado__row--meta">
            <text class="v2-ado__meta">{{ formatDateTime(item.createdAt) }}</text>
            <text class="v2-ado__meta">{{ partiesText(item) }}</text>
          </view>
          <view class="v2-ado__dispose feige-press" @tap="openDispose(item)">{{ t('mini.adminOrders.dispose') }}</view>
        </view>

        <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.wallet.retrySuffix') }}</view>
        <view v-else-if="exhausted" class="feige-more feige-more--end">{{ t('mini.common.noMore') }}</view>
      </template>
    </view>

    <!-- 状态筛选（state 进 SQL；值域 = 契约 AdminOrderState 并集，未登记原文直出） -->
    <FeigeBottomSheet :visible="stateSheetVisible" :title="t('mini.adminOrders.filterState')" show-close @close="stateSheetVisible = false">
      <scroll-view scroll-y class="v2-ado__state-scroll">
        <view
          class="feige-sheet__item"
          :class="{ 'feige-sheet__item--active': stateFilter === '' }"
          @tap="onStateFilterSelect('')"
        >
          <text class="feige-sheet__label">{{ t('mini.adminOrders.filterAll') }}</text>
        </view>
        <view
          v-for="value in ORDER_STATE_DOMAIN"
          :key="value"
          class="feige-sheet__item"
          :class="{ 'feige-sheet__item--active': stateFilter === value }"
          @tap="onStateFilterSelect(value)"
        >
          <text class="feige-sheet__label">{{ stateLabel(value) }}</text>
        </view>
      </scroll-view>
    </FeigeBottomSheet>

    <!-- 处置动作菜单：五个基础强动作（契约 AdminOrderActionRequest 的非仲裁子集），
         danger 口径与 PC 端一致（CLOSE 之外全部红色） -->
    <FeigeActionSheet
      :visible="actionSheetVisible"
      :actions="disposeActions"
      @select="onDisposeSelect"
      @close="actionSheetVisible = false"
    />

    <!-- 处置表单（二次确认层）：审批单必填 + 理由必填（服务端逐格校验，缺位 409/400）；
         退款另收整数分金额。失败错误原样上屏，绝不吞成 toast 一闪而过 -->
    <FeigeBottomSheet :visible="formVisible" :title="formTitle" show-close @close="closeForm">
      <view class="v2-ado__form">
        <text class="v2-ado__form-fact">
          {{ formFactLine }}
        </text>

        <text class="v2-ado__form-label">{{ t('mini.adminOrders.form.approvalLabel') }}</text>
        <text class="v2-ado__form-hint">{{ t('mini.adminOrders.form.approvalHint') }}</text>
        <view v-if="approvalLoading" class="v2-ado__form-approvals-loading"><view class="feige-spinner" /></view>
        <view v-else-if="approvalOptions.length === 0" class="v2-ado__form-approvals-empty">
          <text>{{ t('mini.adminOrders.form.approvalEmpty') }}</text>
        </view>
        <view
          v-for="option in approvalOptions"
          :key="option.id"
          class="v2-ado__form-approval"
          :class="{ 'v2-ado__form-approval--active': approvalId === option.id }"
          @tap="approvalId = option.id"
        >
          <text class="v2-ado__form-approval-text feige-num">{{ approvalOptionLabel(option) }}</text>
        </view>
        <input
          v-model="approvalId"
          class="v2-ado__form-input feige-num"
          :placeholder="t('mini.adminOrders.form.approvalManual')"
          placeholder-class="v2-ado__form-input-ph"
        />

        <text class="v2-ado__form-label">{{ t('mini.adminOrders.form.reasonLabel') }}</text>
        <textarea
          v-model="reason"
          class="v2-ado__form-textarea"
          :maxlength="500"
          :placeholder="t('mini.adminOrders.form.reasonPlaceholder')"
          placeholder-class="v2-ado__form-input-ph"
        />

        <template v-if="activeAction === 'FORCE_REFUND'">
          <text class="v2-ado__form-label">{{ t('mini.adminOrders.form.amountLabel') }}</text>
          <input
            v-model="amountInput"
            class="v2-ado__form-input feige-num"
            type="number"
            :placeholder="t('mini.adminOrders.form.amountHint')"
            placeholder-class="v2-ado__form-input-ph"
          />
          <!-- P2 修复（2026-11-07）：输入框量纲是整数分、预填整单分值，管理员极易把量纲
               当成元（输入 299 实为 ¥2.99）——下方实时换算成元，填错量纲一眼可见。 -->
          <text v-if="amountPreviewText" class="v2-ado__form-preview">{{ amountPreviewText }}</text>
        </template>

        <text v-if="formError" class="v2-ado__form-error">{{ formError }}</text>

        <button
          class="v2-ado__form-confirm feige-press"
          :class="{ 'v2-ado__form-confirm--danger': confirmDanger }"
          :disabled="submitting"
          @tap="confirmAction"
        >{{ submitting ? t('mini.adminOrders.form.submitting') : t('mini.adminOrders.form.confirm') }}</button>
      </view>
    </FeigeBottomSheet>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 管理员订单处置页（2026-11-01）：手机上的二手/跑腿订单基本处置。
 *
 * 服务端事实（均为读码核对，PC 端 apps/admin/src/v2/views/orders/index.vue 同一口径）：
 *  - 列表 GET /api/v2/admin/orders（契约 adminListOrders）：bizType/state 都进 SQL，
 *    游标分页；行只读契约 AdminOrderRecord。
 *  - 强操作 POST /api/v2/admin/orders（契约 adminActOnOrder）：**全部**基础动作都要求
 *    reason（2~500，进 operation_audit）与 approvalId（已复核审批单，四眼原则，缺位 409
 *    ADMIN_ACTION_REQUIRES_APPROVAL）；FORCE_REFUND 另要求 amountMinor（整数分，
 *    不得超过订单可退余额）。本页逐单收集这两格，不做任何固定理由兜底。
 *  - 审批单候选 GET /api/v2/admin/approvals?state=APPROVED&action&targetId（V129）。
 *
 * 如实记录的能力边界（不在手机上伪装）：
 *  - 仲裁裁决/执行（RULE_ARBITRATION/EXECUTE_ARBITRATION）只保留在 PC 工作台：caseId
 *    取自订单仲裁案卷，列表行不下发它，手机上无来源可填——放按钮就是点了必然 400 的假按钮。
 *  - 契约 AdminOrderActionRequest 没有 otpCode 分量：订单强操作的高危闸是审批单四眼复核，
 *    不是 MFA；若服务端将来要求 MFA，403/4xx 错误会原样上屏。
 *  - 动作在该行状态下是否合法由服务端状态机裁决：本页照 PC 端口映射列出五个基础动作，
 *    不在客户端复刻状态迁移表（复刻必漂移）；非法迁移的拒绝原样展示。
 *  - 管理视角判定沿用 mini 的 isAdminRole（MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN）：
 *    FINANCE_OPERATOR 在服务端 x-roles 内但不在小程序管理视角里，进不了本页（已知边界）。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { me, type CurrentUser } from '../../services/api/identity'
import {
  adminActOnOrder,
  adminOrdersPager,
  listAdminOrderApprovals,
  type AdminActionReceipt,
  type AdminApproval,
  type AdminOrderRecord,
  type AdminOrderState,
} from '../../services/api/admin'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime, formatMoney, formatYuanMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeActionSheet from '../../pages/shared/FeigeActionSheet.vue'
import FeigeBottomSheet from '../../pages/shared/FeigeBottomSheet.vue'
import { isAdminRole } from '../../pages/shared/admin-mode'
import { useMiniI18n } from '../../i18n'

type Schemas = components['schemas']
type OrderAction = Schemas['AdminOrderActionRequest']['action']
type ApprovalAction = Schemas['AdminApprovalAction']

const { t } = useMiniI18n()

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// ── 管理视角判定（身份驱动）：me() 的服务端角色是唯一依据 ──
const accessChecked = ref(false)
const accessError = ref('')
const user = ref<CurrentUser | null>(null)
const isAdminViewer = computed(() => isAdminRole(user.value?.role))

// ── 列表：二手 + 跑腿两个 tab（bizType）+ 状态筛选（state），都进 SQL ──
const tab = ref<'SECONDHAND' | 'ERRAND'>('SECONDHAND')
const stateFilter = ref<AdminOrderState | ''>('')
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<AdminOrderRecord[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)
let pager: ReturnType<typeof adminOrdersPager> | null = null

/** 契约 AdminOrderState 全量值域（与 PC 端 format.ts ORDER_STATE_DOMAIN 同源，未登记原文直出）。 */
const ORDER_STATE_DOMAIN: readonly AdminOrderState[] = [
  'CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED', 'UNPAID',
  'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION', 'COMPLETED_MANUAL', 'COMPLETED_AUTO',
  'COMPLETED_ADMIN', 'DISPUTED', 'POST_COMPLETION_DISPUTE',
]

/**
 * 五个基础强动作（PC 端 actions 的非仲裁子集，顺序即动作菜单顺序）。
 * 状态机合法性由服务端裁决，拒绝原样上屏（理由见文件头）。
 */
const ORDER_ACTIONS: readonly OrderAction[] = ['FORCE_REFUND', 'FORCE_RELEASE_ESCROW', 'FORCE_COMPLETE', 'FORCE_CANCEL', 'CLOSE']

/** 订单动作 → 审批动作码（与 PC 端 APPROVAL_ACTION_OF / AdminAuditService.SensitiveAction 逐字对齐）。 */
const APPROVAL_ACTION_OF: Record<OrderAction, ApprovalAction> = {
  FORCE_REFUND: 'FORCE_REFUND',
  FORCE_RELEASE_ESCROW: 'ESCROW_RELEASE',
  FORCE_COMPLETE: 'ORDER_FORCE_COMPLETE',
  FORCE_CANCEL: 'ORDER_FORCE_CANCEL',
  CLOSE: 'ORDER_CLOSE',
  // 仲裁两值不在本页动作菜单里（见文件头），映射表仍按契约补全以防漏格
  RULE_ARBITRATION: 'ARBITRATION_RULE',
  EXECUTE_ARBITRATION: 'ARBITRATION_EXECUTE',
}

function stateLabel(value: AdminOrderState | string): string {
  // 未登记的状态原文直出：契约外字符串说明有一侧说谎，看见原文比看见空白有用
  const key = `mini.adminOrders.state.${value}`
  const text = t(key)
  return text === key ? String(value) : text
}

function stateBadgeClass(value: string): string {
  // 与 PC 端 orderStateTag 同口径：终态/完成 success，进行中 info，争议/异常 danger，等待 warning
  if (value === 'COMPLETED' || value === 'COMPLETED_MANUAL' || value === 'COMPLETED_AUTO' || value === 'COMPLETED_ADMIN') return 'v2-ado__badge--ok'
  if (value === 'DISPUTED' || value === 'POST_COMPLETION_DISPUTE' || value === 'CANCELLED' || value === 'CLOSED') return 'v2-ado__badge--bad'
  if (value === 'RESERVED' || value === 'DELIVERED_AWAITING_CONFIRMATION') return 'v2-ado__badge--warn'
  return 'v2-ado__badge--info'
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

/** 参与人：买/卖/骑手三方短 ID（联合视图天然单边为空，缺方显示「—」，不补假账号）。 */
function partiesText(row: AdminOrderRecord): string {
  return `${shortId(row.buyerUserId)} / ${shortId(row.sellerUserId)} / ${shortId(row.riderUserId)}`
}

const stateFilterLabel = computed(() =>
  stateFilter.value === '' ? t('mini.adminOrders.filterAll') : stateLabel(stateFilter.value))

async function load(): Promise<void> {
  state.value = 'loading'
  moreError.value = ''
  exhausted.value = false
  pager = adminOrdersPager({
    limit: 20,
    bizType: tab.value,
    state: stateFilter.value === '' ? undefined : stateFilter.value,
  })
  try {
    const page = await pager.next()
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause)
    errorKind.value = 'error'
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (!page) return
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function switchTab(biz: 'SECONDHAND' | 'ERRAND'): void {
  if (tab.value === biz) return
  tab.value = biz
  void load()
}

// ── 状态筛选 ──
const stateSheetVisible = ref(false)

function onStateFilterSelect(value: AdminOrderState | ''): void {
  stateSheetVisible.value = false
  if (stateFilter.value === value) return
  stateFilter.value = value
  // 两枚筛选都进 SQL ⇒ 改条件必须重新打服务端（与 PC 端 watch reload 同理）
  void load()
}

// ── 处置：动作菜单 → 表单（审批单 + 理由 [+ 退款金额]）→ 确认执行 ──
const actionSheetVisible = ref(false)
const activeRow = ref<AdminOrderRecord | null>(null)
const activeAction = ref<OrderAction | null>(null)
const formVisible = ref(false)
const formError = ref('')
const submitting = ref(false)
const reason = ref('')
const approvalId = ref('')
const amountInput = ref('')
const approvalOptions = ref<AdminApproval[]>([])
const approvalLoading = ref(false)

/** 动作菜单项（与 FeigeActionSheet.SheetAction 同形；类型就地声明，不从 .vue 导入类型）。 */
const disposeActions = computed<{ key: string; label: string; danger?: boolean }[]>(() => ORDER_ACTIONS.map((action) => ({
  key: action,
  label: t(`mini.adminOrders.action.${action}`),
  // danger 口径与 PC 端一致：CLOSE 之外全部红色（退款/放款/完成/取消都是资金或状态强迁）
  danger: action !== 'CLOSE',
})))

const formTitle = computed(() =>
  activeAction.value ? t(`mini.adminOrders.action.${activeAction.value}`) : t('mini.adminOrders.form.title'))

const formFactLine = computed(() => {
  const row = activeRow.value
  if (!row) return ''
  return `${shortId(row.orderId)} · ${stateLabel(row.state)} · ${formatMoney(row.amountMinor, row.currency)}`
})

/** 确认按钮的 danger 口径与 PC 端一致（CLOSE 之外红色）。 */
const confirmDanger = computed(() => activeAction.value !== null && activeAction.value !== 'CLOSE')

function openDispose(row: AdminOrderRecord): void {
  activeRow.value = row
  actionSheetVisible.value = true
}

function onDisposeSelect(key: string): void {
  if (!ORDER_ACTIONS.includes(key as OrderAction)) return
  activeAction.value = key as OrderAction
  void openForm()
}

async function openForm(): Promise<void> {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return
  reason.value = ''
  approvalId.value = ''
  formError.value = ''
  // 强制退款默认整单金额（与 PC 端一致）：可退余额（已退过一部分）由服务端裁决
  amountInput.value = action === 'FORCE_REFUND' ? String(row.amountMinor) : ''
  approvalOptions.value = []
  formVisible.value = true
  await loadApprovals(row, action)
}

/** 审批单候选：拉取失败不阻断手工粘贴通道，但错误原样留在表单上（服务端执行时还会逐格复核）。 */
async function loadApprovals(row: AdminOrderRecord, action: OrderAction): Promise<void> {
  approvalLoading.value = true
  try {
    const page = await listAdminOrderApprovals({
      state: 'APPROVED',
      action: APPROVAL_ACTION_OF[action],
      targetId: row.orderId,
      limit: 100,
    })
    approvalOptions.value = page.items
  } catch (cause) {
    approvalOptions.value = []
    formError.value = errorTextOf(cause)
  } finally {
    approvalLoading.value = false
  }
}

function approvalOptionLabel(option: AdminApproval): string {
  const amount = option.amountMinor === undefined
    ? t('mini.adminOrders.form.approvalNoAmount')
    : formatMoney(option.amountMinor, option.currency ?? 'CNY')
  return `${option.id.slice(0, 8)}… · ${amount} · ${option.requestedBy.slice(0, 8)}…`
}

/**
 * FORCE_REFUND 金额实时换算预览（P2 修复，2026-11-07）：输入量纲是整数分，
 * 填成元的量纲会差 100 倍——输入合法时下方实时展示换算结果。
 */
const amountPreviewText = computed(() => {
  const rawInput = amountInput.value.trim()
  if (!/^\d+$/.test(rawInput)) return ''
  return t('mini.adminOrders.form.amountPreview', { yuan: formatYuanMinor(Number(rawInput)) })
})

/** 整数分校验（契约 MoneyMinor 不收浮点分；与 PC 端 parseAmountMinor 同口径）。 */
const INTEGER_MINOR = /^\d+$/

function parseAmountMinor(raw: string, row: AdminOrderRecord): { ok: true; minor: number } | { ok: false; warning: string } {
  const trimmed = raw.trim()
  if (!INTEGER_MINOR.test(trimmed)) return { ok: false, warning: t('mini.adminOrders.form.amountNotInteger') }
  const minor = Number(trimmed)
  if (minor <= 0) return { ok: false, warning: t('mini.adminOrders.form.amountNotPositive') }
  if (minor > row.amountMinor) {
    return { ok: false, warning: t('mini.adminOrders.form.amountExceedsOrder', { total: formatMoney(row.amountMinor, row.currency) }) }
  }
  return { ok: true, minor }
}

/**
 * 校验顺序即"先挡住必然 400/409 的那一类"：审批单 → 理由长度 → 退款金额。
 * 任一不过都直接返回，相位不会被带进 submitting。
 */
function prepare(): { ok: true; body: Schemas['AdminOrderActionRequest'] } | { ok: false; warning: string } {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return { ok: false, warning: t('mini.adminOrders.form.approvalRequired') }

  const approval = approvalId.value.trim()
  if (approval === '') return { ok: false, warning: t('mini.adminOrders.form.approvalRequired') }

  const text = reason.value.trim()
  if (text.length < 2) return { ok: false, warning: t('mini.adminOrders.form.reasonTooShort') }
  if (text.length > 500) return { ok: false, warning: t('mini.adminOrders.form.reasonTooLong') }

  const body: Schemas['AdminOrderActionRequest'] = {
    orderId: row.orderId,
    bizType: row.bizType,
    action,
    reason: text,
    approvalId: approval,
  }
  if (action === 'FORCE_REFUND') {
    const amount = parseAmountMinor(amountInput.value, row)
    if (!amount.ok) return { ok: false, warning: amount.warning }
    body.amountMinor = amount.minor
    body.currency = row.currency
  }
  // 审批单金额与本次提交金额的本地对账（与 PC 端同口径）：服务端执行时还会再比一次，
  // 这里先挡是为了不让管理员点完才收到 409。手填 ID 不在候选里，交给服务端判。
  const selected = approvalOptions.value.find((item) => item.id === approval)
  if (selected) {
    const expectedAmount = body.amountMinor ?? null
    if ((selected.amountMinor ?? null) !== expectedAmount) {
      return { ok: false, warning: t('mini.adminOrders.form.approvalAmountMismatch') }
    }
  }
  return { ok: true, body }
}

async function confirmAction(): Promise<void> {
  if (!activeRow.value || !activeAction.value || submitting.value) return
  const prepared = prepare()
  if (!prepared.ok) {
    formError.value = prepared.warning
    return
  }
  submitting.value = true
  formError.value = ''
  try {
    const receipt = await adminActOnOrder(prepared.body)
    formVisible.value = false
    activeRow.value = null
    activeAction.value = null
    Taro.showToast({ title: receiptText(receipt), icon: 'none' })
    // 成功后重拉当前筛选的第一页（状态可能已被本次动作推进）
    await load()
  } catch (cause) {
    // 失败原样上屏：契约信封 message / 网络文案，绝不吞成"操作失败"
    formError.value = errorTextOf(cause, t('mini.common.operationFailed'))
  } finally {
    submitting.value = false
  }
}

/** NO_OP 是结算命令的同键重放（DUPLICATE），必须显式说出来，不能读成"又执行了一次"。 */
function receiptText(receipt: AdminActionReceipt): string {
  if (receipt.state === 'NO_OP') return t('mini.adminOrders.receipt.noOp')
  if (receipt.state === 'REJECTED') {
    return t('mini.adminOrders.receipt.rejected', { detail: receipt.message ?? receipt.state })
  }
  return t('mini.adminOrders.receipt.applied', { state: receipt.state })
}

function closeForm(): void {
  if (submitting.value) return
  formVisible.value = false
}

function goBack(): void {
  Taro.navigateBack().catch(() => Taro.navigateTo({ url: '/v2/pages/profile/index' }))
}

async function init(): Promise<void> {
  accessChecked.value = false
  accessError.value = ''
  try {
    user.value = await me()
  } catch (cause) {
    // me() 失败：证明不了身份，按错误态如实展示（不是"无权访问"）
    accessError.value = errorTextOf(cause)
    return
  }
  accessChecked.value = true
  if (isAdminViewer.value) await load()
}

useReachBottom(() => { void loadMore() })
onMounted(() => { void init() })

defineExpose({
  state,
  items,
  errorText,
  accessChecked,
  accessError,
  isAdminViewer,
  user,
  tab,
  stateFilter,
  stateFilterLabel,
  load,
  loadMore,
  switchTab,
  stateSheetVisible,
  onStateFilterSelect,
  actionSheetVisible,
  activeRow,
  activeAction,
  formVisible,
  formError,
  submitting,
  reason,
  approvalId,
  amountInput,
  approvalOptions,
  approvalLoading,
  openDispose,
  onDisposeSelect,
  openForm,
  loadApprovals,
  prepare,
  confirmAction,
  receiptText,
  stateLabel,
  partiesText,
  shortId,
})
</script>

<style lang="scss">
.v2-ado { min-height: 100vh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }
.v2-ado__topbar { position: sticky; top: 0; z-index: 20; display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 0 12rpx; background: var(--feige-bg); }
.v2-ado__back { display: flex; padding: 8rpx; }
.v2-ado__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-ado__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__topbar-spacer { flex-shrink: 0; width: 56rpx; height: 1rpx; }

.v2-ado__denied-title { margin-top: 20rpx; font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__denied-body { margin: 12rpx 40rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
.v2-ado__empty-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-ado__tabs { display: flex; align-items: center; gap: 12rpx; padding: 8rpx 0 4rpx; }
.v2-ado__tab { flex: 1; height: 72rpx; line-height: 72rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); transition: background 120ms ease, color 120ms ease; }
.v2-ado__tab--active { background: var(--feige-cta); color: var(--feige-accent-contrast, #fff); }
.v2-ado__filter { display: flex; align-items: center; gap: 4rpx; padding: 0 18rpx; height: 72rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-ado__filter-icon { width: 26rpx; height: 26rpx; transform: rotate(90deg); }
/* 状态筛选面板：契约 AdminOrderState 16 值 + 全部，固定高度内滚动（weapp scroll-y 需要确定高度）。
   feige-sheet__item(--active) 样式来自 FeigeActionSheet 的全局样式块，这里只补选中态。 */
.v2-ado__state-scroll { height: 56vh; }
.feige-sheet__item--active { background: var(--feige-surface-muted); }
.feige-sheet__item--active .feige-sheet__label { color: var(--feige-primary, #4f46e5); }

.v2-ado__card { margin-top: 20rpx; padding: 28rpx; background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg); display: flex; flex-direction: column; gap: 12rpx; }
.v2-ado__row { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-ado__order-id { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); word-break: break-all; }
.v2-ado__badge { flex-shrink: 0; font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full); }
.v2-ado__badge--info { color: var(--feige-text-secondary); background: rgba(100, 116, 139, 0.14); }
.v2-ado__badge--ok { color: var(--feige-success); background: rgba(52, 168, 83, 0.12); }
.v2-ado__badge--warn { color: var(--feige-warning, #b26a00); background: rgba(178, 106, 0, 0.12); }
.v2-ado__badge--bad { color: var(--feige-danger); background: rgba(216, 65, 65, 0.12); }
.v2-ado__amount { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__refunded { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__row--meta { margin-top: 2rpx; }
.v2-ado__meta { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__dispose { margin-top: 6rpx; height: 68rpx; line-height: 68rpx; text-align: center; border-radius: var(--feige-radius-full); border: 1rpx solid var(--feige-border); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }

/* 处置表单 */
.v2-ado__form { display: flex; flex-direction: column; gap: 14rpx; }
.v2-ado__form-fact { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-ado__form-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__form-hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
.v2-ado__form-approvals-loading { display: flex; justify-content: center; padding: 12rpx 0; }
.v2-ado__form-approvals-empty { padding: 14rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__form-approval { padding: 18rpx 20rpx; border-radius: var(--feige-radius-lg); border: 1rpx solid var(--feige-border); transition: background 120ms ease, border-color 120ms ease; }
.v2-ado__form-approval--active { border-color: var(--feige-cta); background: var(--feige-surface-muted); }
.v2-ado__form-approval-text { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
.v2-ado__form-input { height: 84rpx; padding: 0 22rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__form-textarea { width: 100%; box-sizing: border-box; min-height: 140rpx; padding: 18rpx 22rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__form-input-ph { color: var(--feige-text-tertiary); }
.v2-ado__form-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); line-height: 1.5; word-break: break-all; }
.v2-ado__form-preview { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary, #666); line-height: 1.5; }
.v2-ado__form-confirm { margin-top: 6rpx; height: 84rpx; line-height: 84rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-cta); color: var(--feige-accent-contrast, #fff); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-ado__form-confirm--danger { background: var(--feige-danger); }
.v2-ado__form-confirm[disabled] { opacity: 0.6; }
</style>
