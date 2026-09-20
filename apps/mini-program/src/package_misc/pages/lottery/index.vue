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
           普通用户仅参与（POST /v1/lottery/participate），开奖由创建者完成或到点自动开奖(V41)，
           开奖结果见中奖名单。已开奖/已截止/已取消时禁用参与。 -->
      <view class="lottery-page__pointer t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="participate">
        <text class="lottery-page__pointer-text">{{ pointerText }}</text>
      </view>
    </view>
    <!-- 参与提示 -->
    <view class="lottery-page__info">
      <text class="lottery-page__chances">{{ participateHint }}</text>
    </view>

    <!-- V41: 开奖状态条（未开奖/已开奖/已取消 + 预定开奖时间/实际开奖时间） -->
    <view v-if="myResult" class="lottery-page__status" :class="`lottery-page__status--${statusKind}`">
      <text class="lottery-page__status-label">{{ statusText }}</text>
      <text v-if="statusTimeText" class="lottery-page__status-time">{{ statusTimeText }}</text>
    </view>

    <!-- V41: 中奖核销码卡片（仅中奖者本人可见，大字展示供发奖方核对） -->
    <view v-if="myResult?.isWinner && myResult?.verifyCode" class="lottery-page__code-card">
      <view class="lottery-page__code-head">
        <view class="lottery-page__code-title u-inline-row"><view class="fi fi--xs fi-party" /><text>{{ t('恭喜中奖') }}</text></view>
        <text v-if="myResult.prizeName" class="lottery-page__code-prize">{{ myResult.prizeName }}</text>
      </view>
      <text class="lottery-page__code-value">{{ myResult.verifyCode }}</text>
      <text class="lottery-page__code-tip">{{ t('请向发奖方出示此核销码领取奖品') }}</text>
      <text v-if="isClaimed" class="lottery-page__code-claimed">✅ {{ t('奖品已领取') }}</text>
    </view>

    <!-- V41: 创建者核销入口 — 查看中奖名单并按码核销 -->
    <view v-if="myResult?.isCreator" class="lottery-page__creator">
      <view class="lottery-page__creator-head t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="toggleWinners">
        <text class="lottery-page__creator-title">{{ t('核销领奖') }}</text>
        <text class="lottery-page__creator-arrow">{{ showWinners ? '▲' : '▼' }}</text>
      </view>
      <view v-if="showWinners" class="lottery-page__creator-body">
        <text class="lottery-page__creator-tip">{{ t('让中奖者出示核销码，输入后核销') }}</text>
        <view v-for="w in winners" :key="w.recordId" class="lottery-page__winner-row">
          <view class="lottery-page__winner-info">
            <text class="lottery-page__winner-name">{{ w.prizeName || t('奖品') }}</text>
            <text class="lottery-page__winner-user">{{ w.userId }}</text>
          </view>
          <text v-if="w.prizeClaimed === 1" class="lottery-page__winner-claimed">{{ t('已核销') }}</text>
          <text v-else class="lottery-page__winner-verify-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="startVerify(w)">{{ t('核销') }}</text>
        </view>
        <view v-if="activeRecordId" class="lottery-page__verify-form">
          <input
            v-model="verifyCodeInput"
            class="lottery-page__verify-input"
            type="number"
            maxlength="6"
            :placeholder="t('6 位核销码')"
          />
          <button
            class="lottery-page__verify-btn"
            :disabled="verifyCodeInput.length !== 6 || verifying"
            @tap="handleVerify"
          >{{ t('确认核销') }}</button>
        </view>
        <view v-if="winners.length === 0" class="lottery-page__no-records">
          <text>{{ t('暂无中奖记录') }}</text>
        </view>
      </view>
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
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { lotteryApi, type LotteryMyResult, type LotteryWinnerItem } from '@/services/api'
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
// V41: 我的抽奖结果（状态/核销码/创建者标记）
const myResult = ref<LotteryMyResult | null>(null)
// V41: 创建者核销面板
const showWinners = ref(false)
const winners = ref<LotteryWinnerItem[]>([])
const activeRecordId = ref('')
const verifyCodeInput = ref('')
const verifying = ref(false)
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

const isDrawn = computed(() => myResult.value?.activityState === 1)
const isCancelled = computed(() => myResult.value?.activityState === 2)
// L-2 修复（v7-r2）: 截止窗口 — deadline 已过、到点自动开奖任务尚未执行的窗口内，
// 后端 participate 会拒绝（"抽奖已截止"），前端同步禁用参与并给出提示。
// 兼容 ISO（"2026-01-01T12:00:00"）与空格分隔两种序列化格式；解析失败按未截止（后端兜底校验）。
const isExpired = computed(() => {
  const dl = myResult.value?.deadline
  if (!dl) return false
  const ts = new Date(dl.includes('T') ? dl : dl.replace(' ', 'T')).getTime()
  return !Number.isNaN(ts) && ts <= Date.now()
})
const isClaimed = computed(() => myResult.value?.prizeClaimed === 1)
const canParticipate = computed(() =>
  !isDrawn.value && !isCancelled.value && !isExpired.value && !participated.value)

const pointerText = computed(() => {
  if (participated.value) return t('已参与')
  if (isDrawn.value) return t('已开奖')
  if (isCancelled.value) return t('已取消')
  if (isExpired.value) return t('已截止')
  return t('参与\n抽奖')
})

const participateHint = computed(() => {
  if (isDrawn.value) return t('已开奖，结果见中奖名单')
  if (isCancelled.value) return t('该抽奖已取消')
  if (participated.value) return t('已参与，等待开奖（到点自动开奖）')
  if (isExpired.value) return t('活动已截止，等待开奖')
  return t('点击参与抽奖')
})

const statusKind = computed(() => {
  if (isDrawn.value) return 'drawn'
  if (isCancelled.value) return 'cancelled'
  return 'pending'
})

const statusText = computed(() => {
  if (isDrawn.value) return t('已开奖')
  if (isCancelled.value) return t('已取消')
  return t('未开奖')
})

const statusTimeText = computed(() => {
  const r = myResult.value
  if (!r) return ''
  if (isDrawn.value && r.drawTime) {
    return `${t('开奖时间')}：${formatTime(r.drawTime)}`
  }
  if (r.deadline) {
    return `${t('预定开奖时间')}：${formatTime(r.deadline)}`
  }
  return ''
})

const formatTime = (value: string) => (value || '').slice(0, 16).replace('T', ' ')

// v8-r3 C 表 P0: 分享 — 开奖前"邀请参与"，开奖后仅中奖者分享"我中了xx奖"。
// 安全约束: 核销码（verifyCode）是领奖凭据，任何分享内容（标题/路径/图片）不得携带，
// 泄露会导致他人可冒领奖品；未开奖/非中奖者/未加载统一走邀请文案。
const buildLotteryShareTitle = (): string => {
  const r = myResult.value
  if (r?.activityState === 1 && r.isWinner) {
    const prize = (r.prizeName || '').trim()
    return prize
      ? `🎉 我中了「${prize}」，快来肥哥校园抽奖`
      : t('🎉 我中奖啦，快来肥哥校园抽奖')
  }
  return t('🎁 肥哥校园幸运抽奖进行中，点击参与，下一个中奖的就是你')
}

useShareAppMessage(() => ({
  title: buildLotteryShareTitle(),
  path: `/package_misc/pages/lottery/index?lotteryId=${lotteryId.value}`,
}))
useShareTimeline(() => ({
  title: buildLotteryShareTitle(),
  query: `lotteryId=${lotteryId.value}`,
}))

const loadLottery = async () => {
  try {
    const [prizeList, participatedRes, resultRes] = await Promise.all([
      // L-1 修复（v7-r2）: 奖品接口此前未挂 catch（如以 contentId 进入时同样会失败），
      // 单项 reject 会拖垮 Promise.all 整体 → 页面奖品/参与态/结果全空。
      // 改为独立降级：空列表 + 提示，不阻断其余内容加载。
      lotteryApi.prizes(lotteryId.value).catch(() => {
        Taro.showToast({ title: t('奖品列表加载失败'), icon: 'none' })
        return [] as unknown[]
      }),
      lotteryApi.checkParticipated(lotteryId.value).catch(() => ({ participated: false })),
      // V41: 结果接口失败（如路由参数为 contentId）不阻断页面其余内容
      lotteryApi.myResult(lotteryId.value).catch(() => null),
    ])
    // BUG-23修复: 奖品来自后端 LotteryPrize（prizeName）
    // V2-10修复: 图片字段为 prizeImage（原误读 prizeImg 恒 undefined，奖品图永远不展示）
    const raw = Array.isArray(prizeList) ? prizeList : []
    prizes.value = raw.map((p) => {
      const item = p as { prizeName?: string; prizeImage?: string }
      return { name: item?.prizeName || t('奖品'), image: item?.prizeImage || '' }
    })
    participated.value = !!(participatedRes as { participated?: boolean })?.participated
    myResult.value = resultRes
    if (participated.value && !myResult.value) {
      // checkParticipated 命中但 my-result 失败时保底参与态（状态未知按未开奖展示）
      myResult.value = { lotteryId: lotteryId.value, activityState: 0, participated: true, isWinner: false }
    }
  } catch (e) { console.warn('加载抽奖详情失败', e) }
}

const participate = async () => {
  if (joining.value) return
  // L-2 修复（v7-r2）: 不可参与时不再一律静默 return —
  // 已截止窗口内点击给出"活动已截止"提示；其余禁用态（已参与/已开奖/已取消）由
  // 指针文案与提示条表达，不重复打扰。
  if (!canParticipate.value) {
    if (isExpired.value && !participated.value && !isDrawn.value && !isCancelled.value) {
      Taro.showToast({ title: t('活动已截止'), icon: 'none' })
    }
    return
  }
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

// ==================== V41: 创建者核销 ====================

const toggleWinners = async () => {
  showWinners.value = !showWinners.value
  if (showWinners.value && winners.value.length === 0) {
    await loadWinners()
  }
}

const loadWinners = async () => {
  try {
    const list = await lotteryApi.winners(lotteryId.value)
    winners.value = Array.isArray(list) ? list : []
  } catch (e) {
    const msg = e instanceof Error ? e.message : ''
    Taro.showToast({ title: msg || t('加载中奖名单失败'), icon: 'none' })
  }
}

const startVerify = (w: LotteryWinnerItem) => {
  activeRecordId.value = w.recordId
  verifyCodeInput.value = ''
}

const handleVerify = async () => {
  const digits = verifyCodeInput.value.replace(/\D/g, '').slice(0, 6)
  if (digits.length !== 6 || verifying.value || !activeRecordId.value) return
  verifying.value = true
  try {
    await lotteryApi.verifyPrize(activeRecordId.value, digits)
    Taro.showToast({ title: t('核销成功'), icon: 'success' })
    verifyCodeInput.value = ''
    activeRecordId.value = ''
    // 刷新名单核销状态与本人结果（若创建者本人也中奖）
    await Promise.all([loadWinners(), lotteryApi.myResult(lotteryId.value).then((r) => { myResult.value = r }).catch(() => null)])
  } catch (e) {
    const msg = e instanceof Error ? e.message : ''
    Taro.showToast({ title: msg || t('核销失败'), icon: 'none' })
  } finally {
    verifying.value = false
  }
}
</script>

<style lang="scss">
.lottery-page {
  min-height: 100vh; background: linear-gradient(180deg, var(--danger), #ee5a6f); padding-bottom: env(safe-area-inset-bottom);
  &__wheel-container { display: flex; align-items: center; justify-content: center; padding: 60rpx 0; position: relative; }
  &__wheel { width: 500rpx; height: 500rpx; border-radius: 50%; background: var(--bg-card); position: relative; box-shadow: 0 8rpx 32rpx rgba(0,0,0,0.2); }
  &__prize { position: absolute; top: 50%; left: 50%; width: 0; height: 0; transform-origin: center; display: flex; flex-direction: column; align-items: center; }
  &__prize-name { font-size: var(--fs-20); color: var(--text-primary); white-space: nowrap; transform: translate(-50%, -60rpx); }
  &__prize-icon { font-size: var(--fs-32); transform: translate(-50%, -40rpx); }
  &__prize-img { width: 48rpx; height: 48rpx; border-radius: 8rpx; transform: translate(-50%, -40rpx); }
  &__pointer { position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%); width: 120rpx; height: 120rpx; background: #ffd700; border-radius: 50%; display: flex; align-items: center; justify-content: center; box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.3); z-index: 10; }
  &__pointer-text { font-size: var(--fs-24); color: var(--danger); font-weight: 700; text-align: center; white-space: pre-line; }
  &__info { text-align: center; padding: 16rpx; }
  &__chances { font-size: var(--fs-28); color: #fff; font-weight: 600; }
  // V41: 开奖状态条
  &__status { display: flex; align-items: center; justify-content: space-between; margin: 8rpx 16rpx 16rpx; padding: 20rpx 24rpx; background: rgba(255,255,255,0.92); border-radius: 16rpx; }
  &__status-label { font-size: var(--fs-28); font-weight: 700; color: var(--warning); }
  &__status--drawn &__status-label { color: var(--success); }
  &__status--cancelled &__status-label { color: var(--danger); }
  &__status-time { font-size: var(--fs-24); color: var(--text-secondary); }
  // V41: 中奖核销码卡片
  &__code-card { margin: 0 16rpx 16rpx; padding: 32rpx; background: var(--bg-card); border-radius: 20rpx; display: flex; flex-direction: column; align-items: center; gap: 16rpx; box-shadow: 0 8rpx 24rpx rgba(0,0,0,0.12); }
  &__code-head { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
  &__code-title { font-size: var(--fs-32); font-weight: 700; color: var(--danger); }
  &__code-prize { font-size: var(--fs-26); color: var(--text-secondary); }
  &__code-value { font-size: var(--fs-72); font-weight: 800; color: var(--text-primary); letter-spacing: 16rpx; font-family: 'Courier New', monospace; }
  &__code-tip { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__code-claimed { font-size: var(--fs-26); color: var(--success); font-weight: 600; }
  // V41: 创建者核销入口
  &__creator { margin: 0 16rpx 16rpx; background: var(--bg-card); border-radius: 16rpx; overflow: hidden; }
  &__creator-head { display: flex; align-items: center; justify-content: space-between; padding: 24rpx; }
  &__creator-title { font-size: var(--fs-28); font-weight: 700; color: var(--accent); }
  &__creator-arrow { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__creator-body { padding: 0 24rpx 24rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__creator-tip { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__winner-row { display: flex; align-items: center; justify-content: space-between; padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__winner-info { display: flex; flex-direction: column; gap: 4rpx; }
  &__winner-name { font-size: var(--fs-26); color: var(--text-primary); font-weight: 600; }
  &__winner-user { font-size: var(--fs-22); color: var(--text-tertiary); }
  &__winner-claimed { font-size: var(--fs-24); color: var(--success); }
  &__winner-verify-btn { font-size: var(--fs-24); color: #fff; background: var(--danger); border-radius: 24rpx; padding: 8rpx 28rpx; }
  &__verify-form { display: flex; align-items: center; gap: 16rpx; padding: 16rpx 0 0; }
  &__verify-input { flex: 1; height: 80rpx; background: var(--bg-primary); border-radius: 12rpx; text-align: center; font-size: var(--fs-36); font-weight: 700; letter-spacing: 8rpx; color: var(--text-primary); }
  &__verify-btn { width: 200rpx; height: 80rpx; line-height: 80rpx; border-radius: 40rpx; background: var(--accent); color: #fff; font-size: var(--fs-26); padding: 0; border: none; }
  &__records { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__records-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__record { display: flex; justify-content: space-between; padding: 12rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__record-prize { font-size: var(--fs-26); color: var(--accent); font-weight: 600; }
  &__record-time { font-size: var(--fs-22); color: var(--text-disabled); }
  &__no-records { text-align: center; padding: 32rpx; font-size: var(--fs-26); color: var(--text-disabled); }
}
</style>
