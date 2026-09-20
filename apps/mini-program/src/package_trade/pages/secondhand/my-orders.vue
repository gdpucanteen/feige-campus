<template>
  <view class="sh-orders">
    <CustomNavBar :title="t('我的订单')" show-back />
    <!-- Tab 切换: 全部/待付款/待收货/已完成/退款售后 -->
    <view class="sh-orders__tabs">
      <text v-for="tab in tabs" :key="tab.value"
        :class="['sh-orders__tab', { 'sh-orders__tab--active': activeTab === tab.value }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchTab(tab.value)">{{ tab.label }}</text>
    </view>
    <!-- 订单列表 -->
    <scroll-view scroll-y class="sh-orders__scroll" refresher-enabled
      :refresher-triggered="refreshing" @scrolltolower="loadMore" @refresherrefresh="onRefresh">
      <!-- 首屏骨架屏 -->
      <Skeleton v-if="firstLoading" type="post-list" :count="4" />
      <template v-else>
        <view v-for="order in list" :key="order.id" class="sh-orders__card">
          <view class="sh-orders__card-header">
            <text class="sh-orders__order-num">{{ t('订单号') }}: {{ order.orderPayNumber || order.id }}</text>
            <text class="sh-orders__state" :class="`sh-orders__state--${stateOf(order).tone}`">
              {{ t(stateOf(order).text) }}
            </text>
          </view>
          <view class="sh-orders__card-body t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(order.id)">
            <image v-if="thumbOf(order)" class="sh-orders__thumb" :src="thumbOf(order)" mode="aspectFill" />
            <view v-else class="sh-orders__thumb sh-orders__thumb--empty"><view class="fi fi--md fi-box" /></view>
            <view class="sh-orders__card-info">
              <text class="sh-orders__card-title">{{ order.orderTitle }}</text>
              <text class="sh-orders__card-price">¥{{ formatPrice(order.orderCost) }}</text>
            </view>
          </view>
          <!-- PM-二手 P1 收尾: 卖家已填运单号 → 买家卡片展示运单号 + 发货时间 -->
          <view v-if="order.deliveryNo" class="sh-orders__delivery">
            <view class="fi fi--md fi-bolt" />
            <text class="sh-orders__delivery-text">{{ t('运单号') }}: {{ order.deliveryNo }}<template v-if="order.deliveredTime"> · {{ t('发货') }} {{ formatTime(order.deliveredTime) }}</template></text>
          </view>
          <!-- P0-7 担保流程时间线: 进度条 + 提示文案 -->
          <view v-if="timelineOf(order).text" class="sh-orders__timeline" :class="`sh-orders__timeline--${timelineOf(order).tone}`">
            <view v-if="timelineOf(order).stepIndex !== null" class="sh-orders__steps">
              <view v-for="(label, i) in STEP_LABELS" :key="label"
                :class="['sh-orders__step', { 'sh-orders__step--on': (timelineOf(order).stepIndex ?? 0) >= i }]" />
            </view>
            <text class="sh-orders__timeline-text">{{ timelineOf(order).text }}</text>
          </view>
          <view class="sh-orders__card-footer">
            <text class="sh-orders__card-time">{{ formatTime(order.createTime) }}</text>
            <view class="sh-orders__card-actions">
              <button v-for="act in actionsOf(order)" :key="act" size="mini"
                :class="['sh-orders__act', `sh-orders__act--${ACTION_STYLE[act]}`]"
                @tap.stop="runAction(order, act)">
                {{ t(ACTION_LABEL[act]) }}
              </button>
            </view>
          </view>
        </view>
        <EmptyState v-if="list.length === 0 && !loading" :type="emptyOf(activeTab).type"
          :text="t(emptyOf(activeTab).text)" :hint="t(emptyOf(activeTab).hint)"
          :action-text="t(emptyOf(activeTab).actionText)" @action="goIndex" />
      </template>
      <view v-if="loading && !firstLoading" class="sh-orders__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
      <view v-if="!hasMore && list.length > 0" class="sh-orders__no-more">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </scroll-view>

    <!-- 通用输入弹窗（BUG-13 模式） -->
    <view v-if="dialog.visible" class="sh-dialog t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeDialog">
      <view class="sh-dialog__content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sh-dialog__title">{{ dialog.title }}</view>
        <view v-if="dialog.hint" class="sh-dialog__hint">{{ dialog.hint }}</view>
        <textarea v-if="dialog.mode === 'textarea'" v-model="dialog.value" class="sh-dialog__textarea"
          :placeholder="dialog.placeholder" maxlength="200" :auto-height="true" />
        <input v-else v-model="dialog.value" class="sh-dialog__input" :type="dialog.mode"
          :placeholder="dialog.placeholder" maxlength="32" />
        <!-- P0-8: 退款凭证上传（后端 RefundRequestDTO.evidenceUrls ≤6 张） -->
        <view v-if="dialog.showEvidence" class="sh-dialog__evidence">
          <view class="sh-dialog__evidence-title">{{ t('凭证图片') }}（{{ t('选填，最多') }} {{ MAX_REFUND_EVIDENCE }} {{ t('张') }}）</view>
          <view class="sh-dialog__evidence-grid">
            <view v-for="(url, i) in evidence" :key="url" class="sh-dialog__evidence-item">
              <image class="sh-dialog__evidence-img" :src="url" mode="aspectFill" @tap="previewEvidence(i)" />
              <view class="sh-dialog__evidence-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="removeEvidence(i)">×</view>
            </view>
            <view v-if="evidenceUploading" class="sh-dialog__evidence-item sh-dialog__evidence-item--uploading">
              <text>{{ t('上传中') }}...</text>
            </view>
            <view v-else-if="evidence.length < MAX_REFUND_EVIDENCE" class="sh-dialog__evidence-item sh-dialog__evidence-item--add t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="addEvidence">＋</view>
          </view>
        </view>
        <view class="sh-dialog__actions">
          <button class="sh-dialog__btn sh-dialog__btn--cancel" @tap="closeDialog">{{ t('取消') }}</button>
          <button class="sh-dialog__btn sh-dialog__btn--confirm" :disabled="dialog.submitting" @tap="confirmDialog">
            {{ dialog.submitting ? t('提交中...') : t('提交') }}
          </button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0 升级第二部分: 买家订单中心重构
 * - 状态机对齐后端 CAS（orderState + escrowState 0-4），新增退款售后 tab
 * - 确认收货确认框 + 乐观更新；评价入口（hasReviewed 懒加载去重）
 * - 退款进度可视化（P0-7）: escrowState → 担保中/退款待处理/仲裁中/已退款 + 倒计时文案 + 进度条
 * - 凭证上传（P0-8）: RefundRequestDTO.evidenceUrls ≤6 张 OSS 图
 * - 申请客服介入入口（P0-9）: escrowState=3 → 4
 * - 订单卡片: parseOrderImgs 首图/状态色/空态/骨架屏；样式全量 theme token
 * - PM-二手 P1 收尾: 已填运单号的订单卡片展示运单号 + 发货时间（后端 deliveryNo/deliveredTime）
 */
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import { secondhandApi, ossApi, addressApi, ApiError } from '@/services/api'
import { useAnalytics } from '@/composables/useAnalytics'
import { secondhandOpsApi } from '@/services/api/secondhand'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { firstOrderImg, formatPrice } from './shared'
import {
  BUYER_STATE_TEXT,
  BUYER_STATE_TONE,
  MAX_REFUND_EVIDENCE,
  type BuyerAction,
  type StateTone,
  buyerOrderActions,
  deriveBuyerState,
  orderTimeline,
} from './order-console.utils'

const { t } = useI18n()
// 漏斗埋点: 闪送链路（errand_created）
const { trackInteraction } = useAnalytics()

type TabKey = 'all' | 'unpaid' | 'receiving' | 'done' | 'refund'

const activeTab = ref<TabKey>('all')
const list = ref<SecondhandOrderResult[]>([])
const page = ref(1)
const hasMore = ref(true)
const loading = ref(false)
const refreshing = ref(false)
const firstLoading = ref(true)
/** 已完成订单是否已评价（买家侧 GET /{id}/reviewed，按需懒加载） */
const reviewedMap = reactive<Record<string, boolean>>({})

const tabs = [
  { label: t('全部'), value: 'all' as const },
  { label: t('待付款'), value: 'unpaid' as const },
  { label: t('待收货'), value: 'receiving' as const },
  { label: t('已完成'), value: 'done' as const },
  { label: t('退款/售后'), value: 'refund' as const },
]

/** 担保正常路径进度条分段（下单 → 担保中 → 已收货 → 放款） */
const STEP_LABELS = ['下单', '担保中', '已收货', '放款'] as const

const ACTION_LABEL: Record<BuyerAction, string> = {
  pay: '去支付',
  confirm: '确认收货',
  refund: '申请退款',
  arbitrate: '申请客服介入',
  review: '评价',
  errand: '校园闪送',
}

const ACTION_STYLE: Record<BuyerAction, 'primary' | 'outline'> = {
  pay: 'primary',
  confirm: 'primary',
  refund: 'outline',
  arbitrate: 'outline',
  review: 'outline',
  errand: 'primary',
}

const EMPTY_CONFIG: Record<TabKey, { type: 'default' | 'search'; text: string; hint: string; actionText: string }> = {
  all: { type: 'default', text: '暂无订单', hint: '看中的好物就大胆下单，平台担保交易', actionText: '去逛逛' },
  unpaid: { type: 'default', text: '暂无待付款订单', hint: '下单后请在 30 分钟内完成支付', actionText: '去逛逛' },
  receiving: { type: 'default', text: '暂无待收货订单', hint: '确认收货后货款才会打给卖家', actionText: '去逛逛' },
  done: { type: 'default', text: '暂无已完成订单', hint: '交易完成后别忘了评价', actionText: '去逛逛' },
  refund: { type: 'default', text: '暂无退款/售后订单', hint: '担保交易，退款有保障', actionText: '去逛逛' },
}

useLoad(() => loadData(1))

const emptyOf = (tab: TabKey) => EMPTY_CONFIG[tab]

const switchTab = (tab: TabKey) => {
  if (activeTab.value === tab) return
  activeTab.value = tab
  list.value = []
  firstLoading.value = true
  loadData(1)
}

const stateOf = (order: SecondhandOrderResult): { text: string; tone: StateTone } => {
  const state = deriveBuyerState(order)
  return { text: BUYER_STATE_TEXT[state], tone: BUYER_STATE_TONE[state] }
}

const timelineOf = (order: SecondhandOrderResult) => orderTimeline(order)

const actionsOf = (order: SecondhandOrderResult): BuyerAction[] => {
  const actions = buyerOrderActions(deriveBuyerState(order), reviewedMap[order.id] === true)
  // P2: 担保中待发货（无运单号）→ 提供校园闪送入口
  if (deriveBuyerState(order) === 'receiving' && !order.deliveryNo) {
    actions.unshift('errand')
  }
  return actions
}

const thumbOf = (order: SecondhandOrderResult): string => firstOrderImg(order.orderImg)

// ============ 数据加载 ============

const fetchTab = (tab: TabKey, p: number) => {
  const params = { page: p, size: 10 }
  // V3-R2-4修复: 状态过滤全部下沉服务端（status=orderState，escrowState=担保状态，逗号分隔），
  // 移除客户端 escrowState 二次过滤 — 原实现首页 10 条全不符时展示空态且滚动不触发续拉，匹配订单不可达
  const statusMap: Record<TabKey, number | undefined> = {
    all: undefined,
    unpaid: 1, // orderState=1 待支付
    receiving: 2, // orderState=2 已支付
    done: 2,
    refund: 2,
  }
  const escrowMap: Record<TabKey, string | undefined> = {
    all: undefined,
    unpaid: undefined, // 待支付订单 escrowState 为空，不过滤
    receiving: '0',    // 担保中（待收货）
    done: '1',         // 已放款（已完成）
    refund: '2,3,4',   // 已退款/退款申请中/仲裁中
  }
  return secondhandApi.purchased({ ...params, status: statusMap[tab], escrowState: escrowMap[tab] })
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
    void loadReviewedFlags(items)
  } catch {
    if (requestTab === activeTab.value) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    if (requestTab === activeTab.value) {
      loading.value = false
      firstLoading.value = false
    }
  }
}

/** 已完成订单懒加载评价状态（仅当前页未知订单，控制请求量） */
const loadReviewedFlags = async (items: SecondhandOrderResult[]) => {
  const targets = items.filter(o => o.escrowState === 1 && o.id && reviewedMap[o.id] === undefined)
  await Promise.allSettled(targets.map(async (o) => {
    const reviewed = await secondhandApi.hasReviewed(o.id)
    reviewedMap[o.id] = reviewed
  }))
}

const onRefresh = async () => {
  refreshing.value = true
  await loadData(1)
  refreshing.value = false
}

const loadMore = () => { if (hasMore.value && !loading.value) loadData(page.value + 1) }

const formatTime = (time: string | undefined): string => {
  if (!time) return ''
  return time.replace('T', ' ').substring(0, 16)
}

// ============ 操作实现（确认框 + 结果反馈 + 本地乐观更新） ============

const errText = (e: unknown, fallback: string): string => {
  if (e instanceof ApiError && e.message) return e.message
  return t(fallback)
}

const findOrder = (id: string): SecondhandOrderResult | undefined => list.value.find(o => o.id === id)

const doPay = (order: SecondhandOrderResult) => {
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/payment?itemId=${order.id}` })
}

const doConfirm = (order: SecondhandOrderResult) => {
  Taro.showModal({
    title: t('确认收货'),
    content: t('确认已收到商品？确认后托管货款将打给卖家。'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await secondhandApi.confirm(order.id)
        order.escrowState = 1 // 乐观更新: 担保中 → 已放款
        Taro.showToast({ title: t('已确认收货'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

const doRefund = (order: SecondhandOrderResult) => {
  openDialog({
    title: t('申请退款'),
    hint: t('提交后卖家 3 天内不处理将自动退款'),
    placeholder: t('请输入退款原因（必填）'),
    mode: 'textarea',
    required: true,
    showEvidence: true,
    onSubmit: async (reason) => {
      await submitRefund(order, reason)
    },
  })
}

const submitRefund = async (order: SecondhandOrderResult, reason: string) => {
  try {
    await secondhandOpsApi.requestRefund(order.id, reason, evidence.value)
    order.escrowState = 3 // 乐观更新: 担保中 → 退款申请中
    Taro.showToast({ title: t('退款申请已提交'), icon: 'success' })
  } catch (e) {
    Taro.showToast({ title: errText(e, '提交失败'), icon: 'none' })
  }
}

const doArbitrate = (order: SecondhandOrderResult) => {
  openDialog({
    title: t('申请客服介入'),
    hint: t('平台将依据双方凭证仲裁定责，期间暂停自动退款'),
    placeholder: t('请描述纠纷情况（必填）'),
    mode: 'textarea',
    required: true,
    onSubmit: async (reason) => {
      try {
        await secondhandOpsApi.arbitrate(order.id, reason)
        order.escrowState = 4 // 乐观更新: 退款申请中 → 仲裁中
        Taro.showToast({ title: t('已提交客服介入申请'), icon: 'success' })
      } catch (e) {
        Taro.showToast({ title: errText(e, '提交失败'), icon: 'none' })
      }
    },
  })
}

const doReview = (order: SecondhandOrderResult) => {
  // P2-9.6: 两步式评价 —— 选交易标签 → 填评语（标签逗号拼接随评语提交）
  const tagOptions = ['出货快', '描述相符', '态度好', '包装仔细']
  Taro.showActionSheet({
    itemList: tagOptions.slice(0, 4),
    success: (tagRes) => {
      const tags = tagOptions[tagRes.tapIndex] || ''
      Taro.showActionSheet({
        itemList: ['⭐⭐⭐⭐⭐', '⭐⭐⭐⭐', '⭐⭐⭐', '⭐⭐', '⭐'],
        success: (res) => {
          const rating = 5 - res.tapIndex
          openDialog({
            title: t('评价本次交易') + (tags ? ` · ${tags}` : ''),
            placeholder: t('写点什么吧（选填）'),
            mode: 'textarea',
            required: false,
            onSubmit: async (comment) => {
              try {
                await secondhandApi.submitReview(order.id, 'buyer', rating, comment, tags)
                reviewedMap[order.id] = true
                Taro.showToast({ title: t('评价成功'), icon: 'success' })
              } catch (e) {
                Taro.showToast({ title: errText(e, '评价失败'), icon: 'none' })
              }
            },
          })
        },
      })
    },
  })
}

const runAction = (order: SecondhandOrderResult, act: BuyerAction) => {
  const target = findOrder(order.id) || order
  switch (act) {
    case 'pay': doPay(target); break
    case 'confirm': doConfirm(target); break
    case 'refund': doRefund(target); break
    case 'arbitrate': doArbitrate(target); break
    case 'review': doReview(target); break
    case 'errand': doErrand(target); break
  }
}

// ============ P2: 校园闪送（errand 域真接入） ============

/** 取买家默认地址（地址簿），无则引导先去添加 */
const resolveDefaultAddress = async (): Promise<string | null> => {
  try {
    const list = await addressApi.list()
    const def = (list || []).find(a => a.isDefault === 1) || (list || [])[0]
    if (!def) {
      Taro.showToast({ title: t('请先在"收货地址"中添加地址'), icon: 'none', duration: 2000 })
      return null
    }
    return `${def.contactName} ${def.contactPhone} ${def.address}`
  } catch {
    return null
  }
}

const doErrand = async (order: SecondhandOrderResult) => {
  const address = await resolveDefaultAddress()
  if (!address) return
  const fee = 3
  try {
    const res = await secondhandApi.createDelivery(order.id, address, fee)
    const status = (res as Record<string, unknown>)?.status
    if (status === 'errand_pending') {
      const errandId = String((res as Record<string, unknown>).errandId || '')
      Taro.showToast({ title: t('闪送单已创建'), icon: 'success', duration: 1000 })
      // 漏斗埋点: 担保订单创建闪送单成功（交易→跑腿全域联动节点）
      trackInteraction('errand_created', { itemId: order.id, errandId, fee })
      // 跳转跑腿单完成跑腿费支付（bizType=ERRAND 既有支付链路）
      setTimeout(() => {
        Taro.navigateTo({ url: `/package_errand/pages/errand-detail/index?id=${errandId}` })
      }, 1000)
    }
  } catch (e) {
    Taro.showToast({ title: errText(e, '闪送创建失败'), icon: 'none' })
  }
}

// ============ 凭证上传（P0-8 evidenceUrls） ============

const evidence = ref<string[]>([])
const evidenceUploading = ref(false)

const addEvidence = () => {
  const remain = MAX_REFUND_EVIDENCE - evidence.value.length
  if (remain <= 0) return
  void Taro.chooseImage({
    count: remain,
    sizeType: ['compressed'],
    success: async (res) => {
      evidenceUploading.value = true
      try {
        for (const path of res.tempFilePaths) {
          const url = await ossApi.uploadImage(path, 'secondhand-refund')
          if (evidence.value.length < MAX_REFUND_EVIDENCE) evidence.value.push(url)
        }
      } catch {
        Taro.showToast({ title: t('凭证上传失败，请重试'), icon: 'none' })
      } finally {
        evidenceUploading.value = false
      }
    },
  })
}

const removeEvidence = (index: number) => { evidence.value.splice(index, 1) }

const previewEvidence = (index: number) => {
  void Taro.previewImage({ urls: evidence.value, current: evidence.value[index] })
}

// ============ 通用输入弹窗（BUG-13 模式） ============

const dialog = reactive({
  visible: false,
  title: '',
  hint: '',
  placeholder: '',
  value: '',
  required: false,
  showEvidence: false,
  submitting: false,
  mode: 'textarea' as 'textarea' | 'text' | 'digit' | 'number' | 'safe-password' | 'nickname',
  onSubmit: null as null | ((value: string) => void),
})

interface DialogOptions {
  title: string
  placeholder: string
  hint?: string
  mode?: 'textarea' | 'text' | 'digit' | 'number' | 'safe-password' | 'nickname'
  required?: boolean
  showEvidence?: boolean
  onSubmit: (value: string) => void
}

const openDialog = (options: DialogOptions) => {
  dialog.title = options.title
  dialog.hint = options.hint || ''
  dialog.placeholder = options.placeholder
  dialog.mode = options.mode || 'textarea'
  dialog.required = options.required || false
  dialog.showEvidence = options.showEvidence || false
  dialog.submitting = false
  dialog.value = ''
  dialog.onSubmit = options.onSubmit
  evidence.value = []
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
  dialog.submitting = true
  Promise.resolve(onSubmit?.(value)).finally(() => {
    dialog.submitting = false
    dialog.visible = false
  })
}

// ============ 导航 ============

const goDetail = (id: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${id}` })
const goIndex = () => Taro.navigateTo({ url: '/package_trade/pages/secondhand/index' })
</script>

<style lang="scss">
.sh-orders {
  min-height: 100vh; background: var(--bg-primary);
  display: flex; flex-direction: column;

  &__tabs { display: flex; background: var(--bg-card); border-bottom: 1rpx solid var(--bg-primary); }
  &__tab { flex: 1; text-align: center; padding: var(--space-sm) 0; font-size: var(--fs-26); color: var(--text-tertiary); position: relative;
    &--active { color: var(--accent); font-weight: 600;
      &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: var(--accent); border-radius: var(--radius-xs); }
    }
  }
  &__scroll { flex: 1; height: calc(100vh - 200rpx); }

  &__card { background: var(--bg-card); margin: var(--space-xs) var(--space-sm); border-radius: var(--radius-lg); padding: var(--space-sm); }
  &__card-header { display: flex; justify-content: space-between; align-items: center; gap: var(--space-xs); margin-bottom: var(--space-sm); }
  &__order-num { font-size: var(--fs-22); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__state { font-size: var(--fs-24); font-weight: 600; flex-shrink: 0;
    &--danger { color: var(--danger); }
    &--warning { color: var(--warning); }
    &--success { color: var(--success); }
    &--muted { color: var(--text-tertiary); }
    &--accent { color: var(--accent); }
  }
  &__card-body { display: flex; gap: var(--space-sm); }
  &__thumb { width: 140rpx; height: 140rpx; border-radius: var(--radius-md); flex-shrink: 0; background: var(--bg-primary);
    &--empty { display: flex; align-items: center; justify-content: center; font-size: var(--fs-48); }
  }
  &__card-info { flex: 1; min-width: 0; display: flex; flex-direction: column; justify-content: space-between; }
  &__card-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
  &__card-price { font-size: var(--fs-32); color: var(--price); font-weight: 700; }

  /* P0-7 担保时间线 */
  &__timeline { margin-top: var(--space-sm); padding: var(--space-xs) var(--space-sm); border-radius: var(--radius-md); background: var(--bg-primary);
    &--danger { background: var(--danger-bg); }
    &--warning { background: var(--warning-bg); }
    &--success { background: var(--success-bg); }
    &--accent { background: var(--accent-bg); }
  }
  /* PM-二手 P1 收尾: 运单号行 */
  &__delivery { display: flex; align-items: center; gap: var(--space-xs); margin-top: var(--space-sm); padding: var(--space-xs) var(--space-sm); border-radius: var(--radius-md); background: var(--bg-primary); font-size: var(--fs-24); }
  &__delivery-text { font-size: var(--fs-22); color: var(--text-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__steps { display: flex; gap: var(--space-xs); margin-bottom: var(--space-xs); }
  &__step { flex: 1; height: 6rpx; border-radius: var(--radius-full); background: var(--bg-card);
    &--on { background: var(--accent); }
  }
  &__timeline-text { font-size: var(--fs-22); color: var(--text-secondary); }

  &__card-footer { display: flex; justify-content: space-between; align-items: center; margin-top: var(--space-sm); padding-top: var(--space-sm); border-top: 1rpx solid var(--bg-primary); gap: var(--space-xs); }
  &__card-time { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__card-actions { display: flex; gap: var(--space-xs); flex-shrink: 0; }
  &__act { font-size: var(--fs-24); height: 56rpx; line-height: 54rpx; padding: 0 var(--space-md); margin: 0; border-radius: var(--radius-full); border: none;
    &--primary { background: var(--accent); color: var(--accent-contrast); }
    &--outline { background: transparent; color: var(--accent); border: 1rpx solid var(--accent); }
  }

  &__loading { text-align: center; padding: var(--space-sm); font-size: var(--fs-24); color: var(--text-tertiary); }
  &__no-more { text-align: center; padding: var(--space-sm); font-size: var(--fs-24); color: var(--text-tertiary); }
}

/* 通用输入弹窗 */
.sh-dialog {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0;
  background: rgba(0, 0, 0, 0.5); z-index: 999;
  display: flex; align-items: center; justify-content: center;

  &__content { width: 84%; max-height: 84vh; overflow-y: auto; background: var(--bg-card); border-radius: var(--radius-xl); padding: var(--space-md); box-sizing: border-box; }
  &__title { font-size: var(--fs-32); font-weight: 600; text-align: center; margin-bottom: var(--space-sm); color: var(--text-primary); }
  &__hint { font-size: var(--fs-24); color: var(--text-tertiary); text-align: center; margin-bottom: var(--space-sm); }
  &__textarea { width: 100%; min-height: 160rpx; background: var(--bg-primary); border-radius: var(--radius-md); padding: var(--space-sm); font-size: var(--fs-28); color: var(--text-primary); box-sizing: border-box; }
  &__input { width: 100%; height: 80rpx; background: var(--bg-primary); border-radius: var(--radius-md); padding: 0 var(--space-sm); font-size: var(--fs-28); color: var(--text-primary); box-sizing: border-box; }

  /* 退款凭证 */
  &__evidence { margin-top: var(--space-sm); }
  &__evidence-title { font-size: var(--fs-24); color: var(--text-secondary); margin-bottom: var(--space-xs); }
  &__evidence-grid { display: flex; flex-wrap: wrap; gap: var(--space-xs); }
  &__evidence-item { position: relative; width: 136rpx; height: 136rpx; border-radius: var(--radius-md); overflow: visible;
    &--add { display: flex; align-items: center; justify-content: center; font-size: var(--fs-56); color: var(--text-tertiary); background: var(--bg-primary); }
    &--uploading { display: flex; align-items: center; justify-content: center; font-size: var(--fs-22); color: var(--text-tertiary); background: var(--bg-primary); }
  }
  &__evidence-img { width: 100%; height: 100%; border-radius: var(--radius-md); }
  &__evidence-remove { position: absolute; top: -12rpx; right: -12rpx; width: 36rpx; height: 36rpx; line-height: 32rpx; text-align: center; font-size: var(--fs-26); color: #fff; background: rgba(0, 0, 0, 0.6); border-radius: var(--radius-full); }

  &__actions { display: flex; gap: var(--space-sm); margin-top: var(--space-sm); }
  &__btn { flex: 1; height: 72rpx; line-height: 72rpx; border-radius: var(--radius-full); font-size: var(--fs-28); border: none; padding: 0;
    &--cancel { background: var(--bg-primary); color: var(--text-secondary); }
    &--confirm { background: var(--accent); color: var(--accent-contrast);
      &:disabled { opacity: 0.6; }
    }
  }
}
</style>
