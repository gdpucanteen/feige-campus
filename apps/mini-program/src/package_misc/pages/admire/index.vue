<template>
  <view class="admire-page">
    <CustomNavBar :title="t('赞赏支持')" show-back />
    <!-- 被赞赏者信息 -->
    <view class="admire-page__profile">
      <view class="admire-page__avatar">
        <image v-if="targetUser.avatarUrl" :src="targetUser.avatarUrl" mode="aspectFill" class="admire-page__avatar-img" />
        <text v-else class="fs-48">{{ targetUser.nickname?.[0] || '?' }}</text>
      </view>
      <text class="admire-page__name">{{ targetUser.nickname || t('匿名用户') }}</text>
      <text class="admire-page__hint">{{ t('感谢创作者的优质内容，给他一个赞赏吧！') }}</text>
    </view>
    <!-- 金额选择 -->
    <view class="admire-page__amount-section">
      <text class="admire-page__section-title">{{ t('选择金额') }}</text>
      <view class="admire-page__amount-grid">
        <view v-for="amt in presetAmounts" :key="amt" class="admire-page__amount-item t-press"
          :class="{ 'admire-page__amount-item--active': amount === amt }"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="amount = amt">
          <text>¥{{ amt }}</text>
        </view>
      </view>
      <!-- 自定义金额 -->
      <view class="admire-page__custom">
        <text class="admire-page__custom-label">{{ t('自定义金额：') }}</text>
        <input class="admire-page__custom-input" type="digit" :placeholder="t('输入金额')" :value="customAmount"
          @input="(e) => { customAmount = (e as unknown as TaroInputEvent).detail.value; amount = Number((e as unknown as TaroInputEvent).detail.value) || 0 }" />
        <text>{{ t('元') }}</text>
      </view>
    </view>
    <!-- 留言 -->
    <view class="admire-page__message-section">
      <text class="admire-page__section-title">{{ t('留言（可选）') }}</text>
      <textarea class="admire-page__textarea" :placeholder="t('说点什么...')" :value="message"
        maxlength="100" @input="(e) => message = (e as unknown as TaroInputEvent).detail.value" />
    </view>
    <!-- 赞赏按钮 -->
    <view class="admire-page__submit">
      <button class="admire-page__submit-btn" :disabled="submitting || amount <= 0" @tap="handleAdmire">
        {{ submitting ? t('处理中...') : `赞赏 ¥${amount || 0}` }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { paymentApi, userApi } from '@/services/api'
import { isVirtualPayResult } from '@/services/api'
import type { VirtualPayParams } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface TaroInputEvent {
  detail: { value: string }
}
interface WxPayResult {
  paySign?: string
  timeStamp?: string
  nonceStr?: string
  pkg?: string
  payNumber?: string
  signType?: string
  channel?: string
  virtualAmount?: number
  bizType?: string
}

const router = useRouter()
const auth = useAuthStore()
const targetId = ref(router.params.targetId || router.params.contentId || '')
const targetUser = ref<{ nickname?: string; avatarUrl?: string }>({})
const presetAmounts = [1, 5, 10, 20, 50, 100]
const amount = ref(5)
const customAmount = ref('')
const message = ref('')
const submitting = ref(false)

// BUG-29修复: 定时器句柄提到 setup 顶层，onUnmounted 在同步 setup 期间注册
// （原先在 await 之后的异步回调里注册 onUnmounted，钩子永不生效）
let backTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (backTimer) { clearTimeout(backTimer); backTimer = null }
})

useLoad(() => {
  if (router.params.userId) loadUserInfo(router.params.userId)
})

const loadUserInfo = async (userId: string) => {
  try {
    const res = await userApi.getProfile(userId)
    targetUser.value = { nickname: res.nickname || '', avatarUrl: res.avatarUrl || '' }
  } catch (e) { console.warn('加载赞赏数据失败', e) }
}

const handleAdmire = async () => {
  if (amount.value <= 0) { Taro.showToast({ title: t('请输入有效金额'), icon: 'none' }); return }
  if (!auth.isAuthenticated) { Taro.navigateTo({ url: '/pages/login/index' }); return }
  submitting.value = true
  try {
    // BUG-30修复: 赞赏前不再调用 /v1/admire/like（isContent=1）。
    // 原先 targetId 可能是用户 ID 或内容 ID，统一按"内容点赞"调用会创建脏记录，
    // 且用户取消支付时点赞已生效、二次赞赏时被 toggle 成取消。
    // "已赞赏"标记应由后端在支付成功回调后记录。
    // 发起支付 — 对齐后端统一支付入口
    // T2.2: 赞赏是虚拟商品，后端自动路由到虚拟支付合规通道
    const payRes = await paymentApi.create({
      appId: getWechatAppId(),
      bizType: 'ADMIRE',
      bizId: targetId.value,
      amount: amount.value,
      description: `${t('赞赏')}-${targetUser.value.nickname || t('创作者')}`,
    }) as WxPayResult
    // T2.2: 虚拟商品走 wx.requestVirtualPayment，非 wx.requestPayment
    if (isVirtualPayResult(payRes)) {
      // 虚拟支付合规通道 — Taro 未封装 requestVirtualPayment，通过 wx 原生 API 调用
      const virtualRes = payRes as VirtualPayParams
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
    } else if (payRes?.paySign) {
      // 普通微信支付（非虚拟商品场景）
      await Taro.requestPayment({
        timeStamp: payRes.timeStamp || '',
        nonceStr: payRes.nonceStr || '',
        package: payRes.pkg || '',
        signType: (payRes.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: payRes.paySign,
      })
    }
    Taro.showToast({ title: t('赞赏成功！'), icon: 'success' })
    backTimer = setTimeout(() => Taro.navigateBack(), 1500)
  } catch (e: unknown) {
    const err = e as { errMsg?: string }
    if (err?.errMsg?.includes('cancel')) Taro.showToast({ title: t('已取消支付'), icon: 'none' })
    else Taro.showToast({ title: t('赞赏失败'), icon: 'none' })
  } finally { submitting.value = false }
}

/** 后端 CreatePaymentRequest.appId 为 @NotBlank，取真实微信 AppID */
const getWechatAppId = (): string => {
  try {
    const info = Taro.getAccountInfoSync?.()
    return info?.miniProgram?.appId || ''
  } catch { return '' }
}
</script>

<style lang="scss">
.admire-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: env(safe-area-inset-bottom);
  &__profile { display: flex; flex-direction: column; align-items: center; padding: 48rpx 24rpx; background: linear-gradient(135deg, #ffd700, #ffa500); }
  &__avatar { width: 120rpx; height: 120rpx; border-radius: 50%; background: rgba(255,255,255,0.3); display: flex; align-items: center; justify-content: center; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__name { font-size: var(--fs-32); font-weight: 600; color: #fff; margin-top: 16rpx; }
  &__hint { font-size: var(--fs-24); color: rgba(255,255,255,0.8); margin-top: 8rpx; }
  &__amount-section { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__section-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__amount-grid { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__amount-item { width: calc(33.33% - 12rpx); height: 80rpx; display: flex; align-items: center; justify-content: center; background: var(--bg-primary); border-radius: 12rpx; border: 2rpx solid transparent; }
  &__amount-item--active { background: var(--warning-bg); border-color: #ffd700; color: #ffa500; font-weight: 700; }
  &__custom { display: flex; align-items: center; margin-top: 16rpx; gap: 8rpx; }
  &__custom-label { font-size: var(--fs-26); color: var(--text-secondary); }
  &__custom-input { width: 160rpx; height: 60rpx; border: 1rpx solid var(--separator); border-radius: 8rpx; padding: 0 16rpx; font-size: var(--fs-26); }
  &__message-section { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__textarea { width: 100%; height: 120rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 16rpx; font-size: var(--fs-26); box-sizing: border-box; }
  &__submit { padding: 24rpx 16rpx; }
  &__submit-btn { width: 100%; height: 88rpx; background: linear-gradient(135deg, #ffd700, #ffa500); color: #fff; border-radius: 44rpx; font-size: var(--fs-30); border: none; font-weight: 600; }
}
</style>
