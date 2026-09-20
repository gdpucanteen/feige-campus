<template>
  <view class="rate-page">
    <CustomNavBar :title="pageTitle" show-back />
    <view v-if="loading" class="rate-loading"><text>{{ t('加载中...') }}</text></view>
    <!-- 已评价态：展示我的评价，不允许重复提交（后端 rateErrand 幂等兜底） -->
    <view v-else-if="mine" class="rate-card">
      <text class="rate-card__title">{{ t('您已评价过此订单') }}</text>
      <view class="rate-card__stars"><text class="rate-stars--readonly">{{ starsOf(mine.score) }}</text></view>
      <view v-if="parsedMyTags.length" class="rate-tags">
        <text v-for="tag in parsedMyTags" :key="tag" class="rate-tags__item">{{ tag }}</text>
      </view>
      <text v-if="mine.content" class="rate-card__content">{{ mine.content }}</text>
      <button class="rate-submit" @tap="goBack">{{ t('返回') }}</button>
    </view>
    <!-- 评价表单（V40 起双向: 发布者评骑手 / 骑手评发布者，后端按评价人身份推断方向并校验 FINISHED + 幂等） -->
    <view v-else class="rate-card">
      <text class="rate-card__hint">{{ t('对本次跑腿服务打分吧（1-5星）') }}</text>
      <view class="rate-stars">
        <text
          v-for="n in 5"
          :key="n"
          :class="['rate-stars__star', { 'rate-stars__star--on': n <= score }]"
          class="t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="score = n">★</text>
        <text class="rate-stars__num">{{ score }} / 5</text>
      </view>
      <view class="rate-tags">
        <text
          v-for="tag in tagOptions"
          :key="tag"
          :class="['rate-tags__item', { 'rate-tags__item--on': selectedTags.includes(tag) }]"
          class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="toggleTag(tag)">{{ t(tag) }}</text>
      </view>
      <textarea
        v-model="content"
        class="rate-textarea"
        :maxlength="500"
        :placeholder="t('说说这次的体验（选填，500字内）')"
        placeholder-class="rate-textarea__ph"
      />
      <button class="rate-submit" :disabled="submitting" @tap="submit">{{ t('提交评价') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import type { ErrandRatingVO } from '@/services/api/errand'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

/**
 * 评价标签选项 — V40 双向: 按评价方向区分
 * - 发布者评骑手（默认）: 准时/礼貌/迅速/态度好
 * - 骑手评发布者（role=rider）: 描述相符/沟通愉快/准时/取件顺利
 */
const RIDER_TAG_OPTIONS = ['准时', '礼貌', '迅速', '态度好'] as const
const PUBLISHER_TAG_OPTIONS = ['描述相符', '沟通愉快', '准时', '取件顺利'] as const

const orderId = ref('')
const loading = ref(true)
const submitting = ref(false)
const score = ref(5)
const selectedTags = ref<string[]>([])
const content = ref('')
/** 当前用户对该订单的既有评价（已评价态） */
const mine = ref<ErrandRatingVO | null>(null)
/**
 * V40: 评价方向 — role=publisher 发布者评骑手（默认）/ role=rider 骑手评发布者。
 * 仅影响文案与标签；方向鉴权由后端按评价人身份与订单 applicantId/publisherId 推断。
 */
const role = ref<'publisher' | 'rider'>('publisher')
const pageTitle = computed(() => (role.value === 'rider' ? t('评价发布者') : t('评价骑手')))
const tagOptions = computed(() => (role.value === 'rider' ? PUBLISHER_TAG_OPTIONS : RIDER_TAG_OPTIONS))

const parsedMyTags = computed(() => {
  if (!mine.value?.tags) return []
  try {
    const arr = JSON.parse(mine.value.tags)
    return Array.isArray(arr) ? arr.filter((x: unknown) => typeof x === 'string' && x) : []
  } catch {
    return [mine.value.tags]
  }
})

const starsOf = (n: number) => '★'.repeat(Math.min(Math.max(n, 0), 5)) || '—'

useLoad((options) => {
  orderId.value = options?.id || ''
  // V40: 评价方向 — 详情页骑手入口/我的接取列表带 role=rider；非法取值回退发布者方向
  if (options?.role === 'rider' || options?.role === 'publisher') {
    role.value = options.role
  }
  if (!orderId.value) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    loading.value = false
    return
  }
  loadMine()
})

/** 已评价过则展示既有评价（幂等：后端 SETNX + DB 查重会拒绝重复评价） */
const loadMine = async () => {
  try {
    const list = await errandApi.ratings(orderId.value) as unknown as ErrandRatingVO[]
    mine.value = list.find((r) => r.raterId === auth.user?.id) || null
  } catch {
    mine.value = null
  } finally {
    loading.value = false
  }
}

const toggleTag = (tag: string) => {
  selectedTags.value = selectedTags.value.includes(tag)
    ? selectedTags.value.filter((x) => x !== tag)
    : [...selectedTags.value, tag]
}

const submit = async () => {
  if (submitting.value) return
  if (score.value < 1 || score.value > 5) {
    Taro.showToast({ title: t('评分范围1-5星'), icon: 'none' })
    return
  }
  submitting.value = true
  try {
    await errandApi.rate(orderId.value, {
      score: score.value,
      tags: selectedTags.value.length ? JSON.stringify(selectedTags.value) : undefined,
      content: content.value.trim() || undefined,
    })
    Taro.showToast({ title: t('评价成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack({ delta: 1 }), 800)
  } catch (e) {
    Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}

const goBack = () => Taro.navigateBack({ delta: 1 })
</script>

<style lang="scss">
.rate-page { min-height: 100vh; background: var(--bg-primary); }
.rate-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: var(--text-tertiary); font-size: var(--fs-28); }
.rate-card {
  background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 40rpx 32rpx;
  display: flex; flex-direction: column; gap: 28rpx;
}
.rate-card__title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
.rate-card__hint { font-size: var(--fs-26); color: var(--text-secondary); }
.rate-card__content { font-size: var(--fs-26); color: var(--text-secondary); line-height: 1.6; }
.rate-stars { display: flex; align-items: center; gap: 8rpx; }
.rate-stars__star { font-size: var(--fs-64); color: var(--border-color); }
.rate-stars__star--on { color: #ffb400; }
.rate-stars__num { margin-left: 16rpx; font-size: var(--fs-26); color: var(--text-tertiary); }
.rate-stars--readonly { font-size: var(--fs-40); color: #ffb400; letter-spacing: 6rpx; }
.rate-tags { display: flex; flex-wrap: wrap; gap: 16rpx; }
.rate-tags__item {
  font-size: var(--fs-24); color: var(--text-secondary); background: var(--bg-primary);
  padding: 10rpx 28rpx; border-radius: 28rpx; border: 1rpx solid transparent;
}
.rate-tags__item--on { color: var(--accent); background: var(--accent-bg); border-color: var(--accent); }
.rate-textarea {
  width: 100%; min-height: 200rpx; background: var(--bg-primary); border-radius: 12rpx;
  padding: 20rpx; font-size: var(--fs-26); box-sizing: border-box;
}
.rate-textarea__ph { color: var(--text-disabled); }
.rate-submit {
  width: 100%; height: 88rpx; background: var(--accent); color: #fff;
  border-radius: 44rpx; font-size: var(--fs-32); border: none;
}
.rate-submit[disabled] { opacity: 0.6; }
</style>
