<template>
  <view class="lottery-page">
    <CustomNavBar :title="t('幸运抽奖')" show-back />
    <!-- 奖品转盘 -->
    <view class="lottery-page__wheel-container">
      <view class="lottery-page__wheel" :style="{ transform: `rotate(${rotation}deg)`, transition: spinning ? 'transform 3s cubic-bezier(0.17, 0.67, 0.12, 0.99)' : 'none' }">
        <view v-for="(prize, idx) in prizes" :key="prize.id" class="lottery-page__prize"
          :style="{ transform: `rotate(${(360 / prizes.length) * idx}deg) translateY(-200rpx)` }">
          <text class="lottery-page__prize-name">{{ prize.name }}</text>
          <text class="lottery-page__prize-icon">{{ prize.icon || '🎁' }}</text>
        </view>
      </view>
      <view class="lottery-page__pointer" @tap="draw">
        <text class="lottery-page__pointer-text">{{ spinning ? t('抽奖中') : t('立即\n抽奖') }}</text>
      </view>
    </view>
    <!-- 剩余次数 -->
    <view class="lottery-page__info">
      <text class="lottery-page__chances">{{ t('剩余抽奖次数') }}: {{ chances }}</text>
    </view>
    <!-- 中奖记录 -->
    <view class="lottery-page__records">
      <text class="lottery-page__records-title">{{ t('中奖记录') }}</text>
      <view v-for="record in records" :key="record.id" class="lottery-page__record">
        <text class="lottery-page__record-prize">{{ record.prizeName }}</text>
        <text class="lottery-page__record-time">{{ record.createTime }}</text>
      </view>
      <view v-if="records.length === 0" class="lottery-page__no-records">
        <text>{{ t('暂无中奖记录') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { lotteryApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

interface PrizeItem {
  id: string
  name: string
  icon?: string
}

interface LotteryRecord {
  id: number
  prizeName: string
  createTime: string
}

const { t } = useI18n()
// 修复V7: useRouter() 在 Taro 中只在 useLoad 回调内可用，顶层调用可能取空值
const lotteryId = ref('')
const prizes = ref<PrizeItem[]>([
  { id: '1', name: t('一等奖'), icon: '🏆' },
  { id: '2', name: t('二等奖'), icon: '🥈' },
  { id: '3', name: t('三等奖'), icon: '🥉' },
  { id: '4', name: t('谢谢参与'), icon: '😅' },
  { id: '5', name: t('幸运奖'), icon: '🍀' },
  { id: '6', name: t('再来一次'), icon: '🔄' },
])
const chances = ref(3)
const spinning = ref(false)
const rotation = ref(0)
const records = ref<LotteryRecord[]>([])
// MP-LOTTERY-02修复: drawTimer 提到组件顶层，onUnmounted 只注册一次
let drawTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (drawTimer) clearTimeout(drawTimer)
})

useLoad((options) => {
  // 修复V7: 从 useLoad 回调的 options 中获取路由参数
  lotteryId.value = options?.lotteryId || options?.contentId || ''
  if (lotteryId.value) loadLottery()
})

const loadLottery = async () => {
  try {
    const [prizeList, participated] = await Promise.all([
      lotteryApi.prizes(lotteryId.value),
      lotteryApi.checkParticipated(lotteryId.value).catch(() => ({ participated: false })),
    ])
    if (prizeList && prizeList.length > 0) prizes.value = prizeList as unknown as PrizeItem[]
    if (participated.participated) chances.value = 0
  } catch (e) { console.warn('加载抽奖详情失败', e) }
}

const draw = async () => {
  if (spinning.value || chances.value <= 0) return
  spinning.value = true
  try {
    const res = await lotteryApi.draw(lotteryId.value)
    const winIdx = prizes.value.findIndex(p => p.id === (res?.prizeId as string))
    const targetAngle = winIdx >= 0 ? (360 / prizes.value.length) * winIdx : 0
    rotation.value += 360 * 5 + (360 - targetAngle)
    chances.value--

    // MP-LOTTERY-02修复: 使用顶层 drawTimer 变量，不再每次注册 onUnmounted
    drawTimer = setTimeout(() => {
      spinning.value = false
      if (res?.prizeName) {
        records.value.unshift({ id: Date.now(), prizeName: res.prizeName as string, createTime: new Date().toLocaleString() })
        Taro.showModal({ title: t('🎉 恭喜中奖'), content: `${t('你获得了')}「${res.prizeName as string}」`, showCancel: false })
      } else {
        Taro.showToast({ title: t('谢谢参与'), icon: 'none' })
      }
    }, 3100)
  } catch {
    spinning.value = false
    Taro.showToast({ title: t('抽奖失败'), icon: 'none' })
  }
}
</script>

<style lang="scss">
.lottery-page {
  min-height: 100vh; background: linear-gradient(180deg, #ff6b6b, #ee5a6f); padding-bottom: env(safe-area-inset-bottom);
  &__wheel-container { display: flex; align-items: center; justify-content: center; padding: 60rpx 0; position: relative; }
  &__wheel { width: 500rpx; height: 500rpx; border-radius: 50%; background: #fff; position: relative; box-shadow: 0 8rpx 32rpx rgba(0,0,0,0.2); }
  &__prize { position: absolute; top: 50%; left: 50%; width: 0; height: 0; transform-origin: center; display: flex; flex-direction: column; align-items: center; }
  &__prize-name { font-size: 20rpx; color: #333; white-space: nowrap; transform: translate(-50%, -60rpx); }
  &__prize-icon { font-size: 32rpx; transform: translate(-50%, -40rpx); }
  &__pointer { position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%); width: 120rpx; height: 120rpx; background: #ffd700; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.3); z-index: 10; }
  &__pointer-text { font-size: 24rpx; color: #ff4d4f; font-weight: 700; text-align: center; white-space: pre-line; }
  &__info { text-align: center; padding: 16rpx; }
  &__chances { font-size: 28rpx; color: #fff; font-weight: 600; }
  &__records { background: #fff; margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__records-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__record { display: flex; justify-content: space-between; padding: 12rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__record-prize { font-size: 26rpx; color: #4f46e5; font-weight: 600; }
  &__record-time { font-size: 22rpx; color: #ccc; }
  &__no-records { text-align: center; padding: 32rpx; font-size: 26rpx; color: #ccc; }
}
</style>
