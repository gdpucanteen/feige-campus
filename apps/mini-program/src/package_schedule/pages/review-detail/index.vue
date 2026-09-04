<template>
  <view class="review-detail-page">
    <CustomNavBar :title="t('课程评价')" show-back />

    <!-- 课程信息 -->
    <view class="review-detail-page__course-card">
      <text class="review-detail-page__course-name">《{{ courseName }}》</text>
      <text class="review-detail-page__course-teacher">{{ t('任课老师') }}：{{ teacher }}</text>
    </view>

    <!-- 评价列表 -->
    <view class="review-detail-page__section-title">{{ t('课程评价') }}</view>
    <view v-if="commentList.length === 0" class="review-detail-page__empty">{{ t('暂无课程评价') }}</view>

    <view class="review-detail-page__comment-list">
      <view v-for="(comment, i) in commentList" :key="i" class="review-detail-page__comment">
        <view class="review-detail-page__comment-header">
          <text class="review-detail-page__comment-name">{{ comment.replaceName || comment.nickName || t('匿名用户') }}</text>
          <text class="review-detail-page__comment-time">{{ comment.createTime }}</text>
        </view>
        <!-- 旧评论 -->
        <view v-if="comment.commentText" class="review-detail-page__comment-text">{{ comment.commentText }}</view>
        <!-- 新评论 -->
        <view v-if="comment.commentArr && comment.commentArr.length > 0" class="review-detail-page__comment-arr">
          <view v-for="(item, idx) in comment.commentArr" :key="idx" class="review-detail-page__comment-arr-item">
            <text v-if="item.text" class="review-detail-page__comment-arr-label">{{ item.name }}：</text>
            <text v-if="item.text" class="review-detail-page__comment-arr-text">{{ item.text }}</text>
          </view>
        </view>
        <!-- 点赞 -->
        <view class="review-detail-page__comment-actions">
          <view class="review-detail-page__action" @tap="toggleLike(comment, 1)">
            <text>{{ comment.isLike === 1 ? '👍' : '👍' }}</text>
            <text class="review-detail-page__action-count">{{ comment.upNum || 0 }}</text>
          </view>
          <view class="review-detail-page__action" @tap="toggleLike(comment, 0)">
            <text>{{ comment.isUnlike === 1 ? '👎' : '👎' }}</text>
            <text class="review-detail-page__action-count">{{ comment.downNum || 0 }}</text>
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
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface CommentArrItem {
  text?: string
  name?: string
}

interface CommentItem {
  id?: string | number
  ratingId?: string | number
  scoreId?: string | number
  commentText?: string
  commentArr?: CommentArrItem[] | null
  isLike?: number
  isUnlike?: number
  upNum: number
  downNum: number
  replaceName?: string
  nickName?: string
  createTime?: string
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
    const list: CommentItem[] = Array.isArray(res) ? res : (res?.list || [])
    commentList.value = list.map((c) => ({
      ...c,
      commentArr: c.commentArr || (c.commentText ? null : []),
    }))
  } catch (e) { console.warn('加载评价详情失败', e) }
}

const toggleLike = async (comment: CommentItem, type: number) => {
  try {
    const scoreId = comment.ratingId || comment.id || comment.scoreId
    if (scoreId !== null && scoreId !== undefined) {
      await ratingApi.scoreLike(Number(scoreId))
    }
    if (type === 1) {
      if (comment.isLike === 1) {
        comment.isLike = 0
        comment.upNum--
      } else {
        comment.isLike = 1
        comment.upNum++
      }
    } else {
      if (comment.isUnlike === 1) {
        comment.isUnlike = 0
        comment.downNum--
      } else {
        comment.isUnlike = 1
        comment.downNum++
      }
    }
  } catch (e) { console.warn('加载评价详情失败', e) }
}

const goWrite = () => {
  Taro.navigateTo({ url: `/package_schedule/pages/review-add/index?id=${objectId.value}&name=${encodeURIComponent(courseName.value)}&teacher=${encodeURIComponent(teacher.value)}` })
}
</script>

<style lang="scss">
.review-detail-page { min-height: 100vh; background: #f5f5f5; padding-bottom: 160rpx; }
.review-detail-page__course-card { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.review-detail-page__course-name { font-size: 32rpx; font-weight: 700; color: #333; display: block; }
.review-detail-page__course-teacher { font-size: 26rpx; color: #666; display: block; margin-top: 8rpx; }
.review-detail-page__section-title { font-size: 30rpx; font-weight: 700; padding: 16rpx 24rpx; }
.review-detail-page__empty { text-align: center; padding: 80rpx; color: #999; font-size: 28rpx; }
.review-detail-page__comment-list { padding: 0 16rpx; }
.review-detail-page__comment { background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
.review-detail-page__comment-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12rpx; }
.review-detail-page__comment-name { font-size: 28rpx; font-weight: 600; color: #333; }
.review-detail-page__comment-time { font-size: 22rpx; color: #999; }
.review-detail-page__comment-text { font-size: 28rpx; color: #333; line-height: 1.6; }
.review-detail-page__comment-arr { margin-top: 8rpx; }
.review-detail-page__comment-arr-item { margin: 8rpx 0; font-size: 26rpx; }
.review-detail-page__comment-arr-label { font-weight: 600; color: #333; }
.review-detail-page__comment-arr-text { color: #666; }
.review-detail-page__comment-actions { display: flex; gap: 32rpx; margin-top: 16rpx; }
.review-detail-page__action { display: flex; align-items: center; gap: 8rpx; }
.review-detail-page__action-count { font-size: 24rpx; color: #999; }
.review-detail-page__bottom { position: fixed; bottom: 0; left: 0; right: 0; padding: 24rpx; background: #fff; box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.review-detail-page__write-btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
