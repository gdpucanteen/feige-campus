<template>
  <view class="cross-detail-page">
    <CustomNavBar :title="t('帖子详情')" show-back />

    <view v-if="loading" class="cross-detail-page__loading">{{ t('加载中...') }}</view>
    <view v-else-if="!detail" class="cross-detail-page__empty">{{ t('帖子不存在或已被删除') }}</view>
    <view v-else class="cross-detail-page__body">
      <!-- 用户信息 -->
      <!-- BUG-14修复: Content 实体无 nickName/headimgUrl/schoolName/userState，
           作者信息改为按 detail.userId 查询公开资料（/v1/user/profile/{userId}）-->
      <view class="cross-detail-page__user">
        <image v-if="detail.headimgUrl" class="cross-detail-page__avatar" :src="detail.headimgUrl" mode="aspectFill" />
        <text v-else class="cross-detail-page__avatar cross-detail-page__avatar--fallback">👤</text>
        <view class="cross-detail-page__user-info">
          <view class="cross-detail-page__user-name-row">
            <text class="cross-detail-page__user-name">{{ detail.nickName || t('匿名用户') }}</text>
          </view>
        </view>
        <view v-if="detail.userId && detail.isFollow === false" class="cross-detail-page__follow-btn" @tap="onFollow">{{ t('关注') }}</view>
      </view>

      <!-- 内容 -->
      <view class="cross-detail-page__content">
        <text class="cross-detail-page__content-text">{{ detail.contentText }}</text>
        <!-- BUG-14修复: 后端返回 mediaUrls（JSON/逗号分隔字符串），解析后渲染 -->
        <view v-if="mediaList.length > 0" class="cross-detail-page__images">
          <image
            v-for="(img, i) in mediaList"
            :key="i"
            :src="img"
            mode="aspectFill"
            class="cross-detail-page__content-img"
            @tap="previewImage(i)"
          />
        </view>
      </view>

      <!-- 底部信息 -->
      <view class="cross-detail-page__meta">
        <text class="cross-detail-page__time">{{ detail.createTime }}</text>
        <text class="cross-detail-page__plate">{{ t('来自') }}：{{ t('跨校广场') }}</text>
      </view>

      <view class="cross-detail-page__divider" />

      <!-- 评论区入口 -->
      <view class="cross-detail-page__comment-section" @tap="goComments">
        <text class="cross-detail-page__comment-title">{{ t('评论') }} {{ detail.commentNum || 0 }}</text>
        <text class="cross-detail-page__comment-arrow">›</text>
      </view>

      <!-- 操作栏 -->
      <view class="cross-detail-page__actions">
        <!-- BUG-14修复: 使用后端返回的 liked/upNum（原 isLike/likeNum 不存在，点赞数恒 0） -->
        <view class="cross-detail-page__action" @tap="toggleLike">
          <text>{{ detail.liked ? '❤️' : '🤍' }}</text>
          <text class="cross-detail-page__action-count">{{ detail.upNum || 0 }}</text>
        </view>
        <view class="cross-detail-page__action" @tap="goComments">
          <text>💬</text>
          <text class="cross-detail-page__action-count">{{ detail.commentNum || 0 }}</text>
        </view>
        <view class="cross-detail-page__action" @tap="onShare">
          <text>📤</text>
          <text class="cross-detail-page__action-count">{{ t('分享') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi, userApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
/** 对齐后端 Content 实体字段（liked/upNum/mediaUrls/commentNum），作者信息为前端补充 */
interface ContentDetail {
  userId?: string
  contentText?: string
  mediaUrls?: string | string[]
  createTime?: string
  commentNum?: number
  liked?: boolean
  upNum?: number
  nickName?: string
  headimgUrl?: string
  isFollow?: boolean
}

const detail = ref<ContentDetail | null>(null)
const mediaList = ref<string[]>([])
const contentId = ref('')

useLoad(async (options) => {
  contentId.value = options?.id || ''
  await loadDetail()
})

/** mediaUrls 为 JSON 数组串或逗号分隔串（BUG-14: 原 imageUrls 字段不存在，图片永不显示） */
const parseMediaUrls = (raw?: string | string[]): string[] => {
  if (!raw) return []
  if (Array.isArray(raw)) return raw.filter((x) => !!x)
  const text = String(raw).trim()
  if (!text) return []
  try {
    const parsed = JSON.parse(text)
    if (Array.isArray(parsed)) return parsed.filter((x) => typeof x === 'string' && x)
  } catch { /* 非 JSON，按逗号分隔 */ }
  return text.split(',').map((s) => s.trim()).filter(Boolean)
}

const loadDetail = async () => {
  if (!contentId.value) return
  loading.value = true
  try {
    const res = await contentApi.getDetail(contentId.value) as unknown as ContentDetail
    detail.value = res
    mediaList.value = parseMediaUrls(res?.mediaUrls)
    // 后端已在详情返回 liked 态，无需再查；作者信息按 userId 二次查询公开资料
    if (res?.userId) {
      loadAuthorInfo(res.userId)
    }
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const loadAuthorInfo = (userId: string) => {
  userApi.getProfile(userId).then((u) => {
    const info = u as unknown as { nickName?: string; nickname?: string; headimgUrl?: string }
    if (detail.value) {
      detail.value.nickName = info?.nickName || info?.nickname || ''
      detail.value.headimgUrl = info?.headimgUrl || ''
    }
  }).catch(() => { /* 作者资料加载失败按匿名展示 */ })
  userApi.checkFollow(userId).then((f) => {
    if (detail.value) detail.value.isFollow = !!f
  }).catch(() => { /* 关注态查询失败保持隐藏 */ })
}

const previewImage = (index: number) => {
  if (!mediaList.value.length) return
  Taro.previewImage({
    current: mediaList.value[index],
    urls: mediaList.value,
  })
}

const onFollow = async () => {
  if (!detail.value?.userId) return
  try {
    await userApi.follow(detail.value.userId)
    detail.value.isFollow = true
    Taro.showToast({ title: t('关注成功'), icon: 'success' })
  } catch (e) { console.warn('关注失败', e) }
}

const toggleLike = async () => {
  if (!detail.value) return
  try {
    await contentApi.like(contentId.value)
    // 后端 like 为切换语义；liked 初始值来自详情接口，本地同步翻转
    detail.value.liked = !detail.value.liked
    detail.value.upNum = Math.max(0, (detail.value.upNum || 0) + (detail.value.liked ? 1 : -1))
  } catch (e) { console.warn('点赞失败', e) }
}

const goComments = () => {
  Taro.navigateTo({ url: `/package_cross/pages/comments/index?id=${contentId.value}` })
}

const onShare = () => {
  Taro.showShareMenu({ withShareTicket: true } as Parameters<typeof Taro.showShareMenu>[0])
}
</script>

<style lang="scss">
.cross-detail-page { min-height: 100vh; background: #f5f5f5; padding-bottom: 120rpx; }
.cross-detail-page__loading, .cross-detail-page__empty { text-align: center; padding: 120rpx; color: #999; font-size: 28rpx; }
.cross-detail-page__body { background: #fff; border-radius: 16rpx; margin: 16rpx; padding: 24rpx; }
.cross-detail-page__user { display: flex; align-items: center; margin-bottom: 24rpx; }
.cross-detail-page__avatar { width: 80rpx; height: 80rpx; border-radius: 50%; background: #eee; }
.cross-detail-page__avatar--fallback { display: flex; align-items: center; justify-content: center; font-size: 44rpx; }
.cross-detail-page__user-info { flex: 1; margin-left: 20rpx; }
.cross-detail-page__user-name-row { display: flex; align-items: center; gap: 8rpx; }
.cross-detail-page__user-name { font-size: 30rpx; font-weight: 700; color: #333; }
.cross-detail-page__verified-tag { font-size: 20rpx; color: #4f46e5; background: #eef2ff; padding: 4rpx 12rpx; border-radius: 8rpx; }
.cross-detail-page__school-name { font-size: 24rpx; color: #999; display: block; margin-top: 4rpx; }
.cross-detail-page__follow-btn { background: #4f46e5; color: #fff; padding: 12rpx 28rpx; border-radius: 28rpx; font-size: 26rpx; }
.cross-detail-page__content { margin-bottom: 20rpx; }
.cross-detail-page__content-text { font-size: 30rpx; color: #333; line-height: 1.7; display: block; }
.cross-detail-page__images { display: flex; flex-wrap: wrap; gap: 8rpx; margin-top: 20rpx; }
.cross-detail-page__content-img { width: 220rpx; height: 220rpx; border-radius: 12rpx; }
.cross-detail-page__meta { display: flex; gap: 20rpx; font-size: 24rpx; color: #999; }
.cross-detail-page__divider { height: 1rpx; background: #f0f0f0; margin: 24rpx 0; }
.cross-detail-page__comment-section { display: flex; justify-content: space-between; align-items: center; padding: 16rpx 0; }
.cross-detail-page__comment-title { font-size: 30rpx; font-weight: 700; color: #333; }
.cross-detail-page__comment-arrow { font-size: 36rpx; color: #ccc; }
.cross-detail-page__actions { display: flex; justify-content: space-around; padding: 24rpx 0; border-top: 1rpx solid #f0f0f0; }
.cross-detail-page__action { display: flex; align-items: center; gap: 8rpx; }
.cross-detail-page__action-count { font-size: 26rpx; color: #666; }
</style>
