<template>
  <view class="v2-sh-order">
    <view v-if="state === 'loading'" class="v2-sh-order__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-sh-order__phase v2-sh-order__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-sh-order__retry" @tap="load">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-sh-order__phase">商品不存在或已下架</view>

    <!-- 列表浏览：发现（本校在售）/ 我买的 / 我卖的 -->
    <view v-else-if="view === 'tabs'" class="v2-sh-order__body">
      <view class="v2-sh-order__tabs">
        <text
          v-for="tab in TABS"
          :key="tab.key"
          class="v2-sh-order__tab"
          :class="{ 'v2-sh-order__tab--active': activeTab === tab.key }"
          @tap="switchTab(tab.key)"
        >{{ tab.label }}</text>
      </view>

      <!-- 发现：本校在售商品（契约 GET /secondhand/listings，keyword 标题子串匹配） -->
      <template v-if="activeTab === 'DISCOVER'">
        <view class="v2-sh-order__search">
          <input
            v-model="keyword"
            class="v2-sh-order__input"
            placeholder="搜索在售商品标题"
            confirm-type="search"
            @confirm="searchListings"
          />
          <button class="v2-sh-order__search-btn" @tap="searchListings">搜索</button>
        </view>
        <view v-if="listings.length === 0" class="v2-sh-order__empty">本校暂无在售商品</view>
        <view
          v-for="item in listings"
          :key="item.id"
          class="v2-sh-order__card v2-sh-order__listing"
          @tap="openListing(item)"
        >
          <image
            v-if="coverUrlOf(item)"
            class="v2-sh-order__cover"
            :src="coverUrlOf(item)"
            mode="aspectFill"
          />
          <text class="v2-sh-order__title">{{ item.title }}</text>
          <text class="v2-sh-order__price">{{ formatMoney(item.priceAmountMinor, item.currency) }}</text>
          <text class="v2-sh-order__meta">卖家：{{ item.seller?.handle ?? '未知' }} · 成色 {{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? '未知' }}</text>
        </view>
        <view v-if="listingsMore" class="v2-sh-order__more" @tap="loadMoreListings">
          {{ listingsLoadingMore ? '正在加载更多…' : '加载更多' }}
        </view>
        <view v-else-if="listingsError" class="v2-sh-order__more v2-sh-order__more--error" @tap="searchListings">{{ listingsError }} · 点击重试</view>
      </template>

      <!-- 我的在售：卖家自助管理（含已下架/已售出终态；下架终态不可复活，重复下架服务端 409） -->
      <template v-else-if="activeTab === 'MINE'">
        <view v-if="mineListings.length === 0" class="v2-sh-order__empty">还没有发布过商品，去"我的"页发布闲置吧</view>
        <view v-for="item in mineListings" :key="item.id" class="v2-sh-order__card v2-sh-order__listing">
          <view class="v2-sh-order__row v2-sh-order__row--split">
            <text class="v2-sh-order__title">{{ item.title }}</text>
            <text class="v2-sh-order__state-chip" :class="{ 'v2-sh-order__state-chip--on': item.state === 'ON_SALE' }">{{ LISTING_STATE_LABELS[item.state] ?? item.state }}</text>
          </view>
          <text class="v2-sh-order__price">{{ formatMoney(item.priceAmountMinor, item.currency) }}</text>
          <text class="v2-sh-order__meta">成色 {{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? '-' }} · 发布于 {{ formatDateTime(item.createdAt) }}</text>
          <button
            v-if="item.state === 'ON_SALE' || item.state === 'LOCKED'"
            class="v2-sh-order__ghost"
            :disabled="pendingListingId !== ''"
            @tap="handleDelist(item)"
          >{{ pendingListingId === item.id ? '处理中…' : '下架' }}</button>
          <text v-if="listingFeedbackId === item.id" :class="listingFeedbackOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ listingFeedback }}</text>
        </view>
        <view v-if="mineMore" class="v2-sh-order__more" @tap="loadMoreMine">
          {{ mineLoadingMore ? '正在加载更多…' : '加载更多' }}
        </view>
        <view v-else-if="mineError" class="v2-sh-order__more v2-sh-order__more--error" @tap="switchTab('MINE')">{{ mineError }} · 点击重试</view>
      </template>

      <!-- 我买的 / 我卖的：订单卡片按状态渲染动作 -->
      <template v-else>
        <view v-if="visibleOrders.length === 0" class="v2-sh-order__empty">{{ activeTab === 'BUYER' ? '暂无买入订单' : '暂无卖出订单' }}</view>
        <view v-for="order in visibleOrders" :key="order.id" class="v2-sh-order__card">
          <text class="v2-sh-order__state">{{ STATE_LABELS[order.state] ?? order.state }}</text>
          <text class="v2-sh-order__meta">金额：{{ formatMoney(order.amountMinor, order.currency) }}</text>
          <text class="v2-sh-order__meta">交易对方：{{ counterpartyHandle(order) }}</text>
          <text class="v2-sh-order__meta">下单时间：{{ formatDateTime(order.createdAt) }}</text>
          <text v-if="order.escrowReleased" class="v2-sh-order__meta">担保已放款</text>
          <text v-if="order.trackingNo" class="v2-sh-order__meta">运单号：{{ order.trackingNo }}</text>

          <!-- 最近一次支付意图（按订单归属展示；契约视图 = PaymentOrder，状态以服务端为准） -->
          <template v-if="paymentOrder && paymentOrder.bizId === order.id">
            <text class="v2-sh-order__meta">
              支付意图：{{ PAY_STATUS_LABELS[paymentOrder.status] ?? paymentOrder.status }} · 渠道 {{ PAY_CHANNEL_LABELS[paymentOrder.channel] ?? paymentOrder.channel }} · {{ formatMoney(paymentOrder.amountMinor, paymentOrder.currency) }}
            </text>
            <text v-if="paymentOrder.expiresAt" class="v2-sh-order__meta">支付截止：{{ formatDateTime(paymentOrder.expiresAt) }}</text>
          </template>

          <!-- 买家：待支付 → 去支付 / 取消订单（取消即关闭并立即释放库存，服务端 409 = 已支付走退款） -->
          <view v-if="activeTab === 'BUYER' && order.state === 'AWAITING_PAYMENT'" class="v2-sh-order__actions">
            <button
              class="v2-sh-order__primary"
              :disabled="pendingOrderId !== ''"
              @tap="handlePay(order)"
            >{{ pendingOrderId === order.id ? '支付发起中…' : '去支付' }}</button>
            <button
              class="v2-sh-order__ghost v2-sh-order__ghost--dm"
              :disabled="pendingOrderId !== ''"
              @tap="handleCancel(order)"
            >{{ pendingOrderId === order.id ? '处理中…' : '取消订单' }}</button>
          </view>

          <!-- 买家：已发货 → 确认收货 -->
          <button
            v-if="activeTab === 'BUYER' && order.state === 'SHIPPED'"
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleConfirm(order)"
          >{{ pendingOrderId === order.id ? '处理中…' : '确认收货' }}</button>

          <!-- 买家：已支付未发货 → 申请退款（理由 + 补充说明；已发货订单服务端只认仲裁，不提供必败按钮） -->
          <view v-if="activeTab === 'BUYER' && canRequestRefund(order)" class="v2-sh-order__actions">
            <view class="v2-sh-order__row">
              <text
                v-for="reason in REFUND_REASONS"
                :key="reason.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': refundFormOf(order.id).reason === reason.value }"
                @tap="refundFormOf(order.id).reason = reason.value"
              >{{ reason.label }}</text>
            </view>
            <input v-model="refundFormOf(order.id).detail" class="v2-sh-order__input" placeholder="补充说明（选填）" />
            <button
              class="v2-sh-order__ghost"
              :disabled="pendingOrderId !== ''"
              @tap="handleRefund(order)"
            >{{ pendingOrderId === order.id ? '处理中…' : `申请退款（${formatMoney(order.amountMinor, order.currency)}）` }}</button>
          </view>

          <!-- 卖家：已支付待发货 → 发货（EXPRESS 必填运单号） -->
          <view v-if="activeTab === 'SELLER' && order.state === 'PAID'" class="v2-sh-order__actions">
            <view class="v2-sh-order__row">
              <text
                v-for="mode in DELIVERY_MODES"
                :key="mode.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': shipFormOf(order.id).mode === mode.value }"
                @tap="shipFormOf(order.id).mode = mode.value"
              >{{ mode.label }}</text>
            </view>
            <input
              v-if="shipFormOf(order.id).mode === 'EXPRESS'"
              v-model="shipFormOf(order.id).trackingNo"
              class="v2-sh-order__input"
              placeholder="运单号（快递必填）"
            />
            <input v-model="shipFormOf(order.id).note" class="v2-sh-order__input" placeholder="发货留言（选填）" />
            <button class="v2-sh-order__primary" :disabled="pendingOrderId !== ''" @tap="handleShip(order)">
              {{ pendingOrderId === order.id ? '处理中…' : '确认发货' }}
            </button>
          </view>

          <!-- 卖家：买家已确认、托管未放款 → 完成放款（二次确认） -->
          <button
            v-if="activeTab === 'SELLER' && order.state === 'CONFIRMED' && !order.escrowReleased"
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleComplete(order)"
          >{{ pendingOrderId === order.id ? '处理中…' : '完成放款' }}</button>

          <!-- 争议仲裁：双方皆可发起（契约角色 STUDENT 不限买家卖家）；已发货退款只认仲裁 -->
          <view v-if="canOpenArbitration(order)" class="v2-sh-order__actions">
            <view class="v2-sh-order__row">
              <text
                v-for="claim in CLAIM_TYPES"
                :key="claim.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': arbFormOf(order.id).claimType === claim.value }"
                @tap="arbFormOf(order.id).claimType = claim.value"
              >{{ claim.label }}</text>
            </view>
            <input v-model="arbFormOf(order.id).description" class="v2-sh-order__input" placeholder="仲裁说明（必填）" />
            <button class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleArbitration(order)">
              {{ pendingOrderId === order.id ? '处理中…' : '发起仲裁' }}
            </button>
          </view>

          <!-- 联系对方：买卖沟通走 DM（契约 source=ORDER）；对象快照缺失/脱敏时不提供入口 -->
          <button
            v-if="counterpartyId(order)"
            class="v2-sh-order__ghost v2-sh-order__ghost--dm"
            @tap="contactOrderPeer(order)"
          >联系对方</button>

          <text v-if="feedbackOrderId === order.id" :class="actionOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ feedback }}</text>
        </view>
        <view v-if="ordersMore" class="v2-sh-order__more" @tap="loadMoreOrders">
          {{ ordersLoadingMore ? '正在加载更多…' : '加载更多' }}
        </view>
        <view v-else-if="ordersError" class="v2-sh-order__more v2-sh-order__more--error" @tap="switchTab(activeTab)">{{ ordersError }} · 点击重试</view>
      </template>
    </view>

    <!-- 下单视图：商品摘要 + 下单表单（发现列表点入，或 ?listingId=/?id= 直达） -->
    <view v-else class="v2-sh-order__body">
      <view v-if="viewingListing" class="v2-sh-order__card">
        <text class="v2-sh-order__title">{{ viewingListing.title }}</text>
        <!-- 商品图集：短时效直链就绪即追加；点击全屏预览 -->
        <view v-if="viewingMediaUrls.length" class="v2-sh-order__gallery">
          <image
            v-for="(url, index) in viewingMediaUrls"
            :key="url"
            class="v2-sh-order__gallery-image"
            :src="url"
            mode="aspectFill"
            @tap="previewListingMedia(index)"
          />
        </view>
        <text class="v2-sh-order__price">{{ formatMoney(viewingListing.priceAmountMinor, viewingListing.currency) }}</text>
        <text class="v2-sh-order__meta">卖家：{{ viewingListing.seller?.handle ?? '未知' }} · 成色 {{ CONDITION_LABELS[viewingListing.conditionLevel ?? ''] ?? '-' }}</text>
        <text v-if="viewingListing.description" class="v2-sh-order__meta">{{ viewingListing.description }}</text>
        <!-- 联系卖家：砍价/验货约时间走 DM（契约 source=LISTING） -->
        <button
          v-if="viewingListing.seller?.authorId"
          class="v2-sh-order__ghost v2-sh-order__ghost--dm"
          @tap="contactListingSeller"
        >联系卖家</button>
      </view>

      <template v-if="!activeOrder">
        <view class="v2-sh-order__card">
          <input v-model="pickupAddress" class="v2-sh-order__input" placeholder="自取地点（选填）" />
          <input v-model="remark" class="v2-sh-order__input" placeholder="给卖家留言（选填）" />
          <button
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== '' || !viewingListing"
            @tap="handleCreateOrder"
          >{{ pendingOrderId !== '' ? '下单中…' : '提交订单' }}</button>
          <text class="v2-sh-order__hint">下单金额取商品价（amountMinor=商品价），服务端不信任客户端改价。</text>
        </view>
      </template>

      <!-- 已下单：订单状态 + 买家侧动作 -->
      <view v-else class="v2-sh-order__card">
        <text class="v2-sh-order__label">订单状态</text>
        <text class="v2-sh-order__state">{{ STATE_LABELS[activeOrder.state] ?? activeOrder.state }}</text>
        <text class="v2-sh-order__meta">金额：{{ formatMoney(activeOrder.amountMinor, activeOrder.currency) }}</text>
        <text v-if="activeOrder.escrowReleased" class="v2-sh-order__meta">担保已放款</text>

        <button
          v-if="activeOrder.state === 'AWAITING_PAYMENT'"
          class="v2-sh-order__primary"
          :disabled="pendingOrderId !== ''"
          @tap="handlePay(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? '支付发起中…' : '去支付' }}</button>
        <button
          v-if="activeOrder.state === 'AWAITING_PAYMENT'"
          class="v2-sh-order__ghost v2-sh-order__ghost--dm"
          :disabled="pendingOrderId !== ''"
          @tap="handleCancel(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? '处理中…' : '取消订单' }}</button>
        <template v-if="paymentOrder && paymentOrder.bizId === activeOrder.id">
          <text class="v2-sh-order__meta">
            支付意图：{{ PAY_STATUS_LABELS[paymentOrder.status] ?? paymentOrder.status }} · 渠道 {{ PAY_CHANNEL_LABELS[paymentOrder.channel] ?? paymentOrder.channel }} · {{ formatMoney(paymentOrder.amountMinor, paymentOrder.currency) }}
          </text>
          <text v-if="paymentOrder.expiresAt" class="v2-sh-order__meta">支付截止：{{ formatDateTime(paymentOrder.expiresAt) }}</text>
        </template>

        <button
          v-if="activeOrder.state === 'SHIPPED'"
          class="v2-sh-order__primary"
          :disabled="pendingOrderId !== ''"
          @tap="handleConfirm(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? '处理中…' : '确认收货' }}</button>

        <!-- 买家退款：与列表卡片同构（理由 + 补充说明） -->
        <view v-if="canRequestRefund(activeOrder)" class="v2-sh-order__actions">
          <view class="v2-sh-order__row">
            <text
              v-for="reason in REFUND_REASONS"
              :key="reason.value"
              class="v2-sh-order__option"
              :class="{ 'v2-sh-order__option--active': refundFormOf(activeOrder.id).reason === reason.value }"
              @tap="refundFormOf(activeOrder.id).reason = reason.value"
            >{{ reason.label }}</text>
          </view>
          <input v-model="refundFormOf(activeOrder.id).detail" class="v2-sh-order__input" placeholder="补充说明（选填）" />
          <button
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleRefund(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? '处理中…' : `申请退款（${formatMoney(activeOrder.amountMinor, activeOrder.currency)}）` }}</button>
        </view>

        <!-- 直达订单视图同样提供仲裁入口（买家已发货退款被拒后的唯一救济路径） -->
        <view v-if="canOpenArbitration(activeOrder)" class="v2-sh-order__actions">
          <view class="v2-sh-order__row">
            <text
              v-for="claim in CLAIM_TYPES"
              :key="claim.value"
              class="v2-sh-order__option"
              :class="{ 'v2-sh-order__option--active': arbFormOf(activeOrder.id).claimType === claim.value }"
              @tap="arbFormOf(activeOrder.id).claimType = claim.value"
            >{{ claim.label }}</text>
          </view>
          <input v-model="arbFormOf(activeOrder.id).description" class="v2-sh-order__input" placeholder="仲裁说明（必填）" />
          <button class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleArbitration(activeOrder)">
            {{ pendingOrderId === activeOrder.id ? '处理中…' : '发起仲裁' }}
          </button>
        </view>

        <button
          v-if="counterpartyId(activeOrder)"
          class="v2-sh-order__ghost v2-sh-order__ghost--dm"
          @tap="contactOrderPeer(activeOrder)"
        >联系对方</button>
      </view>

      <view v-if="view === 'listing' && !listingParam" class="v2-sh-order__more" @tap="backToTabs">返回列表</view>
      <text v-if="feedbackOrderId === (activeOrder?.id ?? 'create')" :class="actionOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ feedback }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：二手交易页（发现/我买的/我卖的 + 下单视图）。
 * 契约约束：
 *  - 下单 amountMinor 必须等于商品价，服务端不信任客户端价格；
 *  - 下单/退款是资金写操作，api 模块已关掉静默重试（失败立刻反馈，不伪装成功）；
 *  - 买家确认收货不直接放款，放款由卖家 complete 触发 ESCROW_RELEASE 结算命令；
 *  - 待支付订单走 POST /orders/{id}/pay 建支付意图（PaymentOrder 视图）：渠道未装配 503
 *    CAPABILITY_NOT_CONFIGURED 时如实提示"支付渠道未开通"，不伪装成功；
 *  - 契约无"买家取消未支付订单"端点，未支付订单的退出路径是等待超时关单（服务端责任）；
 *  - 动作可操作性全部来自服务端返回的订单状态（state/escrowReleased/refundId），客户端不做本地裁决。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { createDmConversation, getMediaDownloadUrl } from '../../services/api/content'
import {
  TRADE_PATHS,
  cancelSecondhandOrder,
  confirmSecondhandOrder,
  createSecondhandOrder,
  getListing,
  getSecondhandOrder,
  listListings,
  listMyListings,
  listSecondhandOrders,
  openSecondhandArbitration,
  removeSecondhandListing,
  requestSecondhandRefund,
  shipSecondhandOrder,
  completeSecondhandOrder,
  paySecondhandOrder,
} from '../../services/api/trade'
import type { PaymentOrder, SecondhandListing, SecondhandOrder } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, type PagePhase } from '../../pages/shared/page-utils'

const PAGE_LIMIT = 20

const TABS = [
  { key: 'DISCOVER', label: '发现' },
  { key: 'BUYER', label: '我买的' },
  { key: 'SELLER', label: '我卖的' },
  { key: 'MINE', label: '我的在售' },
] as const
type TabKey = (typeof TABS)[number]['key']

const LISTING_STATE_LABELS: Record<string, string> = {
  DRAFT: '草稿',
  ON_SALE: '在售中',
  LOCKED: '交易中',
  SOLD: '已售出',
  REMOVED: '已下架',
}

const STATE_LABELS: Record<string, string> = {
  CREATED: '已创建',
  AWAITING_PAYMENT: '待支付',
  PAID: '已支付',
  SHIPPED: '已发货',
  CONFIRMED: '已确认',
  REFUND_REQUESTED: '退款中',
  REFUNDED: '已退款',
  COMPLETED: '已完成',
  CLOSED: '已关闭',
}

const CONDITION_LABELS: Record<string, string> = {
  NEW: '全新',
  LIKE_NEW: '九成新',
  GOOD: '轻微使用痕迹',
  FAIR: '明显使用痕迹',
  BROKEN: '需要维修',
}

const DELIVERY_MODES = [
  { value: 'CAMPUS_PICKUP', label: '校内自取' },
  { value: 'EXPRESS', label: '快递' },
  { value: 'IN_PERSON', label: '当面交付' },
] as const

const CLAIM_TYPES = [
  { value: 'REFUND_FOR_ME', label: '退款给我' },
  { value: 'REFUND_FOR_SELLER', label: '退款给卖家' },
  { value: 'SPLIT', label: '各退一半' },
  { value: 'COMPENSATION', label: '索赔补偿' },
] as const

/** 契约 SecondhandRefundReason 的展示名（六值全量映射，默认 CHANGE_MIND）。 */
const REFUND_REASONS = [
  { value: 'NOT_AS_DESCRIBED', label: '与描述不符' },
  { value: 'DAMAGED', label: '货物受损' },
  { value: 'NOT_RECEIVED', label: '未收到货' },
  { value: 'CHANGE_MIND', label: '不想要了' },
  { value: 'SELLER_CANCEL', label: '卖家取消' },
  { value: 'OTHER', label: '其他' },
] as const

/** PaymentOrder.status 契约枚举的展示名（未识别值原样展示，不发明）。 */
const PAY_STATUS_LABELS: Record<string, string> = {
  CREATED: '已创建',
  PAYING: '支付中',
  SUCCEEDED: '支付成功',
  FAILED: '支付失败',
  CLOSED: '已关闭',
  REFUNDED: '已退款',
  PARTIAL_REFUNDED: '部分退款',
}

/** PaymentOrder.channel 契约枚举的展示名（TIANQUE 无既定中文名，原样展示）。 */
const PAY_CHANNEL_LABELS: Record<string, string> = {
  WECHAT: '微信支付',
  WALLET: '钱包余额',
  OFFLINE: '线下支付',
}

const state = ref<PagePhase>('success')
const errorText = ref('')
const feedback = ref('')
const actionOk = ref(false)
const feedbackOrderId = ref('')

const view = ref<'tabs' | 'listing'>('tabs')
const activeTab = ref<TabKey>('DISCOVER')

// 列表数据（游标翻页）
const keyword = ref('')
const listings = ref<SecondhandListing[]>([])
const listingsCursor = ref<string | null>(null)
const listingsMore = ref(false)
const listingsLoadingMore = ref(false)
const listingsError = ref('')

const buyerOrders = ref<SecondhandOrder[]>([])
const sellerOrders = ref<SecondhandOrder[]>([])
const ordersCursor = ref<string | null>(null)
const ordersMore = ref(false)
const ordersLoadingMore = ref(false)
const ordersError = ref('')

// 我的在售（卖家自助管理；契约 GET /listings/mine 含 REMOVED/SOLD 终态）
const mineListings = ref<SecondhandListing[]>([])
const mineCursor = ref<string | null>(null)
const mineMore = ref(false)
const mineLoadingMore = ref(false)
const mineError = ref('')
const pendingListingId = ref('')

// 下单视图（发现列表点入或路由直达）
const viewingListing = ref<SecondhandListing | null>(null)
const activeOrder = ref<SecondhandOrder | null>(null)
const paymentOrder = ref<PaymentOrder | null>(null)
const pickupAddress = ref('')
const remark = ref('')

// 动作表单状态（同一时刻只操作一张卡片）
const pendingOrderId = ref('')
/** 每张订单卡独立的发货/仲裁/退款表单：页面级单例会让两张卡互相串写输入。 */
interface ShipFormState { mode: 'CAMPUS_PICKUP' | 'EXPRESS' | 'IN_PERSON'; trackingNo: string; note: string }
interface ArbFormState { claimType: 'REFUND_FOR_ME' | 'REFUND_FOR_SELLER' | 'SPLIT' | 'COMPENSATION'; description: string }
interface RefundFormState { reason: 'NOT_AS_DESCRIBED' | 'DAMAGED' | 'NOT_RECEIVED' | 'CHANGE_MIND' | 'SELLER_CANCEL' | 'OTHER'; detail: string }
const shipForms = reactive<Record<string, ShipFormState>>({})
const arbForms = reactive<Record<string, ArbFormState>>({})
const refundForms = reactive<Record<string, RefundFormState>>({})
function shipFormOf(orderId: string): ShipFormState {
  if (!shipForms[orderId]) shipForms[orderId] = { mode: 'CAMPUS_PICKUP', trackingNo: '', note: '' }
  return shipForms[orderId]
}
function arbFormOf(orderId: string): ArbFormState {
  if (!arbForms[orderId]) arbForms[orderId] = { claimType: 'REFUND_FOR_ME', description: '' }
  return arbForms[orderId]
}
function refundFormOf(orderId: string): RefundFormState {
  if (!refundForms[orderId]) refundForms[orderId] = { reason: 'CHANGE_MIND', detail: '' }
  return refundForms[orderId]
}

const routerParams = (): Record<string, string | undefined> =>
  (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>

/** 兼容两种外部入口：?listingId= 新入口，?id= 旧入口（历史上直传商品 id）。 */
const listingParam = computed(() => {
  const params = routerParams()
  return params.listingId ?? params.id ?? ''
})

const visibleOrders = computed<SecondhandOrder[]>(() => {
  if (view.value === 'listing') return activeOrder.value ? [activeOrder.value] : []
  if (activeTab.value === 'BUYER') return buyerOrders.value
  if (activeTab.value === 'SELLER') return sellerOrders.value
  return []
})

/**
 * 已支付未发货才展示直接退款；已发货后服务端只认仲裁（TRADE_ALREADY_SHIPPED），
 * 客户端不渲染保证失败的按钮，改由仲裁入口承接。是否真的可退以服务端退款事实（refundId）为准。
 */
function canRequestRefund(order: SecondhandOrder): boolean {
  if (order.refundId !== undefined) return false
  return order.state === 'PAID'
}

/**
 * 争议入口：已发货/已确认收货/退款处理中且仲裁未开启时，买卖双方都能发起仲裁
 * （契约 openSecondhandArbitration 角色为 STUDENT，不限于卖家）。
 */
function canOpenArbitration(order: SecondhandOrder): boolean {
  if (order.arbitrationState !== undefined && order.arbitrationState !== 'NONE') return false
  return order.state === 'SHIPPED' || order.state === 'REFUND_REQUESTED' || order.state === 'CONFIRMED'
}

/** 交易对方快照 id：买家看卖家、卖家看买家；快照缺失/脱敏时返回空（不提供 DM 入口）。 */
function counterpartyId(order: SecondhandOrder): string {
  const peer = view.value === 'listing'
    ? (activeTab.value === 'SELLER' ? order.buyer : order.seller)
    : (activeTab.value === 'BUYER' ? order.seller : order.buyer)
  return peer && !peer.masked && !peer.disabled ? peer.authorId : ''
}

function counterpartyHandle(order: SecondhandOrder): string {
  const peer = activeTab.value === 'BUYER' ? order.seller : order.buyer
  return peer?.handle ?? '未知'
}

/** 联系对方：建 DM 会话（契约 source=ORDER，targetId 携带订单事实）后跳聊天页。 */
async function contactOrderPeer(order: SecondhandOrder): Promise<void> {
  const peerId = counterpartyId(order)
  if (!peerId) return
  try {
    const conversation = await createDmConversation({ peerUserId: peerId, source: 'ORDER' })
    await Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '私信会话创建失败'), icon: 'none' })
  }
}

/** 联系卖家（商品视图）：契约 source=LISTING。 */
async function contactListingSeller(): Promise<void> {
  const sellerId = viewingListing.value?.seller?.authorId
  if (!sellerId || !viewingListing.value) return
  try {
    const conversation = await createDmConversation({ peerUserId: sellerId, source: 'LISTING' })
    await Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '私信会话创建失败'), icon: 'none' })
  }
}

function setCardFeedback(orderId: string, ok: boolean, text: string): void {
  actionOk.value = ok
  feedback.value = text
  feedbackOrderId.value = orderId
}

/** 动作返回的是迁移后的订单：就地替换三个视图里的同 id 订单，保证所有视图一致。 */
function replaceOrder(updated: SecondhandOrder): void {
  if (activeOrder.value?.id === updated.id) activeOrder.value = updated
  for (const list of [buyerOrders, sellerOrders]) {
    const index = list.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) list.value.splice(index, 1, updated)
  }
}

// ---------- 加载 ----------

// 页面级代际守卫：发现/订单 Tab 共用同一 state，快速切 Tab 时后到的旧响应
// 不得覆盖新 Tab 的数据（含游标），否则翻页会把 A 角色的游标喂给 B 角色。
let viewGeneration = 0

async function loadDiscover(): Promise<void> {
  const generation = ++viewGeneration
  state.value = 'loading'
  errorText.value = ''
  listingsError.value = ''
  try {
    const trimmed = keyword.value.trim()
    const page = await listListings({ limit: PAGE_LIMIT, ...(trimmed ? { keyword: trimmed } : {}) })
    if (generation !== viewGeneration) return
    listings.value = page.items
    listingsCursor.value = page.nextCursor
    listingsMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
    for (const item of page.items) void ensureListingMedia(item, 'cover')
  } catch (cause) {
    if (generation !== viewGeneration) return
    // 发现列表接口失败时如实展示错误（后端未就绪/网关异常都直接可见），不伪装成空列表
    errorText.value = errorTextOf(cause, '在售商品加载失败')
    state.value = 'error'
  }
}

async function loadMoreListings(): Promise<void> {
  if (!listingsCursor.value || listingsLoadingMore.value) return
  const generation = viewGeneration
  listingsLoadingMore.value = true
  listingsError.value = ''
  try {
    const trimmed = keyword.value.trim()
    const page = await listListings({
      limit: PAGE_LIMIT,
      cursor: listingsCursor.value,
      ...(trimmed ? { keyword: trimmed } : {}),
    })
    if (generation !== viewGeneration) return
    listings.value = [...listings.value, ...page.items]
    listingsCursor.value = page.nextCursor
    listingsMore.value = page.hasMore && page.nextCursor !== null
    for (const item of page.items) void ensureListingMedia(item, 'cover')
  } catch (cause) {
    listingsError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    listingsLoadingMore.value = false
  }
}

function searchListings(): Promise<void> {
  listingsCursor.value = null
  return loadDiscover()
}

async function loadOrders(role: 'BUYER' | 'SELLER', cursor?: string): Promise<void> {
  // 首屏加载才翻整页 loading；游标加载只挂 loadingMore，避免"加载更多"整页闪烁、丢滚动位置
  const generation = ++viewGeneration
  if (!cursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  ordersError.value = ''
  try {
    const page = await listSecondhandOrders({ role, limit: PAGE_LIMIT, ...(cursor ? { cursor } : {}) })
    if (generation !== viewGeneration) return
    if (role === 'BUYER') buyerOrders.value = cursor ? [...buyerOrders.value, ...page.items] : page.items
    else sellerOrders.value = cursor ? [...sellerOrders.value, ...page.items] : page.items
    ordersCursor.value = page.nextCursor
    ordersMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    if (generation !== viewGeneration) return
    if (cursor) {
      // 游标加载失败：行内可重试，不把已渲染的列表整个翻成 error 态
      ordersError.value = errorTextOf(cause, '加载更多失败')
    } else {
      errorText.value = errorTextOf(cause, '订单加载失败')
      state.value = 'error'
    }
  }
}

function loadMoreOrders(): Promise<void> {
  if (!ordersCursor.value || ordersLoadingMore.value) return Promise.resolve()
  ordersLoadingMore.value = true
  const role = activeTab.value === 'SELLER' ? 'SELLER' : 'BUYER'
  return loadOrders(role, ordersCursor.value).finally(() => {
    ordersLoadingMore.value = false
  })
}

async function loadMine(cursor?: string): Promise<void> {
  const generation = ++viewGeneration
  if (!cursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  mineError.value = ''
  try {
    const page = await listMyListings({ limit: PAGE_LIMIT, ...(cursor ? { cursor } : {}) })
    if (generation !== viewGeneration) return
    mineListings.value = cursor ? [...mineListings.value, ...page.items] : page.items
    mineCursor.value = page.nextCursor
    mineMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    if (generation !== viewGeneration) return
    if (cursor) {
      mineError.value = errorTextOf(cause, '加载更多失败')
    } else {
      errorText.value = errorTextOf(cause, '我的商品加载失败')
      state.value = 'error'
    }
  }
}

function loadMoreMine(): Promise<void> {
  if (!mineCursor.value || mineLoadingMore.value) return Promise.resolve()
  mineLoadingMore.value = true
  return loadMine(mineCursor.value).finally(() => {
    mineLoadingMore.value = false
  })
}

/** 卖家下架：终态不可复活，二次确认后按同一幂等键提交；重复下架由服务端 409 如实反馈。 */
async function handleDelist(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value !== '') return
  const confirmed = await Taro.showModal({
    title: '下架商品',
    content: `下架「${listing.title}」后买家将不能再下单，确定吗？`,
  })
  if (!confirmed.confirm) return
  pendingListingId.value = listing.id
  try {
    const removed = await removeSecondhandListing(listing.id)
    const index = mineListings.value.findIndex((item) => item.id === removed.id)
    if (index >= 0) mineListings.value.splice(index, 1, removed)
    setListingFeedback(removed.id, true, '已下架')
  } catch (cause) {
    setListingFeedback(listing.id, false, errorTextOf(cause, '下架失败，请稍后重试'))
  } finally {
    pendingListingId.value = ''
  }
}

// 商品卡反馈（下架动作不在订单卡上，单独一份反馈位）
const listingFeedbackId = ref('')
const listingFeedback = ref('')
const listingFeedbackOk = ref(false)
function setListingFeedback(listingId: string, ok: boolean, text: string): void {
  listingFeedbackOk.value = ok
  listingFeedback.value = text
  listingFeedbackId.value = listingId
}

// ---------- 商品图片（契约 GET /media/{id}/download-url，短时效直链；与内容详情页同一机制） ----------

interface MediaViewState { url: string; failed: boolean }
/** 以 mediaId 为键的下载直链缓存：列表封面与商品视图图集共享，重复渲染不重复取链。 */
const listingMedia = reactive<Record<string, MediaViewState>>({})

function coverUrlOf(listing: SecondhandListing): string {
  const coverId = listing.mediaIds?.[0]
  const state = coverId ? listingMedia[coverId] : undefined
  return state && !state.failed ? state.url : ''
}

/**
 * 解析商品图片直链：{@code cover} 只取首图（发现卡封面，一页 20 卡不至于打出几十个取链请求），
 * {@code all} 全量取（商品视图图集）；已缓存（含失败）的 mediaId 不重复请求。
 */
async function ensureListingMedia(listing: SecondhandListing, scope: 'cover' | 'all' = 'all'): Promise<void> {
  const allIds = listing.mediaIds ?? []
  const ids = scope === 'cover' ? allIds.slice(0, 1) : allIds
  await Promise.all(ids.map(async (mediaId) => {
    if (listingMedia[mediaId]) return
    listingMedia[mediaId] = { url: '', failed: false }
    try {
      const download = await getMediaDownloadUrl(mediaId)
      if (listingMedia[mediaId]) listingMedia[mediaId].url = download.url
    } catch {
      // 取链失败按"无图"呈现：卡片仍有标题/价格/成色，不因图挂掉整卡
      if (listingMedia[mediaId]) listingMedia[mediaId].failed = true
    }
  }))
}

/** 商品视图的已就绪图集（未取到链的不占位，就绪即追加）。 */
const viewingMediaUrls = computed<string[]>(() => {
  const ids = viewingListing.value?.mediaIds ?? []
  return ids
    .map((mediaId) => (listingMedia[mediaId] && !listingMedia[mediaId].failed ? listingMedia[mediaId].url : ''))
    .filter((url) => url !== '')
})

function previewListingMedia(index: number): void {
  const urls = viewingMediaUrls.value
  if (urls.length === 0) return
  void Taro.previewImage({ current: urls[index], urls })
}

function switchTab(tab: TabKey): Promise<void> {
  activeTab.value = tab
  if (tab === 'DISCOVER') return loadDiscover()
  if (tab === 'MINE') return loadMine()
  return loadOrders(tab)
}

async function openListing(listing: SecondhandListing): Promise<void> {
  viewingListing.value = listing
  activeOrder.value = null
  view.value = 'listing'
  state.value = 'success'
  void ensureListingMedia(listing)
}

async function loadListing(listingId: string): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const listing = await getListing(listingId)
    viewingListing.value = listing
    activeOrder.value = null
    view.value = 'listing'
    state.value = 'success'
    void ensureListingMedia(listing)
  } catch (listingCause) {
    // ?id= 历史上也可能承载订单 id：商品查不到（404）时按订单详情兜底，两者都失败才是"不存在"。
    if (!(listingCause instanceof V2ApiError) || listingCause.httpStatus !== 404) {
      errorText.value = errorTextOf(listingCause, '商品加载失败')
      state.value = 'error'
      return
    }
    try {
      activeOrder.value = await getSecondhandOrder(listingId)
      viewingListing.value = null
      view.value = 'listing'
      state.value = 'success'
    } catch (orderCause) {
      errorText.value = errorTextOf(orderCause, '商品不存在或已下架')
      state.value = orderCause instanceof V2ApiError && orderCause.httpStatus === 404 ? 'empty' : 'error'
    }
  }
}

function backToTabs(): void {
  view.value = 'tabs'
  viewingListing.value = null
  activeOrder.value = null
}

async function load(): Promise<void> {
  feedback.value = ''
  feedbackOrderId.value = ''
  listingFeedback.value = ''
  listingFeedbackId.value = ''
  pendingOrderId.value = ''
  pendingListingId.value = ''
  if (listingParam.value) {
    await loadListing(listingParam.value)
    return
  }
  view.value = 'tabs'
  if (activeTab.value === 'DISCOVER') await loadDiscover()
  else if (activeTab.value === 'MINE') await loadMine()
  else await loadOrders(activeTab.value)
}

// ---------- 动作 ----------

async function handleCreateOrder(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || pendingOrderId.value !== '') return
  pendingOrderId.value = 'create'
  feedback.value = ''
  try {
    activeOrder.value = await createSecondhandOrder({
      listingId: listing.id,
      amountMinor: listing.priceAmountMinor,
      currency: listing.currency,
      ...(pickupAddress.value.trim() ? { pickupAddress: pickupAddress.value.trim() } : {}),
      ...(remark.value.trim() ? { remark: remark.value.trim() } : {}),
    }, { skipRetry: true })
    setCardFeedback(activeOrder.value.id, true, '订单已创建')
    state.value = 'success'
  } catch (cause) {
    setCardFeedback('create', false, cause instanceof V2ApiError && cause.code === 'CONFLICT'
      ? '商品当前不可下单（可能已被锁定/售出）'
      : errorTextOf(cause, '下单失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 买家待支付订单发起支付（POST /secondhand/orders/{id}/pay，幂等键必填 + skipRetry）。
 * 契约事实：201 = PaymentOrder 支付意图；渠道未装配 503 CAPABILITY_NOT_CONFIGURED →
 * "支付渠道未开通"如实文案。收银台参数（gatewayParams）下发齐备时调起微信支付，
 * 调起结果只作为提示——钱是否到账始终以服务端订单状态（渠道回调）为准。
 */
async function handlePay(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  pendingOrderId.value = order.id
  try {
    const intent = await paySecondhandOrder(order.id, { skipRetry: true })
    paymentOrder.value = intent
    // 回读订单刷新本地状态；回读失败不掩盖"意图已创建"这一服务端事实
    await getSecondhandOrder(order.id).then(replaceOrder).catch(() => undefined)
    const cashier = cashierParamsOf(intent)
    if (cashier) {
      try {
        await Taro.requestPayment(cashier)
        await getSecondhandOrder(order.id).then(replaceOrder).catch(() => undefined)
        setCardFeedback(order.id, true, '支付已调起完成，结果以服务端订单状态为准')
      } catch (payCause) {
        setCardFeedback(order.id, false,
          `支付未完成：${payCause instanceof Error && payCause.message ? payCause.message : '用户取消或渠道失败'}，可稍后重试`)
      }
      return
    }
    setCardFeedback(
      order.id,
      true,
      `支付意图已创建：${PAY_STATUS_LABELS[intent.status] ?? intent.status} · 渠道 ${PAY_CHANNEL_LABELS[intent.channel] ?? intent.channel}，支付结果以服务端状态为准`,
    )
  } catch (cause) {
    if (cause instanceof V2ApiError && (cause.code === 'CAPABILITY_NOT_CONFIGURED' || cause.httpStatus === 503)) {
      setCardFeedback(order.id, false, cause.envelope && cause.message ? `支付渠道未开通：${cause.message}` : '支付渠道未开通，暂时无法支付')
    } else {
      setCardFeedback(order.id, false, errorTextOf(cause, '支付发起失败，请稍后重试'))
    }
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 收银台参数装配：契约 gatewayParams 是字符串键值对，键集随渠道不同；
 * 微信收银台五要素齐备才调起，缺任何一项都不伪造调起（保持"意图已创建"的诚实路径）。
 */
function cashierParamsOf(intent: PaymentOrder): {
  timeStamp: string; nonceStr: string; package: string
  signType: 'MD5' | 'HMAC-SHA256' | 'RSA'; paySign: string
} | null {
  const params = intent.gatewayParams
  if (!params?.timeStamp || !params.nonceStr || !params.package || !params.paySign) return null
  const signType = params.signType
  if (signType !== 'MD5' && signType !== 'HMAC-SHA256' && signType !== 'RSA') return null
  return { timeStamp: params.timeStamp, nonceStr: params.nonceStr, package: params.package, signType, paySign: params.paySign }
}

/** 买家确认收货：不直接放款，放款由卖家 complete 触发结算命令。 */
async function handleConfirm(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await confirmSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, '已确认收货')
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, '确认收货失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 买家取消未支付订单：服务端仅放行未支付单（关闭 + 立即释放库存预占）；
 * 已支付单 409——那时退出路径是退款，不产生退款工单。409 时回读一次订单，
 * 把"其实已支付"的服务端事实带回来，而不是让用户对着旧状态猜。
 */
async function handleCancel(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({
    title: '取消订单',
    content: '取消后订单关闭、商品立即回到在售，确定取消吗？',
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await cancelSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, '订单已取消，商品已回架')
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.code === 'CONFLICT') {
      await getSecondhandOrder(order.id).then(replaceOrder).catch(() => undefined)
      setCardFeedback(order.id, false, '订单状态已变化（可能已支付），不能取消；已为你刷新最新状态')
    } else {
      setCardFeedback(order.id, false, errorTextOf(cause, '取消失败，请稍后重试'))
    }
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleRefund(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = refundFormOf(order.id)
  const reasonLabel = REFUND_REASONS.find((reason) => reason.value === form.reason)?.label ?? form.reason
  const confirmed = await Taro.showModal({
    title: '申请退款',
    content: `按订单全额（${formatMoney(order.amountMinor, order.currency)}）以「${reasonLabel}」申请退款，确定吗？`,
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    const trimmedDetail = form.detail.trim()
    replaceOrder(await requestSecondhandRefund(order.id, {
      refundAmountMinor: order.amountMinor,
      currency: order.currency,
      reason: form.reason,
      ...(trimmedDetail ? { detail: trimmedDetail } : {}),
    }, { skipRetry: true }))
    setCardFeedback(order.id, true, '退款申请已提交')
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'REFUND_ALREADY_FINAL'
      ? '退款已办结，不能重复申请'
      : cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_SHIPPED'
        ? '订单已发货，不能直接退款；请通过仲裁主张退款'
        : errorTextOf(cause, '退款申请失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleShip(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = shipFormOf(order.id)
  // 契约只约束 EXPRESS 需要运单号（trackingNo 可选字段，业务上快递必填）
  if (form.mode === 'EXPRESS' && !form.trackingNo.trim()) {
    setCardFeedback(order.id, false, '快递发货必须填写运单号')
    return
  }
  pendingOrderId.value = order.id
  try {
    const trimmedNote = form.note.trim()
    replaceOrder(await shipSecondhandOrder(order.id, {
      deliveryMode: form.mode,
      ...(form.mode === 'EXPRESS' ? { trackingNo: form.trackingNo.trim() } : {}),
      ...(trimmedNote ? { note: trimmedNote } : {}),
    }, { skipRetry: true }))
    shipForms[order.id] = { mode: 'CAMPUS_PICKUP', trackingNo: '', note: '' }
    setCardFeedback(order.id, true, '已发货')
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_SHIPPED'
      ? '该订单已发货，请勿重复操作'
      : errorTextOf(cause, '发货失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

/** 卖家完成放款：投递 ESCROW_RELEASE 结算命令，担保金额划给卖家。 */
async function handleComplete(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({ title: '完成放款', content: '放款后担保金额将结算给卖家，确定完成订单吗？' })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await completeSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, '订单已完成，担保已放款')
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_COMPLETED'
      ? '该订单已完成，请勿重复操作'
      : errorTextOf(cause, '完成放款失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleArbitration(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = arbFormOf(order.id)
  if (!form.description.trim()) {
    setCardFeedback(order.id, false, '请填写仲裁说明')
    return
  }
  const confirmed = await Taro.showModal({ title: '发起仲裁', content: '仲裁将由平台介入裁决退款，确定发起吗？' })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await openSecondhandArbitration(order.id, {
      claimType: form.claimType,
      description: form.description.trim(),
    }, { skipRetry: true }))
    arbForms[order.id] = { claimType: 'REFUND_FOR_ME', description: '' }
    setCardFeedback(order.id, true, '仲裁申请已受理')
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, '仲裁发起失败，请稍后重试'))
  } finally {
    pendingOrderId.value = ''
  }
}

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  feedbackOrderId,
  view,
  activeTab,
  keyword,
  listings,
  listingsMore,
  listingsError,
  buyerOrders,
  sellerOrders,
  ordersMore,
  ordersError,
  mineListings,
  mineMore,
  mineError,
  pendingListingId,
  listingFeedback,
  listingFeedbackId,
  LISTING_STATE_LABELS,
  loadMine,
  loadMoreMine,
  handleDelist,
  viewingListing,
  activeOrder,
  paymentOrder,
  pickupAddress,
  remark,
  listingParam,
  visibleOrders,
  shipFormOf,
  arbFormOf,
  refundFormOf,
  pendingOrderId,
  STATE_LABELS,
  CONDITION_LABELS,
  PAY_STATUS_LABELS,
  PAY_CHANNEL_LABELS,
  REFUND_REASONS,
  canRequestRefund,
  canOpenArbitration,
  counterpartyId,
  counterpartyHandle,
  contactOrderPeer,
  contactListingSeller,
  coverUrlOf,
  viewingMediaUrls,
  previewListingMedia,
  load,
  loadDiscover,
  searchListings,
  loadMoreListings,
  loadOrders,
  switchTab,
  openListing,
  backToTabs,
  handleCreateOrder,
  handlePay,
  handleConfirm,
  handleCancel,
  handleRefund,
  handleShip,
  handleComplete,
  handleArbitration,
  TRADE_PATHS,
})

onMounted(() => {
  void load()
})

// 从支付/聊天等页面返回时自动重拉：渠道回调落地后的订单状态、切校后的数据都以
// onShow 为准；首次进入不重复拉（onMounted 已经拉过）。
let didShowFirst = true
Taro.useDidShow(() => {
  if (didShowFirst) {
    didShowFirst = false
    return
  }
  void load()
})

Taro.usePullDownRefresh(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
</script>

<style lang="scss">
.v2-sh-order {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__body { display: flex; flex-direction: column; gap: 24rpx; }
  &__tabs { display: flex; gap: 16rpx; }
  &__tab {
    flex: 1; text-align: center; padding: 16rpx 0; border-radius: 12rpx;
    background: #fff; font-size: 28rpx; color: #4e5969; border: 2rpx solid #e5e6eb;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__search { display: flex; gap: 16rpx; }
  &__search-btn {
    width: 160rpx; height: 80rpx; line-height: 80rpx; padding: 0;
    background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 26rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__listing { position: relative; }
  &__cover { width: 100%; height: 280rpx; border-radius: 12rpx; background: #f0f1f5; }
  &__gallery { display: flex; gap: 12rpx; overflow-x: auto; }
  &__gallery-image { width: 300rpx; height: 300rpx; border-radius: 12rpx; background: #f0f1f5; flex-shrink: 0; }
  &__title { font-size: 34rpx; font-weight: 700; color: #1f2329; }
  &__price { font-size: 40rpx; font-weight: 700; color: #d03050; }
  &__label { font-size: 26rpx; color: #646a73; }
  &__state { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { font-size: 26rpx; color: #646a73; }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__row { display: flex; flex-wrap: wrap; gap: 16rpx;
    &--split { justify-content: space-between; align-items: center; }
  }
  &__state-chip {
    font-size: 22rpx; color: #8f959e; background: #f2f3f5;
    border-radius: 999rpx; padding: 4rpx 20rpx;
    &--on { color: #18a058; background: #e8f7ef; }
  }
  &__option {
    padding: 8rpx 28rpx; border-radius: 999rpx; background: #fff;
    border: 2rpx solid #e5e6eb; font-size: 26rpx; color: #4e5969;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__actions { display: flex; flex-direction: column; gap: 16rpx; }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__ghost {
    height: 84rpx; line-height: 84rpx; background: #fff; color: #d03050;
    border: 2rpx solid #d03050; border-radius: 12rpx; font-size: 30rpx;
    &--dm {
      color: #4f46e5; border-color: #4f46e5;
    }
  }
  &__empty { text-align: center; color: #8f959e; font-size: 26rpx; padding: 48rpx 0; background: #fff; border-radius: 16rpx; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__ok { font-size: 26rpx; color: #18a058; }
  &__hint { font-size: 24rpx; color: #8f959e; }
  &__retry { margin-top: 16rpx; }
}
</style>
