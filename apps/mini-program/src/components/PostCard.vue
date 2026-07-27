<template>
  <!-- PostCard组件 — 性能优化: 图片懒加载+触觉反馈+数字格式化 -->
  <view
    class="post-card"
    @tap="handleTap"
    @longpress="handleLongPress"
  >
    <!-- 封面图 -->
    <image
      v-if="content.coverUrl"
      class="post-card__cover"
      :src="formatImageUrl(content.coverUrl)"
      mode="aspectFill"
      lazy-load
      @error="onImageError"
    />
    <view class="post-card__body">
      <!-- 标题（最多2行） -->
      <text class="post-card__title">
        {{ content.title }}
      </text>
      <!-- 正文摘要（最多2行） -->
      <text class="post-card__content">
        {{ content.contentText }}
      </text>
      <!-- 图片组（最多3张） -->
      <view
        v-if="imageList.length"
        class="post-card__images"
      >
        <image
          v-for="(img, i) in displayImages"
          :key="i"
          class="post-card__img"
          :src="formatImageUrl(img)"
          mode="aspectFill"
          lazy-load
          @tap.stop="previewImage(i)"
        />
        <view
          v-if="imageList.length > 3"
          class="post-card__img-more"
        >
          +{{ imageList.length - 3 }}
        </view>
      </view>
      <!-- 底部 -->
      <view class="post-card__footer">
        <view
          class="post-card__author"
          @tap.stop="goUserHome"
        >
          <image
            v-if="content.headimgUrl"
            class="post-card__avatar"
            :src="formatImageUrl(content.headimgUrl)"
            mode="aspectFill"
            lazy-load
          />
          <view
            v-else
            class="post-card__avatar post-card__avatar--placeholder"
          >
            <text>{{ (content.nickName || t('匿名'))[0] }}</text>
          </view>
          <text class="post-card__name">
            {{ content.nickName || t('匿名用户') }}
          </text>
          <text
            v-if="content.plateName"
            class="post-card__plate"
          >
            · {{ content.plateName }}
          </text>
        </view>
        <view class="post-card__stats">
          <text
            class="post-card__stat"
            :class="{ 'post-card__stat--liked': isLiked }"
            @tap.stop="handleLike"
          >
            {{ isLiked ? '❤️' : '🤍' }} {{ formatNum(upNum) }}
          </text>
          <text class="post-card__stat">
            💬 {{ formatNum(content.commentNum) }}
          </text>
          <text
            class="post-card__stat"
            :class="{ 'post-card__stat--collected': isCollected }"
            @tap.stop="handleCollect"
          >
            {{ isCollected ? '📌' : '🔖' }} {{ formatNum(collectNum) }}
          </text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { computed, ref } from 'vue'
import { contentApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// 类型定义: 帖子卡片数据结构
export interface PostCardContent {
  contentId: string
  userId?: string
  title: string
  contentText: string
  contentUrl?: string | string[]
  coverUrl?: string
  headimgUrl?: string
  nickName?: string
  plateName?: string
  upNum: number
  commentNum: number
  forwardNum?: number
  isLiked: boolean
  isCollected?: boolean
}

const props = defineProps<{ content: PostCardContent }>()
const emit = defineEmits(['like', 'collect'])

// M2修复: 不直接修改props，使用本地响应式状态做乐观更新
const isLiked = ref(props.content.isLiked)
const upNum = ref(props.content.upNum || 0)
// B6修复: 收藏状态本地管理
const isCollected = ref(props.content.isCollected || false)
const collectNum = ref(props.content.forwardNum || 0)

// 图片URL格式化（OSS CDN优化）
const formatImageUrl = (url: string): string => {
  if (!url) return ''
  // 如果是OSS图片，添加缩略图参数
  if (url.includes('aliyuncs.com') || url.includes('oss')) {
    return `${url}?x-oss-process=image/resize,w_300,h_300/quality,q_80/format,webp`
  }
  return url
}

// 解析帖子中的图片列表
const imageList = computed<string[]>(() => {
  if (!props.content.contentUrl) return []
  try {
    return typeof props.content.contentUrl === 'string'
      ? JSON.parse(props.content.contentUrl)
      : props.content.contentUrl
  } catch {
    return []
  }
})

// 只展示前3张
const displayImages = computed(() => imageList.value.slice(0, 3))

// 数字格式化：>999显示1k+，>9999显示1w+
const formatNum = (num: number): string => {
  if (num >= 10000) return (num / 10000).toFixed(1) + 'w'
  if (num >= 1000) return (num / 1000).toFixed(1) + 'k'
  return String(num || 0)
}

// 图片加载失败
const onImageError = () => {
  console.warn('图片加载失败: t(', props.content.contentId)
}

// 跳转帖子详情
const handleTap = () => {
  Taro.navigateTo({ url: `/pages/content-detail/index?id=${props.content.contentId}` })
}

// 长按弹出操作菜单
const handleLongPress = () => {
  Taro.showActionSheet({
    itemList: [')举报', '复制链接', '不感兴趣'],
    success: (res) => {
      switch (res.tapIndex) {
        case 0:
          Taro.navigateTo({ url: `/pages/content-detail/index?id=${props.content.contentId}&action=report` })
          break
        case 1:
          Taro.setClipboardData({ data: `/pages/content-detail/index?id=${props.content.contentId}`, success: () => Taro.showToast({ title: t('链接已复制'), icon: 'none', duration: 800 }) })
          break
        case 2:
          // 修复: t('不感兴趣')不应触发collect事件，改为提示
          Taro.showToast({ title: t('已减少推荐'), icon: 'none', duration: 800 })
          break
      }
    }
  })
}

// 点赞
const handleLike = async () => {
  try {
    // 触觉反馈
    Taro.vibrateShort({ type: 'light' })
    await contentApi.like(props.content.contentId)
    // M2修复: 使用本地状态更新，不直接修改props
    isLiked.value = !isLiked.value
    upNum.value = (upNum.value || 0) + (isLiked.value ? 1 : -1)
    if (upNum.value < 0) upNum.value = 0
    emit('like', props.content.contentId)
    // B3修复: 使用更新后的 isLiked.value 而非旧的 props.content.isLiked
    Taro.showToast({ title: isLiked.value ? t('点赞成功') : t('已取消'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

// B6修复: 收藏功能实现
const handleCollect = async () => {
  try {
    Taro.vibrateShort({ type: 'light' })
    await contentApi.collect(props.content.contentId)
    isCollected.value = !isCollected.value
    collectNum.value = (collectNum.value || 0) + (isCollected.value ? 1 : -1)
    if (collectNum.value < 0) collectNum.value = 0
    emit('collect', props.content.contentId)
    Taro.showToast({ title: isCollected.value ? t('收藏成功') : t('已取消收藏'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

// 预览图片
const previewImage = (index: number) => {
  const formatted = imageList.value.map(formatImageUrl)
  Taro.previewImage({
    urls: formatted,
    current: formatted[index]
  })
}

// 跳转用户主页
const goUserHome = () => {
  if (props.content.userId) {
    Taro.navigateTo({ url: `/pages/user-home/index?userId=${props.content.userId}` })
  }
}
</script>

<style lang="scss">
.post-card {
  background: #fff; border-radius: 16rpx; overflow: hidden;
  box-shadow: 0 2rpx 12rpx rgba(0,0,0,0.06);
  margin-bottom: 12rpx;

  &__cover { width: 100%; height: 280rpx; }

  &__body { padding: 20rpx; }

  &__title {
    font-size: 30rpx; font-weight: 600; color: #1a1a1a;
    display: -webkit-box; -webkit-line-clamp: 2;
    -webkit-box-orient: vertical; overflow: hidden;
    line-height: 1.4;
  }

  &__content {
    font-size: 26rpx; color: #666; margin-top: 8rpx;
    display: -webkit-box; -webkit-line-clamp: 2;
    -webkit-box-orient: vertical; overflow: hidden;
    line-height: 1.5;
  }

  &__images {
    display: flex; gap: 8rpx; margin-top: 12rpx;
  }

  &__img {
    width: 200rpx; height: 200rpx; border-radius: 12rpx;
  }

  &__img-more {
    width: 200rpx; height: 200rpx; border-radius: 12rpx;
    background: rgba(0,0,0,0.5); color: #fff;
    display: flex; align-items: center; justify-content: center;
    font-size: 28rpx;
  }

  &__footer {
    display: flex; justify-content: space-between;
    align-items: center; margin-top: 16rpx;
  }

  &__author { display: flex; align-items: center; gap: 8rpx; }

  &__avatar {
    width: 48rpx; height: 48rpx; border-radius: 50%;
    &--placeholder {
      background: #4F46E5; color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: 24rpx;
    }
  }

  &__name { font-size: 24rpx; color: #666; }
  &__plate { font-size: 22rpx; color: #999; }

  &__stats { display: flex; gap: 20rpx; font-size: 24rpx; color: #999; }
  &__stat { transition: all 0.2s; }
  &__stat--liked { color: #ef4444; }
  &__stat--collected { color: #f59e0b; }
}

@media (prefers-color-scheme: dark) {
  .post-card {
    background: #1a1a1a; box-shadow: 0 2rpx 12rpx rgba(0,0,0,0.3);
    &__title { color: #f5f5f5; }
    &__content { color: #999; }
    &__name { color: #999; }
  }
}
</style>
