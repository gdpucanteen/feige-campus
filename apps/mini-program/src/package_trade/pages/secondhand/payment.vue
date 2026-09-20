<template>
  <view class="sh-pay">
    <CustomNavBar :title="t('订单支付')" show-back />
    <view v-if="orderInfo" class="sh-pay__container">
      <!-- 金额展示 -->
      <view class="sh-pay__amount-section">
        <text class="sh-pay__amount-label">{{ t('支付金额') }}</text>
        <text class="sh-pay__amount">¥{{ formatPrice(orderInfo.orderCost) }}</text>
      </view>
      <!-- 商品信息 -->
      <view class="sh-pay__info-section">
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('商品名称') }}</text>
          <text class="sh-pay__info-value">{{ orderInfo.orderTitle || t('二手商品') }}</text>
        </view>
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('订单编号') }}</text>
          <text class="sh-pay__info-value">{{ payNumber || t('生成中...') }}</text>
        </view>
      </view>
      <!-- 支付方式 -->
      <view class="sh-pay__method-section">
        <text class="sh-pay__section-title">{{ t('支付方式') }}</text>
        <view class="sh-pay__method t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="selectMethod('wechat')">
          <view class="medal medal--xs medal--success"><view class="fi fi--md fi-heart" /></view>
          <text class="sh-pay__method-name">{{ t('微信支付') }}</text>
          <text class="sh-pay__method-check" :class="{ 'sh-pay__method-check--active': payMethod === 'wechat' }">
            {{ payMethod === 'wechat' ? '✓' : '' }}
          </text>
        </view>
      </view>
      <!-- 安全提示 -->
      <view class="sh-pay__notice">
        <view class="u-inline-row"><view class="fi fi--xs fi-lock" /><text>{{ t('平台担保交易，确认收货后卖家才能收到钱款。请勿线下转账。') }}</text></view>
      </view>
      <!-- 支付按钮 -->
      <view class="sh-pay__submit">
        <button class="sh-pay__submit-btn" :disabled="paying" @tap="handlePay">
          {{ paying ? t('支付处理中...') : `${t('确认支付')} ¥${formatPrice(orderInfo.orderCost)}` }}
        </button>
      </view>
    </view>
    <view v-else-if="loadingOrder" class="sh-pay__loading">
      <text>{{ t('加载中...') }}</text>
    </view>
    <view v-else class="sh-pay__loading">
      <text>{{ t('订单创建失败') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * UX修复:
 * - 支付成功后用 queryStatus 轮询确认（微信回调可能延迟）
 * - 支付单号改为创建支付后回显
 * - 防诈骗提示
 */
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, paymentApi, PAY_STATE } from '@/services/api'
import { useAnalytics } from '@/composables/useAnalytics'
import type { SecondhandOrderResult, WxPayParams } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()

const orderInfo = ref<SecondhandOrderResult | null>(null)
const loadingOrder = ref(true)
const payMethod = ref('wechat')
const paying = ref(false)
const itemId = ref('')
const payNumber = ref('')

useLoad(() => {
  const { itemId: urlItemId } = router.params
  if (!urlItemId) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1500)
    return
  }
  itemId.value = urlItemId
  createOrder()
})

const createOrder = async () => {
  loadingOrder.value = true
  try {
    orderInfo.value = await secondhandApi.createOrder(itemId.value)
  } catch {
    Taro.showToast({ title: t('订单创建失败'), icon: 'none' })
  } finally {
    loadingOrder.value = false
  }
}

const selectMethod = (method: string) => { payMethod.value = method }

const formatPrice = (price: number | string | undefined): string => {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  return n.toFixed(2)
}

/** 支付 — 创建支付后回显订单号，支付成功后查询确认 */
const handlePay = async () => {
  if (paying.value || !orderInfo.value) return
  paying.value = true
  try {
    let appId = ''
    try {
      const accountInfo = Taro.getAccountInfoSync()
      appId = accountInfo.miniProgram.appId
    } catch { /* H5 环境 */ }

    const payRes = await paymentApi.paymentForSecondHand(itemId.value, appId) as WxPayParams

    // 回显支付单号
    if (payRes?.payNumber) {
      payNumber.value = payRes.payNumber
    }

    if (payRes?.paySign) {
      await Taro.requestPayment({
        timeStamp: payRes.timeStamp || '',
        nonceStr: payRes.nonceStr || '',
        package: payRes.pkg || '',
        signType: (payRes.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: payRes.paySign,
      })

      // UX修复: 支付成功后查询确认（微信回调可能延迟）
      Taro.showLoading({ title: t('确认中...') })
      let confirmed = false
      for (let i = 0; i < 3; i++) {
        try {
          await new Promise(resolve => setTimeout(resolve, 1500))
          const status = await paymentApi.queryStatus(payRes.payNumber) as { payState?: number }
          // V2-6修复: 使用统一 PAY_STATE 常量替代本地魔法数字（对齐后端 PayState 枚举 PAID=1）
          if (status?.payState === PAY_STATE.PAID) {
            confirmed = true
            break
          }
        } catch { /* 重试 */ }
      }
      Taro.hideLoading()

      // P2-9.8: 漏斗埋点 —— 支付节点
      const { trackInteraction } = useAnalytics()
      trackInteraction('secondhand_paid', { itemId: itemId.value, confirmed })

      Taro.showToast({
        title: confirmed ? t('支付成功') : t('支付处理中，请稍后查看订单'),
        icon: confirmed ? 'success' : 'none',
      })
      setTimeout(() => {
        Taro.redirectTo({ url: '/package_trade/pages/secondhand/my-orders' })
      }, 1500)
    } else {
      Taro.showToast({ title: t('支付接口异常'), icon: 'none' })
    }
  } catch (e: unknown) {
    const err = e as { errMsg?: string }
    if (err?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付'), icon: 'none' })
    } else {
      Taro.showToast({ title: t('支付失败'), icon: 'none' })
    }
  } finally {
    paying.value = false
  }
}
</script>

<style lang="scss">
.sh-pay {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: env(safe-area-inset-bottom);
  &__container { padding: 16rpx; }
  &__amount-section { background: linear-gradient(135deg, var(--accent), var(--secondary)); border-radius: 16rpx; padding: 48rpx 24rpx; display: flex; flex-direction: column; align-items: center; }
  &__amount-label { font-size: var(--fs-26); color: rgba(255,255,255,0.8); }
  &__amount { font-size: var(--fs-72); font-weight: 700; color: #fff; margin-top: 12rpx; }
  &__info-section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-top: 16rpx; }
  &__info-row { display: flex; justify-content: space-between; padding: 12rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__info-label { font-size: var(--fs-26); color: var(--text-tertiary); }
  &__info-value { font-size: var(--fs-26); color: var(--text-primary); word-break: break-all; text-align: right; max-width: 60%; }
  &__method-section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-top: 16rpx; }
  &__section-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__method { display: flex; align-items: center; padding: 20rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__method-name { flex: 1; margin-left: 16rpx; font-size: var(--fs-28); color: var(--text-primary); }
  &__method-check { width: 40rpx; height: 40rpx; border-radius: 50%; border: 2rpx solid var(--separator); text-align: center; line-height: 36rpx; font-size: var(--fs-24); color: #fff; }
  &__method-check--active { background: var(--accent); border-color: var(--accent); }
  &__notice { background: var(--info-bg); border-radius: 12rpx; padding: 20rpx; margin-top: 16rpx; }
  &__notice text { font-size: var(--fs-24); color: var(--info); line-height: 1.6; }
  &__submit { padding: 32rpx 16rpx; }
  &__submit-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; font-weight: 600; }
  &__loading { display: flex; align-items: center; justify-content: center; min-height: 50vh; font-size: var(--fs-28); color: var(--text-disabled); }
}
</style>
