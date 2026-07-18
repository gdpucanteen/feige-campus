<template>
  <view class="my-center-page">
    <CustomNavBar title="跑腿中心" show-back />

    <!-- 收益概览卡片 -->
    <view class="profit-card">
      <view class="profit-card__top">
        <view class="profit-card__label-row">
          <text class="profit-card__label">可提现金额</text>
          <text class="profit-card__help" @tap="showExplain">?</text>
        </view>
        <view class="profit-card__amount-row">
          <view class="profit-card__amount-wrap">
            <text class="profit-card__amount">{{ profitData.canCashOut }}</text>
            <text class="profit-card__unit">元</text>
          </view>
          <button
            class="profit-card__withdraw-btn"
            :disabled="profitData.canCashOut <= 0"
            @tap="handleWithdraw"
          >提现</button>
        </view>
        <view class="profit-card__sub-row">
          <text class="profit-card__sub">提现中：{{ profitData.inCashOut }} 元</text>
          <text class="profit-card__sub">已累计提现：{{ profitData.alreadyCashOut }} 元</text>
        </view>
      </view>
    </view>

    <!-- 今日/累计收益 -->
    <view class="stats-row">
      <view class="stats-card">
        <text class="stats-card__label">今日收益</text>
        <view class="stats-card__value-row">
          <text class="stats-card__value">{{ profitData.todayProfit }}</text>
          <text class="stats-card__unit">元</text>
        </view>
      </view>
      <view class="stats-card">
        <text class="stats-card__label">累计收益</text>
        <view class="stats-card__value-row">
          <text class="stats-card__value">{{ profitData.totalProfit }}</text>
          <text class="stats-card__unit">元</text>
        </view>
      </view>
    </view>

    <!-- 快捷入口 -->
    <view class="quick-entry">
      <view class="quick-entry__item" @tap="goMyOrders(0)">
        <text style="font-size: 44rpx">📦</text>
        <text class="quick-entry__label">我的发布</text>
      </view>
      <view class="quick-entry__item" @tap="goMyOrders(1)">
        <text style="font-size: 44rpx">🛵</text>
        <text class="quick-entry__label">我的接取</text>
      </view>
      <view class="quick-entry__item" @tap="goErrandList">
        <text style="font-size: 44rpx">🏠</text>
        <text class="quick-entry__label">跑腿大厅</text>
      </view>
      <view class="quick-entry__item" @tap="goPublish">
        <text style="font-size: 44rpx">➕</text>
        <text class="quick-entry__label">发布跑腿</text>
      </view>
    </view>

    <!-- 收益排行榜 -->
    <view class="ranking-card">
      <view class="ranking-card__title">
        <text>收益排行榜</text>
        <text class="ranking-card__subtitle">近30天</text>
      </view>
      <view class="ranking-card__header">
        <text class="ranking-card__col ranking-card__col--rank">排名</text>
        <text class="ranking-card__col ranking-card__col--user">用户</text>
        <text class="ranking-card__col ranking-card__col--amount">累计收益</text>
      </view>
      <view
        v-for="(user, index) in rankingList"
        :key="index"
        class="ranking-card__row"
      >
        <view class="ranking-card__col ranking-card__col--rank">
          <text v-if="index < 3" class="ranking-card__medal">{{ ['🥇', '🥈', '🥉'][index] }}</text>
          <text v-else class="ranking-card__rank-num">{{ index + 1 }}</text>
        </view>
        <view class="ranking-card__col ranking-card__col--user">
          <image
            v-if="user.headimgUrl"
            class="ranking-card__avatar"
            :src="user.headimgUrl"
            mode="aspectFill"
          />
          <view v-else class="ranking-card__avatar ranking-card__avatar--placeholder">
            <text>{{ (user.nickName || 'U')[0] }}</text>
          </view>
          <text class="ranking-card__name">{{ user.nickName || '匿名用户' }}</text>
        </view>
        <text class="ranking-card__col ranking-card__col--amount ranking-card__amount">
          {{ user.totalProfit }} 元
        </text>
      </view>
      <view v-if="rankingList.length === 0" class="ranking-card__empty">
        <text>暂无排行数据</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi, scoreApi, walletApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

const profitData = reactive({
  canCashOut: 0,
  inCashOut: 0,
  alreadyCashOut: 0,
  todayProfit: 0,
  totalProfit: 0,
})

const rankingList = ref<any[]>(([]))

useLoad(() => {
  loadProfit()
  loadRanking()
})

const loadProfit = async () => {
  try {
    // M2修复: 使用 walletApi.balance 获取骑手钱包余额
    try {
      const balance = await walletApi.balance() as number
      profitData.canCashOut = balance || 0
    } catch {
      // 降级使用 scoreApi.balance
      const balance = await scoreApi.balance() as number
      profitData.canCashOut = balance || 0
    }

    // D21修复: 通过钱包流水记录计算真实收益数据
    try {
      const recordsRes: any = await walletApi.records(1, 100)
      const records = recordsRes?.list || recordsRes || []
      const today = new Date().toISOString().slice(0, 10)
      let todayIncome = 0
      let totalIncome = 0
      let pendingWithdraw = 0
      let completedWithdraw = 0

      for (const r of records) {
        const amount = Number(r.changeAmount || r.amount || 0)
        const createTime = String(r.createTime || '')
        const type = r.type || r.recordType || ''
        if (amount > 0 && type !== 'withdraw') {
          totalIncome += amount
          if (createTime.slice(0, 10) === today) {
            todayIncome += amount
          }
        }
        if (type === 'withdraw' || r.description?.includes('提现')) {
          if (amount < 0) {
            if (r.state === 0 || r.state === 'pending') {
              pendingWithdraw += Math.abs(amount)
            } else if (r.state === 1 || r.state === 'completed') {
              completedWithdraw += Math.abs(amount)
            }
          }
        }
      }
      profitData.todayProfit = todayIncome
      profitData.totalProfit = totalIncome
      profitData.inCashOut = pendingWithdraw
      profitData.alreadyCashOut = completedWithdraw
    } catch (e) {
      console.warn('收益明细加载失败', e)
    }
  } catch {
    Taro.showToast({ title: '收益加载失败', icon: 'none' })
  }
}

const loadRanking = async () => {
  try {
    // 尝试通过 errandApi 获取排行数据
    // 如果后端没有专门的排行接口，使用空列表作为占位
    rankingList.value = []
  } catch {
    rankingList.value = []
  }
}

const handleWithdraw = () => {
  if (profitData.canCashOut <= 0) {
    Taro.showToast({ title: '暂无可提现金额', icon: 'none' })
    return
  }
  if (profitData.inCashOut > 0) {
    Taro.showToast({ title: '已在提现流程中，请等待', icon: 'none' })
    return
  }
  Taro.showModal({
    title: '提现确认',
    content: `可提现金额：${profitData.canCashOut} 元\n（微信抽取1%手续费，实际到账${(profitData.canCashOut * 0.99).toFixed(2)}元）`,
    success: async (res) => {
      if (res.confirm) {
        try {
          // M2修复: 实际调用后端提现接口
          await walletApi.withdraw(profitData.canCashOut, '跑腿收益提现')
          Taro.showToast({ title: '提现请求已提交', icon: 'success', duration: 1500 })
          profitData.inCashOut = profitData.canCashOut
          profitData.canCashOut = 0
        } catch (e: any) {
          Taro.showToast({ title: e?.message || '提现失败', icon: 'none' })
        }
      }
    },
  })
}

const showExplain = () => {
  Taro.showModal({
    title: '提现说明',
    content: '由于微信抽取1%手续费，实际到账金额为显示金额的99%。提现申请提交后，将在1-3个工作日内到账。',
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
</script>

<style lang="scss">
.my-center-page {
  min-height: 100vh;
  background: #f5f5f5;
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
    font-size: 26rpx;
    color: #8a6d1a;
  }

  &__help {
    width: 32rpx;
    height: 32rpx;
    line-height: 32rpx;
    text-align: center;
    border-radius: 50%;
    background: rgba(138, 109, 26, 0.2);
    color: #8a6d1a;
    font-size: 22rpx;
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
    font-size: 60rpx;
    font-weight: 700;
    color: #5a4500;
  }

  &__unit {
    font-size: 28rpx;
    color: #8a6d1a;
  }

  &__withdraw-btn {
    background: #3a2c00;
    color: #fff;
    font-size: 26rpx;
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
    font-size: 22rpx;
    color: #8a6d1a;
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
  background: #fff;
  border-radius: 16rpx;
  padding: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;

  &__label {
    font-size: 24rpx;
    color: #999;
  }

  &__value-row {
    display: flex;
    align-items: baseline;
    gap: 4rpx;
  }

  &__value {
    font-size: 48rpx;
    font-weight: 700;
    color: #1a1a1a;
  }

  &__unit {
    font-size: 24rpx;
    color: #999;
  }
}

/* 快捷入口 */
.quick-entry {
  display: flex;
  background: #fff;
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
    font-size: 24rpx;
    color: #666;
  }
}

/* 排行榜 */
.ranking-card {
  background: #fff;
  margin: 16rpx;
  border-radius: 16rpx;
  padding: 24rpx;

  &__title {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 20rpx;
  }

  &__subtitle {
    font-size: 22rpx;
    color: #ccc;
  }

  &__header {
    display: flex;
    padding: 12rpx 0;
    border-bottom: 1rpx solid #f5f5f5;
    font-size: 22rpx;
    color: #999;
  }

  &__row {
    display: flex;
    align-items: center;
    padding: 16rpx 0;
    border-bottom: 1rpx solid #f8f8f8;
  }

  &__col {
    display: flex;
    align-items: center;

    &--rank { width: 20%; justify-content: center; }
    &--user { width: 50%; gap: 12rpx; }
    &--amount { width: 30%; justify-content: flex-end; }
  }

  &__medal {
    font-size: 36rpx;
  }

  &__rank-num {
    font-size: 32rpx;
    font-weight: 600;
    color: #999;
  }

  &__avatar {
    width: 56rpx;
    height: 56rpx;
    border-radius: 50%;
    background: #f0f0f0;

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 24rpx;
      font-weight: 600;
      color: #fff;
      background: linear-gradient(135deg, #4f46e5, #7c3aed);
    }
  }

  &__name {
    font-size: 26rpx;
    color: #333;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__amount {
    font-size: 26rpx;
    font-weight: 600;
    color: #ff8c00;
  }

  &__empty {
    text-align: center;
    padding: 48rpx;
    font-size: 26rpx;
    color: #ccc;
  }
}

@media (prefers-color-scheme: dark) {
  .my-center-page { background: #121212; }
  .stats-card { background: #1e1e1e; }
  .stats-card__value { color: #f5f5f5; }
  .quick-entry { background: #1e1e1e; }
  .quick-entry__label { color: #aaa; }
  .ranking-card { background: #1e1e1e; }
  .ranking-card__header { border-bottom-color: #333; }
  .ranking-card__row { border-bottom-color: #2a2a2a; }
  .ranking-card__name { color: #f5f5f5; }
}
</style>
