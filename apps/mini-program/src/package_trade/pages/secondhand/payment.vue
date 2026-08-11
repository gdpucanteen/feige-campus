<template>
  <view class="sh-pay">
    <CustomNavBar :title="t('订单支付')" show-back />
    <view v-if="orderInfo" class="sh-pay__container">
      <!-- 金额展示 — 来自服务端，非 URL 参数 -->
      <view class="sh-pay__amount-section">
        <text class="sh-pay__amount-label">{{ t('支付金额') }}</text>
        <text class="sh-pay__amount">¥{{ orderInfo.orderCost }}</text>
      </view>
      <!-- 商品信息 -->
      <view class="sh-pay__info-section">
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('商品名称') }}</text>
          <text class="sh-pay__info-value">{{ orderInfo.orderTitle || t('二手商品') }}</text>
        </view>
        <view class="sh-pay__info-row">
          <text class="sh-pay__info-label">{{ t('订单编号') }}</text>
          <text class="sh-pay__info-value">{{ orderInfo.orderPayNumber }}</text>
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
          {{ paying ? t('支付处理中...') : `${t('确认支付')} ¥${orderInfo.orderCost}` }}
        </button>
      </view>
      <!-- 安全提示 -->
      <view class="sh-pay__notice">
        <text>🔒 {{ t('支付过程受到加密保护，请放心支付') }}</text>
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
 * T5.1/T5.2 重写: 支付页仅从 URL 读取 itemId，
 * 金额/订单号全部由服务端 createOrder 接口产出，
 * 支付也仅传 secondHandId，杜绝客户端篡改金额。
 */
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, paymentApi } from '@/services/api'
import type { SecondhandOrderResult, WxPayParams } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()

/** 服务端返回的订单信息 — 金额/订单号均由服务端产出 */
const orderInfo = ref<SecondhandOrderResult | null>(null)
const loadingOrder = ref(true)
const payMethod = ref('wechat')
const paying = ref(false)
const itemId = ref('')

useLoad(() => {
  // T5.2: URL 只允许携带 itemId，不再接收 amount/orderNum/title
  const { itemId: urlItemId } = router.params
  if (!urlItemId) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1500)
    return
  }
  itemId.value = urlItemId
  createOrder()
})

/** T5.1: 调用服务端创建订单，获取金额/订单号 */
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

/** T5.2: 支付 — 仅传 secondHandId，金额由服务端按商品价收取 */
const handlePay = async () => {
  if (paying.value || !orderInfo.value) return
  paying.value = true
  try {
    // 获取小程序 appId（H5 环境为空字符串，后端会降级处理）
    let appId = ''
    try {
      const accountInfo = Taro.getAccountInfoSync()
      appId = accountInfo.miniProgram.appId
    } catch {
      // H5 环境无 getAccountInfoSync，appId 留空
    }
    const payRes = await paymentApi.paymentForSecondHand(itemId.value, appId) as WxPayParams

    if (payRes?.paySign) {
      await Taro.requestPayment({
        timeStamp: payRes.timeStamp || '',
        nonceStr: payRes.nonceStr || '',
        package: payRes.pkg || '',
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
