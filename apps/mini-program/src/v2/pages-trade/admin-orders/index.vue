<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-ado feige-page">
    <!-- 公共页头（FeigeTopbar）：排序入口走 right 插槽，无权限时只留空占位保持标题居中 -->
    <FeigeTopbar :title="t('mini.adminOrders.title')">
      <template #right>
        <view
          v-if="accessChecked && canSortListings"
          class="v2-ado__sort-entry feige-press"
          @tap="openListingSort"
        >{{ t('mini.adminOrders.sortListings') }}</view>
      </template>
    </FeigeTopbar>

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

      <feige-loading v-if="state === 'loading'" />
      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
      <FeigeEmpty
        v-else-if="state === 'empty'"
        compact
        icon="feige-i-receipt-gray"
        :title="t('mini.adminOrders.empty')"
      />

      <template v-else>
        <view id="order-list" class="v2-ado__list">
        <!-- 顶部等高占位：滑出视口的订单卡片由这条空盒撑住，页面高度与下方卡片位置都不变 -->
        <view v-if="orderSpacerTop > 0" class="v2-ado__recycled" :style="{ height: `${orderSpacerTop}px` }" />
        <view v-for="item in renderedOrders" :key="item.orderId" class="v2-ado__card">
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
          <view class="v2-ado__card-actions">
            <view class="v2-ado__detail feige-press" @tap="openDaily(item)">{{ t('mini.adminOrders.daily.open') }}</view>
            <view class="v2-ado__dispose feige-press" @tap="openDispose(item)">{{ t('mini.adminOrders.dispose') }}</view>
          </view>
        </view>

        <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.wallet.retrySuffix') }}</view>
        <view v-else-if="exhausted" class="feige-more feige-more--end">{{ t('mini.common.noMore') }}</view>
        </view>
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
        <input v-model="approvalId"
          cursor-spacing="20"
          class="v2-ado__form-input feige-num"
          :placeholder="t('mini.adminOrders.form.approvalManual')"
          placeholder-class="v2-ado__form-input-ph"
        />

        <text class="v2-ado__form-label">{{ t('mini.adminOrders.form.reasonLabel') }}</text>
        <view class="v2-ado__form-textarea-wrap">
          <textarea v-model="reason"
            cursor-spacing="20"
            class="v2-ado__form-textarea"
            :maxlength="500"
            :placeholder="t('mini.adminOrders.form.reasonPlaceholder')"
            placeholder-class="v2-ado__form-input-ph"
          />
        </view>

        <template v-if="activeAction === 'FORCE_REFUND'">
          <text class="v2-ado__form-label">{{ t('mini.adminOrders.form.amountLabel') }}</text>
          <input v-model="amountInput"
            cursor-spacing="20"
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
    <!-- 订单详情抽屉：事实（金额/状态/物流轨迹）+ 日常业务一键动作（免审批，D3） -->
    <FeigeBottomSheet
      :visible="dailyVisible"
      :title="t('mini.adminOrders.daily.title')"
      show-close
      @close="dailyVisible = false"
    >
      <view class="v2-ado__daily">
        <view v-if="dailyLoading" class="v2-ado__daily-loading"><view class="feige-spinner" /></view>
        <feige-error-phase v-else-if="dailyError" :text="dailyError" kind="error" @retry="loadDaily" />
        <template v-else>
          <view v-for="(line, index) in dailyFacts" :key="index" class="v2-ado__daily-fact">
            <text>{{ line }}</text>
          </view>

          <!-- 物流/状态轨迹：当事人视角的脱敏迁移事实，按发生顺序 -->
          <view v-if="dailyTimeline.length > 0" class="v2-ado__daily-timeline">
            <text class="v2-ado__daily-section">{{ t('mini.adminOrders.daily.timeline') }}</text>
            <view v-for="(entry, index) in dailyTimeline" :key="index" class="v2-ado__daily-move">
              <text class="v2-ado__daily-move-at feige-num">{{ formatDateTime(entry.movedAt) }}</text>
              <text class="v2-ado__daily-move-text">{{ entry.action }} · {{ entry.orderStateFrom }} → {{ entry.orderStateTo }}</text>
            </view>
          </view>

          <!-- 日常动作：只有当前状态允许的才出现，点了就是最终结果（不弹审批单） -->
          <view v-if="dailyActions.length > 0" class="v2-ado__daily-actions">
            <view
              v-for="action in dailyActions"
              :key="action.key"
              class="v2-ado__daily-action feige-press"
              :class="{ 'v2-ado__daily-action--danger': action.danger, 'v2-ado__daily-action--busy': dailyBusy === action.key }"
              @tap="runDailyAction(action.key)"
            >{{ dailyBusy === action.key ? t('mini.adminOrders.form.submitting') : action.label }}</view>
          </view>
          <text v-else class="v2-ado__daily-hint">{{ t('mini.adminOrders.daily.noDailyAction') }}</text>

          <!-- 定向邀约（V175）：只写"我请了他"，接单仍由骑手本人完成 -->
          <view v-if="inviteOpenable" class="v2-ado__invite">
            <text class="v2-ado__daily-section">{{ t('mini.adminOrders.invite.title') }}</text>
            <text class="v2-ado__daily-hint">{{ t('mini.adminOrders.invite.hint') }}</text>
            <view class="v2-ado__daily-action feige-press" @tap="openInvitePicker">{{ t('mini.adminOrders.invite.pick') }}</view>
            <view v-if="invites.length > 0" class="v2-ado__invite-list">
              <text class="v2-ado__invite-caption">{{ t('mini.adminOrders.invite.invitedTitle') }}</text>
              <view v-for="iv in invites" :key="iv.inviteId" class="v2-ado__invite-row">
                <text class="v2-ado__invite-who">{{ shortId(iv.riderId) }}</text>
                <text class="v2-ado__invite-state" :class="{ 'v2-ado__invite-state--dim': iv.expired || iv.state === 'DECLINED' }">{{ inviteStateText(iv) }}</text>
              </view>
            </view>
          </view>

          <text v-if="!dailyOrder" class="v2-ado__daily-hint">{{ t('mini.adminOrders.daily.errandHint') }}</text>
        </template>
      </view>
    </FeigeBottomSheet>

    <!-- 邀约选人：本校骑手档案行；点了即写入邀约（不改订单接单状态） -->
    <FeigeBottomSheet
      :visible="invitePickerVisible"
      :title="t('mini.adminOrders.invite.pickTitle')"
      show-close
      @close="invitePickerVisible = false"
    >
      <view class="v2-ado__riders">
        <text class="v2-ado__daily-hint">{{ t('mini.adminOrders.invite.pickHint') }}</text>
        <!-- 有效期自选（owner 2026-11-11：“时间我可以自己设置”）：点谁就按这个时长请他，
            不选则沿用服务端缺省 120 分钟 -->
        <view class="v2-ado__ttl">
          <text class="v2-ado__ttl-label">{{ t('mini.adminOrders.invite.ttlLabel') }}</text>
          <view class="v2-ado__ttl-chips">
            <view
              v-for="opt in INVITE_TTL_OPTIONS"
              :key="opt.minutes"
              class="v2-ado__ttl-chip feige-press"
              :class="{ 'v2-ado__ttl-chip--on': inviteTtlMinutes === opt.minutes }"
              @tap="inviteTtlMinutes = opt.minutes"
            >
              <text class="v2-ado__ttl-text">{{ t(`mini.adminOrders.invite.ttl.${opt.key}`) }}</text>
            </view>
          </view>
        </view>
        <view v-if="inviteRidersLoading" class="v2-ado__daily-loading"><view class="feige-spinner" /></view>
        <feige-error-phase v-else-if="inviteRidersError" :text="inviteRidersError" kind="error" @retry="loadInviteRiders" />
        <text v-else-if="inviteRiders.length === 0" class="v2-ado__daily-hint">{{ t('mini.adminOrders.invite.noRider') }}</text>
        <template v-else>
          <view
            v-for="rider in inviteRiders"
            :key="rider.userId"
            class="v2-ado__rider feige-press"
            :class="{ 'v2-ado__rider--busy': invitingRiderId === rider.userId }"
            @tap="inviteRider(rider)"
          >
            <view class="v2-ado__rider-main">
              <text class="v2-ado__rider-name">{{ riderName(rider) }}</text>
              <text class="v2-ado__rider-meta">{{ riderMeta(rider) }}</text>
            </view>
            <text class="v2-ado__rider-cta">{{ invitingRiderId === rider.userId ? t('mini.adminOrders.form.submitting') : t('mini.adminOrders.invite.invite') }}</text>
          </view>
        </template>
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
 *  - 管理视角判定改为**能力驱动**（2026-11-07）：只要账号在后台被授予 `trade.orders`
 *    或 `errand.orders` 就进得来。此前用角色白名单，导致 MODERATOR 能进但点任何动作都 403、
 *    FINANCE_OPERATOR 有 `trade.orders` 却完全进不来（审查 P0-1）。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { me, type CurrentUser } from '../../services/api/identity'
import {
  adminActOnOrder,
  adminInviteErrandRider,
  adminListErrandRiderInvites,
  adminListErrandRiders,
  adminOrdersPager,
  listAdminOrderApprovals,
  type AdminActionReceipt,
  type AdminApproval,
  type AdminErrandRiderInviteRow,
  type AdminOrderRecord,
  type AdminOrderState,
  type AdminRiderRow,
} from '../../services/api/admin'
import type { components } from '@api-schema'
import {
  approveSecondhandRefund,
  cancelSecondhandOrder,
  completeSecondhandOrder,
  getErrandOrder,
  getSecondhandOrder,
  getSecondhandOrderTimeline,
  type ErrandOrder,
  type SecondhandOrder,
  type SecondhandOrderTimelineResponse,
} from '../../services/api/trade'
import { describePageError, errorTextOf, formatDateTime, formatMoney, formatYuanMinor, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeActionSheet from '../../pages/shared/FeigeActionSheet.vue'
import FeigeBottomSheet from '../../pages/shared/FeigeBottomSheet.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { can, refreshAbilities } from '../../pages/shared/abilities'
import { decideRecycle, RECYCLE_WINDOW_CHUNKS } from '../../pages/shared/list-window'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

type Schemas = components['schemas']
type OrderAction = Schemas['AdminOrderActionRequest']['action']
type ApprovalAction = Schemas['AdminApprovalAction']

const { t } = useMiniI18n()
usePageTitle('mini.adminOrders.title')

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// ── 管理视角判定（能力驱动）：后台授予 trade.orders / errand.orders 才进得来 ──
const accessChecked = ref(false)
const accessError = ref('')
const user = ref<CurrentUser | null>(null)
const isAdminViewer = computed(() => can('trade.orders') || can('errand.orders'))
/** 商品排序入口只看商品能力（拿订单权限的人未必能改商品次序，两件事不能合并判断）。 */
const canSortListings = computed(() => can('secondhand.review'))

function openListingSort(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/admin-listings/index' })
}

// ── 列表：二手 + 跑腿两个 tab（bizType）+ 状态筛选（state），都进 SQL ──
const tab = ref<'SECONDHAND' | 'ERRAND'>('SECONDHAND')
const stateFilter = ref<AdminOrderState | ''>('')
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<AdminOrderRecord[]>([])
/**
 * 分批渲染（与信息流同一手法）：订单列表可以靠"加载更多"攒到几百条，每条卡片还带金额、
 * 状态徽标、两段操作按钮。一次全挂就是几百个节点，长按卡片要看订单详情时会明显迟一步。
 * 只挂前 ORDER_CHUNK 条，触底再放一批；`items` 仍是全量（翻页、撤销、重拉口径不变）。
 */
const ORDER_CHUNK = 30
const orderRenderLimit = ref(ORDER_CHUNK)
/**
 * 顶部回收（与信息流同一方案，判定共用 `pages/shared/list-window.ts`）：
 * 订单列表能滑到几百条时，把已经滑出视口的那一批从页面上撤掉、留一条**实测等高**的空盒，
 * 页面总高与下方卡片 y 坐标都不变，**不需要滚动补偿**，也就没有回收瞬间的跳动——订单卡片
 * 上要长按/点"处置"，跳一下就可能点到隔壁那条。
 */
const orderStart = ref(0)
const orderSpacerTop = ref(0)
let lastOrderRecycleAt = 0
const renderedOrders = computed(() => items.value.slice(orderStart.value, orderStart.value + orderRenderLimit.value))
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
    orderRenderLimit.value = ORDER_CHUNK
    orderStart.value = 0
    orderSpacerTop.value = 0
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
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
    // 新翻到的一页直接上屏：否则"点了加载更多没反应"（渲染窗口还停在上一批）
    orderRenderLimit.value = Math.max(orderRenderLimit.value, items.value.length)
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

// ── 订单详情抽屉（P1）：一单到底发生什么 + 日常业务动作一键 ──
//
// 用户拍板口径（D3）：**日常业务走业务审批，一键**——买家申请退款管理员点同意即原路退回；
// 买家来电要求取消，管理员点取消即关闭。依据是服务端 `authorizePartyOrAdmin`
// （SecondhandOrder#approveRefund:606、#cancel:719），管理员可代当事人执行，不需要第二个
// 人复核。只有 FORCE_*（无用户申请就动钱）才守四眼，那些仍在本页「处置」表单里。
//
// 跑腿侧同理的日常动作（取消/改派）目前只有当事人授权，管理员是否可代办未在服务端证实，
// 所以抽屉里只读事实、不放假按钮（改派属 P2 定向邀约）。
const dailyVisible = ref(false)
const dailyRow = ref<AdminOrderRecord | null>(null)
const dailyLoading = ref(false)
const dailyError = ref('')
const dailyOrder = ref<SecondhandOrder | null>(null)
const dailyErrand = ref<ErrandOrder | null>(null)
const dailyTimeline = ref<SecondhandOrderTimelineResponse['items']>([])
const dailyBusy = ref<'APPROVE_REFUND' | 'CANCEL' | 'COMPLETE' | ''>('')

/** 抽屉里的一句话事实行（金额/状态/退款主张），都取自服务端聚合，不由列表行推断。 */
const dailyFacts = computed(() => {
  const order = dailyOrder.value
  if (order) {
    const lines = [
    `${order.orderNo ?? shortId(order.id)} · ${stateLabel(order.state)}`,
    `${formatMoney(order.amountMinor, order.currency)}${order.listingTitle ? ` · ${order.listingTitle}` : ''}`,
    ]
    if (order.state === 'REFUND_REQUESTED' && order.refundAmountMinor !== undefined) {
      lines.push(`${t('mini.adminOrders.daily.refundAsk')} ${formatMoney(order.refundAmountMinor, order.currency)}`)
    }
    return lines
  }
  const errand = dailyErrand.value
  if (errand) {
    return [
      `${shortId(errand.id)} · ${stateLabel(errand.state)}`,
      formatMoney(errand.rewardAmountMinor, errand.currency),
    ]
  }
  return []
})

/**
 * 日常动作只有"当前状态真的允许"才挂出来：状态来自详情聚合（不是列表行），
 * 所以不会出现点了必然 409 的按钮。
 */
const dailyActions = computed<Array<{ key: 'APPROVE_REFUND' | 'CANCEL' | 'COMPLETE'; label: string; danger?: boolean }>>(() => {
  const order = dailyOrder.value
  if (!order) return []
  const actions: Array<{ key: 'APPROVE_REFUND' | 'CANCEL' | 'COMPLETE'; label: string; danger?: boolean }> = []
  if (order.state === 'REFUND_REQUESTED') {
    actions.push({ key: 'APPROVE_REFUND', label: t('mini.adminOrders.daily.approveRefund') })
  }
  if (order.state === 'AWAITING_PAYMENT' || order.state === 'CREATED') {
    actions.push({ key: 'CANCEL', label: t('mini.adminOrders.daily.cancel') })
  }
  if (order.state === 'SHIPPED') {
    actions.push({ key: 'COMPLETE', label: t('mini.adminOrders.daily.complete') })
  }
  return actions
})

async function openDaily(row: AdminOrderRecord): Promise<void> {
  dailyRow.value = row
  dailyVisible.value = true
  await loadDaily()
}

async function loadDaily(): Promise<void> {
  const row = dailyRow.value
  if (!row) return
  dailyLoading.value = true
  dailyError.value = ''
  dailyOrder.value = null
  dailyErrand.value = null
  dailyTimeline.value = []
  invites.value = []
  try {
    if (tab.value === 'SECONDHAND') {
      // 轨迹是"锦上添花"：取不到不挡详情，只把这块留空（不把整单详情一起打成错误态）
      const [order, timeline] = await Promise.all([
        getSecondhandOrder(row.orderId),
        getSecondhandOrderTimeline(row.orderId).catch(() => null),
      ])
      dailyOrder.value = order
      dailyTimeline.value = timeline?.items ?? []
    } else {
      dailyErrand.value = await getErrandOrder(row.orderId)
      // 已请名单与订单详情并行取：名单失败不影响详情（loadInvites 自己兜住）
      void loadInvites(row.orderId)
    }
  } catch (cause) {
    dailyError.value = errorTextOf(cause)
  } finally {
    dailyLoading.value = false
  }
}

async function runDailyAction(key: 'APPROVE_REFUND' | 'CANCEL' | 'COMPLETE'): Promise<void> {
  const row = dailyRow.value
  if (!row || dailyBusy.value !== '') return
  dailyBusy.value = key
  try {
    if (key === 'APPROVE_REFUND') {
      // 工单号与金额由服务端从订单聚合同步，客户端不自称金额
      await approveSecondhandRefund(row.orderId)
    } else if (key === 'CANCEL') {
      await cancelSecondhandOrder(row.orderId)
    } else {
      await completeSecondhandOrder(row.orderId)
    }
    feigeToast(t(`mini.adminOrders.daily.done.${key}`))
    dailyVisible.value = false
    // 列表状态已变：回源刷新当前页（不就地猜状态）
    void load()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    dailyBusy.value = ''
  }
}

// ── 定向邀约（V175）：后台点名请某位骑手接这一单 ──
//
// 「邀约」不是「指派」：订单的 riderId / ACCEPTED 只能由骑手本人的接单动作写入（他要同意定位、
// 过资质与当日配额，抢单还有并发裁决）。单方面把单塞给一个人，一旦他没看手机或不去，这单就压在
// 一个人身上，发布者还在等——比"没人接"更难解释。所以这里只写"我请了他"，接单流程完全复用原
// POST /errand/orders/{id}/accept。
const invites = ref<AdminErrandRiderInviteRow[]>([])
const invitePickerVisible = ref(false)
const inviteRiders = ref<AdminRiderRow[]>([])
const inviteRidersLoading = ref(false)
const inviteRidersError = ref('')
const invitingRiderId = ref('')

/**
 * 邀约有效期档位（分钟）。只放"人话档位"，不放输入框：管理员在跑腿单前不需要算分钟数，
 * 而且 5–1440 的极小/极大值对骑手没有实际意义（太短看不到，太长会压住旧单）。
 * 缺省 120 = 与服务端缺省一致，不选中也不影响行为。
 */
const INVITE_TTL_OPTIONS = [
  { key: 'm30', minutes: 30 },
  { key: 'h1', minutes: 60 },
  { key: 'h2', minutes: 120 },
  { key: 'h6', minutes: 360 },
  { key: 'h12', minutes: 720 },
  { key: 'h24', minutes: 1440 }
] as const
const inviteTtlMinutes = ref<number>(120)

/** 只有"可接单"态（已付款且还没人接）才挂邀约入口：别的状态请了也接不了。 */
const inviteOpenable = computed(() => {
  const errand = dailyErrand.value
  if (!errand) return false
  return errand.state === 'PAID' && !errand.rider
})

function inviteStateText(row: AdminErrandRiderInviteRow): string {
  if (row.expired) return t('mini.adminOrders.invite.stateExpired')
  if (row.state === 'DECLINED') return t('mini.adminOrders.invite.stateDeclined')
  return t('mini.adminOrders.invite.statePending')
}

function riderName(rider: AdminRiderRow): string {
  return rider.handle ? rider.handle : shortId(rider.userId)
}

function riderMeta(rider: AdminRiderRow): string {
  const state = t(`mini.adminOrders.invite.riderState.${rider.state}`)
  const level = rider.qualificationLevel ? ` · ${t(`mini.adminOrders.invite.level.${rider.qualificationLevel}`)}` : ''
  return `${state}${level}`
}

async function loadInvites(orderId: string): Promise<void> {
  try {
    invites.value = (await adminListErrandRiderInvites(orderId)).items ?? []
  } catch {
    // 邀约名单是"锦上添花"：取不到不挡订单详情，也不冒充"没请过"
    invites.value = []
  }
}

async function openInvitePicker(): Promise<void> {
  invitePickerVisible.value = true
  await loadInviteRiders()
}

async function loadInviteRiders(): Promise<void> {
  inviteRidersLoading.value = true
  inviteRidersError.value = ''
  try {
    // 只取"可接单"档：待审/停用/被拒的请了也接不了，列出来只会让管理员白点一次
    inviteRiders.value = (await adminListErrandRiders({ limit: 30, state: 'ACTIVE' })).items ?? []
  } catch (cause) {
    inviteRidersError.value = errorTextOf(cause)
  } finally {
    inviteRidersLoading.value = false
  }
}

async function inviteRider(rider: AdminRiderRow): Promise<void> {
  const row = dailyRow.value
  if (!row || invitingRiderId.value !== '') return
  invitingRiderId.value = rider.userId
  try {
    const invite = await adminInviteErrandRider(row.orderId, rider.userId,
      inviteTtlMinutes.value === 120 ? undefined : inviteTtlMinutes.value)
    // 幂等重发只刷新有效期：就地替换该骑手那一行，不整表重拉
    invites.value = [invite, ...invites.value.filter((iv) => iv.riderId !== invite.riderId)]
    invitePickerVisible.value = false
    feigeToast(t('mini.adminOrders.invite.done'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    invitingRiderId.value = ''
  }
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
  if (row.bizType === 'VIP') return { ok: false, warning: t('mini.adminOrders.form.vipNoAction') }
  // 属性收窄在后续 `t()` 调用后不可靠：先落到局部常量，保证请求体只可能是两张订单表。
  const bizType = row.bizType

  const approval = approvalId.value.trim()
  if (approval === '') return { ok: false, warning: t('mini.adminOrders.form.approvalRequired') }

  const text = reason.value.trim()
  if (text.length < 2) return { ok: false, warning: t('mini.adminOrders.form.reasonTooShort') }
  if (text.length > 500) return { ok: false, warning: t('mini.adminOrders.form.reasonTooLong') }

  const body: Schemas['AdminOrderActionRequest'] = {
    orderId: row.orderId,
    bizType,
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
    feigeToast(receiptText(receipt))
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

async function init(): Promise<void> {
  accessChecked.value = false
  accessError.value = ''
  try {
    // 并行拉档案与权限：权限决定"能不能进"，档案只用于展示，两者互不阻塞。
    const [profile] = await Promise.all([me(), refreshAbilities()])
    user.value = profile
  } catch (cause) {
    // me() 失败：证明不了身份，按错误态如实展示（不是"无权访问"）
    accessError.value = errorTextOf(cause)
    return
  }
  accessChecked.value = true
  if (isAdminViewer.value) await load()
}

// 触底两段式（分批渲染）：渲染窗口没放完先放一批，放完才去请求下一页；
// 否则用户滑到底会撞见"上面还有 100 条没挂出来"却开始等网络。
const orderViewportHeight = (() => {
  try {
    const height = Number(Taro.getSystemInfoSync?.().windowHeight)
    return Number.isFinite(height) && height > 0 ? height : 667
  } catch {
    return 667
  }
})()

/** 逐条实测高度（回收用）：端上能力缺失返回空数组，调用方据此放弃回收。 */
function measureOrderHeights(): Promise<number[]> {
  return new Promise((resolve) => {
    try {
      const createQuery = Taro.createSelectorQuery as unknown as (() => {
        selectAll: (selector: string) => {
          boundingClientRect: (callback: (rects: Array<{ height?: number } | null> | null) => void) => { exec: (cb?: () => void) => void }
        }
      }) | undefined
      if (typeof createQuery !== 'function') {
        resolve([])
        return
      }
      let done = false
      const finish = (value: number[]): void => {
        if (done) return
        done = true
        resolve(value)
      }
      const selection = createQuery().selectAll('#order-list .v2-ado__card')
      void selection.boundingClientRect((rects) => {
        const list = Array.isArray(rects) ? rects : []
        finish(list.map((rect) => Number(rect?.height) || 0))
      }).exec(() => finish([]))
    } catch {
      resolve([])
    }
  })
}

/** 顶部回收：门槛与"量不齐就不收"都交给共享内核，页面只负责测量与记账。 */
async function maybeRecycleOrders(scrollTop: number): Promise<void> {
  if (renderedOrders.value.length < ORDER_CHUNK * RECYCLE_WINDOW_CHUNKS) return
  // 全窗口矩形查询成本不低，节流到 500ms，避免测量自己变成卡顿源
  if (Date.now() - lastOrderRecycleAt < 500) return
  lastOrderRecycleAt = Date.now()
  const heights = await measureOrderHeights()
  const decision = decideRecycle({
    windowLength: renderedOrders.value.length,
    chunkSize: ORDER_CHUNK,
    heights,
    spacerTop: orderSpacerTop.value,
    scrollTop,
  })
  if (!decision.drop) return
  orderSpacerTop.value += decision.droppedHeight
  orderStart.value += ORDER_CHUNK
}

/** 往回滚到占位上方一屏半就把占位还原成真实卡片，避免撞见一块空白。 */
function maybeRestoreOrders(scrollTop: number): void {
  if (orderStart.value === 0) return
  if (scrollTop > orderSpacerTop.value - orderViewportHeight * 1.5) return
  orderStart.value = 0
  orderSpacerTop.value = 0
}

// 用运行时空值判断注册滚动钩子（单测 mock 未必导出 usePageScroll，具名 import 会在 setup 抛错）
const orderScrollHook = (Taro as unknown as { usePageScroll?: (cb: (event: { scrollTop: number }) => void) => void }).usePageScroll
if (typeof orderScrollHook === 'function') {
  orderScrollHook((event) => {
    maybeRestoreOrders(event.scrollTop)
    void maybeRecycleOrders(event.scrollTop)
  })
}

useReachBottom(() => {
  if (orderRenderLimit.value < items.value.length) {
    orderRenderLimit.value += ORDER_CHUNK
    return
  }
  void loadMore()
})
onMounted(() => { void init() })

defineExpose({
  state,
  items,
  errorText,
  accessChecked,
  accessError,
  isAdminViewer,
  canSortListings,
  openListingSort,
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
.v2-ado { min-height: 100vh; min-height: 100dvh; background: var(--feige-bg); padding: 0 28rpx calc(env(safe-area-inset-bottom) + 60rpx); box-sizing: border-box; }
/* 顶栏改走公共 FeigeTopbar（页头样式见 pages/shared/FeigeTopbar.vue）；排序入口走 right 插槽 */
.v2-ado__sort-entry {
  flex-shrink: 0; padding: 8rpx 16rpx; border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary);
  background: var(--feige-surface-muted);
}

.v2-ado__denied-title { margin-top: 20rpx; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__denied-body { margin: 12rpx 40rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
.v2-ado__tabs { display: flex; align-items: center; gap: 12rpx; padding: 8rpx 0 4rpx; }
.v2-ado__tab { flex: 1; height: 72rpx; line-height: 72rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); transition: background 120ms ease, color 120ms ease; }
.v2-ado__tab--active { background: var(--feige-cta); color: var(--feige-on-cta); }
.v2-ado__filter { display: flex; align-items: center; gap: 4rpx; padding: 0 18rpx; height: 72rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-ado__filter-icon { width: 26rpx; height: 26rpx; transform: rotate(90deg); }
/* 状态筛选面板：契约 AdminOrderState 16 值 + 全部，固定高度内滚动（weapp scroll-y 需要确定高度）。
   feige-sheet__item(--active) 样式来自 FeigeActionSheet 的全局样式块，这里只补选中态。 */
.v2-ado__state-scroll { height: 56vh; }
.feige-sheet__item--active { background: var(--feige-surface-muted); }
.feige-sheet__item--active .feige-sheet__label { color: var(--feige-primary); }

.v2-ado__list { display: block; }
/* 顶部占位：高度由实测累加，必须 flex:none/固定高度，不能被压缩，否则页面变短、卡片整体上移 */
.v2-ado__recycled { flex: none; width: 100%; }
.v2-ado__card { margin-top: 20rpx; padding: var(--feige-card-pad); background: var(--feige-surface); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); display: flex; flex-direction: column; gap: 12rpx; }
.v2-ado__row { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-ado__order-id { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); word-break: break-all; }
.v2-ado__badge { flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full); }
.v2-ado__badge--info { color: var(--feige-text-secondary); background: rgba(100, 116, 139, 0.14); }
.v2-ado__badge--ok { color: var(--feige-success-text); background: var(--feige-success-bg); }
.v2-ado__badge--warn { color: var(--feige-warning); background: var(--feige-warning-bg); }
.v2-ado__badge--bad { color: var(--feige-danger-text); background: var(--feige-danger-bg); }
.v2-ado__amount { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__refunded { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__row--meta { margin-top: 2rpx; }
.v2-ado__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__card-actions { display: flex; gap: 16rpx; margin-top: 6rpx; }
.v2-ado__detail, .v2-ado__dispose { flex: 1; height: 68rpx; line-height: 68rpx; text-align: center; border-radius: var(--feige-radius-full); border: 1PX solid var(--feige-border); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-ado__detail { color: var(--feige-text-secondary); }

/* 订单详情抽屉 */
.v2-ado__daily { display: flex; flex-direction: column; gap: 16rpx; padding-bottom: 12rpx; }
.v2-ado__daily-loading { display: flex; justify-content: center; padding: 24rpx 0; }
.v2-ado__daily-fact { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__daily-section { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
.v2-ado__daily-timeline { display: flex; flex-direction: column; gap: 10rpx; padding: 16rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); }
.v2-ado__daily-move { display: flex; flex-direction: column; gap: 4rpx; }
.v2-ado__daily-move-at { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__daily-move-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
.v2-ado__daily-actions { display: flex; flex-direction: column; gap: 14rpx; }
.v2-ado__daily-action { height: 84rpx; line-height: 84rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-cta); color: var(--feige-on-cta); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-ado__daily-action--danger { background: var(--feige-danger-solid); color: var(--feige-on-danger); }
.v2-ado__daily-action--busy { opacity: 0.6; }
.v2-ado__daily-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }

/* 处置表单 */
.v2-ado__form { display: flex; flex-direction: column; gap: 14rpx; }
.v2-ado__form-fact { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-ado__form-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-ado__form-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
.v2-ado__form-approvals-loading { display: flex; justify-content: center; padding: 12rpx 0; }
.v2-ado__form-approvals-empty { padding: 14rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__form-approval { padding: 18rpx 20rpx; border-radius: var(--feige-radius-lg); border: 1PX solid var(--feige-border); transition: background 120ms ease, border-color 120ms ease; }
.v2-ado__form-approval--active { border-color: var(--feige-cta); background: var(--feige-surface-muted); }
.v2-ado__form-approval-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
.v2-ado__form-input { height: 84rpx; padding: 0 22rpx; border-radius: var(--feige-radius-lg); background: var(--feige-field-bg); font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__form-textarea-wrap { width: 100%; box-sizing: border-box; min-height: 140rpx; padding: 18rpx 22rpx; border-radius: var(--feige-radius-md); background: var(--feige-field-bg); }
.v2-ado__form-textarea { width: 100%; min-height: 104rpx; line-height: 1.6; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__form-input-ph { color: var(--feige-text-placeholder); }
.v2-ado__form-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); line-height: 1.5; word-break: break-all; }
.v2-ado__form-preview { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-ado__form-confirm { margin-top: 6rpx; height: 84rpx; line-height: 84rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-cta); color: var(--feige-on-cta); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-ado__form-confirm--danger { background: var(--feige-danger-solid); color: var(--feige-on-danger); }
.v2-ado__form-confirm[disabled] { opacity: 0.6; }

/* 定向邀约（V175）：邀约区 + 选人列表 */
.v2-ado__invite { margin-top: 18rpx; padding-top: 18rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color); display: flex; flex-direction: column; gap: 12rpx; }
.v2-ado__invite-caption { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__invite-list { display: flex; flex-direction: column; gap: 10rpx; }
.v2-ado__invite-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 14rpx 18rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); }
.v2-ado__invite-who { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__invite-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); }
.v2-ado__invite-state--dim { color: var(--feige-text-tertiary); }
/* 邀约有效期档位：一键切换，选中态只靠底色与描边，不做下拉 */
.v2-ado__ttl { display: flex; flex-direction: column; gap: 10rpx; }
.v2-ado__ttl-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-ado__ttl-chips { display: flex; flex-wrap: wrap; gap: 12rpx; }
.v2-ado__ttl-chip { padding: 12rpx 22rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); border: 1PX solid transparent; }
.v2-ado__ttl-chip--on { background: var(--feige-surface-muted); border-color: var(--feige-cta); }
.v2-ado__ttl-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-ado__riders { display: flex; flex-direction: column; gap: 12rpx; }
.v2-ado__rider { display: flex; align-items: center; justify-content: space-between; gap: 18rpx; padding: 20rpx 22rpx; border-radius: var(--feige-radius-lg); background: var(--feige-surface-muted); }
.v2-ado__rider--busy { opacity: 0.6; }
.v2-ado__rider-main { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.v2-ado__rider-name { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 600; }
.v2-ado__rider-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-ado__rider-cta { flex: none; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }
</style>
