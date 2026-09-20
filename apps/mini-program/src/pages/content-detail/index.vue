<template>
  <view class="content-detail">
    <CustomNavBar :title="t('帖子详情')" show-back transparent />
    <!-- 分享卡片 Canvas（离屏隐藏） -->
    <canvas canvas-id="shareCard" class="share-canvas" />
    <view v-if="loading" class="detail-skeleton">
      <Skeleton :loading="true" type="post-list" :count="1" />
      <Skeleton :loading="true" type="default" :count="4" />
    </view>
    <view v-else-if="!content" class="detail-empty"><text>{{ t('帖子不存在或已被删除') }}</text></view>
    <!-- K2: 阅读进度条 -->
    <template v-if="content">
    <view class="reading-progress">
      <view class="reading-progress__bar" :style="{ width: readingProgress + '%' }" />
    </view>
    <scroll-view scroll-y class="detail-scroll" @scrolltolower="loadMoreComments" @scroll="handleScroll">
      <view class="author-bar">
        <!-- BUG-8兜底: 后端 Content 实体无 headimgUrl/nickName 字段（仅 userId），缺失时显示占位 -->
        <image v-if="content.headimgUrl" class="author-avatar" :src="content.headimgUrl" mode="aspectFill" />
        <view v-else class="author-avatar author-avatar--placeholder">
          <text>{{ (content.nickName || t('匿'))[0] }}</text>
        </view>
        <view class="author-info">
          <view class="author-name-row">
            <text class="author-name">{{ content.nickName || t('匿名用户') }}</text>
            <!-- P2: 官方账号标识 -->
            <view v-if="authorOfficial" class="author-official u-inline-row"><view class="fi fi--2xs fi-idcard" /><text>{{ t('官方') }}</text></view>
          </view>
          <text class="author-meta">{{ content.plateName }} · {{ content.place || t('未知') }}</text>
        </view>
        <text class="post-time">{{ content.createTime }}</text>
      </view>
      <!-- 字体大小调节 -->
      <view class="detail-toolbar">
        <text class="detail-toolbar__label">A</text>
        <text
          v-for="size in fontSizes"
          :key="size.value"
          :class="['detail-toolbar__btn', { 'detail-toolbar__btn--active': fontSize === size.value }]"
          class="t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="setFontSize(size.value)">{{ size.label }}</text>
      </view>
      <text class="detail-title">{{ content.title }}</text>
      <view class="detail-content" :style="{ fontSize: fontSizePx }"><text>{{ content.contentText }}</text></view>
      <!-- P0-1: 投票帖渲染投票面板（contentType=1 为投票帖） -->
      <VotePanel v-if="content.contentType === 1" :content-id="contentId" />
      <!-- P1-10: 表情回应栏 -->
      <view class="reaction-bar">
        <view
          v-for="r in reactions"
          :key="r.emoji"
          :class="['reaction-bar__item', { 'reaction-bar__item--mine': r.emoji === myReaction }]"
          class="t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleReact(r.emoji)">
          <text class="reaction-bar__emoji">{{ r.emoji }}</text>
          <text v-if="r.count > 0" class="reaction-bar__count">{{ r.count }}</text>
        </view>
      </view>
      <view v-if="images.length" class="detail-images">
        <view v-for="(url, i) in images" :key="i" class="detail-image-wrap">
          <image class="detail-image" :src="url" mode="widthFix" lazy-load @tap="previewImage(images, url)" @longpress="saveImage(url)" />
          <view class="detail-image-badge"><text>{{ i + 1 }}/{{ images.length }}</text></view>
        </view>
      </view>
      <view class="detail-stats">
        <text>{{ t('阅读') }} {{ content.readNum }}</text>
        <text>{{ t('点赞') }} {{ content.upNum }}</text>
        <text>{{ t('评论') }} {{ content.commentNum }}</text>
        <view v-if="readTime > 0" class="u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ readTime }}{{ t('分钟') }}</text></view>
        <!-- P2-6: 长帖AI摘要入口 -->
        <view
          v-if="(content.contentText?.length ?? 0) > 300"
          class="detail-stats__ai t-press u-inline-row"
          hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleSummary">
          <view class="fi fi--xs fi-sparkle" />
          <text>{{ t('AI摘要') }}</text>
        </view>
      </view>
      <!-- P2-6: AI摘要卡片 -->
      <view v-if="summaryLoading || summaryText" class="ai-summary">
        <view class="ai-summary__head">
          <view class="ai-summary__label u-inline-row"><view class="fi fi--xs fi-sparkle" /><text>{{ aiLabel }}</text></view>
          <text v-if="summaryText" class="ai-summary__close t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="summaryText = ''">×</text>
        </view>
        <text v-if="summaryLoading" class="ai-summary__text">{{ t('AI 正在阅读全文...') }}</text>
        <text v-else class="ai-summary__text">{{ summaryText }}</text>
      </view>
      <view class="comment-section">
        <view class="comment-section__header">
          <text class="section-title">{{ t('评论') }} ({{ content?.commentNum ?? 0 }})</text>
          <!-- BUG-17修复: 后端 GET /v1/comment/main/{contentId} 仅支持 page/pageSize，
               无排序参数，"最新/最热"切换此前只是重复请求同一数据（假功能），在后端支持 sort 前移除该切换 -->
        </view>
        <view v-if="comments.length === 0" class="empty-comments"><text>{{ t('暂无评论，快来发表第一条吧~') }}</text></view>
        <view v-for="comment in comments" :key="comment.commentId" class="comment-item">
          <!-- BUG-9兜底: 后端 Comment 实体无 headimgUrl/nickName 字段（仅 userId），缺失时显示占位 -->
          <image v-if="comment.headimgUrl" class="comment-avatar" :src="comment.headimgUrl" mode="aspectFill" />
          <view v-else class="comment-avatar comment-avatar--placeholder">
            <text>{{ commentCommenter(comment)[0] }}</text>
          </view>
          <view class="comment-body">
            <view class="comment-header">
              <text class="comment-author">{{ commentCommenter(comment) }}</text>
              <text v-if="getCommentLevel(comment)" class="comment-level">{{ getCommentLevel(comment) }}</text>
            </view>
            <text class="comment-text">{{ comment.commentText }}</text>
            <!-- P1-1: 评论图片 -->
            <image
              v-if="comment.commentUrl"
              class="comment-image"
              :src="comment.commentUrl"
              mode="widthFix"
              lazy-load
              @tap="previewCommentImage(comment)"
            />
            <view class="comment-meta">
              <text class="comment-time">{{ comment.createTime }}</text>
              <view
                :class="['comment-action', 't-press', 'u-inline-row', { 'comment-action--liked': comment.isLiked }]"
                hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleLikeComment(comment)">
                <view :class="['fi', 'fi--xs', comment.isLiked ? 'fi-heart-fill' : 'fi-heart']" />
                <text>{{ comment.upNum }}</text>
              </view>
              <text class="comment-action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleReplyTo(comment)">{{ t('回复') }}</text>
              <view class="comment-action t-press u-inline-row" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleReportComment(comment)">
                <view class="fi fi--xs fi-flag" />
                <text>{{ t('举报') }}</text>
              </view>
            </view>
            <!-- AE1: 子评论（楼中楼）可展开/折叠 -->
            <view v-if="comment.children && comment.children.length > 0" class="comment-children">
              <view v-for="child in (comment._expanded ? comment.children : comment.children.slice(0, 2))" :key="child.commentId" class="comment-child">
                <text class="comment-child__author">{{ child.nickName }}</text>
                <view v-if="child.replyToName" class="comment-child__reply u-inline-row"><view class="fi fi--2xs fi-forward" /><text>{{ child.replyToName }}</text></view>
                <text class="comment-child__text">: {{ child.commentText }}</text>
              </view>
              <!-- AE1: 展开/折叠按钮 -->
              <text v-if="comment.children.length > 2" class="comment-more-children t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="toggleCommentExpand(comment)">
                {{ comment._expanded ? t('收起') : t('展开') }} ({{ comment.children.length }})
              </text>
              <!-- 审计P1修复(楼中楼): childCount>0 即显示加载入口(原>3致1~3条回复永不可见); -->
              <!-- childCount 由后端 pageMainComments 回填(childrenNum) -->
              <text v-else-if="(comment.childCount ?? 0) > 0 && (!comment.children || comment.children.length < (comment.childCount ?? 0))" class="comment-more-children t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="loadChildComments(comment)">{{ t('查看全部回复') }} ({{ comment.childCount ?? 0 }})</text>
            </view>
            <!-- 审计P1修复(楼中楼): 尚未加载过子评论且有回复时也显示入口 -->
            <text v-else-if="(comment.childCount ?? 0) > 0" class="comment-more-children t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="loadChildComments(comment)">{{ t('查看全部回复') }} ({{ comment.childCount ?? 0 }})</text>
          </view>
        </view>
        <view v-if="hasMoreComments" class="load-more t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="loadMoreComments"><text>{{ t('加载更多...') }}</text></view>
      </view>
      <!-- 相关推荐 -->
      <view v-if="relatedPosts.length > 0" class="related-section">
        <text class="related-title">{{ t('相关推荐') }}</text>
        <view class="related-list">
          <view
            v-for="post in relatedPosts"
            :key="post.contentId"
            class="related-item t-press"
            hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="goRelated(post.contentId)">
            <text class="related-item__title">{{ post.title }}</text>
            <view class="related-item__meta">
              <text class="related-item__author">{{ post.nickName }}</text>
              <view class="u-inline-row"><view class="fi fi--2xs fi-heart" /><text>{{ post.upNum }}</text></view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
    </template>
    <view v-if="content" class="bottom-bar">
      <view v-if="replyTo" class="bottom-bar__reply-hint">
        <text>{{ t('回复') }} {{ replyTo.nickName }}</text>
        <text class="bottom-bar__reply-cancel t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="cancelReply">×</text>
      </view>
      <!-- P1-1: 待发送的评论图片预览 -->
      <view v-if="pendingCommentImage" class="bottom-bar__img-preview">
        <image :src="pendingCommentImage" class="bottom-bar__img-thumb" mode="aspectFill" />
        <view class="bottom-bar__img-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="pendingCommentImage = ''">×</view>
      </view>
      <input
        v-if="content.noComment !== 1"
        v-model="commentText"
        class="bottom-bar__input"
        :placeholder="content.contentType === 2
          ? t('树洞匿名发言...')
          : (replyTo ? t('回复') + ' ' + replyTo.nickName + '...' : t('写评论...'))"
        :adjust-position="true"
        @confirm="handleSendComment"
      />
      <view v-else class="bottom-bar__input bottom-bar__closed"><text>{{ t('该帖子已关闭评论') }}</text></view>
      <!-- P1-1: 评论配图按钮 -->
      <view v-if="content.noComment !== 1" class="bar-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="chooseCommentImage"><view class="fi fi--md fi-camera" /></view>
      <view class="bar-item t-press" :class="{ 'is-liked': liked }" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleLike"><view :class="['fi', 'fi--md', liked ? 'fi-heart-fill' : 'fi-heart']" /><text class="num">{{ content.upNum + likeDelta }}</text></view>
      <view class="bar-item"><view class="u-inline-row"><view class="fi fi--xs fi-comment" /><text>{{ content.commentNum }}</text></view></view>
      <view class="bar-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleCollect"><view :class="['fi', 'fi--md', collected ? 'fi-bookmark-fill' : 'fi-bookmark']" /></view>
      <view class="bar-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="showMoreActions"><view class="fi fi--md fi-more" /></view>
      <view class="bar-item"><ShareButton type="icon" size="small" /></view>
    </view>

    <!-- V1: 更多操作弹层 -->
    <view v-if="content && showActionSheet" class="action-overlay animate-mask-in" @tap="showActionSheet = false">
      <view class="action-sheet animate-sheet-up" @tap.stop>
        <view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleCopyLink">
          <view class="fi fi--md action-sheet__icon fi-link" />
          <text>{{ t('复制链接') }}</text>
        </view>
        <view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleReport">
          <view class="fi fi--md action-sheet__icon action-sheet__icon--danger fi-flag" />
          <text>{{ t('举报') }}</text>
        </view>
<view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleShareCard">
<view class="fi fi--md action-sheet__icon fi-image" />
<text>{{ t('生成分享图') }}</text>
</view>
<!-- P3-19: 转发 -->
<view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleForward">
<view class="action-sheet__icon fi fi--md fi-forward" />
<text>{{ t('转发') }}</text>
</view>
<!-- P3-20: 已解决标记（仅作者可见） -->
<view v-if="content && content.userId === auth.user?.id" class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleToggleSolved">
<view :class="['fi', 'fi--md', 'action-sheet__icon', content.isSolved ? 'fi-refresh' : 'fi-check']" />
<text>{{ content.isSolved ? t('取消已解决') : t('标记已解决') }}</text>
</view>
<!-- P0-8: 版主版务操作（仅板块版主可见） -->
<template v-if="isModerator && content">
  <view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleModerateTop">
    <view class="fi fi--md action-sheet__icon fi-pin" />
    <text>{{ content.isTop ? t('取消置顶(版务)') : t('置顶(版务)') }}</text>
  </view>
  <view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleModerateSpecial">
    <view class="fi fi--md action-sheet__icon action-sheet__icon--warning fi-star-fill" />
    <text>{{ content.isSpecial ? t('取消加精(版务)') : t('加精(版务)') }}</text>
  </view>
  <view class="action-sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleModerateDelete">
    <view class="fi fi--md action-sheet__icon action-sheet__icon--danger fi-trash" />
    <text>{{ t('删帖(版务)') }}</text>
  </view>
</template>
        <view class="action-sheet__item action-sheet__item--cancel t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="showActionSheet = false">
          <text>{{ t('取消') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useLoad, usePullDownRefresh, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import ShareButton from '@/components/ShareButton.vue'
import Skeleton from '@/components/Skeleton.vue'
import VotePanel from '@/components/VotePanel.vue'
import { contentApi, commentApi, ossApi, userApi, reactionApi, aiApi } from '@/services/api'
import type { PageResult } from '@/services/api/core'
import { useShareCenter } from '@/composables/useShareCenter'
import { useShareCard } from '@/composables/useShareCard'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
// 帖子详情数据结构（匹配后端实际返回字段）
interface DetailContent {
  contentId: string
  userId?: string
  title: string
  contentText: string
  contentUrl?: string
  headimgUrl?: string
  nickName?: string
  plateName?: string
  place?: string
  createTime?: string
  readNum?: number
  upNum: number
  commentNum: number
  forwardNum?: number
  isLiked?: boolean
  isCollected?: boolean
  isSolved?: number
  contentType?: number
  noComment?: number
  isTop?: number
  isSpecial?: number
}

// 评论数据结构
interface DetailComment {
  commentId: string
  /** BUG-4修复: 后端 Comment 实体有 userId，回复时作为 replyUserId 上报 */
  userId?: string
  headimgUrl?: string
  nickName?: string
  commentText: string
  createTime?: string
  upNum: number
  isLiked?: boolean
  scores?: number
  childCount?: number
  children?: DetailComment[]
  replyToName?: string
  commentUrl?: string
  _expanded?: boolean
}

const loading = ref(true)
const content = ref<DetailContent | null>(null)
const comments = ref<DetailComment[]>([])
const commentPage = ref(1)
const hasMoreComments = ref(true)
const liked = ref(false)
const likeDelta = ref(0) // Bug#31修复: 追踪相对于初始状态的点赞变化量，防止已点赞时重复计数
const collected = ref(false)
const commentsLoading = ref(false)
// BUG-24修复: 评论请求序号守卫 — 下拉刷新(page=1)可打断在途的 loadMore(page>1)，
// 过期响应直接丢弃，防止旧页数据追加导致评论重复
let commentRequestId = 0
const commentText = ref('')
const sendingComment = ref(false)
const replyTo = ref<DetailComment | null>(null)

// V1: 更多操作弹层
const showActionSheet = ref(false)

// AE1: 展开/折叠子评论
const toggleCommentExpand = (comment: DetailComment & { _expanded?: boolean }) => {
  comment._expanded = !comment._expanded
}
const showMoreActions = () => { showActionSheet.value = true }
const handleCopyLink = () => {
  showActionSheet.value = false
  const link = `pages/content-detail/index?id=${contentId.value}`
  Taro.setClipboardData({ data: link, success: () => Taro.showToast({ title: t('链接已复制'), icon: 'none', duration: 800 }) })
}
const handleReport = () => {
  showActionSheet.value = false
  // P0-4: 举报链路打通 — 跳转到举报页并带上 contentId
  Taro.navigateTo({
    url: `/package_misc/pages/report/index?contentId=${contentId.value}`,
  })
}

// P0-4: 评论举报入口 — 跳转举报页并带上 commentId 作为 targetId
const handleReportComment = (comment: DetailComment) => {
  Taro.navigateTo({
    url: `/package_misc/pages/report/index?targetId=${comment.commentId}`,
  })
}
const handleShareCard = () => {
  showActionSheet.value = false
  generateShareImage()
}

// P3-19: 转发
const handleForward = async () => {
  showActionSheet.value = false
  if (!contentId.value) return
  try {
    await contentApi.forward(contentId.value)
    Taro.showToast({ title: t('转发成功'), icon: 'success', duration: 800 })
  } catch {
    Taro.showToast({ title: t('转发失败'), icon: 'none' })
  }
}

// P3-20: 标记已解决
const handleToggleSolved = async () => {
  showActionSheet.value = false
  if (!contentId.value || !content.value) return
  const solved = !content.value.isSolved
  try {
    await contentApi.markSolved(contentId.value, solved)
    content.value.isSolved = solved ? 1 : 0
    Taro.showToast({ title: solved ? t('已标记为已解决') : t('已取消标记'), icon: 'success', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

// ============ P0-8: 版主版务操作 ============
const isModerator = ref(false)
// P2: 作者是否官方账号
const authorOfficial = ref(false)
const checkModerator = async () => {
  if (!auth.isAuthenticated || !contentId.value) return
  try {
    isModerator.value = await contentApi.checkModerator(contentId.value)
  } catch { isModerator.value = false }
}

const handleModerateTop = async () => {
  showActionSheet.value = false
  if (!content.value) return
  const isTop = !content.value.isTop
  try {
    await contentApi.moderateToggleTop(contentId.value, isTop)
    content.value.isTop = isTop ? 1 : 0
    Taro.showToast({ title: isTop ? t('已置顶') : t('已取消置顶'), icon: 'none', duration: 800 })
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

const handleModerateSpecial = async () => {
  showActionSheet.value = false
  if (!content.value) return
  const isSpecial = !content.value.isSpecial
  try {
    await contentApi.moderateToggleSpecial(contentId.value, isSpecial)
    content.value.isSpecial = isSpecial ? 1 : 0
    Taro.showToast({ title: isSpecial ? t('已加精') : t('已取消加精'), icon: 'none', duration: 800 })
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

const handleModerateDelete = async () => {
  showActionSheet.value = false
  try {
    // BUG-5修复: showModal 在用户点"取消"时也会 resolve（confirm: false），
    // 必须检查 confirm，否则点取消仍会删帖
    const res = await Taro.showModal({ title: t('版主删帖'), content: t('确定删除该帖子吗？') })
    if (!res.confirm) return
    await contentApi.moderateDelete(contentId.value)
    Taro.showToast({ title: t('已删除'), icon: 'success', duration: 800 })
    setTimeout(() => Taro.navigateBack(), 800)
  } catch { /* 失败 */ }
}

// 字体大小调节
const fontSize = ref(28)

// K2: 阅读进度 & 阅读时间
const readingProgress = ref(0)
const readTime = computed(() => {
  if (!content.value?.contentText) return 0
  const wordCount = content.value.contentText.length
  return Math.max(1, Math.ceil(wordCount / 400)) // 平均400字/分钟
})

const handleScroll = (e: { detail: { scrollTop: number; scrollHeight: number } }) => {
  const { scrollTop, scrollHeight } = e.detail
  const windowHeight = 600 // 估计可视区域高度
  const maxScroll = scrollHeight - windowHeight
  if (maxScroll > 0) {
    readingProgress.value = Math.min(100, Math.round((scrollTop / maxScroll) * 100))
  }
}

onUnmounted(() => { readingProgress.value = 0 })
const fontSizes = [
  { label: t('小'), value: 24 },
  { label: t('中'), value: 28 },
  { label: t('大'), value: 32 },
  { label: t('特大'), value: 36 },
]
const fontSizePx = computed(() => `${fontSize.value}rpx`)

// 相关推荐
interface RelatedPost {
  contentId: string
  title: string
  nickName?: string
  upNum: number
}
const relatedPosts = ref<RelatedPost[]>([])

const contentId = ref('')
// 修复: 请求 ID 追踪，防止快速切换帖子时旧请求覆盖新数据
let loadRequestId = 0

const images = computed(() => {
  if (!content.value?.contentUrl) return []
  try {
    // 尝试 JSON 解析（与 PostCard 组件保持一致）
    const parsed = JSON.parse(content.value.contentUrl)
    return Array.isArray(parsed) ? parsed : [content.value.contentUrl]
  } catch {
    // 如果不是 JSON，按逗号分隔
    return content.value.contentUrl.split(',').filter(Boolean)
  }
})

useLoad((options) => {
  contentId.value = options?.id || ''
  // 恢复字体偏好
  try { const saved = Taro.getStorageSync('feige_font_size'); if (saved) fontSize.value = saved } catch { /* ignore */ }
  // T7.2: 分享中心接入 — 先用 id 插值预热分享配置
  updateShareInterpolations({ id: contentId.value })
  loadData()
})

usePullDownRefresh(() => {
  // 修复: 下拉刷新应同时刷新帖子和评论
  // BUG-24修复: 重置页码后直接发起评论请求（请求序号守卫会丢弃在途的旧 loadMore 响应）
  commentPage.value = 1
  Promise.all([loadData(), loadComments()]).finally(() => Taro.stopPullDownRefresh())
})

// ============ V2-9修复: 作者/评论者资料富化 ============
// 参照 package_cross/detail 的 loadAuthorInfo：后端 Content/Comment 实体均无
// nickName/headimgUrl（仅 userId），不富化则作者恒显示"匿名用户"。
// 设计: 公开资料按 userId 缓存去重；评论批量富化限并发 4；失败静默保持占位，不阻塞主渲染。
const profileCache = new Map<string, { nickName?: string; headimgUrl?: string; isOfficial?: boolean }>()

/** 拉取公开资料（兼容新规范 nickName/avatarUrl 与旧字段 nickname/headimgUrl），成功写缓存 */
const fetchProfile = async (userId: string): Promise<{ nickName?: string; headimgUrl?: string; isOfficial?: boolean }> => {
  const cached = profileCache.get(userId)
  if (cached) return cached
  const u = await userApi.getProfile(userId) as unknown as {
    nickName?: string; nickname?: string; avatarUrl?: string | null; headimgUrl?: string | null; isOfficial?: number | boolean | null
  }
  const info = {
    nickName: u?.nickName || u?.nickname || '',
    headimgUrl: u?.avatarUrl || u?.headimgUrl || '',
    isOfficial: Number(u?.isOfficial) === 1,
  }
  profileCache.set(userId, info)
  return info
}

/** 帖子作者富化 — 竞态守卫: 快速切换帖子后丢弃过期回填 */
const enrichAuthor = (userId?: string, requestId = loadRequestId) => {
  if (!userId) return
  fetchProfile(userId)
    .then((info) => {
      if (requestId !== loadRequestId || !content.value || content.value.userId !== userId) return
      content.value.nickName = info.nickName || ''
      content.value.headimgUrl = info.headimgUrl || ''
      authorOfficial.value = info.isOfficial === true
    })
    .catch(() => { /* 资料加载失败按匿名占位展示 */ })
}

/** 批量评论者资料富化 — 限并发 4（一页最多 20 条评论，防瞬时打满请求队列） */
const enrichCommentAuthors = async (list: DetailComment[]) => {
  const targets = Array.from(new Set(
    list.filter((c) => c.userId && !profileCache.has(c.userId)).map((c) => c.userId as string),
  ))
  if (targets.length === 0) {
    applyProfiles(list)
    return
  }
  let cursor = 0
  const worker = async () => {
    while (cursor < targets.length) {
      const userId = targets[cursor]
      cursor += 1
      try { await fetchProfile(userId) } catch { /* 单个失败不影响其余 */ }
    }
  }
  await Promise.all(Array.from({ length: Math.min(4, targets.length) }, () => worker()))
  applyProfiles(list)
}

/** 将缓存中的资料回填到列表（list 元素来自响应式代理，赋值即触发视图更新） */
function applyProfiles(list: DetailComment[]) {
  for (const c of list) {
    if (!c.userId) continue
    const info = profileCache.get(c.userId)
    if (info && (!c.nickName || !c.headimgUrl)) {
      c.nickName = c.nickName || info.nickName || ''
      c.headimgUrl = c.headimgUrl || info.headimgUrl || ''
    }
  }
}

// ============ P1-10: 表情回应 ============
const EMOJIS = ['👍', '❤️', '😂', '😮', '😢', '🔥']
const reactions = ref(EMOJIS.map(e => ({ emoji: e, count: 0 })))
const myReaction = ref<string | null>(null)
const reacting = ref(false)

const loadReactions = async () => {
  try {
    const res = await reactionApi.summary(contentId.value)
    if (!res) return
    const counts = res.counts || {}
    reactions.value = EMOJIS.map(e => ({ emoji: e, count: counts[e] || 0 }))
    myReaction.value = res.mine || null
  } catch { /* 回应加载失败静默 */ }
}

const handleReact = async (emoji: string) => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  if (reacting.value) return
  reacting.value = true
  // 乐观更新
  const prev = myReaction.value
  reactions.value = reactions.value.map(r => {
    if (r.emoji === emoji) return { ...r, count: r.count + (prev === emoji ? -1 : 1) }
    if (prev && r.emoji === prev) return { ...r, count: Math.max(0, r.count - 1) }
    return r
  })
  myReaction.value = prev === emoji ? null : emoji
  try {
    const res = await reactionApi.toggle(contentId.value, emoji)
    const counts = res?.counts || {}
    reactions.value = EMOJIS.map(e => ({ emoji: e, count: counts[e] || 0 }))
    myReaction.value = res?.mine || null
    Taro.vibrateShort({ type: 'light' })
  } catch {
    // 回滚后从服务端恢复
    loadReactions()
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  } finally {
    reacting.value = false
  }
}

// ============ P2-6: AI 摘要 ============
const summaryText = ref('')
const summaryLoading = ref(false)
const aiLabel = t('内容由 AI 生成')

const handleSummary = async () => {
  if (summaryLoading.value) return
  if (summaryText.value) { summaryText.value = ''; return }
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  summaryLoading.value = true
  try {
    const res = await aiApi.summary(contentId.value)
    if (res?.available && res.summary) {
      summaryText.value = res.summary
    } else {
      Taro.showToast({ title: t('AI 暂时不可用，稍后再试'), icon: 'none' })
    }
  } catch (e) {
    Taro.showToast({ title: (e as Error)?.message || t('摘要生成失败'), icon: 'none' })
  } finally {
    summaryLoading.value = false
  }
}

// P2-2: 树洞匿名 — 匿名帖（contentType=2）下后端已掩码 userId=anonymous，评论者显示"匿名同学"
const commentCommenter = (comment: DetailComment): string => {
  if (comment.userId === 'anonymous' || !comment.nickName) return t('匿名同学')
  return comment.nickName
}

const loadData = async () => {  if (!contentId.value) return
  // 修复: 竞态条件防护
  const currentRequestId = ++loadRequestId
  loading.value = true
  authorOfficial.value = false
  try {
    const res = await contentApi.getDetail(contentId.value) as unknown as DetailContent
    if (currentRequestId !== loadRequestId) return // 已有新请求，放弃当前结果
    content.value = res
    // V2-9修复: 后端 Content 实体无 nickName/headimgUrl（仅 userId），
    // 按 userId 二次查询公开资料回填作者栏（异步不阻塞主渲染，失败保持匿名占位）
    const authorId = typeof res.userId === 'string' ? res.userId : undefined
    enrichAuthor(authorId, currentRequestId)
    // T7.2: 标题就绪后更新分享插值，生成真实分享标题/路径/分享图
    updateShareInterpolations({ id: contentId.value, title: content.value.title })
    // 修复Bug#57: 页面加载时从服务端获取点赞/收藏状态
    try { liked.value = await contentApi.checkLike(contentId.value) } catch { liked.value = false }
    if (currentRequestId !== loadRequestId) return
    try { collected.value = await contentApi.checkCollect(contentId.value) } catch { collected.value = false }
    if (currentRequestId !== loadRequestId) return
    // P0-8: 版主身份检查（静默，失败视为非版主）
    checkModerator()
    // P2: 官方账号标识 — 拉作者公开资料（匿名帖跳过）
    // 作者公开资料（含官方标识）由 enrichAuthor 统一缓存读取，避免重复调用带浏览量副作用的 profile 接口。
    // P1-10: 加载表情回应
    loadReactions()
    await loadComments()
    if (currentRequestId !== loadRequestId) return
    // 加载相关推荐
    loadRelatedPosts()
    // 生成自定义分享卡片（异步，不阻塞页面）
    generateShareImage()
  } catch { if (currentRequestId === loadRequestId) Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { if (currentRequestId === loadRequestId) loading.value = false }
}

const loadComments = async () => {
  // BUG-24修复: 不再因 commentsLoading 直接吞掉请求（否则下拉刷新会被在途 loadMore 阻塞），
  // 改用请求序号：仅最新一次请求的结果生效
  const currentRequestId = ++commentRequestId
  commentsLoading.value = true
  try {
    const res = await commentApi.getMain(contentId.value, commentPage.value, 20) as unknown as PageResult<DetailComment>
    if (currentRequestId !== commentRequestId) return // 已有更新的请求，丢弃过期结果
    comments.value = commentPage.value === 1 ? (res?.list || []) : [...comments.value, ...(res?.list || [])]
    hasMoreComments.value = res?.hasMore
    // V2-9修复: 评论作者资料富化（异步不阻塞，失败保持占位展示）
    void enrichCommentAuthors(comments.value)
  } catch (e) {
    if (currentRequestId !== commentRequestId) return
    // P1修复: 加载失败时回退页码，防止跳页丢数据
    if (commentPage.value > 1) commentPage.value--
    console.warn('加载评论失败', e)
  } finally {
    if (currentRequestId === commentRequestId) commentsLoading.value = false
  }
}

const loadMoreComments = () => { if (hasMoreComments.value && !commentsLoading.value) { commentPage.value++; loadComments() } }

// 加载相关推荐帖子
const loadRelatedPosts = async () => {
  if (!content.value?.plateName) return
  try {
    const res = await contentApi.getHome({ page: 1, pageSize: 5, requestType: 'hot' })
    const list = (res.list || []) as unknown as RelatedPost[]
    // 过滤掉当前帖子
    relatedPosts.value = list.filter(p => p.contentId !== contentId.value).slice(0, 4)
  } catch { /* ignore */ }
}

// 设置字体大小
const setFontSize = (size: number) => {
  fontSize.value = size
  try { Taro.setStorageSync('feige_font_size', size) } catch { /* ignore */ }
}

// 跳转相关帖子
const goRelated = (id: string) => {
  // 修复: id 参数校验，防止 URL 注入
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.redirectTo({ url: `/pages/content-detail/index?id=${id}` })
  }
}

const handleLike = async () => {
  try { await contentApi.like(contentId.value); liked.value = !liked.value; likeDelta.value += liked.value ? 1 : -1; Taro.vibrateShort({ type: 'light' }) }
  catch { Taro.showToast({ title: t('请先登录'), icon: 'none' }) }
}
// 修复Bug#56: handleCollect应调用后端API持久化收藏状态，而非仅切换本地状态
const handleCollect = async () => {
  try { await contentApi.collect(contentId.value); collected.value = !collected.value; Taro.vibrateShort({ type: 'medium' }) }
  catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}
const previewImage = (urls: string[], current: string) => Taro.previewImage({ urls, current })

// 保存图片到相册
const saveImage = async (url: string) => {
  try {
    const res = await Taro.showActionSheet({ itemList: [t('保存图片')] })
    if (res.tapIndex === 0) {
      // BUG-14修复: downloadFile 只下载到临时目录，必须再调用 saveImageToPhotosAlbum 才会写入相册
      const dl = await Taro.downloadFile({ url })
      try {
        await Taro.saveImageToPhotosAlbum({ filePath: dl.tempFilePath })
        Taro.showToast({ title: t('已保存'), icon: 'success' })
      } catch (err) {
        // 相册写入权限被拒时引导用户去设置页开启
        const errMsg = String((err as { errMsg?: string })?.errMsg || '')
        if (errMsg.includes('auth') || errMsg.includes('deny')) {
          const setting = await Taro.showModal({ title: t('提示'), content: t('未授权保存到相册，请在设置中开启权限') })
          if (setting.confirm) Taro.openSetting({})
        } else {
          Taro.showToast({ title: t('保存失败'), icon: 'none' })
        }
      }
    }
  } catch { /* 用户取消 */ }
}

// 评论等级徽章
const getCommentLevel = (comment: DetailComment): string => {
  const score = comment.scores ?? 0
  if (score >= 6000) return '🦅'
  if (score >= 3000) return '💎'
  if (score >= 1500) return '👑'
  if (score >= 700) return '🏅'
  if (score >= 300) return '🌟'
  if (score >= 100) return '⭐'
  return ''
}

// 评论点赞
const handleLikeComment = async (comment: DetailComment) => {
  try {
    const newLike = !comment.isLiked
    await commentApi.like(comment.commentId, newLike)
    comment.isLiked = newLike
    comment.upNum += newLike ? 1 : -1
    if (comment.upNum < 0) comment.upNum = 0
    Taro.vibrateShort({ type: 'light' })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

// 回复评论
const handleReplyTo = (comment: DetailComment) => {
  replyTo.value = comment
}

// ============ P1-1: 评论配图 ============
const pendingCommentImage = ref('')
const choosingImage = ref(false)

const chooseCommentImage = () => {
  if (choosingImage.value) return
  Taro.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: async (res) => {
      const filePath = res.tempFilePaths?.[0]
      if (!filePath) return
      choosingImage.value = true
      try {
        pendingCommentImage.value = await ossApi.uploadImage(filePath, 'comment')
      } catch {
        Taro.showToast({ title: t('图片上传失败'), icon: 'none' })
      } finally {
        choosingImage.value = false
      }
    },
  })
}

// 评论图片预览
const previewCommentImage = (comment: DetailComment) => {
  if (comment.commentUrl) {
    Taro.previewImage({ urls: [comment.commentUrl], current: comment.commentUrl })
  }
}

const cancelReply = () => { replyTo.value = null }

// 加载子评论
const loadChildComments = async (comment: DetailComment) => {
  try {
    const children = await commentApi.getChild(comment.commentId) as unknown as DetailComment[]
    comment.children = children
    // V2-9修复: 子评论作者资料同样按 userId 富化（异步，失败保持占位）
    void enrichCommentAuthors(comment.children)
  } catch { /* ignore */ }
}

// 发送评论
const handleSendComment = async () => {
  if (!commentText.value.trim()) { Taro.showToast({ title: t('请输入评论内容'), icon: 'none' }); return }
  if (sendingComment.value) return
  sendingComment.value = true
  try {
    const data: Record<string, unknown> = {
      contentId: contentId.value,
      commentText: commentText.value.trim(),
    }
    // P1-1: 附带评论图片
    if (pendingCommentImage.value) {
      data.commentUrl = pendingCommentImage.value
    }
    // BUG-4修复: 后端 CommentPublishDTO 的字段为 replyCommentId/isReply/isMain/replyNickName/replyUserId，
    // 此前发的 parentId 是 DTO 上不存在的字段被 Jackson 忽略，回复被当成一级主评论入库，
    // 导致 /v1/comment/child/{commentId} 查不到、回复功能整体失效
    if (replyTo.value) {
      data.replyCommentId = replyTo.value.commentId
      data.isReply = 1
      data.isMain = 0
      data.replyNickName = replyTo.value.nickName || ''
      data.replyUserId = replyTo.value.userId || ''
    }
    await commentApi.publish(data)
    commentText.value = ''
    pendingCommentImage.value = ''
    replyTo.value = null
    Taro.showToast({ title: t('评论成功'), icon: 'none', duration: 800 })
    // 刷新评论列表
    commentPage.value = 1
    await loadComments()
  } catch { Taro.showToast({ title: t('评论失败'), icon: 'none' }) } finally { sendingComment.value = false }
}

// ============ T7.2: 分享中心接入 ============
const { shareInfo, updateInterpolations: updateShareInterpolations } = useShareCenter('post')
const { generateShareCard } = useShareCard()
const shareCardUrl = ref('')

// 生成自定义分享卡片
const generateShareImage = async () => {
  if (!content.value) return
  try {
    shareCardUrl.value = await generateShareCard({
      title: content.value.title,
      content: content.value.contentText,
      authorName: content.value.nickName || '',
      authorAvatar: content.value.headimgUrl,
      coverUrl: images.value[0],
      contentId: contentId.value,
    })
  } catch { /* 分享卡片生成失败，回退到默认分享图 */ }
}

/** 微信要求分享 path 以 / 开头，统一规范化 */
const normalizeSharePath = (path: string) => (path.startsWith('/') ? path : `/${path}`)

useShareAppMessage(() => ({
  title: shareInfo.value.title,
  path: normalizeSharePath(shareInfo.value.path),
  imageUrl: shareCardUrl.value || shareInfo.value.imageUrl,
}))

useShareTimeline(() => ({
  title: shareInfo.value.title,
  query: `id=${contentId.value}`,
  imageUrl: shareCardUrl.value || shareInfo.value.imageUrl,
}))
</script>

<style lang="scss">
.content-detail { min-height: 100vh; background: var(--bg-card); }
.detail-skeleton { padding: 16rpx; }
.detail-loading, .detail-empty { display: flex; align-items: center; justify-content: center; height: 60vh; color: var(--text-tertiary); }
.reading-progress { position: fixed; top: 0; left: 0; right: 0; height: 4rpx; background: var(--separator); z-index: 999; }
.reading-progress__bar { height: 100%; background: linear-gradient(90deg, var(--accent), var(--secondary)); border-radius: 2rpx; transition: width var(--dur-fast) linear; }
.detail-scroll { height: calc(100vh - 180rpx); }
.author-bar { display: flex; align-items: center; padding: 24rpx; }
.author-avatar { width: 72rpx; height: 72rpx; border-radius: 50%; }
.author-avatar--placeholder {
  background: var(--accent); color: #fff;
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-28); font-weight: 600;
}
.author-info { flex: 1; margin-left: 16rpx; display: flex; flex-direction: column; }
.author-name { font-size: var(--fs-28); font-weight: 600; }
.author-name-row { display: flex; align-items: center; gap: 10rpx; }
.author-official {
  font-size: var(--fs-20); color: var(--warning); background: var(--warning-bg);
  border-radius: 6rpx; padding: 2rpx 10rpx; font-weight: 600;
}
.author-meta { font-size: var(--fs-22); color: var(--text-tertiary); }
.post-time { font-size: var(--fs-22); color: var(--text-disabled); }
.detail-title { display: block; font-size: var(--fs-36); font-weight: 700; padding: 0 24rpx; }
.detail-toolbar { display: flex; align-items: center; gap: 8rpx; padding: 8rpx 24rpx; }
.detail-toolbar__label { font-size: var(--fs-24); color: var(--text-disabled); }
.detail-toolbar__btn { font-size: var(--fs-24); color: var(--text-tertiary); padding: 8rpx 16rpx; border-radius: 8rpx; background: var(--bg-primary); }
.detail-toolbar__btn--active { color: var(--accent); background: var(--accent-bg); font-weight: 600; }
.detail-content { padding: 16rpx 24rpx; font-size: var(--fs-28); color: var(--text-primary); line-height: 1.8; }
.detail-images { padding: 0 24rpx; }
.detail-image-wrap { position: relative; margin-bottom: 12rpx; }
.detail-image { width: 100%; border-radius: 8rpx; }
.detail-image-badge { position: absolute; right: 12rpx; bottom: 20rpx; background: rgba(0,0,0,0.6); color: #fff; font-size: var(--fs-20); padding: 4rpx 12rpx; border-radius: 20rpx; }
.detail-stats { display: flex; gap: 24rpx; padding: 16rpx 24rpx; font-size: var(--fs-24); color: var(--text-tertiary); }
.detail-stats__ai { color: var(--accent); font-weight: 600; margin-left: auto; }
/* P2-6: AI 摘要卡片 */
.ai-summary {
  margin: 0 24rpx 16rpx;
  background: var(--accent-bg);
  border-radius: var(--radius-lg);
  padding: 24rpx;
}
.ai-summary__head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8rpx; }
.ai-summary__label { font-size: var(--fs-22); color: var(--accent); font-weight: 600; }
.ai-summary__close { font-size: var(--fs-32); color: var(--text-tertiary); padding: 0 8rpx; }
.ai-summary__text { font-size: var(--fs-26); color: var(--text-secondary); line-height: 1.7; }
/* P1-10: 表情回应栏 */
.reaction-bar { display: flex; flex-wrap: wrap; gap: 12rpx; padding: 8rpx 24rpx 16rpx; }
.reaction-bar__item {
  display: flex; align-items: center; gap: 6rpx;
  background: var(--bg-primary); border-radius: 28rpx; padding: 10rpx 22rpx;
  &--mine { background: var(--accent-bg); box-shadow: inset 0 0 0 2rpx var(--accent); }
}
.reaction-bar__emoji { font-size: var(--fs-30); }
.reaction-bar__count { font-size: var(--fs-24); color: var(--accent); font-weight: 600; }
.comment-section { padding: 24rpx; }
.section-title { font-size: var(--fs-30); font-weight: 600; margin-bottom: 16rpx; display: block; }
.comment-section__header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16rpx; }
.comment-sort { display: flex; align-items: center; gap: 8rpx; }
.comment-sort__btn { font-size: var(--fs-24); color: var(--text-tertiary); }
.comment-sort__btn--active { color: var(--accent); font-weight: 600; }
.comment-sort__sep { font-size: var(--fs-20); color: var(--text-disabled); }
.empty-comments { text-align: center; padding: 48rpx; color: var(--text-disabled); font-size: var(--fs-26); }
.comment-item { display: flex; padding: 16rpx 0; border-bottom: var(--hairline) solid var(--separator); }
.comment-avatar { width: 56rpx; height: 56rpx; border-radius: 50%; }
.comment-avatar--placeholder {
  background: var(--accent); color: #fff;
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-24); font-weight: 600; flex-shrink: 0;
}
.comment-body { flex: 1; margin-left: 16rpx; }
.comment-header { display: flex; align-items: center; gap: 8rpx; }
.comment-author { font-size: var(--fs-24); font-weight: 600; }
.comment-level { font-size: var(--fs-20); }
.comment-text { display: block; font-size: var(--fs-26); color: var(--text-primary); margin: 8rpx 0; }
.comment-image { width: 240rpx; border-radius: 12rpx; margin-top: 8rpx; }
.bottom-bar__img-preview { position: relative; display: inline-flex; margin-right: 8rpx; }
.bottom-bar__img-thumb { width: 64rpx; height: 64rpx; border-radius: 8rpx; }
.bottom-bar__img-remove {
  position: absolute; top: -10rpx; right: -10rpx;
  width: 32rpx; height: 32rpx; border-radius: 50%;
  background: rgba(0,0,0,0.6); color: #fff;
  display: flex; align-items: center; justify-content: center; font-size: var(--fs-22);
}
.comment-meta { display: flex; gap: 24rpx; font-size: var(--fs-22); color: var(--text-tertiary); }
.comment-action { padding: 4rpx 8rpx; border-radius: 8rpx; }
.comment-action--liked { color: var(--danger); }
.comment-children { background: var(--bg-primary); border-radius: 8rpx; padding: 12rpx 16rpx; margin-top: 8rpx; }
.comment-child { font-size: var(--fs-24); line-height: 1.6; color: var(--text-secondary); }
.comment-child__author { font-weight: 600; color: var(--accent); }
.comment-child__reply { color: var(--text-tertiary); margin-left: 4rpx; }
.comment-child__text { color: var(--text-primary); }
.comment-more-children { display: block; font-size: var(--fs-22); color: var(--accent); margin-top: 8rpx; }
.load-more { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
/* position:relative 是给回复提示条定位用的 —— 缺它时提示条按视口定位，
   负 top 会把它顶到屏幕外，等于"回复 ×"永远看不见 */
.bottom-bar {
  position: relative;
  display: flex; align-items: center; gap: 8rpx;
  height: 100rpx; padding: 0 16rpx;
  background: var(--bg-card);
  box-shadow: inset 0 var(--hairline) 0 var(--separator);
}
.bottom-bar__reply-hint { position: absolute; top: -56rpx; left: 0; right: 0; height: 56rpx; background: var(--bg-primary); display: flex; align-items: center; justify-content: space-between; padding: 0 24rpx; font-size: var(--fs-24); color: var(--text-secondary); }
.bottom-bar__reply-cancel { font-size: var(--fs-36); color: var(--text-tertiary); padding: 0 12rpx; }
.bottom-bar__input { flex: 1; height: 64rpx; background: var(--bg-fill); border-radius: 32rpx; padding: 0 24rpx; font-size: var(--fs-26); color: var(--text-primary); }
.bottom-bar__closed { display: flex; align-items: center; justify-content: center; color: var(--text-tertiary); font-size: var(--fs-24); }
.bar-item {
  display: flex; align-items: center; justify-content: center; gap: 6rpx;
  font-size: var(--fs-26); color: var(--text-secondary); min-width: 80rpx;
  transition: color var(--dur-fast) var(--ease-default);
}
.bar-item.is-liked { color: var(--danger); }
.related-section { padding: 24rpx; background: var(--bg-primary); }
.related-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
.related-list { display: flex; flex-direction: column; gap: 12rpx; }
.related-item { background: var(--bg-elevated); border-radius: var(--radius-md); padding: 20rpx; }
.related-item__title { font-size: var(--fs-26); color: var(--text-primary); display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.related-item__meta { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; margin-top: 6rpx; font-size: var(--fs-22); color: var(--text-tertiary); }
.related-item__author { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.share-canvas { width: 600px; height: 900px; position: fixed; left: -9999px; top: 0; }

/* V1: 更多操作弹层 */
.action-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: var(--bg-overlay); z-index: 1000; display: flex; align-items: flex-end; }
.action-sheet {
  width: 100%; background: var(--bg-elevated);
  border-radius: var(--radius-sheet) var(--radius-sheet) 0 0;
  padding-bottom: env(safe-area-inset-bottom);
  box-shadow: inset 0 var(--hairline) 0 var(--separator);
}
.action-sheet__item {
  display: flex; align-items: center; gap: 20rpx;
  padding: 30rpx var(--space-gutter); font-size: var(--fs-28); color: var(--text-primary);
  border-bottom: var(--hairline) solid var(--separator);
}
/* 图标本身尺寸走 .fi--md，这里只给语义色 */
.action-sheet__icon { color: var(--text-secondary); }
.action-sheet__icon--danger { color: var(--danger); }
.action-sheet__icon--warning { color: var(--warning); }
.action-sheet__item--cancel { justify-content: center; color: var(--text-tertiary); border-bottom: none; margin-top: 8rpx; }
</style>
