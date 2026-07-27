<template>
  <view class="recharge-page">
    <CustomNavBar :title="t('增值服务')" show-back />

    <!-- 余额展示 -->
    <view class="recharge-page__balance">
      <view class="recharge-page__balance-info">
        <text class="recharge-page__balance-label">{{ t('现有资源点') }}</text>
        <text class="recharge-page__balance-num">{{ tokenBalance }}</text>
      </view>
      <view class="recharge-page__balance-btn" @tap="showRecords = true">{{ t('充值明细') }}</view>
    </view>

    <!-- 套餐选择 -->
    <view class="recharge-page__section-title">{{ t('请选择增值服务类型') }}</view>
    <view class="recharge-page__list">
      <view
        v-for="(item, index) in rechargeList"
        :key="index"
        class="recharge-page__item"
        :class="{ selected: selectedIndex === index }"
        @tap="selectItem(index)"
      >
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
      <text class="recharge-page__submit-tip">购买即同意《增值服务说明》，如有问题可联系小程序客服</text>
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
    <view v-if="showRecords" class="recharge-modal" @tap="showRecords = false">
      <view class="recharge-modal__content" @tap.stop>
        <view class="recharge-modal__header">
          <text class="recharge-modal__title">{{ t('充值记录') }}</text>
          <text class="recharge-modal__close" @tap="showRecords = false">✕</text>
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
import { scoreApi, paymentApi, aiApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface BalanceRecord {
  description?: string
  createTime?: string
  changeAmount: number
}

interface WxPayParams {
  timeStamp?: string
  nonceStr?: string
  paySign?: string
  package?: string
  prepayId?: string
  signType?: string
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
    const balance = await scoreApi.balance()
    tokenBalance.value = typeof balance === 'number' ? balance : 0
  } catch (e) { console.warn('加载余额失败', e) }
}

const selectItem = (index: number) => { selectedIndex.value = index }

const handleRecharge = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  const item = rechargeList[selectedIndex.value]
  loading.value = true
  try {
    const orderNum = `RC${Date.now()}${Math.floor(Math.random() * 1000)}`
    const payResult = await paymentApi.paymentByMiniApp({
      appId: '',
      amount: item.payNum,
      orderNum,
      description: `充值${item.coinNum}资源点`,
    }) as WxPayParams

    // 调用微信支付
    if (payResult?.timeStamp && payResult?.nonceStr && payResult?.paySign && (payResult['package'] || payResult?.prepayId)) {
      await Taro.requestPayment({
        timeStamp: payResult.timeStamp,
        nonceStr: payResult.nonceStr,
        package: payResult['package'] || `prepay_id=${payResult.prepayId}`,
        signType: (payResult.signType || 'RSA') as 'RSA' | 'HMAC-SHA256' | 'MD5',
        paySign: payResult.paySign,
      })
      // 充值token
      await aiApi.rechargeToken(item.coinNum, orderNum)
      Taro.showToast({ title: t('充值成功'), icon: 'success' })
      await loadBalance()
    } else {
      Taro.showToast({ title: t('支付参数异常'), icon: 'none' })
    }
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
  min-height: 100vh; background: #f5f5f5; padding-bottom: 40rpx;

  &__balance {
    display: flex; align-items: center; justify-content: space-between;
    margin: 16rpx; padding: 32rpx; background: linear-gradient(135deg, #4f46e5, #7c3aed);
    border-radius: 20rpx; color: #fff;
  }
  &__balance-label { font-size: 26rpx; opacity: 0.9; }
  &__balance-num { font-size: 48rpx; font-weight: 700; display: block; margin-top: 8rpx; }
  &__balance-btn { background: rgba(255,255,255,0.2); padding: 12rpx 24rpx; border-radius: 24rpx; font-size: 24rpx; }

  &__section-title { font-size: 28rpx; font-weight: 600; padding: 16rpx 24rpx 0; color: #333; }

  &__list { display: flex; flex-wrap: wrap; padding: 16rpx; gap: 16rpx; }
  &__item {
    width: calc(50% - 8rpx); background: #fff; border-radius: 16rpx; padding: 32rpx 24rpx;
    text-align: center; border: 4rpx solid transparent; box-sizing: border-box;
  }
  &__item.selected { border-color: #4f46e5; background: #f5f3ff; }
  &__item-amount { font-size: 36rpx; font-weight: 700; color: #333; }
  &__item-price { font-size: 32rpx; color: #ff6b35; margin: 8rpx 0; }
  &__item-note { font-size: 24rpx; color: #999; }

  &__benefits {
    margin: 16rpx; background: #fff; border-radius: 20rpx; padding: 24rpx;
  }
  &__benefits-header { text-align: center; margin-bottom: 24rpx; }
  &__benefits-title { font-size: 32rpx; font-weight: 700; color: #333; }
  &__benefits-grid { display: flex; flex-wrap: wrap; gap: 24rpx; }
  &__benefit { display: flex; align-items: center; width: calc(50% - 12rpx); }
  &__benefit-icon { font-size: 40rpx; margin-right: 16rpx; }
  &__benefit-name { font-size: 26rpx; font-weight: 600; color: #333; }
  &__benefit-desc { font-size: 22rpx; color: #999; display: block; }

  &__submit-wrap { padding: 24rpx; }
  &__submit-tip { font-size: 22rpx; color: #999; text-align: center; display: block; margin-bottom: 16rpx; }
  &__submit { width: 100%; height: 88rpx; background: #cba380; color: #fff; border-radius: 44rpx; font-size: 36rpx; font-weight: 700; border: none; }

  &__notice { padding: 0 24rpx; margin-top: 16rpx; }
  &__notice-title { font-size: 28rpx; font-weight: 500; margin-bottom: 12rpx; }
  &__notice-item { font-size: 24rpx; color: #999; line-height: 1.8; }
}

.recharge-modal {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5);
  display: flex; align-items: flex-end; z-index: 999;

  &__content { width: 100%; max-height: 70vh; background: #fff; border-radius: 32rpx 32rpx 0 0; display: flex; flex-direction: column; }
  &__header { display: flex; justify-content: space-between; align-items: center; padding: 32rpx; border-bottom: 1rpx solid #f0f0f0; }
  &__title { font-size: 32rpx; font-weight: 600; }
  &__close { font-size: 36rpx; color: #999; }
  &__list { flex: 1; max-height: 50vh; }
  &__empty { text-align: center; padding: 80rpx; color: #999; font-size: 28rpx; }
  &__item { display: flex; justify-content: space-between; align-items: center; padding: 24rpx 32rpx; border-bottom: 1rpx solid #f5f5f5; }
  &__item-amount { font-size: 28rpx; color: #333; }
  &__item-time { font-size: 24rpx; color: #999; display: block; margin-top: 4rpx; }
  &__item-num { font-size: 32rpx; font-weight: 600; color: #333; }
  &__item-num.plus { color: #ff6b35; }
}
</style>
