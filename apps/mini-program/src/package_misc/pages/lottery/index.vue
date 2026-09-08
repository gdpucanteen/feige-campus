<template>
  <view class="lottery-page">
    <CustomNavBar :title="t('幸运抽奖')" show-back />
    <!-- 奖品展示转盘 -->
    <view class="lottery-page__wheel-container">
      <view class="lottery-page__wheel">
      <view v-for="(prize, idx) in prizes" :key="idx" class="lottery-page__prize"
        :style="{ transform: `rotate(${(360 / prizes.length) * idx}deg) translateY(-200rpx)` }">
        <text class="lottery-page__prize-name">{{ prize.name }}</text>
        <!-- V2-10修复: 后端 LotteryPrize 实体字段为 prizeImage（原误读 prizeImg 恒 undefined），
             有奖品图时渲染图片，无图才回退 🎁 占位 -->
        <image v-if="prize.image" class="lottery-page__prize-img" :src="prize.image" mode="aspectFill" />
        <text v-else class="lottery-page__prize-icon">🎁</text>
      </view>
      </view>
      <!-- BUG-23修复: 后端 draw 接口是"创建者一次性开奖"（非创建者 403"无权开奖"，返回体也无
           prizeId/prizeName/won），原页面把它当用户即时抽奖用。改为"参与抽奖"交互：
           普通用户仅参与（POST /v1/lottery/participate），开奖由创建者完成，开奖结果见中奖名单。 -->
      <view class="lottery-page__pointer" @tap="participate">
        <text class="lottery-page__pointer-text">{{ participated ? t('已参与') : t('参与\n抽奖') }}</text>
      </view>
    </view>
    <!-- 参与提示 -->
    <view class="lottery-page__info">
      <text class="lottery-page__chances">{{ participated ? t('已参与，等待创建者开奖') : t('点击参与抽奖') }}</text>
    </view>
    <!-- 奖品/中奖名单 -->
    <view class="lottery-page__records">
      <text class="lottery-page__records-title">{{ t('奖品列表') }}</text>
      <view v-for="(prize, i) in prizes" :key="'p' + i" class="lottery-page__record">
        <text class="lottery-page__record-prize">{{ prize.name }}</text>
      </view>
      <view v-if="prizes.length === 0" class="lottery-page__no-records">
        <text>{{ t('暂无奖品信息') }}</text>
      </view>
      <view class="lottery-page__no-records">
        <text>{{ t('开奖结果以创建者开奖后公布的中奖名单为准') }}</text>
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
  name: string
  /** V2-10修复: 对齐后端 LotteryPrize.prizeImage 字段名 */
  image?: string
}

const { t } = useI18n()
const lotteryId = ref('')
const prizes = ref<PrizeItem[]>([])
const participated = ref(false)
const joining = ref(false)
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
    const [prizeList, participatedRes] = await Promise.all([
      lotteryApi.prizes(lotteryId.value),
      lotteryApi.checkParticipated(lotteryId.value).catch(() => ({ participated: false })),
    ])
    // BUG-23修复: 奖品来自后端 LotteryPrize（prizeName）
    // V2-10修复: 图片字段为 prizeImage（原误读 prizeImg 恒 undefined，奖品图永远不展示）
    const raw = Array.isArray(prizeList) ? prizeList : []
    prizes.value = raw.map((p) => {
      const item = p as { prizeName?: string; prizeImage?: string }
      return { name: item?.prizeName || t('奖品'), image: item?.prizeImage || '' }
    })
    participated.value = !!(participatedRes as { participated?: boolean })?.participated
  } catch (e) { console.warn('加载抽奖详情失败', e) }
}

const participate = async () => {
  if (joining.value || participated.value) return
  joining.value = true
  try {
    await lotteryApi.participate(lotteryId.value)
    participated.value = true
    Taro.showToast({ title: t('参与成功'), icon: 'success' })
  } catch (e) {
    const msg = e instanceof Error ? e.message : ''
    // 幂等: 已参与过按已参与处理
    if (msg.includes('已参与')) {
      participated.value = true
      Taro.showToast({ title: t('你已参与过该抽奖'), icon: 'none' })
    } else {
      Taro.showToast({ title: msg || t('参与失败'), icon: 'none' })
    }
  } finally {
    joining.value = false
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
  &__prize-img { width: 48rpx; height: 48rpx; border-radius: 8rpx; transform: translate(-50%, -40rpx); }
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
