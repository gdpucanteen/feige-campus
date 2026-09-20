<template>
  <view class="review-detail-page">
    <CustomNavBar :title="t('课程评价')" show-back />

    <!-- 课程信息 -->
    <view class="review-detail-page__course-card">
      <text class="review-detail-page__course-name">《{{ courseName }}》</text>
      <text v-if="teacher" class="review-detail-page__course-teacher">{{ t('任课老师') }}：{{ teacher }}</text>
    </view>

    <!-- 评价列表 -->
    <view class="review-detail-page__section-title">{{ t('课程评价') }}</view>
    <!-- V3-R2-2: 评分制式历史说明（不改数据，仅避免老评分被按 10 分制误读） -->
    <view class="review-detail-page__scale-hint">{{ SCALE_HINT }}</view>
    <view v-if="commentList.length === 0" class="review-detail-page__empty">{{ t('暂无课程评价') }}</view>

    <view class="review-detail-page__comment-list">
      <view v-for="(comment, i) in commentList" :key="i" class="review-detail-page__comment">
        <view class="review-detail-page__comment-header">
          <!-- BUG-8: UserRating 实体无昵称字段（仅 isAnonymous），统一匿名展示 -->
          <text class="review-detail-page__comment-name">{{ t('匿名用户') }}</text>
          <text class="review-detail-page__comment-time">{{ comment.createTime }}</text>
        </view>
        <view v-if="comment.comment" class="review-detail-page__comment-text">{{ comment.comment }}</view>
        <!-- P0-5: 统一 10 分制展示（后端 score 校验 0-10），标明量纲避免与 5 星制混淆 -->
        <view v-if="comment.score != null" class="review-detail-page__comment-score">{{ t('评分') }}：{{ comment.score }} / 10</view>
        <!-- 点赞/点踩 -->
        <view class="review-detail-page__comment-actions">
          <view class="review-detail-page__action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="toggleLike(comment, 1)">
            <!-- BUG-36修复: 选中态与未选中态区分显示 -->
            <text>{{ comment.liked ? '👍' : '🤍' }}</text>
            <text class="review-detail-page__action-count">{{ comment.likeCount || 0 }}</text>
          </view>
          <view class="review-detail-page__action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="toggleLike(comment, 0)">
            <text>{{ comment.disliked ? '💥' : '👎' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 写评价按钮 -->
    <view class="review-detail-page__bottom">
      <button class="review-detail-page__write-btn" @tap="goWrite">{{ t('写评价') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi, request } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

/** V3-R2-2: 评分制式历史说明（与 object-detail/reviews 同口径；i18n 缺失 key 时回退中文原文） */
const SCALE_HINT = t('2026-09 前的部分历史评分为 5 分制，其余为 10 分制')

/** 对齐后端 UserRating 实体字段（comment/likeCount/score/createTime） */
interface CommentItem {
  id?: string | number
  score?: number
  comment?: string
  likeCount?: number
  isAnonymous?: number
  image?: string
  createTime?: string
  /** 本地会话态：后端未返回当前用户点赞/点踩状态 */
  liked?: boolean
  disliked?: boolean
}

const courseName = ref('')
const teacher = ref('')
const objectId = ref('')
const commentList = ref<CommentItem[]>([])

useLoad(async (options) => {
  courseName.value = options?.name ? (() => { try { return decodeURIComponent(options.name) } catch { return options.name } })() : ''
  teacher.value = options?.teacher ? (() => { try { return decodeURIComponent(options.teacher) } catch { return options.teacher } })() : ''
  objectId.value = options?.id || ''
  await loadComments()
})

const loadComments = async () => {
  if (!objectId.value) return
  try {
    const res = await ratingApi.scoreList(parseInt(objectId.value)) as CommentItem[] | { list?: CommentItem[] }
    commentList.value = (Array.isArray(res) ? res : (res?.list || [])).map((c) => ({
      ...c,
      liked: false,
      disliked: false,
    }))
  } catch (e) { console.warn('加载评价详情失败', e) }
}

/** 点踩 — 后端已有 /score/{ratingId}/dislike 端点（services 层未封装，此处直接调用） */
const scoreDislike = (ratingId: number) =>
  request<void>({ url: `/v1/rating/score/${ratingId}/dislike`, method: 'POST' })

const toggleLike = async (comment: CommentItem, type: number) => {
  const scoreId = comment.id
  if (scoreId === null || scoreId === undefined) return
  try {
    if (type === 1) {
      // BUG-8修复: 点赞/点踩是不同端点，原实现点踩也调 like 接口导致服务端 likeCount 越点越+1
      await ratingApi.scoreLike(Number(scoreId))
      if (comment.disliked) comment.disliked = false
      comment.liked = !comment.liked
      comment.likeCount = Math.max(0, (comment.likeCount || 0) + (comment.liked ? 1 : -1))
    } else {
      await scoreDislike(Number(scoreId))
      if (comment.liked) {
        comment.liked = false
        comment.likeCount = Math.max(0, (comment.likeCount || 1) - 1)
      }
      comment.disliked = !comment.disliked
    }
  } catch (e) {
    const msg = (e as Error)?.message
    if (msg) Taro.showToast({ title: msg, icon: 'none' })
  }
}

const goWrite = () => {
  Taro.navigateTo({ url: `/package_schedule/pages/review-add/index?id=${objectId.value}&name=${encodeURIComponent(courseName.value)}&teacher=${encodeURIComponent(teacher.value)}` })
}

/** 分享脱敏：教师名只保留首字 + 固定「**」（不按真实字数打码，避免泄露姓名长度），空名返回空串 */
const maskTeacherForShare = (raw: string): string => {
  const name = (raw || '').trim()
  if (!name) return ''
  return name.length === 1 ? '*' : `${name[0]}**`
}

// 分享卡片：标题=《课程名》+ 脱敏教师名（超长截断 ≤40 字，空数据回退应用文案）。
// 隐私约束：完整教师名/评价正文不进标题；path 仅带 id + 编码课程名（落地页 useLoad 已接参，
// teacher 缺省时教师行由模板 v-if 自动隐藏），避免全名随转发链接扩散。
const buildReviewShareTitle = (): string => {
  const course = (courseName.value || '').trim()
  if (!course) return t('肥哥校园 · 课程评价')
  const short = course.length > 20 ? `${course.slice(0, 20)}…` : course
  const masked = maskTeacherForShare(teacher.value)
  return masked ? `《${short}》${masked}老师的课程评价` : `《${short}》的课程评价`
}

useShareAppMessage(() => ({
  title: buildReviewShareTitle(),
  path: `/package_schedule/pages/review-detail/index?id=${objectId.value}&name=${encodeURIComponent(courseName.value)}`,
}))
useShareTimeline(() => ({
  title: buildReviewShareTitle(),
  query: `id=${objectId.value}&name=${encodeURIComponent(courseName.value)}`,
}))
</script>

<style lang="scss">
.review-detail-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 160rpx; }
.review-detail-page__course-card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.review-detail-page__course-name { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); display: block; }
.review-detail-page__course-teacher { font-size: var(--fs-26); color: var(--text-secondary); display: block; margin-top: 8rpx; }
.review-detail-page__section-title { font-size: var(--fs-30); font-weight: 700; padding: 16rpx 24rpx; }
/* V3-R2-2: 历史评分制式说明 */
.review-detail-page__scale-hint { padding: 0 24rpx 8rpx; font-size: var(--fs-20); color: var(--text-tertiary); }
.review-detail-page__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.review-detail-page__comment-list { padding: 0 16rpx; }
.review-detail-page__comment { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
.review-detail-page__comment-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
.review-detail-page__comment-name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
.review-detail-page__comment-time { font-size: var(--fs-22); color: var(--text-tertiary); }
.review-detail-page__comment-text { font-size: var(--fs-28); color: var(--text-primary); line-height: 1.6; }
.review-detail-page__comment-score { margin-top: 8rpx; font-size: var(--fs-24); color: var(--warning); }
.review-detail-page__comment-arr { margin-top: 8rpx; }
.review-detail-page__comment-arr-item { margin: 8rpx 0; font-size: var(--fs-26); }
.review-detail-page__comment-arr-label { font-weight: 600; color: var(--text-primary); }
.review-detail-page__comment-arr-text { color: var(--text-secondary); }
.review-detail-page__comment-actions { display: flex; gap: 32rpx; margin-top: 16rpx; }
.review-detail-page__action { display: flex; align-items: center; gap: 8rpx; }
.review-detail-page__action-count { font-size: var(--fs-24); color: var(--text-tertiary); }
.review-detail-page__bottom { position: fixed; bottom: 0; left: 0; right: 0; padding: 24rpx; background: var(--bg-card); box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.review-detail-page__write-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
</style>
