<template>
  <view class="recharge-page">
    <CustomNavBar :title="t('增值服务')" show-back />

    <!-- 余额展示 -->
    <view class="recharge-page__balance">
      <view class="recharge-page__balance-info">
        <text class="recharge-page__balance-label">{{ t('现有资源点') }}</text>
        <text class="recharge-page__balance-num">{{ tokenBalance }}</text>
      </view>
      <view class="recharge-page__balance-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="showRecords = true">{{ t('充值明细') }}</view>
    </view>

    <!-- 套餐选择 -->
    <view class="recharge-page__section-title">{{ t('请选择增值服务类型') }}</view>
    <view class="recharge-page__list">
      <view
        v-for="(item, index) in rechargeList"
        :key="index"
        class="recharge-page__item t-press"
        :class="{ selected: selectedIndex === index }"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectItem(index)">
        <view class="recharge-page__item-amount">{{ item.coinNum }}点</view>
        <view class="recharge-page__item-price">￥{{ item.payNum }}</view>
        <view class="recharge-page__item-note">{{ item.notes }}</view>
      </view>
    </view>

    <!-- 会员权益 -->
    <view class="recharge-page__benefits">
      <view class="recharge-page__benefits-header">
        <text class="recharge-page__benefits-title">{{ t('尊享会员权益') }}</text>
      </view>
      <view class="recharge-page__benefits-grid">
        <view v-for="(b, i) in benefits" :key="i" class="recharge-page__benefit">
          <view class="recharge-page__benefit-icon">{{ b.icon }}</view>
          <view class="recharge-page__benefit-content">
            <text class="recharge-page__benefit-name">{{ b.title }}</text>
            <text class="recharge-page__benefit-desc">{{ b.desc }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 购买按钮 -->
    <view class="recharge-page__submit-wrap">
      <text class="recharge-page__submit-tip">{{ t('购买即同意《增值服务说明》，如有问题可联系小程序客服') }}</text>
      <button class="recharge-page__submit" :loading="loading" @tap="handleRecharge">{{ t('立 即 购 买') }}</button>
    </view>

    <!-- 增值服务说明 -->
    <view class="recharge-page__notice">
      <view class="recharge-page__notice-title">{{ t('增值服务说明：') }}</view>
      <view class="recharge-page__notice-item">1. 资源点及会员用于论坛的AI搜索、悬赏等增值功能的使用，具体以服务界面为准;</view>
      <view class="recharge-page__notice-item">2. 虚拟数字产品购买成功后，不支持退款或提现，请您根据实际需求购买;</view>
      <view class="recharge-page__notice-item">3. 使用本购买服务前，您必须已年满18周岁，若您为未成年人请务必在监护人的许可下购买;</view>
      <view class="recharge-page__notice-item">4. 如果您采用非法或不正当的手段购买、使用资源点，我们有权采取封禁账号、冻结余额、扣除余额等方式进行处理。</view>
    </view>

    <!-- 充值记录弹窗 -->
    <view v-if="showRecords" class="recharge-modal t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showRecords = false">
      <view class="recharge-modal__content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="recharge-modal__header">
          <text class="recharge-modal__title">{{ t('充值记录') }}</text>
          <text class="recharge-modal__close t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showRecords = false">✕</text>
        </view>
        <scroll-view scroll-y class="recharge-modal__list">
          <view v-if="records.length === 0" class="recharge-modal__empty">{{ t('暂无充值记录') }}</view>
          <view v-for="(r, i) in records" :key="i" class="recharge-modal__item">
            <view class="recharge-modal__item-info">
              <text class="recharge-modal__item-amount">{{ r.description || t('充值') }}</text>
              <text class="recharge-modal__item-time">{{ r.createTime }}</text>
            </view>
            <text class="recharge-modal__item-num" :class="{ plus: r.changeAmount > 0 }">
              {{ r.changeAmount > 0 ? '+' : '' }}{{ r.changeAmount }}
            </text>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, watch } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { scoreApi, paymentApi, aiApi, isVirtualPayResult, PAY_STATE } from '@/services/api'
import type { UnifiedPayResult, VirtualPayParams } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface BalanceRecord {
  description?: string
  createTime?: string
  changeAmount: number
}

const auth = useAuthStore()
const loading = ref(false)
const showRecords = ref(false)
const tokenBalance = ref(0)
const selectedIndex = ref(0)
const records = ref<BalanceRecord[]>([])

const rechargeList = reactive([
  { coinNum: 100, payNum: 1, notes: t('入门体验') },
  { coinNum: 500, payNum: 5, notes: t('日常使用') },
  { coinNum: 1200, payNum: 10, notes: t('超值优惠') },
  { coinNum: 3000, payNum: 25, notes: t('量大从优') },
])

const benefits = [
  { icon: '🔍', title: t('AI搜索'), desc: t('海量知识智能检索') },
  { icon: '🏆', title: t('悬赏提问'), desc: t('快速获取优质解答') },
  { icon: '📊', title: t('智能分析'), desc: t('深度数据分析报告') },
  { icon: '🚫', title: t('屏蔽广告'), desc: t('清爽浏览体验') },
]

onMounted(async () => {
  await loadBalance()
})

const loadBalance = async () => {
  try {
    // BUG-1修复: 余额展示用 AI 资源点（/v1/ai/token → { balance }），
    // 原先用 scoreApi.balance()（积分数）与充值承诺的资源点完全无关
    const res = await aiApi.getToken()
    tokenBalance.value = typeof res?.balance === 'number' ? res.balance : 0
  } catch (e) { console.warn('加载余额失败', e) }
}

const selectItem = (index: number) => { selectedIndex.value = index }

/** 后端 CreatePaymentRequest.appId 为 @NotBlank，取真实微信 AppID */
const getWechatAppId = (): string => {
  try {
    const info = Taro.getAccountInfoSync?.()
    return info?.miniProgram?.appId || ''
  } catch { return '' }
}

/** 轮询支付状态 — 后端 PayRecord.payState 使用 PAY_STATE 常量（对齐后端 PayState 枚举） */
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

const handleRecharge = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  const item = rechargeList[selectedIndex.value]
  loading.value = true
  try {
    // BUG-1修复: 资源点充值走 ai_token 业务类型（后端路由到微信虚拟支付合规通道），
    // 支付成功后资源点由后端支付回调履约入账。
    // 原 bizType=RECHARGE 的履约是给钱包余额按元入账（与资源点无关），
    // 且原前端补账接口 aiApi.rechargeToken 为 ADMIN 专属（对普通用户 100% 403），已删除。
    const payResult = await paymentApi.create({
      appId: getWechatAppId(),
      bizType: 'AI_TOKEN',
      amount: item.payNum,
      description: t('充值') + item.coinNum + t('资源点'),
    }) as UnifiedPayResult

    // V2-1修复: AI_TOKEN 归一化后命中后端虚拟支付合规通道（VIRTUAL_BIZ_TYPES 含 ai_token），
    // 返回 VirtualPaymentResult（channel="virtual"），其 paySign 为 /v3/ee/pay 通道签名，
    // 只能用 wx.requestVirtualPayment 发起 — 仍调 Taro.requestPayment 在真机 100% 校验失败
    if (isVirtualPayResult(payResult)) {
      // 虚拟支付合规通道 — Taro 未封装 requestVirtualPayment，通过 wx 原生 API 调用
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
      // 普通微信支付（防御分支：后端若将 AI_TOKEN 移出虚拟通道自动兼容）
      if (!(payResult?.timeStamp && payResult?.nonceStr && payResult?.paySign && payResult?.pkg)) {
        Taro.showToast({ title: t('支付参数异常'), icon: 'none' })
        return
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
      Taro.showToast({ title: t('充值成功'), icon: 'success' })
    } else {
      Taro.showToast({ title: t('支付处理中，资源点到账可能有延迟'), icon: 'none', duration: 2500 })
    }
    await loadBalance()
  } catch (e: unknown) {
    const err = e as { errMsg?: string; message?: string }
    if (err?.errMsg?.includes('cancel')) {
      Taro.showToast({ title: t('已取消支付'), icon: 'none' })
    } else {
      Taro.showToast({ title: err?.message || t('充值失败'), icon: 'none' })
    }
  } finally {
    loading.value = false
  }
}

const loadRecords = async () => {
  try {
    const res = await scoreApi.records({ page: 1, pageSize: 50 })
    records.value = (res?.list || []) as BalanceRecord[]
  } catch (e) { console.warn('加载余额失败', e) }
}

// 弹窗打开时加载记录
watch(showRecords, (val) => { if (val) loadRecords() })
</script>

<style lang="scss">
.recharge-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx;

  &__balance {
    display: flex; align-items: center; justify-content: space-between;
    margin: 16rpx; padding: 32rpx; background: linear-gradient(135deg, var(--accent), var(--secondary));
    border-radius: 20rpx; color: #fff;
  }
  &__balance-label { font-size: var(--fs-26); opacity: 0.9; }
  &__balance-num { font-size: var(--fs-48); font-weight: 700; display: block; margin-top: 8rpx; }
  &__balance-btn { background: rgba(255,255,255,0.2); padding: 12rpx 24rpx; border-radius: 24rpx; font-size: var(--fs-24); }

  &__section-title { font-size: var(--fs-28); font-weight: 600; padding: 16rpx 24rpx 0; color: var(--text-primary); }

  &__list { display: flex; flex-wrap: wrap; padding: 16rpx; gap: 16rpx; }
  &__item {
    width: calc(50% - 8rpx); background: var(--bg-card); border-radius: 16rpx; padding: 32rpx 24rpx;
    text-align: center; border: 4rpx solid transparent; box-sizing: border-box;
  }
  &__item.selected { border-color: var(--accent); background: var(--secondary-bg); }
  &__item-amount { font-size: var(--fs-36); font-weight: 700; color: var(--text-primary); }
  &__item-price { font-size: var(--fs-32); color: var(--price); margin: 8rpx 0; }
  &__item-note { font-size: var(--fs-24); color: var(--text-tertiary); }

  &__benefits {
    margin: 16rpx; background: var(--bg-card); border-radius: 20rpx; padding: 24rpx;
  }
  &__benefits-header { text-align: center; margin-bottom: 24rpx; }
  &__benefits-title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); }
  &__benefits-grid { display: flex; flex-wrap: wrap; gap: 24rpx; }
  &__benefit { display: flex; align-items: center; width: calc(50% - 12rpx); }
  &__benefit-icon { font-size: var(--fs-40); margin-right: 16rpx; }
  &__benefit-name { font-size: var(--fs-26); font-weight: 600; color: var(--text-primary); }
  &__benefit-desc { font-size: var(--fs-22); color: var(--text-tertiary); display: block; }

  &__submit-wrap { padding: 24rpx; }
  &__submit-tip { font-size: var(--fs-22); color: var(--text-tertiary); text-align: center; display: block; margin-bottom: 16rpx; }
  &__submit { width: 100%; height: 88rpx; background: #cba380; color: #fff; border-radius: 44rpx; font-size: var(--fs-36); font-weight: 700; border: none; }

  &__notice { padding: 0 24rpx; margin-top: 16rpx; }
  &__notice-title { font-size: var(--fs-28); font-weight: 500; margin-bottom: 12rpx; }
  &__notice-item { font-size: var(--fs-24); color: var(--text-tertiary); line-height: 1.8; }
}

.recharge-modal {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5);
  display: flex; align-items: flex-end; z-index: 999;

  &__content { width: 100%; max-height: 70vh; background: var(--bg-card); border-radius: 32rpx 32rpx 0 0; display: flex; flex-direction: column; }
  &__header { display: flex; justify-content: space-between; align-items: center; padding: 32rpx; border-bottom: 1rpx solid var(--border-light); }
  &__title { font-size: var(--fs-32); font-weight: 600; }
  &__close { font-size: var(--fs-36); color: var(--text-tertiary); }
  &__list { flex: 1; max-height: 50vh; }
  &__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__item { display: flex; justify-content: space-between; align-items: center; padding: 24rpx 32rpx; border-bottom: 1rpx solid var(--separator); }
  &__item-amount { font-size: var(--fs-28); color: var(--text-primary); }
  &__item-time { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 4rpx; }
  &__item-num { font-size: var(--fs-32); font-weight: 600; color: var(--text-primary); }
  &__item-num.plus { color: var(--price); }
}
</style>
