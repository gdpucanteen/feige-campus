<template>
  <view class="sh-center">
    <CustomNavBar :title="t('交易中心')" show-back />
    <!-- 统计卡片 -->
    <view class="sh-center__stats">
      <view class="sh-center__stat-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab('onsale')">
        <text class="sh-center__stat-num">{{ stats.onSale }}</text>
        <text class="sh-center__stat-label">{{ t('在售中') }}</text>
      </view>
      <view class="sh-center__stat-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab('sold')">
        <text class="sh-center__stat-num">{{ stats.sold }}</text>
        <text class="sh-center__stat-label">{{ t('已售出') }}</text>
      </view>
      <view class="sh-center__stat-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab('bought')">
        <text class="sh-center__stat-num">{{ stats.bought }}</text>
        <text class="sh-center__stat-label">{{ t('已购买') }}</text>
      </view>
    </view>
    <!-- 资金/订单入口 -->
    <view class="sh-center__finance">
      <view class="sh-center__finance-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goIncome">
        <view class="sh-center__finance-icon fi fi--md fi-wallet" />
        <text class="sh-center__finance-label">{{ t('收入明细') }}</text>
      </view>
      <view class="sh-center__finance-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goSpending">
        <view class="sh-center__finance-icon fi fi--md fi-chart" />
        <text class="sh-center__finance-label">{{ t('支出明细') }}</text>
      </view>
      <view class="sh-center__finance-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goOrderCenter">
        <text class="sh-center__finance-icon">🧾</text>
        <text class="sh-center__finance-label">{{ t('订单中心') }}</text>
      </view>
    </view>
    <!-- Tab 切换 — P0 升级: 在售/已卖出/我买到的/收藏/浏览历史 -->
    <view class="sh-center__tabs">
      <view v-for="tab in tabs" :key="tab.value" class="sh-center__tab-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab(tab.value)">
        <text :class="['sh-center__tab', { 'sh-center__tab--active': activeTab === tab.value }]">{{ tab.label }}</text>
        <view v-if="tab.value === 'sold' && refundPendingCount > 0" class="sh-center__tab-badge">
          {{ refundPendingCount > 99 ? '99+' : refundPendingCount }}
        </view>
      </view>
    </view>
    <!-- 列表 -->
    <scroll-view scroll-y class="sh-center__scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <!-- 首屏骨架屏 -->
      <Skeleton v-if="firstLoading" type="post-list" :count="4" />
      <template v-else>
        <view v-for="item in list" :key="item.id" class="sh-center__card">
          <view class="sh-center__card-main t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(item.id)">
            <image v-if="thumbOf(item)" class="sh-center__card-img" :src="thumbOf(item)" mode="aspectFill" />
            <view v-else class="sh-center__card-img sh-center__card-img--empty">
              <view class="fi fi--md fi-box" />
            </view>
            <view class="sh-center__card-body">
              <text class="sh-center__card-title">{{ item.orderTitle }}</text>
              <view class="sh-center__card-meta">
                <text class="sh-center__card-price">¥{{ formatPrice(item.orderCost) }}</text>
                <text class="sh-center__card-time">{{ formatRelativeTime(item.createTime, t) }}</text>
              </view>
              <view class="sh-center__card-tags">
                <text class="sh-center__badge" :class="`sh-center__badge--${badgeOf(item).tone}`">
                  {{ t(badgeOf(item).text) }}
                </text>
                <!-- PM-二手 P1: 发货状态改为后端 deliveryNo 真数据源（替代 localStorage 临时标记） -->
                <text v-if="isShipped(item)" class="sh-center__badge sh-center__badge--accent">{{ t('已发货') }}</text>
                <text v-if="item.appealReason && getSoldState(item) === 'refund_pending'"
                  class="sh-center__appeal">{{ t('退款理由') }}: {{ item.appealReason }}</text>
                <!-- 买家视角: 展示运单号 + 发货时间（我买到的 tab） -->
                <text v-if="activeTab === 'bought' && isShipped(item)" class="sh-center__delivery-line">
                  {{ t('运单号') }}: {{ item.deliveryNo }}<text v-if="item.deliveredTime"> · {{ t('发货') }} {{ formatShortTime(item.deliveredTime) }}</text>
                </text>
              </view>
            </view>
          </view>
          <!-- 快捷操作组（P0-4 卖家履约操作台） -->
          <view v-if="cardActions(item).length" class="sh-center__card-actions">
            <button v-for="act in cardActions(item)" :key="act" size="mini"
              :class="['sh-center__act', `sh-center__act--${actionStyleOf(act)}`]"
              @tap.stop="runAction(item, act)">
              {{ t(ACTION_LABEL[act]) }}
            </button>
          </view>
        </view>
        <EmptyState v-if="list.length === 0 && !loading" :type="emptyOf(activeTab).type"
          :text="t(emptyOf(activeTab).text)" :hint="t(emptyOf(activeTab).hint)"
          :action-text="t(emptyOf(activeTab).actionText)" @action="goEmptyAction" />
      </template>
      <view v-if="loading && !firstLoading" class="sh-center__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
      <view v-if="!hasMore && list.length > 0" class="sh-center__no-more">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </scroll-view>

    <!-- 通用输入弹窗（BUG-13 模式: showModal editable 部分微信版本不兼容） -->
    <view v-if="dialog.visible" class="sh-dialog t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeDialog">
      <view class="sh-dialog__content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sh-dialog__title">{{ dialog.title }}</view>
        <view v-if="dialog.hint" class="sh-dialog__hint">{{ dialog.hint }}</view>
        <textarea v-if="dialog.mode === 'textarea'" v-model="dialog.value" class="sh-dialog__textarea"
          :placeholder="dialog.placeholder" maxlength="200" :auto-height="true" />
        <input v-else v-model="dialog.value" class="sh-dialog__input" :type="dialog.mode"
          :placeholder="dialog.placeholder" maxlength="64" />
        <view class="sh-dialog__actions">
          <button class="sh-dialog__btn sh-dialog__btn--cancel" @tap="closeDialog">{{ t('取消') }}</button>
          <button class="sh-dialog__btn sh-dialog__btn--confirm" @tap="confirmDialog">{{ t('提交') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0 升级第二部分: 我的二手中心重构
 * - 五 Tab 管理: 在售 / 已卖出 / 我买到的 / 收藏 / 浏览历史（favorites/history 后端已备）
 * - 卖家履约操作台（P0-4）: 擦亮/降价/下架/标记已发货(运单号真表单，PUT /{id}/delivery)/同意退款/拒绝退款(理由必填)/评价买家/一键转卖
 * - 退款待处理角标提醒 + 仲裁中(escrowState=4)进度标识（P0-9 衔接）
 * - 订单卡片升级: 首图缩略(parseOrderImgs)/状态色/相对时间/空态/骨架屏
 * - 全部操作确认框 + 结果反馈 + 本地乐观更新；样式全量 theme token
 */
import { ref, reactive, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import { secondhandApi, ApiError } from '@/services/api'
import { secondhandOpsApi } from '@/services/api/secondhand'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { firstOrderImg, formatPrice, formatRelativeTime } from './shared'
import {
  BUYER_STATE_TEXT,
  BUYER_STATE_TONE,
  SELLER_SOLD_STATE_TEXT,
  SELLER_SOLD_STATE_TONE,
  itemStateBadge,
  type StateTone,
  type BuyerOrderState,
  type SellerAction,
  type SellerSoldState,
  deriveBuyerState,
  deriveSellerSoldState,
  sellerItemActions,
  parseDeliveryNo,
  parseLowerPrice,
  nowLocalDateTimeStr,
} from './order-console.utils'

const { t } = useI18n()

type TabKey = 'onsale' | 'sold' | 'bought' | 'favorites' | 'history'
type CenterAction = SellerAction | 'unfavorite'

const activeTab = ref<TabKey>('onsale')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const firstLoading = ref(true)
const stats = reactive({ onSale: 0, sold: 0, bought: 0 })
/** 已成交订单是否已评价（卖家侧 GET /{id}/reviewed，按需懒加载） */
const reviewedMap = reactive<Record<string, boolean>>({})

const tabs = [
  { label: t('在售'), value: 'onsale' as const },
  { label: t('已卖出'), value: 'sold' as const },
  { label: t('我买到的'), value: 'bought' as const },
  { label: t('收藏'), value: 'favorites' as const },
  { label: t('浏览历史'), value: 'history' as const },
]

const ACTION_LABEL: Record<CenterAction, string> = {
  bump: '擦亮',
  lowerPrice: '降价',
  offShelf: '下架',
  ship: '标记已发货',
  approveRefund: '同意退款',
  rejectRefund: '拒绝退款',
  reviewBuyer: '评价买家',
  resell: '一键转卖',
  unfavorite: '取消收藏',
}

const ACTION_STYLE: Record<CenterAction, 'primary' | 'outline' | 'danger'> = {
  bump: 'outline',
  lowerPrice: 'outline',
  offShelf: 'danger',
  ship: 'primary',
  approveRefund: 'primary',
  rejectRefund: 'danger',
  reviewBuyer: 'primary',
  resell: 'outline',
  unfavorite: 'danger',
}

const EMPTY_CONFIG: Record<TabKey, { type: 'default' | 'post' | 'collect' | 'search'; text: string; hint: string; actionText: string }> = {
  onsale: { type: 'post', text: '暂无在售商品', hint: '把闲置挂上来，校园内更快成交', actionText: '去发布' },
  sold: { type: 'default', text: '暂无已售出商品', hint: '卖出后可在这里管理退款与评价', actionText: '去发布' },
  bought: { type: 'default', text: '暂无购买记录', hint: '逛逛校园好物', actionText: '去逛逛' },
  favorites: { type: 'collect', text: '暂无收藏', hint: '收藏喜欢的商品，降价不错过', actionText: '去逛逛' },
  history: { type: 'search', text: '暂无浏览记录', hint: '看过的商品会出现在这里', actionText: '去逛逛' },
}

useLoad(() => {
  loadData(1)
  loadStats()
})

const refundPendingCount = computed(() =>
  activeTab.value === 'sold' ? list.value.filter(o => o.escrowState === 3).length : 0)

const emptyOf = (tab: TabKey) => EMPTY_CONFIG[tab]

const switchTab = (tab: TabKey) => {
  if (activeTab.value === tab) return
  activeTab.value = tab
  list.value = []
  firstLoading.value = true
  loadData(1)
}

/** 各 tab 数据源（P0-6: 参数名 size/status 对齐后端） */
const fetchTab = (tab: TabKey, p: number) => {
  const params = { page: p, size: 10 }
  switch (tab) {
    case 'onsale': return secondhandApi.my({ ...params, status: 0 })
    case 'sold': return secondhandApi.my({ ...params, status: 2 })
    case 'bought': return secondhandApi.purchased({ ...params })
    case 'favorites': return secondhandOpsApi.favorites(params)
    case 'history': return secondhandOpsApi.viewHistory(params)
  }
}

const loadData = async (p: number) => {
  if (loading.value) return
  loading.value = true
  const requestTab = activeTab.value
  try {
    const res = await fetchTab(requestTab, p)
    if (requestTab !== activeTab.value) return
    const items = res.list || []
    list.value = p === 1 ? items : [...list.value, ...items]
    hasMore.value = res.hasMore
    page.value = p
    if (requestTab === 'sold') void loadReviewedFlags(items)
  } catch {
    if (requestTab === activeTab.value) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    if (requestTab === activeTab.value) {
      loading.value = false
      firstLoading.value = false
    }
  }
}

/** 卖家侧已成交订单懒加载评价状态（控制请求量：仅当前页未知的 escrowState=1 订单） */
const loadReviewedFlags = async (items: SecondhandOrderResult[]) => {
  const targets = items.filter(o => o.escrowState === 1 && o.id && reviewedMap[o.id] === undefined)
  await Promise.allSettled(targets.map(async (o) => {
    const reviewed = await secondhandApi.hasReviewed(o.id)
    reviewedMap[o.id] = reviewed
  }))
}

const onRefresh = async () => {
  refreshing.value = true
  await Promise.all([loadData(1), loadStats()])
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

/** 并行加载统计数字 */
const loadStats = async () => {
  try {
    const [onSaleRes, soldRes, boughtRes] = await Promise.all([
      secondhandApi.my({ page: 1, size: 1, status: 0 }),
      secondhandApi.my({ page: 1, size: 1, status: 2 }),
      secondhandApi.purchased({ page: 1, size: 1 }),
    ])
    stats.onSale = onSaleRes.total || 0
    stats.sold = soldRes.total || 0
    stats.bought = boughtRes.total || 0
  } catch {
    // 静默失败，不影响页面使用
  }
}

// ============ 卡片展示 ============

const thumbOf = (item: SecondhandOrderResult): string => firstOrderImg(item.orderImg)

const getSoldState = (item: SecondhandOrderResult): SellerSoldState => deriveSellerSoldState(item.escrowState)

const badgeOf = (item: SecondhandOrderResult): { text: string; tone: StateTone } => {
  switch (activeTab.value) {
    case 'onsale': return { text: '在售', tone: 'success' }
    case 'sold': {
      const state = getSoldState(item)
      return { text: SELLER_SOLD_STATE_TEXT[state], tone: SELLER_SOLD_STATE_TONE[state] }
    }
    case 'bought': {
      const state: BuyerOrderState = deriveBuyerState(item)
      return { text: BUYER_STATE_TEXT[state], tone: BUYER_STATE_TONE[state] }
    }
    default: return itemStateBadge(item.orderState)
  }
}

/** PM-二手 P1: 发货状态以后端 deliveryNo 为真数据源（V36 补列后 /my、/purchased 均透出） */
const isShipped = (item: SecondhandOrderResult): boolean =>
  !!item.deliveryNo

/** 发货时间短格式（yyyy-MM-dd HH:mm，兼容后端 ISO "T" 分隔） */
const formatShortTime = (time?: string | null): string =>
  time ? String(time).replace('T', ' ').substring(0, 16) : ''

const cardActions = (item: SecondhandOrderResult): CenterAction[] => {
  switch (activeTab.value) {
    case 'onsale': return sellerItemActions(item, false)
    case 'sold': return sellerItemActions(item, reviewedMap[item.id] === true)
    case 'favorites': return item.orderState === 0 ? ['unfavorite'] : []
    default: return []
  }
}

const actionStyleOf = (act: CenterAction) => ACTION_STYLE[act]

// ============ 操作实现（确认框 + 结果反馈 + 本地乐观更新） ============

const errText = (e: unknown, fallback: string): string => {
  if (e instanceof ApiError && e.message) return e.message
  return t(fallback)
}

const findItem = (id: string): SecondhandOrderResult | undefined => list.value.find(o => o.id === id)

const removeFromList = (id: string) => {
  list.value = list.value.filter(o => o.id !== id)
}

const doBump = (item: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('擦亮商品'),
    content: t('擦亮后商品将提升曝光排名，每 24 小时可操作一次。'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        const ok = await secondhandApi.bump(item.id)
        Taro.showToast({ title: ok ? t('擦亮成功，曝光已提升') : t('24 小时内已擦亮过，明天再来吧'), icon: ok ? 'success' : 'none' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

const doLowerPrice = (item: SecondhandOrderResult) => {
  openDialog({
    title: t('降价促销'),
    hint: `${t('当前价')} ¥${formatPrice(item.orderCost)}，${t('新价格需低于当前价')}`,
    placeholder: t('输入新价格'),
    mode: 'digit',
    required: true,
    onSubmit: async (value) => {
      const price = parseLowerPrice(value, item.orderCost)
      if (price === null) {
        Taro.showToast({ title: t('请输入低于当前价的金额'), icon: 'none' })
        return
      }
      try {
        await secondhandOpsApi.updatePrice(item.id, Number(price))
        item.orderCost = Number(price) // 乐观更新
        Taro.showToast({ title: t('降价成功'), icon: 'success' })
      } catch (e) {
        // errText 优先透出后端 message（如"新价格需低于当前价"）；兜底仅覆盖网络异常
        Taro.showToast({ title: errText(e, '降价失败'), icon: 'none', duration: 2500 })
      }
    },
  })
}

const doOffShelf = (item: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('下架商品'),
    content: t('下架后买家将无法看到该商品，确定下架？'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await secondhandApi.updateStatus(item.id, 3)
        removeFromList(item.id) // 乐观移出在售列表
        if (stats.onSale > 0) stats.onSale -= 1
        Taro.showToast({ title: t('已下架'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

/** PM-二手 P1: 标记已发货 — 真表单填写运单号（单号必填，≤64字符），落库后买家可见 */
const doShip = (item: SecondhandOrderResult) => {
  openDialog({
    title: t('标记已发货'),
    hint: t('填写快递运单号，买家可在订单中查看；担保流程不受影响'),
    placeholder: t('请输入运单号（必填）'),
    mode: 'text',
    required: true,
    onSubmit: async (value) => {
      const deliveryNo = parseDeliveryNo(value)
      if (deliveryNo === null) {
        Taro.showToast({ title: t('运单号不能为空且不超过64字符'), icon: 'none' })
        return
      }
      try {
        await secondhandOpsApi.markDelivered(item.id, deliveryNo)
        item.deliveryNo = deliveryNo // 乐观更新: 卡片角标即时显示"已发货"
        // V5-R2-F15: 乐观时间戳用本地时间（原 UTC ISO 会让刚发货的卡片时间早 8 小时）
        item.deliveredTime = item.deliveredTime || nowLocalDateTimeStr()
        Taro.showToast({ title: t('已标记发货'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '标记发货失败'), icon: 'none', duration: 2500 })
      }
    },
  })
}

const doApproveRefund = (item: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('同意退款'),
    content: t(`同意后托管货款 ¥${formatPrice(item.orderCost)} 将原路退回买家，退款不可撤回。`),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await secondhandApi.approveRefund(item.id)
        item.escrowState = 2 // 乐观更新: 退款申请中 → 已退款
        Taro.showToast({ title: t('已同意退款，货款原路退回'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

const doRejectRefund = (item: SecondhandOrderResult) => {
  openDialog({
    title: t('拒绝退款'),
    hint: t('拒绝后订单恢复担保中，买家可申请客服介入'),
    placeholder: t('请填写拒绝理由（必填）'),
    mode: 'textarea',
    required: true,
    onSubmit: async (reason) => {
      try {
        await secondhandApi.rejectRefund(item.id, reason)
        item.escrowState = 0 // 乐观更新: 退款申请中 → 恢复托管
        Taro.showToast({ title: t('已拒绝退款'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

const doReviewBuyer = (item: SecondhandOrderResult) => {
  Taro.showActionSheet({
    itemList: ['⭐⭐⭐⭐⭐', '⭐⭐⭐⭐', '⭐⭐⭐', '⭐⭐', '⭐'],
    success: (res) => {
      const rating = 5 - res.tapIndex
      openDialog({
        title: t('评价买家'),
        placeholder: t('写点什么吧（选填）'),
        mode: 'textarea',
        required: false,
        onSubmit: async (comment) => {
          try {
            await secondhandApi.submitReview(item.id, 'seller', rating, comment)
            reviewedMap[item.id] = true
            Taro.showToast({ title: t('评价成功'), icon: 'success' })
          } catch (e) {
            Taro.showToast({ title: errText(e, '评价失败'), icon: 'none' })
          }
        },
      })
    },
  })
}

const doResell = async (itemId: string) => {
  try {
    const data = await secondhandApi.resell(itemId)
    const params = encodeURIComponent(JSON.stringify(data))
    Taro.navigateTo({ url: `/package_trade/pages/secondhand/publish?resellData=${params}` })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const doUnfavorite = (item: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('取消收藏'),
    content: t('确定取消收藏该商品？'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await secondhandApi.toggleFavorite(item.id)
        removeFromList(item.id) // 乐观移除
        Taro.showToast({ title: t('已取消收藏'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

const runAction = (item: SecondhandOrderResult, act: CenterAction) => {
  const target = findItem(item.id) || item
  switch (act) {
    case 'bump': doBump(target); break
    case 'lowerPrice': doLowerPrice(target); break
    case 'offShelf': doOffShelf(target); break
    case 'ship': doShip(target); break
    case 'approveRefund': doApproveRefund(target); break
    case 'rejectRefund': doRejectRefund(target); break
    case 'reviewBuyer': doReviewBuyer(target); break
    case 'resell': void doResell(target.id); break
    case 'unfavorite': doUnfavorite(target); break
  }
}

// ============ 通用输入弹窗（BUG-13 模式） ============

const dialog = reactive({
  visible: false,
  title: '',
  hint: '',
  placeholder: '',
  value: '',
  required: false,
  mode: 'textarea' as 'textarea' | 'text' | 'digit' | 'number' | 'safe-password' | 'nickname',
  onSubmit: null as null | ((value: string) => void),
})

interface DialogOptions {
  title: string
  placeholder: string
  hint?: string
  mode?: 'textarea' | 'text' | 'digit' | 'number' | 'safe-password' | 'nickname'
  required?: boolean
  onSubmit: (value: string) => void
}

const openDialog = (options: DialogOptions) => {
  dialog.title = options.title
  dialog.hint = options.hint || ''
  dialog.placeholder = options.placeholder
  dialog.mode = options.mode || 'textarea'
  dialog.required = options.required || false
  dialog.value = ''
  dialog.onSubmit = options.onSubmit
  dialog.visible = true
}

const closeDialog = () => { dialog.visible = false }

const confirmDialog = () => {
  const value = dialog.value.trim()
  if (dialog.required && !value) {
    Taro.showToast({ title: dialog.placeholder, icon: 'none' })
    return
  }
  const onSubmit = dialog.onSubmit
  dialog.visible = false
  onSubmit?.(value)
}

// ============ 导航 ============

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
const goIncome = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/finance-detail?type=income' })
const goSpending = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/finance-detail?type=spending' })
const goOrderCenter = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/my-orders' })
const goPublish = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/publish' })
const goIndex = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/index' })

const goEmptyAction = () => {
  if (activeTab.value === 'onsale' || activeTab.value === 'sold') goPublish()
  else goIndex()
}
</script>

<style lang="scss">
.sh-center {
  min-height: 100vh; background: var(--bg-primary);
  display: flex; flex-direction: column;

  &__stats { display: flex; background: linear-gradient(135deg, var(--accent), var(--accent-light)); padding: var(--space-md) 0; }
  &__stat-item { flex: 1; display: flex; flex-direction: column; align-items: center; }
  &__stat-num { font-size: var(--fs-40); font-weight: 700; color: var(--accent-contrast); }
  &__stat-label { font-size: var(--fs-24); color: rgba(255, 255, 255, 0.8); margin-top: 4rpx; }

  &__finance { display: flex; background: var(--bg-card); padding: var(--space-sm) 0; margin-bottom: var(--space-xs); }
  &__finance-item { flex: 1; display: flex; flex-direction: column; align-items: center; gap: var(--space-xs); }
  &__finance-icon { font-size: var(--fs-40); }
  &__finance-label { font-size: var(--fs-24); color: var(--text-secondary); }

  &__tabs { display: flex; background: var(--bg-card); border-bottom: 1rpx solid var(--bg-primary); }
  &__tab-item { flex: 1; position: relative; display: flex; justify-content: center; }
  &__tab { text-align: center; padding: var(--space-sm) 0; font-size: var(--fs-26); color: var(--text-tertiary); position: relative; }
  &__tab--active { color: var(--accent); font-weight: 600;
    &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: var(--accent); border-radius: var(--radius-xs); }
  }
  &__tab-badge { position: absolute; top: 4rpx; right: 4rpx; min-width: 32rpx; height: 32rpx; line-height: 32rpx; padding: 0 8rpx; box-sizing: border-box; text-align: center; font-size: var(--fs-20); color: #fff; background: var(--danger); border-radius: var(--radius-full); }

  &__scroll { flex: 1; height: calc(100vh - 460rpx); }

  &__card { background: var(--bg-card); margin: var(--space-xs) var(--space-sm); border-radius: var(--radius-lg); padding: var(--space-sm); }
  &__card-main { display: flex; gap: var(--space-sm); }
  &__card-img { width: 180rpx; height: 180rpx; border-radius: var(--radius-md); flex-shrink: 0; background: var(--bg-primary);
    &--empty { display: flex; align-items: center; justify-content: center; font-size: var(--fs-56); }
  }
  &__card-body { flex: 1; min-width: 0; display: flex; flex-direction: column; justify-content: space-between; gap: var(--space-xs); }
  &__card-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
  &__card-meta { display: flex; justify-content: space-between; align-items: baseline; }
  &__card-price { font-size: var(--fs-32); color: var(--price); font-weight: 700; }
  &__card-time { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__card-tags { display: flex; flex-wrap: wrap; align-items: center; gap: var(--space-xs); }
  &__appeal { flex-basis: 100%; font-size: var(--fs-22); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__delivery-line { flex-basis: 100%; font-size: var(--fs-22); color: var(--text-secondary); word-break: break-all; }

  &__badge { font-size: var(--fs-22); padding: 4rpx 12rpx; border-radius: var(--radius-sm); align-self: flex-start;
    &--success { color: var(--success); background: var(--success-bg); }
    &--warning { color: var(--warning); background: var(--warning-bg); }
    &--danger { color: var(--danger); background: var(--danger-bg); }
    &--accent { color: var(--accent); background: var(--accent-bg); }
    &--muted { color: var(--text-tertiary); background: var(--bg-primary); }
  }

  &__card-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: var(--space-xs); margin-top: var(--space-sm); padding-top: var(--space-sm); border-top: 1rpx solid var(--bg-primary); }
  &__act { font-size: var(--fs-24); height: 56rpx; line-height: 54rpx; padding: 0 var(--space-md); margin: 0; border-radius: var(--radius-full); border: none;
    &--primary { background: var(--accent); color: var(--accent-contrast); }
    &--outline { background: transparent; color: var(--accent); border: 1rpx solid var(--accent); }
    &--danger { background: transparent; color: var(--danger); border: 1rpx solid var(--danger); }
  }

  &__empty { padding: var(--space-xl) 0; }
  &__loading { text-align: center; padding: var(--space-sm); font-size: var(--fs-24); color: var(--text-tertiary); }
  &__no-more { text-align: center; padding: var(--space-sm); font-size: var(--fs-24); color: var(--text-tertiary); }
}

/* 通用输入弹窗 */
.sh-dialog {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0;
  background: rgba(0, 0, 0, 0.5); z-index: 999;
  display: flex; align-items: center; justify-content: center;

  &__content { width: 80%; background: var(--bg-card); border-radius: var(--radius-xl); padding: var(--space-md); }
  &__title { font-size: var(--fs-32); font-weight: 600; text-align: center; margin-bottom: var(--space-sm); color: var(--text-primary); }
  &__hint { font-size: var(--fs-24); color: var(--text-tertiary); text-align: center; margin-bottom: var(--space-sm); }
  &__textarea { width: 100%; min-height: 160rpx; background: var(--bg-primary); border-radius: var(--radius-md); padding: var(--space-sm); font-size: var(--fs-28); color: var(--text-primary); box-sizing: border-box; }
  &__input { width: 100%; height: 80rpx; background: var(--bg-primary); border-radius: var(--radius-md); padding: 0 var(--space-sm); font-size: var(--fs-28); color: var(--text-primary); box-sizing: border-box; }
  &__actions { display: flex; gap: var(--space-sm); margin-top: var(--space-sm); }
  &__btn { flex: 1; height: 72rpx; line-height: 72rpx; border-radius: var(--radius-full); font-size: var(--fs-28); border: none; padding: 0;
    &--cancel { background: var(--bg-primary); color: var(--text-secondary); }
    &--confirm { background: var(--accent); color: var(--accent-contrast); }
  }
}
</style>
