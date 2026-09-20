<template>
  <view class="publish-page">
    <CustomNavBar :title="t('发布跑腿')" show-back />
    <view class="form">
      <input v-model="form.orderTitle" class="form__input" :placeholder="t('任务标题')" />
      <textarea v-model="form.orderContent" class="form__textarea" :placeholder="t('详细描述')" />
      <input v-model="form.orderStartPlace" class="form__input" :placeholder="t('取件地址')" />
      <input v-model="form.orderEndPlace" class="form__input" :placeholder="t('送达地址')" />
      <input v-model="form.orderContact" class="form__input" :placeholder="t('联系方式')" />
      <view class="form__row">
        <text>{{ t('费用') }}</text>
        <input v-model="form.orderCost" class="form__price" type="digit" placeholder="¥" />
      </view>
      <button class="form__submit" :loading="submitting" @tap="handleSubmit">{{ t('发布') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi, paymentApi, isVirtualPayResult, PAY_STATE } from '@/services/api'
import type { UnifiedPayResult, VirtualPayParams } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const form = reactive({ orderTitle: '', orderContent: '', orderStartPlace: '', orderEndPlace: '', orderContact: '', orderCost: '' as string | number, schoolId: auth.schoolId })

/** 后端 CreatePaymentRequest.appId 为 @NotBlank，取真实微信 AppID（与充值/报名页同款） */
const getWechatAppId = (): string => {
  try {
    const info = Taro.getAccountInfoSync?.()
    return info?.miniProgram?.appId || ''
  } catch { return '' }
}

/** 轮询支付状态 — 支付回调异步到达，微信侧成功≠后端已履约，以后端 PayRecord.payState 为准 */
const waitPaid = async (orderNum: string, maxTries = 10): Promise<boolean> => {
  for (let i = 0; i < maxTries; i++) {
    try {
      const rec = await paymentApi.queryStatus(orderNum) as unknown as { payState?: number }
      if (rec?.payState === PAY_STATE.PAID) return true
      if (rec && (rec.payState === PAY_STATE.REFUNDING || rec.payState === PAY_STATE.REFUNDED)) return false
    } catch (e) { console.warn('查询支付状态失败', e) }
    await new Promise((r) => setTimeout(r, 1500))
  }
  return false
}

/** 待支付兜底提示 — 订单已保存，明确告知后续路径，不做自动重试 */
const notifyPendingOrder = (title: string) => {
  Taro.showModal({
    title,
    content: t('订单已保存为待支付，可在我的订单中继续支付；未支付的订单不会出现在接单大厅'),
    confirmText: t('我的订单'),
    cancelText: t('留在本页'),
    success: (r) => { if (r.confirm) Taro.redirectTo({ url: '/package_errand/pages/my-orders/index' }) },
  })
}

const handleSubmit = async () => {
  // BUG-7修复: 防重复提交守卫，请求在途时忽略再次点击（覆盖发布+支付全程）
  if (submitting.value) return
  if (!form.orderTitle) { Taro.showToast({ title: t('请输入标题'), icon: 'none' }); return }
  // BUG-7修复(附带): 前置校验费用，避免空/0/负数到达后端才被拒，用户只见笼统"发布失败"
  const cost = parseFloat(String(form.orderCost))
  if (isNaN(cost) || cost <= 0) { Taro.showToast({ title: t('请输入有效费用'), icon: 'none' }); return }
  submitting.value = true
  let published = false
  try {
    // 发布接口返回后端订单实体（含 id）— 付费单支付需要 id 作为 bizId
    const order = await errandApi.publish(form)
    published = true
    const orderId = order?.id
    // 免费单（orderCost<=0，当前后端要求费用>0，此为防御分支）保持原逻辑直接成功
    if (!(cost > 0) || !orderId) {
      Taro.showToast({ title: t('发布成功'), icon: 'success' })
      setTimeout(() => Taro.navigateBack(), 1000)
      return
    }
    // 支付闭环: 确认金额 → 统一支付入口(bizType=ERRAND, bizId=订单id, 金额服务端按订单 orderCost 取) → 拉起支付
    const confirmRes = await Taro.showModal({
      title: t('发布成功'),
      content: t('需支付') + ' ¥' + cost.toFixed(2) + t('，支付后订单才会进入接单大厅'),
      confirmText: t('去支付'),
      cancelText: t('稍后支付'),
    })
    if (!confirmRes.confirm) { notifyPendingOrder(t('已选择稍后支付')); return }

    const payResult = await paymentApi.create({
      appId: getWechatAppId(),
      bizType: 'ERRAND',
      bizId: orderId,
      description: form.orderTitle,
    }) as UnifiedPayResult

    // 防御分支（对齐报名页）: 若后端未来将 ERRAND 归入虚拟支付通道，必须用 requestVirtualPayment 发起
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
      if (!(payResult?.timeStamp && payResult?.nonceStr && payResult?.paySign && payResult?.pkg)) {
        throw new Error(t('支付参数异常'))
      }
      await Taro.requestPayment({
        timeStamp: payResult.timeStamp,
        nonceStr: payResult.nonceStr,
        package: payResult.pkg,
        signType: (payResult.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: payResult.paySign,
      })
    }

    // 以服务端订单状态为准确认到账，避免回调延迟导致假成功
    const paid = await waitPaid(payResult.payNumber)
    if (paid) {
      Taro.showToast({ title: t('支付成功，订单已进入接单大厅'), icon: 'success' })
      setTimeout(() => Taro.redirectTo({ url: `/package_errand/pages/errand-detail/index?id=${orderId}` }), 1200)
    } else {
      // 回调延迟 — 不假成功也不引导重复支付，去我的订单查看后续状态
      notifyPendingOrder(t('支付处理中'))
    }
  } catch (e: unknown) {
    const err = e as { errMsg?: string; message?: string }
    if (!published) {
      // 发布请求本身失败（订单未创建）
      Taro.showToast({ title: t('发布失败'), icon: 'none' })
      return
    }
    // 支付取消/失败 — 订单已保存为待支付，明确告知，不做自动重试
    notifyPendingOrder(err?.errMsg?.includes('cancel') ? t('已取消支付') : t('支付未完成'))
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: var(--bg-primary); }
.form { padding: 24rpx; }
.form__input { width: 100%; height: 80rpx; background: var(--bg-card); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); margin-bottom: 16rpx; }
.form__textarea { width: 100%; height: 200rpx; background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; font-size: var(--fs-28); margin-bottom: 16rpx; }
.form__row { display: flex; align-items: center; background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; margin-bottom: 32rpx; }
.form__price { flex: 1; margin-left: 16rpx; font-size: var(--fs-32); font-weight: 600; color: var(--danger); }
.form__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
</style>
