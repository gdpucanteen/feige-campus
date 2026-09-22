<template>
  <!-- PostCard组件 — 性能优化: 图片懒加载+触觉反馈+数字格式化 -->
  <view
    class="post-card animate-rise"
    :style="enterStyle"
    hover-class="h-card"
    :hover-start-time="0"
    :hover-stay-time="90"
    @tap="handleTap"
    @longpress="handleLongPress"
  >
    <!-- 封面图（懒加载+渐显+错误回退） -->
    <view v-if="content.coverUrl" class="post-card__cover-wrap">
      <image
        v-if="!coverError"
        class="post-card__cover"
        :class="{ 'post-card__cover--loaded': coverLoaded }"
        :src="formatImageUrl(content.coverUrl)"
        mode="aspectFill"
        lazy-load
        @load="coverLoaded = true"
        @error="handleCoverError"
      />
      <view v-else class="post-card__cover-fallback">
        <view class="fi fi--xl fi-image post-card__cover-fallback-icon" />
      </view>
      <!-- 骨架占位 -->
      <view v-if="!coverLoaded && !coverError" class="post-card__cover-placeholder" />
    </view>
    <view class="post-card__body">
      <!-- P1-6: 置顶/精华标记 -->
      <view v-if="content.isTop || content.isSpecial || content.isSolved || isVotePost || lostFoundLabel || shKindLabel" class="post-card__badges">
        <text v-if="content.isTop" class="post-card__badge post-card__badge--top">{{ t('置顶') }}</text>
        <text v-if="content.isSpecial" class="post-card__badge post-card__badge--special">{{ t('精华') }}</text>
        <text v-if="content.isSolved" class="post-card__badge post-card__badge--solved">{{ t('已解决') }}</text>
        <!-- P0-1: 投票帖标识（contentType=1） -->
        <text v-if="isVotePost" class="post-card__badge post-card__badge--vote">{{ t('投票') }}</text>
        <!-- P2-4: 失物招领标识（contentType 3=丢失 4=捡到） -->
        <text v-if="lostFoundLabel" :class="['post-card__badge', content.contentType === 3 ? 'post-card__badge--lost' : 'post-card__badge--found']">{{ lostFoundLabel }}</text>
        <!-- P2: 二手求购/免费送标识 -->
        <text v-if="shKindLabel" class="post-card__badge post-card__badge--sh">{{ shKindLabel }}</text>
      </view>
      <!-- 标题（最多2行） -->
      <text class="post-card__title">
        {{ content.title }}
      </text>
      <!-- 正文摘要（最多2行） -->
      <text class="post-card__content">
        {{ content.contentText }}
      </text>
      <!-- 图片组（最多3张，懒加载+渐显） -->
      <view
        v-if="imageList.length"
        class="post-card__images"
      >
        <view
          v-for="(img, i) in displayImages"
          :key="i"
          class="post-card__img-wrap"
          hover-class="h-dim"
          :hover-stay-time="60"
          @tap.stop="previewImage(i)"
        >
          <image
            class="post-card__img"
            :class="{ 'post-card__img--loaded': loadedImages[i] }"
            :src="formatImageUrl(img)"
            mode="aspectFill"
            lazy-load
            @load="loadedImages[i] = true"
          />
          <view v-if="!loadedImages[i]" class="post-card__img-placeholder" />
        </view>
        <view
          v-if="imageList.length > 3"
          class="post-card__img-more"
        >
          +{{ imageList.length - 3 }}
        </view>
      </view>
      <!-- P3-17: 视频渲染 -->
      <view v-if="videoUrl" class="post-card__video t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleTap">
        <video
          class="post-card__video-player"
          :src="formatImageUrl(videoUrl)"
          :controls="false"
          :autoplay="false"
          :poster="content.coverUrl || ''"
          object-fit="cover"
          lazy-load
          style="width: 100%; height: 200rpx;"
        />
        <view class="post-card__video-overlay">
          <view class="post-card__video-play"><view class="fi fi-fill-triangle" /></view>
        </view>
      </view>
      <!-- 话题标签展示 -->
      <view v-if="topicTags.length > 0" class="post-card__topics">
        <text v-for="tag in topicTags" :key="tag" class="post-card__topic">#{{ tag }}</text>
      </view>
      <!-- 底部 -->
      <view class="post-card__footer">
        <view
          class="post-card__author"
          hover-class="h-dim"
          :hover-stay-time="60"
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
            v-if="userLevelBadge"
            class="post-card__level"
          >{{ userLevelBadge }}</text>
          <text
            v-if="content.plateName"
            class="post-card__plate"
          >
            {{ content.plateName }}
          </text>
        </view>
        <view class="post-card__stats">
          <text v-if="relativeTime" class="post-card__stat post-card__stat--time">{{ relativeTime }}</text>
          <view v-if="viewNum > 0" class="post-card__stat post-card__stat--time">
            <view class="fi fi--xs fi-eye" /><text class="num">{{ formatNum(viewNum) }}</text>
          </view>
          <view
            class="post-card__stat"
            :class="{ 'post-card__stat--liked': isLiked, 'post-card__stat--pulse': likePulse }"
            hover-class="h-icon"
            :hover-start-time="0"
            :hover-stay-time="60"
            @tap.stop="handleLike"
          >
            <view :class="['fi', 'fi--sm', isLiked ? 'fi-heart-fill' : 'fi-heart']" /><text class="num">{{ formatNum(upNum) }}</text>
          </view>
          <view class="post-card__stat">
            <view class="fi fi--sm fi-comment" /><text class="num">{{ formatNum(content.commentNum) }}</text>
          </view>
          <view
            class="post-card__stat"
            :class="{ 'post-card__stat--collected': isCollected, 'post-card__stat--pulse': collectPulse }"
            hover-class="h-icon"
            :hover-start-time="0"
            :hover-stay-time="60"
            @tap.stop="handleCollect"
          >
            <view :class="['fi', 'fi--sm', isCollected ? 'fi-bookmark-fill' : 'fi-bookmark']" />
          </view>
          <!-- P3-19: 转发按钮 -->
          <view
            class="post-card__stat"
            hover-class="h-icon"
            :hover-start-time="0"
            :hover-stay-time="60"
            @tap.stop="handleForward"
          >
            <view class="fi fi--sm fi-forward" /><text class="num">{{ formatNum(content.forwardNum || 0) }}</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { computed, onUnmounted, ref, watch } from 'vue'
import { ossImage } from '@/utils/ossImage'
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
  /** BUG-7修复: 后端 Content 实体字段为 liked/collected */
  liked?: boolean
  collected?: boolean
  // P1-6: 置顶/精华标记
  isTop?: number
  isSpecial?: number
  // P3-17: 视频支持
  mediaType?: number
  mediaUrls?: string
  // P3-20: 已解决标记
  isSolved?: number
  // P0-1: 内容类型（1=投票帖）
  contentType?: number
  // P2: 二手订单类型（求购/免费送 徽章）
  orderKind?: string
}

const props = withDefaults(defineProps<{ content: PostCardContent; /** 瀑布流中的序号，用于错峰入场；不传则不做入场动画 */ idx?: number }>(), { idx: undefined })
const emit = defineEmits(['like', 'collect'])

// 错峰入场：前 10 张依次浮起，之后同帧出现（再长就变成"等动画"而非"顺滑"了）
const enterStyle = computed(() =>
  props.idx === undefined ? '' : `animation-delay:${Math.min(props.idx, 9) * 46}ms`)

// P0-1: 投票帖标识
const isVotePost = computed(() => props.content.contentType === 1)
// P2: 二手求购/免费送标识（orderKind 由 Secondhand 列表透传）
const shKindLabel = computed(() => {
  if (props.content.orderKind === '求购') return t('求购')
  if (props.content.orderKind === '免费送') return t('免费送')
  return ''
})
// P2-4: 失物招领标识文案
const lostFoundLabel = computed(() => {
  if (props.content.contentType === 3) return t('丢失')
  if (props.content.contentType === 4) return t('捡到')
  return ''
})

// M2修复: 不直接修改props，使用本地响应式状态做乐观更新
// BUG-7修复: 后端 Content 实体字段为 liked/collected
const isLiked = ref(Boolean(props.content.liked))
const upNum = ref(props.content.upNum || 0)
// B6修复: 收藏状态本地管理
const isCollected = ref(Boolean(props.content.collected))
// BUG-26修复: 后端 Content 无收藏计数字段（此前误用 forwardNum，收藏位显示的是转发数），在后端补齐字段前仅显示图标状态

// O1: props 变化时同步本地状态（列表刷新场景）
watch(() => props.content.liked, (v) => { isLiked.value = Boolean(v) })
watch(() => props.content.upNum, (v) => { upNum.value = v || 0 })
watch(() => props.content.collected, (v) => { isCollected.value = Boolean(v) })

// O1: 相对时间显示
const relativeTime = computed(() => {
  const time = (props.content as PostCardContent & { createTime?: string }).createTime
  if (!time) return ''
  try {
    // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
    const date = new Date(time.replace(' ', 'T'))
    const diff = Date.now() - date.getTime()
    if (diff < 60000) return '刚刚'
    if (diff < 3600000) return `${Math.floor(diff / 60000)}分钟前`
    if (diff < 86400000) return `${Math.floor(diff / 3600000)}小时前`
    if (diff < 604800000) return `${Math.floor(diff / 86400000)}天前`
    return time.substring(0, 10)
  } catch { return '' }
})

// O1: 浏览量显示
const viewNum = computed(() => {
  const v = (props.content as PostCardContent & { readNum?: number }).readNum
  return v || 0
})

// 图片加载状态
const coverLoaded = ref(false)
const coverError = ref(false)
const coverRetryCount = ref(0)
const loadedImages = ref<Record<number, boolean>>({})

// 点赞/收藏的确认动效：图标弹一下，比 toast 更轻、比不变化更有反馈
const likePulse = ref(false)
const collectPulse = ref(false)
const pulseTimers: ReturnType<typeof setTimeout>[] = []
function pulse(target: typeof likePulse) {
  target.value = false
  Taro.nextTick(() => { target.value = true })
  pulseTimers.push(setTimeout(() => { target.value = false }, 460))
}
onUnmounted(() => pulseTimers.forEach(clearTimeout))

// 封面图错误重试（最多重试2次）
const handleCoverError = () => {
  if (coverRetryCount.value < 2) {
    coverRetryCount.value++
    coverError.value = false
    // 强制重新加载
    Taro.nextTick(() => { coverLoaded.value = false })
  } else {
    coverError.value = true
  }
}

// 阅读时间估算
const _readTime = computed(() => {
  const len = (props.content.contentText || '').length
  return Math.max(1, Math.ceil(len / 300))
})

// 话题标签解析
const topicTags = computed<string[]>(() => {
  const tags = (props.content as PostCardContent & { topicTags?: string }).topicTags
  if (!tags) return []
  return tags.split(',').map(t => t.trim()).filter(Boolean).slice(0, 3)
})

// 前端轻量等级计算（与后端 UserLevelUtil 对齐）
const userLevelBadge = computed(() => {
  const score = (props.content as PostCardContent & { scores?: number }).scores ?? 0
  if (score >= 6000) return '🦅'
  if (score >= 3000) return '💎'
  if (score >= 1500) return '👑'
  if (score >= 700) return '🏅'
  if (score >= 300) return '🌟'
  if (score >= 100) return '⭐'
  return ''
})

// 图片URL格式化（OSS CDN优化）— V58: 收敛到公共工具
// 保留 BUG-27修复语义: 精确匹配 aliyuncs.com 子域、query 用 & 追加不覆盖签名参数
const formatImageUrl = (url: string): string => ossImage(url, 300, 300)

// 解析帖子中的图片列表
const imageList = computed<string[]>(() => {
  if (!props.content.contentUrl) return []
  try {
    const parsed = typeof props.content.contentUrl === 'string'
      ? JSON.parse(props.content.contentUrl)
      : props.content.contentUrl
    // 修复: 确保返回数组，防止 JSON.parse 解析出非数组值导致后续 slice 出错
    if (Array.isArray(parsed)) return parsed as string[]
    if (typeof parsed === 'string') return [parsed]
    return []
  } catch {
    // JSON 解析失败时，按逗号分隔处理
    if (typeof props.content.contentUrl === 'string') {
      return props.content.contentUrl.split(',').filter(Boolean)
    }
    return []
  }
})

// 只展示前3张
const displayImages = computed(() => imageList.value.slice(0, 3))

// P3-17: 视频URL解析
const videoUrl = computed<string>(() => {
  if (props.content.mediaType !== 2) return ''
  // 优先从 mediaUrls 解析
  if (props.content.mediaUrls) {
    try {
      const parsed = JSON.parse(props.content.mediaUrls)
      if (Array.isArray(parsed) && parsed.length > 0) return parsed[0] as string
    } catch { /* ignore */ }
  }
  // 降级从 contentUrl 解析
  if (props.content.contentUrl && typeof props.content.contentUrl === 'string') {
    try {
      const parsed = JSON.parse(props.content.contentUrl)
      if (Array.isArray(parsed) && parsed.length > 0) return parsed[0] as string
      return props.content.contentUrl
    } catch {
      return props.content.contentUrl
    }
  }
  return ''
})

// 数字格式化：>999显示1k+，>9999显示1w+
const formatNum = (num: number): string => {
  if (num >= 10000) return (num / 10000).toFixed(1) + 'w'
  if (num >= 1000) return (num / 1000).toFixed(1) + 'k'
  return String(num || 0)
}


// 跳转帖子详情
const handleTap = () => {
  Taro.navigateTo({ url: `/pages/content-detail/index?id=${props.content.contentId}` })
}

// 长按弹出操作菜单
const handleLongPress = () => {
  Taro.showActionSheet({
    itemList: [t('举报'), t('复制链接'), t('不感兴趣')],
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
    // 状态由图标填充 + 弹跳表达，不再叠一层 toast（每次点赞都弹提示反而打断手感）
    if (isLiked.value) pulse(likePulse)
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
    // BUG-26修复: 后端无收藏计数字段，仅切换图标状态
    emit('collect', props.content.contentId)
    if (isCollected.value) pulse(collectPulse)
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

// P3-19: 转发
const handleForward = async () => {
  try {
    Taro.vibrateShort({ type: 'light' })
    Taro.showActionSheet({
      itemList: [t('转发到动态'), t('复制链接')],
      success: async (res) => {
        if (res.tapIndex === 0) {
          // 转发到动态
          await contentApi.forward(props.content.contentId)
          Taro.showToast({ title: t('转发成功'), icon: 'success', duration: 1000 })
        } else if (res.tapIndex === 1) {
          Taro.setClipboardData({ data: `/pages/content-detail/index?id=${props.content.contentId}`, success: () => Taro.showToast({ title: t('链接已复制'), icon: 'none', duration: 800 }) })
        }
      }
    })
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
  // P2-14: 匿名帖不跳转用户主页
  if (props.content.userId && props.content.userId !== 'anonymous') {
    Taro.navigateTo({ url: `/pages/user-home/index?userId=${props.content.userId}` })
  }
}
</script>

<style lang="scss">
/* 卡片语言: 大圆角 + 双层阴影 + 发丝描边，明暗两套由 app.scss 令牌切换。
   窄瀑布流（单卡约 344rpx）里 footer 必须是两行，一行塞 5 个统计项只会挤成一团。 */
.post-card {
  position: relative;
  background: var(--bg-card);
  border: var(--hairline) solid var(--border-light);
  border-radius: var(--radius-xl);
  overflow: hidden;
  box-shadow: var(--shadow-md);
  margin-bottom: 16rpx;

  &__cover-wrap { width: 100%; height: 300rpx; position: relative; overflow: hidden; background: var(--bg-fill); }
  /* 图片载入时轻微"呼吸"落位 —— 比单纯淡入更接近系统相册的观感 */
  &__cover {
    width: 100%; height: 100%;
    opacity: 0; transform: scale(1.04);
    transition: opacity 460ms var(--ease-out-quint), transform 720ms var(--ease-out-quint);
  }
  &__cover--loaded { opacity: 1; transform: scale(1); }
  &__cover-placeholder {
    position: absolute; top: 0; left: 0; width: 100%; height: 100%;
    background: linear-gradient(100deg, var(--bg-fill) 30%, var(--border-light) 48%, var(--bg-fill) 66%);
    background-size: 220% 100%;
    animation: shimmer 1.6s var(--ease-in-out-quart) infinite;
  }
  &__cover-fallback {
    width: 100%; height: 100%;
    display: flex; align-items: center; justify-content: center;
    background: var(--bg-fill);
  }
  &__cover-fallback-icon { color: var(--text-disabled); }

  &__body { padding: 20rpx 20rpx 16rpx; }

  /* 标记: 半透明色底 + 语义 token，明暗自动适配 */
  &__badges { display: flex; flex-wrap: wrap; gap: 8rpx; margin-bottom: 10rpx; }
  &__badge {
    font-size: var(--font-2xs); font-weight: 600; line-height: 1.5;
    padding: 2rpx 14rpx; border-radius: var(--radius-full);
    letter-spacing: 0.2rpx;
  }
  &__badge--top { background: var(--danger-bg); color: var(--danger); }
  &__badge--special { background: var(--warning-bg); color: var(--warning); }
  &__badge--solved { background: var(--success-bg); color: var(--success); }
  &__badge--vote { background: var(--accent-bg); color: var(--accent); }
  &__badge--lost { background: var(--danger-bg); color: var(--danger); }
  &__badge--found { background: var(--success-bg); color: var(--success); }
  &__badge--sh { background: var(--secondary-bg); color: var(--secondary); }

  &__title {
    font-size: calc(29rpx * var(--font-scale)); font-weight: 600; color: var(--text-primary);
    display: -webkit-box; -webkit-line-clamp: 2;
    -webkit-box-orient: vertical; overflow: hidden;
    line-height: 1.38; letter-spacing: -0.4rpx;
    word-break: break-word;
  }

  &__content {
    font-size: calc(25rpx * var(--font-scale)); color: var(--text-secondary); margin-top: 8rpx;
    display: -webkit-box; -webkit-line-clamp: 2;
    -webkit-box-orient: vertical; overflow: hidden;
    line-height: 1.5;
  }

  /* 三图并排: 等分剩余宽度，而不是 3×200rpx 硬塞进 344rpx 的卡里 */
  &__images { display: flex; gap: 8rpx; margin-top: 14rpx; }
  &__img-wrap { flex: 1 1 0; height: 172rpx; border-radius: var(--radius-md); position: relative; overflow: hidden; background: var(--bg-fill); transition: opacity var(--dur-fast) var(--ease-default); }
  &__img {
    width: 100%; height: 100%; border-radius: var(--radius-md);
    opacity: 0; transform: scale(1.04);
    transition: opacity 420ms var(--ease-out-quint), transform 640ms var(--ease-out-quint);
  }
  &__img--loaded { opacity: 1; transform: scale(1); }
  &__img-placeholder { position: absolute; top: 0; left: 0; width: 100%; height: 100%; background: var(--bg-fill); border-radius: var(--radius-md); }
  &__img-more {
    position: absolute; right: 0; bottom: 0;
    min-width: 56rpx; height: 40rpx; padding: 0 12rpx;
    border-radius: var(--radius-full);
    background: var(--bg-overlay); color: #fff;
    display: flex; align-items: center; justify-content: center;
    font-size: var(--font-2xs); font-weight: 600;
  }

  /* P3-17: 视频渲染 */
  &__video { position: relative; margin-top: 14rpx; border-radius: var(--radius-md); overflow: hidden; }
  &__video-player { width: 100%; height: 200rpx; border-radius: var(--radius-md); }
  &__video-overlay {
    position: absolute; top: 0; left: 0; width: 100%; height: 100%;
    display: flex; align-items: center; justify-content: center;
    background: linear-gradient(180deg, rgba(0,0,0,0.04), rgba(0,0,0,0.22));
  }
  &__video-play {
    width: 84rpx; height: 84rpx; border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    background: var(--bg-glass-strong); color: var(--text-primary);
    box-shadow: var(--shadow-lg);
    padding-left: 6rpx;
  }

  &__footer {
    display: flex; flex-direction: column; gap: 14rpx;
    margin-top: 18rpx; padding-top: 16rpx;
    border-top: var(--hairline) solid var(--border-light);
  }

  &__author { display: flex; align-items: center; gap: 8rpx; min-width: 0; transition: opacity var(--dur-fast) var(--ease-default); }

  &__avatar {
    width: 44rpx; height: 44rpx; border-radius: 50%; flex-shrink: 0;
    box-shadow: 0 0 0 1rpx var(--border-light);
    &--placeholder {
      background: var(--accent); color: var(--accent-contrast);
      display: flex; align-items: center; justify-content: center;
      font-size: var(--font-2xs); font-weight: 600;
      box-shadow: none;
    }
  }

  &__name {
    font-size: calc(23rpx * var(--font-scale)); color: var(--text-secondary);
    max-width: 190rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__level { font-size: var(--font-2xs); flex-shrink: 0; }
  &__plate {
    flex-shrink: 0;
    font-size: calc(21rpx * var(--font-scale)); color: var(--text-tertiary);
    background: var(--bg-fill); border-radius: var(--radius-sm);
    padding: 2rpx 10rpx;
  }

  &__stats { display: flex; align-items: center; gap: 4rpx; font-size: calc(22rpx * var(--font-scale)); color: var(--text-tertiary); }
  &__stat {
    display: inline-flex; align-items: center; gap: 5rpx;
    padding: 6rpx 8rpx; margin-left: -8rpx;
    border-radius: var(--radius-sm);
    transition: color var(--dur-fast) var(--ease-default);
  }
  &__stat:first-child { margin-right: auto; }
  &__stat--time { font-size: calc(21rpx * var(--font-scale)); color: var(--text-disabled); }
  &__stat--liked { color: var(--danger); }
  &__stat--collected { color: var(--warning); }
  &__stat--pulse .fi { animation: heartbeat 440ms var(--ease-spring); }

  &__topics { display: flex; flex-wrap: wrap; gap: 8rpx; margin-top: 12rpx; }
  &__topic {
    font-size: calc(22rpx * var(--font-scale)); color: var(--accent);
    background: var(--accent-bg); border-radius: var(--radius-full);
    padding: 3rpx 14rpx;
  }
}
</style>
