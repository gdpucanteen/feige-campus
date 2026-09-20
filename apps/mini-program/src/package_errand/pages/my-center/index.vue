<template>
  <view class="my-center-page">
    <CustomNavBar :title="t('跑腿中心')" show-back />

    <!-- 收益概览卡片 -->
    <view class="profit-card">
      <view class="profit-card__top">
        <view class="profit-card__label-row">
          <text class="profit-card__label">{{ t('可提现金额') }}</text>
          <text class="profit-card__help t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="showExplain">?</text>
        </view>
        <view class="profit-card__amount-row">
          <view class="profit-card__amount-wrap">
            <text class="profit-card__amount">{{ profitData.canCashOut }}</text>
            <text class="profit-card__unit">{{ t('元') }}</text>
          </view>
          <button
            class="profit-card__withdraw-btn"
            :disabled="profitData.canCashOut <= 0"
            @tap="handleWithdraw"
          >{{ t('提现') }}</button>
        </view>
        <view class="profit-card__sub-row">
          <text class="profit-card__sub">{{ t('提现中') }}：{{ profitData.inCashOut }} {{ t('元') }}</text>
          <text class="profit-card__sub">{{ t('已累计提现') }}：{{ profitData.alreadyCashOut }} {{ t('元') }}</text>
        </view>
      </view>
    </view>

    <!-- 今日/累计收益 -->
    <view class="stats-row">
      <view class="stats-card">
        <text class="stats-card__label">{{ t('今日收益') }}</text>
        <view class="stats-card__value-row">
          <text class="stats-card__value">{{ profitData.todayProfit }}</text>
          <text class="stats-card__unit">{{ t('元') }}</text>
        </view>
      </view>
      <view class="stats-card">
        <text class="stats-card__label">{{ t('累计收益') }}</text>
        <view class="stats-card__value-row">
          <text class="stats-card__value">{{ profitData.totalProfit }}</text>
          <text class="stats-card__unit">{{ t('元') }}</text>
        </view>
      </view>
    </view>

    <!-- 快捷入口 -->
    <view class="quick-entry">
      <view class="quick-entry__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goMyOrders(0)">
        <view class="medal medal--xs"><view class="fi fi--md fi-box" /></view>
        <text class="quick-entry__label">{{ t('我的发布') }}</text>
      </view>
      <view class="quick-entry__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goMyOrders(1)">
        <view class="medal medal--xs medal--accent"><view class="fi fi--md fi-bolt" /></view>
        <text class="quick-entry__label">{{ t('我的接取') }}</text>
      </view>
      <view class="quick-entry__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goErrandList">
        <view class="medal medal--xs"><view class="fi fi--md fi-home" /></view>
        <text class="quick-entry__label">{{ t('跑腿大厅') }}</text>
      </view>
      <view class="quick-entry__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goPublish">
        <view class="medal medal--xs"><view class="fi fi--md fi-plus" /></view>
        <text class="quick-entry__label">{{ t('发布跑腿') }}</text>
      </view>
      <!-- P0-1: 骑手申请入口 — 无认证入口则接单校验永远拒绝 -->
      <view class="quick-entry__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goRiderApply">
        <view class="medal medal--xs medal--accent"><view class="fi fi--md fi-idcard" /></view>
        <text class="quick-entry__label">{{ t('成为骑手') }}</text>
      </view>
    </view>

    <!-- 收益排行榜（中期6: 拆分为独立组件） -->
    <ProfitRanking :ranking-list="rankingList" />
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import ProfitRanking, { type RankingUser } from '../../components/ProfitRanking.vue'
import { walletApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// 类型定义（as-any 治理）
// BUG-9修复: 后端 RiderBalanceRecord 字段为 changeType(Integer)/amount/balanceAfter/orderId/description/createTime
// changeType 语义见 WalletServiceImpl: 1=接单收入 2=提现 4=管理员调整 6=提现失败退回
type WalletRecord = { changeType?: number; amount?: number; createTime?: string; description?: string }
// BUG-18: 后端 ErrandRider 返回 realName/id/userId/totalIncome，无头像字段
type RankingItem = { realName?: string; nickName?: string; id?: string; userId?: string; totalIncome?: number | string }

const profitData = reactive({
  canCashOut: 0,
  inCashOut: 0,
  alreadyCashOut: 0,
  todayProfit: 0,
  totalProfit: 0,
})

const rankingList = ref<RankingUser[]>([])

useLoad(() => {
  loadProfit()
  loadRanking()
})

const loadProfit = async () => {
  // BUG-10修复: 钱包接口失败时不再降级为积分余额（积分与骑手钱包量纲不同，
  // 把积分数值当"元"展示并允许提现是错误数据）。失败展示 0（提现按钮随之禁用）并提示。
  try {
    const balance = await walletApi.balance() as number
    profitData.canCashOut = Number(balance) || 0
  } catch {
    profitData.canCashOut = 0
    Taro.showToast({ title: t('钱包暂不可用'), icon: 'none' })
  }

  // BUG-9修复: 累计收益改用后端 /v1/wallet/income-total（服务端全量汇总，不再受流水前100条限制）
  try {
    const total = await walletApi.incomeTotal() as number
    profitData.totalProfit = Number(total) || 0
  } catch { /* 保持 0 */ }

  // BUG-9修复: 流水统计对齐 changeType 字段；今日收益使用本地日期
  //（toISOString 为 UTC，东八区 00:00–07:59 会把当天流水错记为昨天）
  try {
    const recordsRes = await walletApi.records(1, 100) as { list?: WalletRecord[] }
    const records = recordsRes?.list || []
    const now = new Date()
    const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
    let todayIncome = 0
    let grossWithdraw = 0
    let withdrawRefund = 0

    for (const r of records) {
      const amount = Number(r.amount || 0)
      const changeType = Number(r.changeType ?? -1)
      const createTime = String(r.createTime || '')
      if (changeType === 1 && amount > 0 && createTime.slice(0, 10) === today) {
        todayIncome += amount
      }
      if (changeType === 2 && amount < 0) {
        grossWithdraw += Math.abs(amount)
      }
      if (changeType === 6 && amount > 0) {
        withdrawRefund += amount
      }
    }
    profitData.todayProfit = todayIncome
    // 已累计提现 = 提现总额 - 提现失败退回
    profitData.alreadyCashOut = grossWithdraw - withdrawRefund
    // 提现中: 后端流水无状态字段（处理中/完成由微信回调写在 PayRecord 上），
    // 前端无法准确区分，待后端补充字段或专门接口后接入（待主控处理）
    profitData.inCashOut = 0
  } catch (e) {
    console.warn('收益明细加载失败', e)
  }
}

const loadRanking = async () => {
  try {
    // 闭环: 对接后端 /v1/wallet/profit-ranking 骑手收益排行榜
    const res = await walletApi.profitRanking({ page: 1, pageSize: 10 }) as { list?: RankingItem[] }
    const list = res?.list || []
    // BUG-18修复: 后端 ErrandRider 返回的是身份证实名 realName，直接展示存在隐私泄露风险；
    // 前端改为脱敏昵称"骑手_尾号4位"，不渲染 realName 原文，不伪造头像字段
    //（后端排行 VO 返回脱敏昵称+头像后可切换字段，待主控处理）
    rankingList.value = list.map((r: RankingItem) => ({
      nickName: r.nickName || maskRiderName(r),
      headimgUrl: '',
      totalProfit: Number(r.totalIncome || 0).toFixed(2),
    }))
  } catch {
    rankingList.value = []
  }
}

const maskRiderName = (r: RankingItem): string => {
  const tail = String(r.userId || r.id || '').slice(-4)
  return tail ? `${t('骑手')}_${tail}` : t('匿名骑手')
}

const handleWithdraw = () => {
  if (profitData.canCashOut <= 0) {
    Taro.showToast({ title: t('暂无可提现金额'), icon: 'none' })
    return
  }
  if (profitData.inCashOut > 0) {
    Taro.showToast({ title: t('已在提现流程中，请等待'), icon: 'none' })
    return
  }
  Taro.showModal({
    title: t('提现确认'),
    content: `可提现金额：${profitData.canCashOut} 元\n（微信抽取1%手续费，实际到账${(profitData.canCashOut * 0.99).toFixed(2)}元）`,
    success: async (res) => {
      if (res.confirm) {
        try {
          // M2修复: 实际调用后端提现接口
          await walletApi.withdraw(profitData.canCashOut, '跑腿收益提现')
          Taro.showToast({ title: t('提现请求已提交'), icon: 'success', duration: 1500 })
          profitData.inCashOut = profitData.canCashOut
          profitData.canCashOut = 0
        } catch (e) {
          Taro.showToast({ title: e instanceof Error ? e.message : t('提现失败'), icon: 'none' })
        }
      }
    },
  })
}

const showExplain = () => {
  Taro.showModal({
    title: t('提现说明'),
    content: t('由于微信抽取1%手续费，实际到账金额为显示金额的99%。提现申请提交后，将在1-3个工作日内到账。'),
    showCancel: false,
  })
}

const goMyOrders = (tab: number) => {
  Taro.navigateTo({ url: `/package_errand/pages/my-orders/index?tab=${tab}` })
}

const goErrandList = () => {
  Taro.navigateTo({ url: '/package_errand/pages/errand-list/index' })
}

const goPublish = () => {
  Taro.navigateTo({ url: '/package_errand/pages/errand-publish/index' })
}

// P0-1: 骑手申请/状态页（含审核中/通过/驳回展示）
const goRiderApply = () => {
  Taro.navigateTo({ url: '/package_errand/pages/rider-apply/index' })
}
</script>

<style lang="scss">
.my-center-page {
  min-height: 100vh;
  background: var(--bg-primary);
  padding-bottom: calc(40rpx + env(safe-area-inset-bottom));
}

/* 收益卡片 */
.profit-card {
  margin: 16rpx;
  border-radius: 20rpx;
  overflow: hidden;
  background: linear-gradient(135deg, #ffce0a, #edb01f);
  box-shadow: 0 4rpx 20rpx rgba(237, 176, 31, 0.3);

  &__top {
    padding: 32rpx;
  }

  &__label-row {
    display: flex;
    align-items: center;
    gap: 12rpx;
  }

  &__label {
    font-size: var(--fs-26);
    color: var(--warning);
  }

  &__help {
    width: 32rpx;
    height: 32rpx;
    line-height: 32rpx;
    text-align: center;
    border-radius: 50%;
    background: rgba(138, 109, 26, 0.2);
    color: var(--warning);
    font-size: var(--fs-22);
  }

  &__amount-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin: 16rpx 0;
  }

  &__amount-wrap {
    display: flex;
    align-items: baseline;
    gap: 8rpx;
  }

  &__amount {
    font-size: var(--fs-60);
    font-weight: 700;
    color: #5a4500;
  }

  &__unit {
    font-size: var(--fs-28);
    color: var(--warning);
  }

  &__withdraw-btn {
    background: #3a2c00;
    color: #fff;
    font-size: var(--fs-26);
    padding: 12rpx 40rpx;
    border-radius: 32rpx;
    border: none;
    line-height: 1.5;

    &[disabled] {
      background: rgba(58, 44, 0, 0.4);
      color: rgba(255, 255, 255, 0.6);
    }
  }

  &__sub-row {
    display: flex;
    justify-content: space-between;
  }

  &__sub {
    font-size: var(--fs-22);
    color: var(--warning);
  }
}

/* 统计卡片 */
.stats-row {
  display: flex;
  gap: 16rpx;
  margin: 0 16rpx;
}

.stats-card {
  flex: 1;
  background: var(--bg-card);
  border-radius: 16rpx;
  padding: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;

  &__label {
    font-size: var(--fs-24);
    color: var(--text-tertiary);
  }

  &__value-row {
    display: flex;
    align-items: baseline;
    gap: 4rpx;
  }

  &__value {
    font-size: var(--fs-48);
    font-weight: 700;
    color: var(--text-primary);
  }

  &__unit {
    font-size: var(--fs-24);
    color: var(--text-tertiary);
  }
}

/* 快捷入口 */
.quick-entry {
  display: flex;
  background: var(--bg-card);
  margin: 16rpx;
  border-radius: 16rpx;
  padding: 24rpx 0;

  &__item {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8rpx;

    &:active {
      opacity: 0.7;
    }
  }

  &__label {
    font-size: var(--fs-24);
    color: var(--text-secondary);
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
