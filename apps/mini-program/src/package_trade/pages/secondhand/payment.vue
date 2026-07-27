<template>
  <view class="sh-pay">
    <CustomNavBar :title="t('订单支付')" show-back />
    <view v-if="orderInfo" class="sh-pay__container">
      <!-- 金额展示 -->
      <view class="sh-pay__amount-section">
        <text class="sh-pay__amount-label">{{ t('支付金额') }}</text>
        <text class="sh-pay__amount">¥{{ orderInfo.amount }}</text>
      </view>
      <!-- 商品信息 -->
      <view class="sh-pay__info-section">
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('商品名称') }}</text>
          <text class="sh-pay__info-value">{{ orderInfo.title || t('二手商品') }}</text>
        </view>
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('订单编号') }}</text>
          <text class="sh-pay__info-value">{{ orderInfo.orderNum }}</text>
        </view>
      </view>
      <!-- 支付方式 -->
      <view class="sh-pay__method-section">
        <text class="sh-pay__section-title">{{ t('支付方式') }}</text>
        <view class="sh-pay__method" @tap="selectMethod('wechat')">
          <text style="font-size: 40rpx">💚</text>
          <text class="sh-pay__method-name">{{ t('微信支付') }}</text>
          <text class="sh-pay__method-check" :class="{ 'sh-pay__method-check--active': payMethod === 'wechat' }">
            {{ payMethod === 'wechat' ? '✓' : '' }}
          </text>
        </view>
      </view>
      <!-- 支付按钮 -->
      <view class="sh-pay__submit">
        <button class="sh-pay__submit-btn" :disabled="paying" @tap="handlePay">
          {{ paying ? t('支付处理中...') : `确认支付 ¥${orderInfo.amount}` }}
        </button>
      </view>
      <!-- 安全提示 -->
      <view class="sh-pay__notice">
        <text>🔒 支付过程受到加密保护，请放心支付</text>
      </view>
    </view>
    <view v-else class="sh-pay__loading">
      <text>加载中...</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { paymentApi } from '@/services/api'
import { useI18n } from 'vue-i18n'
const { t } = useI18n()
const router = useRouter()
interface OrderInfo {
  orderNum: string
  amount: number
  secondHandId: string
  title: string
}
interface WxPayResult {
  paySign?: string
  timeStamp?: string
  nonceStr?: string
  package?: string
  signType?: string
}

const orderInfo = ref<OrderInfo | null>(null)
const payMethod = ref('wechat')
const paying = ref(false)

useLoad(() => {
  const { orderNum, amount, secondHandId, title } = router.params
  if (orderNum && amount) {
    orderInfo.value = {
      orderNum,
      amount: Number(amount),
      secondHandId: secondHandId || '',
      title: title ? (() => { try { return decodeURIComponent(title) } catch { return title } })() : '',
    }
  } else {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1500)
  }
})

const selectMethod = (method: string) => { payMethod.value = method }

const handlePay = async () => {
  if (paying.value || !orderInfo.value) return
  paying.value = true
  try {
    const payRes = await paymentApi.paymentForSecondHand({
      appId: '',
      amount: orderInfo.value.amount,
      orderNum: orderInfo.value.orderNum,
      secondHandId: orderInfo.value.secondHandId,
    }) as WxPayResult

    if (payRes?.paySign) {
      await Taro.requestPayment({
        timeStamp: payRes.timeStamp || '',
        nonceStr: payRes.nonceStr || '',
        package: payRes['package'] || '',
        signType: (payRes.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: payRes.paySign,
      })
      Taro.showToast({ title: t('支付成功'), icon: 'success' })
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
  min-height: 100vh; background: #f5f5f5; padding-bottom: env(safe-area-inset-bottom);
  &__container { padding: 16rpx; }
  &__amount-section { background: linear-gradient(135deg, #4f46e5, #7c3aed); border-radius: 16rpx; padding: 48rpx 24rpx; display: flex; flex-direction: column; align-items: center; }
  &__amount-label { font-size: 26rpx; color: rgba(255,255,255,0.8); }
  &__amount { font-size: 72rpx; font-weight: 700; color: #fff; margin-top: 12rpx; }
  &__info-section { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-top: 16rpx; }
  &__info-row { display: flex; justify-content: space-between; padding: 12rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__info-label { font-size: 26rpx; color: #999; }
  &__info-value { font-size: 26rpx; color: #333; }
  &__method-section { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-top: 16rpx; }
  &__section-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__method { display: flex; align-items: center; padding: 20rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__method-name { flex: 1; margin-left: 16rpx; font-size: 28rpx; color: #333; }
  &__method-check { width: 40rpx; height: 40rpx; border-radius: 50%; border: 2rpx solid #ddd; text-align: center; line-height: 36rpx; font-size: 24rpx; color: #fff; }
  &__method-check--active { background: #4f46e5; border-color: #4f46e5; }
  &__submit { padding: 32rpx 16rpx; }
  &__submit-btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; font-weight: 600; }
  &__notice { text-align: center; padding: 16rpx; }
  &__notice text { font-size: 24rpx; color: #ccc; }
  &__loading { display: flex; align-items: center; justify-content: center; min-height: 50vh; font-size: 28rpx; color: #ccc; }
}
</style>
