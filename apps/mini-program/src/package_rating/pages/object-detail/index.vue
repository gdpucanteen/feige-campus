<template>
  <view class="rating-detail-page">
    <CustomNavBar :title="t('评分详情')" show-back />
    <!-- 对象信息 -->
    <view class="rating-detail-page__header">
      <view class="rating-detail-page__avatar">
        <image v-if="obj.objectImage" :src="obj.objectImage" mode="aspectFill" class="rating-detail-page__avatar-img" />
        <text v-else class="fs-48">{{ obj.objectName?.[0] || '?' }}</text>
      </view>
      <view class="rating-detail-page__info">
        <text class="rating-detail-page__name">{{ obj.objectName }}</text>
        <view class="rating-detail-page__score-bar">
          <text class="rating-detail-page__avg">⭐ {{ obj.averageScore != null ? Number(obj.averageScore).toFixed(1) + ' / 10' : t('暂无') }}</text>
          <text class="rating-detail-page__count">{{ obj.ratingCount || 0 }} 人评分</text>
        </view>
        <!-- V3-R2-2: 评分制式历史说明（不改数据，仅避免老评分被按 10 分制误读） -->
        <text class="rating-detail-page__scale-hint">{{ SCALE_HINT }}</text>
      </view>
    </view>

    <!-- 评分操作 -->
    <view class="rating-detail-page__rate-section">
      <text class="rating-detail-page__rate-label">{{ t('我来评分') }}</text>
      <!-- P0-5: 统一 10 分制 — 后端 rate() 校验 score 0-10 且 averageScore=AVG(score)，
           原 5 星制（提交 1-5 系统性拉低均值）已删除，picker 对齐 review-add -->
      <!-- V3-R2-3: 已评分用户展示只读"我的评分"，不再提供可重复提交的 picker -->
      <picker v-if="!alreadyRated" mode="selector" :range="scoreOptions" :value="myScore > 0 ? myScore - 1 : 0"
        @change="(e: PickerEvent) => myScore = scoreOptions[Number(e.detail.value)]">
        <view class="rating-detail-page__picker-value">
          {{ myScore > 0 ? `${myScore} / 10` : t('请选择总分（1-10分）') }}
        </view>
      </picker>
      <view v-else class="rating-detail-page__picker-value rating-detail-page__picker-value--readonly">
        {{ t('我的评分') }}：{{ myScore }} / 10
      </view>
      <textarea class="rating-detail-page__textarea" :placeholder="t('写下你的评价...')" :value="myComment"
        maxlength="200" :disabled="alreadyRated" @input="(e: any) => myComment = e.detail.value" />
      <button class="rating-detail-page__submit-btn" :disabled="submitting || alreadyRated" @tap="submitScore">
        {{ alreadyRated ? t('已评分') : (submitting ? t('提交中...') : t('提交评分')) }}
      </button>
    </view>

    <!-- 评分列表 -->
    <view class="rating-detail-page__list">
      <text class="rating-detail-page__list-title">{{ t('全部评价') }} ({{ scoreList.length }})</text>
      <view v-for="item in scoreList" :key="item.id" class="rating-detail-page__comment">
        <view class="rating-detail-page__comment-header">
          <text class="rating-detail-page__comment-user">{{ item.nickname || t('匿名用户') }}</text>
          <!-- P0-5: 10 分制数字展示（原 '★'.repeat(score) 在 score>5 时渲染异常） -->
          <text class="rating-detail-page__comment-score">{{ item.score }} / 10</text>
        </view>
        <text class="rating-detail-page__comment-text">{{ item.comment || t('该用户未填写评价') }}</text>
        <view class="rating-detail-page__comment-footer">
          <text class="rating-detail-page__comment-date">{{ item.createTime || '' }}</text>
          <text class="rating-detail-page__comment-like t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="likeScore(item.id)">
            👍 {{ item.likeCount || 0 }}
          </text>
        </view>
      </view>
      <view v-if="scoreList.length === 0" class="rating-detail-page__empty">
        <text>{{ t('暂无评价，快来抢沙发！') }}</text>
      </view>
    </view>

    <!-- T7.3: 分享海报入口 -->
    <view class="rating-detail-page__share-poster t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goSharePoster">
      <text class="rating-detail-page__share-poster-text">{{ t('生成分享海报') }}</text>
      <text class="rating-detail-page__share-poster-arrow">›</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi, ApiError } from '@/services/api'
import { useI18n } from 'vue-i18n'

interface RatingObjectDetail {
  id: number
  objectName: string
  objectImage?: string
  averageScore?: number
  ratingCount?: number
}

interface ScoreItem {
  id: number
  nickname?: string
  score: number
  comment?: string
  createTime?: string
  likeCount?: number
}

const { t } = useI18n()
const router = useRouter()
const obj = ref<RatingObjectDetail>({} as RatingObjectDetail)
const scoreList = ref<ScoreItem[]>([])
const myScore = ref(0)
const myComment = ref('')
const submitting = ref(false)
/** V3-R2-3: 已评分标记（后端 rate() 幂等拒绝重复评分） */
const alreadyRated = ref(false)

/** V3-R2-2: 评分制式历史说明（三处评分展示页共用文案口径；i18n 缺失 key 时回退中文原文） */
const SCALE_HINT = t('2026-09 前的部分历史评分为 5 分制，其余为 10 分制')

/** P0-5: 10 分制选项，对齐 review-add 与后端 score 0-10 校验 */
interface PickerEvent { detail: { value: string | number } }
const scoreOptions = Array.from({ length: 10 }, (_, i) => i + 1)

useLoad(() => {
  const id = Number(router.params.objectId)
  if (id) loadDetail(id)
})

const loadDetail = async (objectId: number) => {
  try {
    const [detail, scores] = await Promise.all([
      ratingApi.objectDetail(objectId),
      ratingApi.scoreList(objectId),
    ])
    obj.value = (detail || {}) as unknown as RatingObjectDetail
    scoreList.value = (scores || []) as ScoreItem[]
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  // V3-R2-3: 页面加载即查询"我的评分" — 已评则只读展示并禁用提交，不再等提交被拒后看通用错误。
  // 查询失败静默（保持可编辑，提交时后端幂等拦截兜底，错误经 ApiError.message 透出）
  try {
    const mine = await ratingApi.myRating(objectId)
    if (mine && typeof mine.score === 'number') {
      alreadyRated.value = true
      myScore.value = mine.score
      myComment.value = mine.comment || ''
    }
  } catch { /* 保持可编辑 */ }
}

const submitScore = async () => {
  if (myScore.value === 0) { Taro.showToast({ title: t('请先选择评分'), icon: 'none' }); return }
  submitting.value = true
  try {
    await ratingApi.score({
      objectId: obj.value.id,
      score: myScore.value,
      comment: myComment.value,
    })
    Taro.showToast({ title: t('评分成功'), icon: 'success' })
    alreadyRated.value = true
    loadDetail(obj.value.id)
  } catch (e) {
    // V3-R2-3: 透出后端具体原因（如"已评分过，不能重复评分"），不再统一"评分失败"
    Taro.showToast({ title: e instanceof ApiError && e.message ? e.message : t('评分失败'), icon: 'none' })
  }
  finally { submitting.value = false }
}

const likeScore = async (ratingId: number) => {
  try {
    await ratingApi.scoreLike(ratingId)
    Taro.showToast({ title: t('已点赞'), icon: 'success' })
    loadDetail(obj.value.id)
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

// T7.3: 跳转分享海报页
// 修复: 后端 RatingObject 实体字段为 id 而非 objectId
const goSharePoster = () => {
  if (!obj.value.id) return
  const params = `objectId=${obj.value.id}`
  Taro.navigateTo({
    url: `/package_rating/pages/share-poster/index?${params}`,
  })
}
</script>

<style lang="scss">
.rating-detail-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: env(safe-area-inset-bottom);
  &__header { display: flex; align-items: center; padding: 32rpx 24rpx; background: linear-gradient(135deg, var(--accent), var(--secondary)); }
  &__avatar { width: 120rpx; height: 120rpx; border-radius: 50%; background: rgba(255,255,255,0.3); display: flex; align-items: center; justify-content: center; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__info { margin-left: 24rpx; }
  &__name { font-size: var(--fs-36); font-weight: 700; color: #fff; }
  &__score-bar { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__avg { font-size: var(--fs-28); color: #ffd700; font-weight: 600; }
  &__count { font-size: var(--fs-24); color: rgba(255,255,255,0.8); }
  /* V3-R2-2: 历史评分制式说明 */
  &__scale-hint { display: block; margin-top: 8rpx; font-size: var(--fs-20); color: rgba(255,255,255,0.65); }
  &__rate-section { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__rate-label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__picker-value { height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 16rpx; font-size: var(--fs-26); color: var(--text-primary); display: flex; align-items: center; margin-bottom: 16rpx;
    /* V3-R2-3: 已评分只读态 */
    &--readonly { color: var(--warning); font-weight: 600; }
  }
  &__textarea { width: 100%; height: 120rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 16rpx; font-size: var(--fs-26); box-sizing: border-box; }
  &__submit-btn { width: 100%; height: 80rpx; background: var(--accent); color: #fff; border-radius: 40rpx; font-size: var(--fs-28); border: none; margin-top: 16rpx; }
  &__list { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__list-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__comment { padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__comment-header { display: flex; justify-content: space-between; align-items: center; }
  &__comment-user { font-size: var(--fs-26); font-weight: 600; color: var(--text-primary); }
  &__comment-score { font-size: var(--fs-24); color: var(--warning); }
  &__comment-text { display: block; font-size: var(--fs-26); color: var(--text-secondary); margin: 8rpx 0; }
  &__comment-footer { display: flex; justify-content: space-between; }
  &__comment-date { font-size: var(--fs-22); color: var(--text-disabled); }
  &__comment-like { font-size: var(--fs-22); color: var(--accent); }
  &__empty { text-align: center; padding: 48rpx; font-size: var(--fs-26); color: var(--text-disabled); }
  &__share-poster {
    display: flex; align-items: center; justify-content: space-between;
    background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx;
    border: 1rpx solid var(--border-light);
  }
  &__share-poster-text { font-size: var(--fs-28); color: var(--accent, var(--accent)); font-weight: 600; }
  &__share-poster-arrow { font-size: var(--fs-32); color: var(--text-disabled); }
}
</style>
