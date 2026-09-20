<template>
  <view class="party-detail">
    <CustomNavBar :title="t('组局详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <!-- BUG-5修复: 字段对齐后端 Party 实体 title/detail/address/numJoin/num/time -->
      <text class="detail__title">{{ detail.title }}</text>
      <text class="detail__content">{{ detail.detail }}</text>
      <view class="detail__meta">
        <view class="u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ detail.address || t('未知') }}</text></view>
        <view class="u-inline-row"><view class="fi fi--xs fi-users" /><text>{{ detail.numJoin || 0 }}/{{ detail.num || '∞' }}</text></view>
        <view class="u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ formatTime(detail.time) }}</text></view>
        <!-- 功能A: 在线收费组局（payType 在线收费 且 price>0）为平台代收每人费用，支付成功才占名额；
             V5-R1-6: 存量旧文案（AA制/到店AA等）按线下结算展示，不引导在线支付 -->
        <text v-if="requiresOnlinePay" class="detail__price">💰 {{ t('每人') }} ¥{{ formatYuan(perPersonFee) }}（{{ t('在线支付后加入，平台代收') }}）</text>
        <text v-else-if="detail.payType">💰 {{ payTypeText }}</text>
      </view>

      <!-- P0-4: 状态机 — 按组局状态/满员态/已加入态显隐操作 -->
      <view v-if="!isActive" class="detail__state-bar detail__state-bar--ended">
        <text>{{ statusText }}</text>
      </view>
      <view v-else-if="isCreator" class="detail__actions">
        <button class="detail__btn" @tap="goManage">{{ t('管理组局') }}</button>
      </view>
      <view v-else-if="joined" class="detail__actions">
        <button class="detail__btn detail__btn--leave" :disabled="acting" @tap="handleLeave">
          {{ t('退出组局') }}
        </button>
      </view>
      <view v-else-if="isFull" class="detail__state-bar detail__state-bar--full">
        <text>{{ t('该组局人数已满') }}</text>
      </view>
      <view v-else class="detail__actions">
        <button class="detail__btn" :disabled="acting" @tap="handleJoin">
          {{ requiresOnlinePay ? `${t('支付')} ¥${formatYuan(perPersonFee)} ${t('加入组局')}` : t('加入组局') }}
        </button>
      </view>
    </view>
    <!-- 加载失败/不存在：区分网络错误（可重试）与不存在 -->
    <view v-else class="detail-empty">
      <view class="medal medal--success"><view class="fi fi--xl fi-party" /></view>
      <text class="detail-empty__text">{{ loadFailed ? t('加载失败，请重试') : t('组局不存在或已被删除') }}</text>
      <button v-if="loadFailed" class="detail-empty__btn" @tap="loadDetail">{{ t('重试') }}</button>
      <button v-else class="detail-empty__btn" @tap="goBack">{{ t('返回列表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi, request, paymentApi, isVirtualPayResult } from '@/services/api'
import type { UnifiedPayResult, VirtualPayParams, WxPayParams } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import {
  PAY_POLL_INTERVAL_MS,
  PAY_POLL_MAX_TIMES,
  buildPaymentDescription,
  formatYuan,
  isOnlinePaidParty,
  isOrderAlreadyPaidError,
  isPaidState,
  isRefundState,
  parsePerPersonFee,
  buildPartyShareTitle,
} from './party-join.utils'

const { t } = useI18n()
// BUG-5修复: 本地类型对齐后端 Party 实体字段（services 层 PartyVO 字段名与实体不符，此处不再依赖）
interface PartyDetail {
  id: string
  title?: string
  detail?: string
  address?: string
  numJoin?: number
  num?: number
  time?: string
  // 后端 Party.status: 0=已关闭 1=进行中 2=已结束
  status?: number
  userId?: string
  payType?: string
  price?: number | string
  createTime?: string
}

const auth = useAuthStore()
const detail = ref<PartyDetail | null>(null)
const loading = ref(true)
const loadFailed = ref(false)
const joined = ref(false)
const acting = ref(false)
const id = ref('')

useLoad((options) => { id.value = options?.id || ''; if (id.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })

const loadDetail = async () => {
  loading.value = true
  loadFailed.value = false
  try {
    detail.value = await partyApi.detail(id.value) as unknown as PartyDetail
    // P0-4: 查询当前用户是否已加入（后端轻量端点，不受 applicants 创建者权限限制）
    joined.value = false
    try {
      const res = await request<boolean>({ url: `/v1/party/${id.value}/joined` })
      joined.value = res === true
    } catch { /* 查询失败按未加入处理，加入时后端仍会兜底校验 */ }
  } catch {
    detail.value = null
    loadFailed.value = true
  } finally {
    loading.value = false
  }
}

// P0-4: 状态机计算属性
const isActive = computed(() => detail.value?.status === 1)
const isFull = computed(() => {
  const d = detail.value
  if (!d) return false
  const max = d.num || 0
  return max > 0 && (d.numJoin || 0) >= max
})
const isCreator = computed(() => !!auth.user?.id && !!detail.value && auth.user.id === detail.value.userId)

const statusText = computed(() => {
  if (!detail.value) return ''
  if (detail.value.status === 2) return t('该组局已结束')
  if (detail.value.status === 0) return t('该组局已关闭')
  return ''
})

// P0-5: 支付方式文案映射 — 旧数据'AA制'与新'到店AA'统一标注线下结算语义
const payTypeText = computed(() => {
  const pt = detail.value?.payType || ''
  if (pt.includes('AA')) return t('到店AA（线下结算，平台不代收款）')
  if (pt.includes('发起人') || pt.includes('我请客')) return t('发起人请客')
  if (pt.includes('应邀人')) return t('应邀人承担')
  if (pt.includes('免费')) return t('免费')
  return pt
})

// 功能A: 每人费用（price>0 即展示费用）
const perPersonFee = computed(() => parsePerPersonFee(detail.value?.price))
// V5-R1-6: 仅"在线收费"组局（payType 在线收费 且 price>0）引导先支付后加入；
// 存量旧文案（AA制/到店AA等）按线下结算处理，加入不拦截
const requiresOnlinePay = computed(() => isOnlinePaidParty(detail.value?.payType, detail.value?.price))

const handleJoin = async () => {
  if (acting.value) return
  // 在线收费组局: 先确认金额 → 支付 → 轮询 PAID → joinParty（支付成功回调也会代为占名额，此处幂等兜底）
  if (requiresOnlinePay.value) {
    const confirmed = await new Promise<boolean>((resolve) => {
      Taro.showModal({
        title: t('付费组局'),
        content: t(`本组局每人费用 ¥${formatYuan(perPersonFee.value)}，支付成功后正式加入，费用由平台代收。`),
        success: (res) => resolve(!!res.confirm),
        fail: () => resolve(false),
      })
    })
    if (!confirmed) return
  }
  acting.value = true
  try {
    if (requiresOnlinePay.value) {
      const paid = await payPartyFeeThenConfirm()
      if (!paid) {
        // V5-R2-F3/F1: 轮询超时≠未支付 — 微信侧可能已扣款仅回调未达。不再提示"需完成支付"
        // （对已扣款用户误导），直接尝试 joinParty: 已扣款用户由后端 hasPaidRecord 放行，
        // 真未支付用户得到后端明确拒绝文案，不再陷入"重试→create 被拒"死循环
        Taro.showToast({ title: t('支付已完成，正在确认名额…'), icon: 'none', duration: 2000 })
      }
    }
    await joinPartyDirectly()
  } catch (e) {
    const err = e as { errMsg?: string; code?: number; message?: string }
    if (err?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付，需完成支付后才能加入组局'), icon: 'none', duration: 2500 })
    } else if (isOrderAlreadyPaidError(err)) {
      // V5-R2-F1: create 被后端 ORDER_ALREADY_PAID 拒绝 → 用户已扣款，跳过 create 直接 joinParty 兜底
      try {
        Taro.showLoading({ title: t('支付已完成，正在确认名额…') })
        await joinPartyDirectly()
        Taro.hideLoading()
      } catch (joinErr) {
        Taro.hideLoading()
        Taro.showToast({
          title: (joinErr as { message?: string })?.message || t('名额确认失败，请稍后在"已加入"状态查看'),
          icon: 'none',
          duration: 2500,
        })
      }
    } else {
      Taro.showToast({ title: err?.message || (e instanceof Error && e.message ? e.message : t('操作失败')), icon: 'none' })
    }
  } finally {
    acting.value = false
  }
}

/** joinParty 成功后的统一收尾（直调与兜底路径共用） */
const joinPartyDirectly = async () => {
  await partyApi.join(id.value)
  Taro.showToast({ title: t('加入成功'), icon: 'success' })
  joined.value = true
  loadDetail()
}

/**
 * 功能A: 发起组局报名费支付并轮询确认。
 * 返回 true=已确认支付（PAID）；false=取消/处理中/退款（V5-R2-F1: 超时后由调用方直调 joinParty 兜底，
 * 已扣款用户凭后端 hasPaidRecord 放行，不再重试 create——后端对 PAID 记录会抛 ORDER_ALREADY_PAID）。
 * 后端 POST /v1/payment/create (bizType=PARTY) 金额服务端取组局 price，客户端不可篡改；
 * 支付成功回调 fulfillBusinessOrder(PARTY) 会代为占名额。
 */
const payPartyFeeThenConfirm = async (): Promise<boolean> => {
  let appId = ''
  try {
    appId = Taro.getAccountInfoSync().miniProgram.appId
  } catch { /* H5 环境 */ }

  const payResult = await paymentApi.create({
    appId,
    bizType: 'PARTY',
    bizId: id.value,
    description: buildPaymentDescription(detail.value?.title, t('组局')),
  }) as UnifiedPayResult

  // 防御分支: 后端未来将 PARTY 归入虚拟支付通道时返回 channel="virtual"，
  // 必须用 requestVirtualPayment 发起（当前 PARTY 走普通实物通道）
  if (isVirtualPayResult(payResult)) {
    const virtualRes = payResult as VirtualPayParams
    await new Promise<void>((resolve, reject) => {
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      (Taro as any).requestVirtualPayment({
        timeStamp: virtualRes.timeStamp,
        nonceStr: virtualRes.nonceStr,
        package: virtualRes.pkg,
        signType: (virtualRes.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: virtualRes.paySign,
        mode: 'short_series',
        currency: 'CNY',
        success: () => resolve(),
        fail: (err: unknown) => reject(err),
      })
    })
  } else {
    const wx = payResult as WxPayParams
    if (!(wx?.timeStamp && wx?.nonceStr && wx?.paySign && wx?.pkg)) {
      throw new Error(t('支付参数异常'))
    }
    await Taro.requestPayment({
      timeStamp: wx.timeStamp,
      nonceStr: wx.nonceStr,
      package: wx.pkg,
      signType: (wx.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
      paySign: wx.paySign,
    })
  }

  // 轮询确认（skipCache 绕过 GET 缓存，微信回调可能延迟）
  Taro.showLoading({ title: t('确认中...') })
  let paid = false
  for (let i = 0; i < PAY_POLL_MAX_TIMES; i++) {
    await new Promise((r) => setTimeout(r, PAY_POLL_INTERVAL_MS))
    try {
      const status = await paymentApi.queryStatus(payResult.payNumber) as { payState?: number }
      if (isPaidState(status?.payState)) { paid = true; break }
      if (isRefundState(status?.payState)) break
    } catch { /* 重试 */ }
  }
  Taro.hideLoading()
  return paid
}

const handleLeave = () => {
  Taro.showModal({
    title: t('退出组局'),
    content: t('确定退出该组局吗？名额将同步释放'),
    success: async (res) => {
      if (!res.confirm) return
      if (acting.value) return
      acting.value = true
      try {
        // 直调 request: services/api 的 partyApi 无 leave 封装（本轮不修改 services/api）
        await request<void>({ url: `/v1/party/${id.value}/leave`, method: 'POST' })
        Taro.showToast({ title: t('已退出'), icon: 'none' })
        joined.value = false
        loadDetail()
      } catch (e) {
        Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('操作失败'), icon: 'none' })
      } finally {
        acting.value = false
      }
    },
  })
}

const goManage = () => {
  Taro.navigateTo({ url: `/package_trade/pages/party/manage/index?id=${id.value}` })
}

// 后端 LocalDateTime 以 ISO "T" 分隔输出，展示时转空格
const formatTime = (time?: string) => (time ? String(time).replace('T', ' ').substring(0, 16) : '')
const goBack = () => Taro.navigateBack({ delta: 1 })

// v8-r3 C 表 P0: 分享 — 组局卡片（标题=组局标题+时间摘要 ≤40 字；落地页 useLoad 已接 id）
useShareAppMessage(() => ({
  title: buildPartyShareTitle(detail.value),
  path: `/package_trade/pages/party-detail/index?id=${id.value}`,
}))
useShareTimeline(() => ({
  title: buildPartyShareTitle(detail.value),
  query: `id=${id.value}`,
}))
</script>

<style lang="scss">
.party-detail { min-height: 100vh; background: var(--bg-primary); }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: var(--text-tertiary); font-size: var(--fs-28); }
.detail { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: var(--fs-36); font-weight: 700; }
.detail__content { display: block; font-size: var(--fs-28); color: var(--text-primary); line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: var(--fs-24); color: var(--text-tertiary); margin: 24rpx 0; }
.detail__price { color: var(--danger); font-weight: 600; }
.detail__btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none;
  &[disabled] { background: rgba(79, 70, 229, 0.5); color: rgba(255, 255, 255, 0.8); } }
.detail__btn--leave { background: var(--bg-card); color: var(--danger); border: 2rpx solid var(--danger); }
.detail__state-bar {
  height: 88rpx; border-radius: 44rpx; display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-28);
  &--ended, &--full { background: var(--bg-primary); color: var(--text-tertiary); }
}
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: var(--fs-28); color: var(--text-tertiary); }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: var(--accent); color: #fff; border-radius: 36rpx; font-size: var(--fs-28); border: none; }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
