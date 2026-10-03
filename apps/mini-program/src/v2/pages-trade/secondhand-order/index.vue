<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-sh-order">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-tag-indigo v2-sh-order__empty-glyph" /></view>
      <text class="feige-empty__title">商品不存在或已下架</text>
    </view>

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

      <!-- 发现：本校在售商品（契约 GET /secondhand/listings，keyword 标题子串匹配）——闲鱼式双列瀑布流 -->
      <template v-if="activeTab === 'DISCOVER'">
        <view class="v2-sh-order__search">
          <view class="v2-sh-order__field">
            <view class="feige-i feige-i-search-gray v2-sh-order__search-glyph" />
            <input
              v-model="keyword"
              class="v2-sh-order__search-input"
              placeholder="搜索在售商品标题"
              confirm-type="search"
              @confirm="searchListings"
            />
          </view>
          <button class="v2-sh-order__search-btn" @tap="searchListings">搜索</button>
        </view>
        <view v-if="listings.length === 0" class="v2-sh-order__empty">本校暂无在售商品，点下方"发布"挂出第一件闲置吧</view>
        <view v-else class="v2-sh-order__waterfall">
          <view class="v2-sh-order__col">
            <view
              v-for="item in listingColumns.left"
              :key="item.id"
              class="v2-sh-order__goods"
              @tap="openListing(item)"
            >
              <image
                v-if="coverUrlOf(item)"
                class="v2-sh-order__goods-cover"
                :src="coverUrlOf(item)"
                mode="aspectFill"
                lazy-load
              />
              <view v-else class="v2-sh-order__goods-cover v2-sh-order__goods-cover--ph">
                <view class="feige-i feige-i-image-gray v2-sh-order__goods-ph-icon" />
              </view>
              <view class="v2-sh-order__goods-body">
                <text class="v2-sh-order__goods-title">{{ item.title }}</text>
                <view class="v2-sh-order__goods-tags">
                  <text class="feige-tag">{{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? '成色未知' }}</text>
                  <text v-if="item.category" class="feige-tag">{{ item.category }}</text>
                </view>
                <text class="v2-sh-order__goods-price feige-price">¥{{ priceYuanOf(item) }}</text>
                <view class="v2-sh-order__goods-seller">
                  <view class="feige-avatar feige-avatar--sm">{{ (item.seller?.handle ?? '卖').slice(0, 1).toUpperCase() }}</view>
                  <text class="v2-sh-order__goods-seller-name">{{ item.seller?.handle ?? '未知' }}</text>
                </view>
              </view>
            </view>
          </view>
          <view class="v2-sh-order__col">
            <view
              v-for="item in listingColumns.right"
              :key="item.id"
              class="v2-sh-order__goods"
              @tap="openListing(item)"
            >
              <image
                v-if="coverUrlOf(item)"
                class="v2-sh-order__goods-cover"
                :src="coverUrlOf(item)"
                mode="aspectFill"
                lazy-load
              />
              <view v-else class="v2-sh-order__goods-cover v2-sh-order__goods-cover--ph">
                <view class="feige-i feige-i-image-gray v2-sh-order__goods-ph-icon" />
              </view>
              <view class="v2-sh-order__goods-body">
                <text class="v2-sh-order__goods-title">{{ item.title }}</text>
                <view class="v2-sh-order__goods-tags">
                  <text class="feige-tag">{{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? '成色未知' }}</text>
                  <text v-if="item.category" class="feige-tag">{{ item.category }}</text>
                </view>
                <text class="v2-sh-order__goods-price feige-price">¥{{ priceYuanOf(item) }}</text>
                <view class="v2-sh-order__goods-seller">
                  <view class="feige-avatar feige-avatar--sm">{{ (item.seller?.handle ?? '卖').slice(0, 1).toUpperCase() }}</view>
                  <text class="v2-sh-order__goods-seller-name">{{ item.seller?.handle ?? '未知' }}</text>
                </view>
              </view>
            </view>
          </view>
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

          <view v-if="isRateableOrder(order)" class="v2-sh-order__rating">
            <text class="v2-sh-order__label">交易评价</text>
            <text v-if="ratingStateOf(order.id) === 'loading'" class="v2-sh-order__hint">评价状态加载中…</text>
            <text v-else-if="ratingStateOf(order.id) === 'success'" class="v2-sh-order__ok">已评价</text>
            <view v-else class="v2-sh-order__rating-form">
              <text class="v2-sh-order__hint">去评价</text>
              <view class="v2-sh-order__row">
                <input v-model.number="ratingFormOf(order.id).score" class="v2-sh-order__input v2-sh-order__rating-input" type="number" placeholder="综合评分 0-100" />
                <input v-model.number="ratingFormOf(order.id).communication" class="v2-sh-order__input v2-sh-order__rating-input" type="number" placeholder="沟通 0-100" />
                <input v-model.number="ratingFormOf(order.id).itemAccuracy" class="v2-sh-order__input v2-sh-order__rating-input" type="number" placeholder="描述相符 0-100" />
                <input v-model.number="ratingFormOf(order.id).handoff" class="v2-sh-order__input v2-sh-order__rating-input" type="number" placeholder="交接履约 0-100" />
              </view>
              <textarea v-model="ratingFormOf(order.id).comment" class="v2-sh-order__input v2-sh-order__rating-comment" maxlength="500" placeholder="评价内容（选填，最多500字）" />
              <button
                class="v2-sh-order__primary"
                :disabled="ratingStateOf(order.id) === 'submitting'"
                @tap="handleRate(order)"
              >{{ ratingStateOf(order.id) === 'submitting' ? '提交中…' : '提交评价' }}</button>
              <text v-if="ratingStateOf(order.id) === 'error'" class="v2-sh-order__error">评价失败：{{ ratingErrorOf(order.id) }}</text>
            </view>
          </view>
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

    <!-- 闲鱼式中央发布按钮：列表浏览态常驻，直达发布页 -->
    <view v-if="view === 'tabs'" class="v2-sh-order__fab" @tap="goPublish">
      <view class="feige-i feige-i-plus-white v2-sh-order__fab-icon" />
      <text>发布闲置</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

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
  rateSecondhandOrder,
  listSecondhandOrderRatings,
} from '../../services/api/trade'
import type { PaymentOrder, SecondhandListing, SecondhandOrder, SecondhandTransactionRating } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
const errorKind = ref<PageErrorKind>('error')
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
type RatingSide = 'BUYER' | 'SELLER'
type RatingUiState = 'loading' | 'idle' | 'submitting' | 'success' | 'error'
interface RatingFormState {
  score: number
  communication: number
  itemAccuracy: number
  handoff: number
  comment: string
}
const ratingForms = reactive<Record<string, RatingFormState>>({})
const ratingStates = reactive<Record<string, RatingUiState>>({})
const ratingErrors = reactive<Record<string, string>>({})
const ratingFacts = reactive<Record<string, SecondhandTransactionRating | undefined>>({})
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

function ratingSideForView(): RatingSide | null {
  return activeTab.value === 'BUYER' || activeTab.value === 'SELLER' ? activeTab.value : null
}

function ratingKey(orderId: string, side = ratingSideForView() ?? 'BUYER'): string {
  return `${orderId}:${side}`
}

function ratingFormOf(orderId: string): RatingFormState {
  const key = ratingKey(orderId)
  if (!ratingForms[key]) {
    ratingForms[key] = { score: 0, communication: 0, itemAccuracy: 0, handoff: 0, comment: '' }
  }
  return ratingForms[key]
}

function ratingStateOf(orderId: string): RatingUiState {
  return ratingStates[ratingKey(orderId)] ?? 'idle'
}

function ratingErrorOf(orderId: string): string {
  return ratingErrors[ratingKey(orderId)] ?? ''
}

function isRateableOrder(order: SecondhandOrder): boolean {
  return order.state === 'COMPLETED' && ratingSideForView() !== null
}

/**
 * 交易评价：仅完成订单允许提交；评分字段在客户端先做边界校验，服务端仍会再次校验。
 * 评价写入失败保留表单与 error 状态，用户可以修正或重试，不伪造成功。
 */
async function handleRate(order: SecondhandOrder): Promise<void> {
  const side = ratingSideForView()
  if (side === null || order.state !== 'COMPLETED') return
  const key = ratingKey(order.id, side)
  if (ratingStates[key] === 'submitting' || ratingStates[key] === 'success') return
  const form = ratingFormOf(order.id)
  const dimensions = [form.score, form.communication, form.itemAccuracy, form.handoff]
  if (dimensions.some((value) => !Number.isInteger(value) || value < 0 || value > 100)) {
    ratingStates[key] = 'error'
    ratingErrors[key] = '评分必须是 0~100 的整数'
    return
  }
  if (form.comment.trim().length > 500) {
    ratingStates[key] = 'error'
    ratingErrors[key] = '评价内容最多500字'
    return
  }
  ratingStates[key] = 'submitting'
  ratingErrors[key] = ''
  try {
    const rating = await rateSecondhandOrder(order.id, {
      score: form.score,
      communication: form.communication,
      itemAccuracy: form.itemAccuracy,
      handoff: form.handoff,
      ...(form.comment.trim() ? { comment: form.comment.trim() } : {}),
    }, { skipRetry: true })
    ratingFacts[key] = rating
    ratingStates[key] = 'success'
    setCardFeedback(order.id, true, '评价已提交')
  } catch (cause) {
    ratingStates[key] = 'error'
    ratingErrors[key] = errorTextOf(cause, '评价提交失败，请稍后重试')
  }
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

/** 闲鱼式双列瀑布流：按奇偶交替分列（高度近似均衡，封面比例一致时不严苛）。 */
const listingColumns = computed<{ left: SecondhandListing[]; right: SecondhandListing[] }>(() => {
  const left: SecondhandListing[] = []
  const right: SecondhandListing[] = []
  listings.value.forEach((item, index) => {
    (index % 2 === 0 ? left : right).push(item)
  })
  return { left, right }
})

/** minor（分）→ "299" / "299.5" / "299.99"：整数元省略小数，闲鱼式简洁价签。 */
function priceYuanOf(listing: SecondhandListing): string {
  const minor = listing.priceAmountMinor
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

function goPublish(): void {
  void Taro.navigateTo?.({ url: '/v2/pages-trade/listing-publish/index' })
}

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
    const info = describePageError(cause, '在售商品加载失败')
    errorText.value = info.text
    errorKind.value = info.kind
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
    await loadRatingsForOrders(page.items, role, generation)
  } catch (cause) {
    if (generation !== viewGeneration) return
    if (cursor) {
      // 游标加载失败：行内可重试，不把已渲染的列表整个翻成 error 态
      ordersError.value = errorTextOf(cause, '加载更多失败')
    } else {
      const info = describePageError(cause, '订单加载失败')
      errorText.value = info.text
      errorKind.value = info.kind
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

async function loadRatingsForOrders(orders: SecondhandOrder[], side: RatingSide, generation: number): Promise<void> {
  await Promise.all(orders.filter((order) => order.state === 'COMPLETED').map(async (order) => {
    const key = ratingKey(order.id, side)
    ratingStates[key] = 'loading'
    ratingErrors[key] = ''
    try {
      const ratings = await listSecondhandOrderRatings(order.id, { skipCache: true }) ?? []
      if (generation !== viewGeneration) return
      const ownRating = ratings.find((rating) => rating.side === side)
      if (ownRating) ratingFacts[key] = ownRating
      ratingStates[key] = ownRating ? 'success' : 'idle'
    } catch (cause) {
      if (generation !== viewGeneration) return
      ratingStates[key] = 'error'
      ratingErrors[key] = errorTextOf(cause, '评价状态加载失败，请重试')
    }
  }))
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
      const info = describePageError(cause, '我的商品加载失败')
      errorText.value = info.text
      errorKind.value = info.kind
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
  ratingFormOf,
  ratingStateOf,
  ratingErrorOf,
  isRateableOrder,
  handleRate,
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
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(180rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; gap: 24rpx; }
  &__tabs {
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
  }
  &__tab {
    flex: 1; text-align: center; padding: 16rpx 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-surface); color: var(--feige-primary); box-shadow: 0 2rpx 8rpx rgba(16, 24, 40, 0.08); }
  }
  &__search { display: flex; gap: 16rpx; }
  &__field {
    flex: 1;
    display: flex;
    align-items: center;
    gap: 12rpx;
    height: 76rpx;
    padding: 0 26rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
  }
  &__search-glyph { width: 30rpx; height: 30rpx; }
  &__search-input { flex: 1; height: 76rpx; font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__search-btn {
    width: 140rpx; height: 76rpx; line-height: 76rpx; padding: 0;
    background: var(--feige-primary-grad); color: #fff;
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  /* 闲鱼式双列瀑布流 */
  &__waterfall { display: flex; gap: 16rpx; align-items: flex-start; }
  &__col { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 16rpx; }
  &__goods {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    overflow: hidden;
    transition: transform 120ms ease;
    &:active { transform: scale(0.98); }
  }
  &__goods-cover { width: 100%; height: 320rpx; background: var(--feige-surface-muted); display: block; }
  &__goods-cover--ph { display: flex; align-items: center; justify-content: center; }
  &__goods-ph-icon { width: 56rpx; height: 56rpx; opacity: 0.6; }
  &__goods-body { padding: 18rpx 20rpx 20rpx; display: flex; flex-direction: column; gap: 12rpx; }
  &__goods-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.45;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__goods-tags { display: flex; flex-wrap: wrap; gap: 8rpx; }
  &__goods-price { font-size: calc(34rpx * var(--feige-font-scale, 1)); line-height: 1.1; }
  &__goods-seller { display: flex; align-items: center; gap: 10rpx; min-width: 0; }
  &__goods-seller .feige-avatar--sm { width: 36rpx; height: 36rpx; font-size: calc(16rpx * var(--feige-font-scale, 1)); }
  &__goods-seller-name {
    font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  /* 闲鱼式中央发布按钮 */
  &__fab {
    position: fixed;
    left: 50%;
    transform: translateX(-50%);
    bottom: calc(40rpx + env(safe-area-inset-bottom));
    z-index: 30;
    display: inline-flex;
    align-items: center;
    gap: 10rpx;
    height: 88rpx;
    padding: 0 48rpx;
    background: var(--feige-primary-grad);
    color: #ffffff;
    border-radius: var(--feige-radius-full);
    box-shadow: 0 12rpx 28rpx rgba(79, 70, 229, 0.38);
    font-size: calc(29rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    text { color: #ffffff; }
    &:active { transform: translateX(-50%) scale(0.96); }
  }
  &__fab-icon { width: 30rpx; height: 30rpx; }
  &__input {
    flex: 1; height: 80rpx; padding: 0 28rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-md);
    font-size: calc(27rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__card {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 30rpx;
    display: flex; flex-direction: column; gap: 14rpx;
  }
  &__listing { transition: transform 120ms ease; &:active { transform: scale(0.99); } }
  &__cover { width: 100%; height: 300rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); }
  &__gallery { display: flex; gap: 12rpx; overflow-x: auto; }
  &__gallery-image { width: 300rpx; height: 300rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); flex-shrink: 0; }
  &__title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); line-height: 1.4; }
  &__price { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: #ef4444; font-variant-numeric: tabular-nums; }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__state { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; }
  &__row { display: flex; flex-wrap: wrap; gap: 14rpx;
    &--split { justify-content: space-between; align-items: center; }
  }
  &__state-chip {
    font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full); padding: 6rpx 22rpx;
    &--on { color: var(--feige-success); background: var(--feige-success-bg); }
  }
  &__option {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__actions { display: flex; flex-direction: column; gap: 16rpx; }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: var(--feige-primary-grad); color: #fff;
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600;
    box-shadow: 0 8rpx 20rpx rgba(79, 70, 229, 0.24);
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__ghost {
    height: 84rpx; line-height: 84rpx; background: var(--feige-danger-bg); color: var(--feige-danger);
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &--dm {
      background: var(--feige-primary-soft); color: var(--feige-primary);
    }
    &[disabled] { opacity: 0.45; }
  }
  &__empty {
    text-align: center; color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1)); padding: 56rpx 0;
    background: var(--feige-surface);
    border: 1rpx dashed var(--feige-border-strong); border-radius: var(--feige-radius-lg);
  }
  &__more { padding: 26rpx 0; text-align: center; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
    &--error { color: var(--feige-danger); }
  }
  &__rating { margin-top: 8rpx; padding-top: 24rpx; border-top: 1rpx solid var(--feige-border); gap: 16rpx; display: flex; flex-direction: column; }
  &__rating-form { display: flex; flex-direction: column; gap: 16rpx; }
  &__rating-input { flex: 1; min-width: 220rpx; }
  &__rating-comment { min-height: 120rpx; padding-top: 20rpx; height: auto; line-height: 1.6; }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__ok { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
}
</style>
