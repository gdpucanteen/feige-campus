<template>
  <view class="comments-page">
    <CustomNavBar :title="t('评论')" show-back />

    <scroll-view scroll-y class="comments-page__list" @scrolltolower="loadMore">
<view v-if="loading && commentList.length === 0" class="comments-page__loading">{{ t('加载中...') }}</view>
<view v-if="!loading && commentList.length === 0" class="comments-page__empty">{{ t('暂无评论，快来抢沙发~') }}</view>

      <!-- BUG-15修复: 对齐 Comment 实体（无 nickName/headimgUrl/schoolName，统一匿名展示）；
           点赞数用 upNum；子回复按 childrenNum 从 /v1/comment/child/{commentId} 拉取 -->
      <view v-for="(comment, i) in commentList" :key="i" class="comments-page__item">
        <view class="comments-page__avatar comments-page__avatar--fallback">👤</view>
        <view class="comments-page__item-body">
          <view class="comments-page__item-header">
            <text class="comments-page__item-name">{{ t('匿名用户') }}</text>
          </view>
          <text class="comments-page__item-text">{{ comment.commentText }}</text>
          <view class="comments-page__item-meta">
            <text class="comments-page__item-time">{{ comment.createTime }}</text>
            <view class="comments-page__item-actions">
              <text hover-class="h-dim" :hover-stay-time="90" @tap="toggleCommentLike(comment)">👍 {{ comment.upNum || 0 }}</text>
              <text hover-class="h-dim" :hover-stay-time="90" @tap="reply(comment)">{{ t('回复') }}</text>
            </view>
          </view>
          <!-- 子回复 -->
          <view v-if="(comment.childrenNum || 0) > 0 && !comment.replies" class="comments-page__replies-toggle t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="loadReplies(comment)">
            {{ t('查看') }} {{ comment.childrenNum }} {{ t('条回复') }}
          </view>
          <view v-if="comment.replies && comment.replies.length > 0" class="comments-page__replies">
            <view v-for="(reply, ri) in comment.replies" :key="ri" class="comments-page__reply">
              <text class="comments-page__reply-name">{{ reply.nickName || t('匿名用户') }}</text>
              <text v-if="reply.toNickName" class="comments-page__reply-to"> {{ t('回复') }} </text>
              <text v-if="reply.toNickName" class="comments-page__reply-name">{{ reply.toNickName }}</text>
              <text class="comments-page__reply-text">：{{ reply.commentText }}</text>
            </view>
          </view>
        </view>
      </view>

      <view v-if="loading && commentList.length > 0" class="comments-page__more">{{ t('加载中...') }}</view>
      <view v-if="!loading && !hasMore && commentList.length > 0" class="comments-page__end">{{ t('没有更多了') }}</view>
    </scroll-view>

    <!-- 底部输入 -->
    <view class="comments-page__input-bar">
      <input v-model="inputText" class="comments-page__input" :placeholder="placeholder" confirm-type="send" @confirm="sendComment" />
      <view class="comments-page__send-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="sendComment">{{ t('发送') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi, commentApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const contentId = ref('')
const loading = ref(false)
const hasMore = ref(true)
const page = ref(1)
const inputText = ref('')
type Reply = { nickName?: string; toNickName?: string; commentText?: string }
/** 对齐后端 Comment 实体字段（commentText/upNum/childrenNum/replyNickName） */
type Comment = {
  commentId?: string
  commentText?: string
  createTime?: string
  upNum?: number
  childrenNum?: number
  /** 本地会话点赞态（后端未返回当前用户点赞状态） */
  liked?: boolean
  /** 仅本地回复目标使用（回复列表项可能带昵称，后端实体无此字段） */
  nickName?: string
  replies?: Reply[]
}
const replyTo = ref<Comment | null>(null)
const commentList = ref<Comment[]>([])

const placeholder = computed(() => replyTo.value ? `回复 ${replyTo.value.nickName}` : t('写评论...'))

useLoad((options) => {
  contentId.value = options?.id || ''
  if (!contentId.value) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1000)
    return
  }
  loadComments()
})

const loadComments = async (isLoadMore = false) => {
  if (loading.value) return
  if (!isLoadMore) { page.value = 1 }
  loading.value = true
  try {
    const res = await contentApi.comments(contentId.value, { page: page.value, pageSize: 20 } as Record<string, string | number | boolean | undefined>) as unknown as { list?: Comment[] } | Comment[]
    const items = Array.isArray(res) ? res : (res?.list || [])
    if (isLoadMore) {
      commentList.value = [...commentList.value, ...items]
    } else {
      commentList.value = items
    }
    hasMore.value = items.length >= 20
  } catch (e) {
    // P1修复: 加载更多失败时回退页码，防止跳页丢数据
    if (isLoadMore && page.value > 1) page.value--
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadComments(true)
  }
}

const reply = (comment: Comment) => {
  replyTo.value = comment
}

/** BUG-15修复: 按后端 CommentPublishDTO 契约发布
 * （原 parentId 字段不存在被丢弃，"回复"实际发成了 isMain=1 的顶级评论） */
const sendComment = async () => {
  if (!inputText.value) { Taro.showToast({ title: t('请输入评论'), icon: 'none' }); return }
  try {
    if (replyTo.value) {
      await commentApi.publish({
        contentId: contentId.value,
        commentText: inputText.value,
        replyCommentId: String(replyTo.value.commentId || ''),
        isReply: 1,
        isMain: 0,
      })
    } else {
      await commentApi.publish({
        contentId: contentId.value,
        commentText: inputText.value,
        isMain: 1,
      })
    }
    inputText.value = ''
    replyTo.value = null
    Taro.showToast({ title: t('评论成功'), icon: 'success' })
    loadComments()
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('评论失败'), icon: 'none' })
  }
}

/** BUG-15修复: 子评论从后端 /v1/comment/child/{commentId} 拉取（原 comment.replies 字段不存在，永不渲染） */
const loadReplies = async (comment: Comment) => {
  if (!comment.commentId || comment.replies) return
  try {
    const res = await commentApi.getChild(String(comment.commentId))
    const list = (Array.isArray(res) ? res : []) as Array<{ replyNickName?: string; commentText?: string }>
    comment.replies = list.map((c) => ({
      nickName: t('匿名用户'),
      toNickName: c?.replyNickName || '',
      commentText: c?.commentText || '',
    }))
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  }
}

const toggleCommentLike = async (comment: Comment) => {
  if (!comment.commentId) return
  try {
    // BUG-15修复: 取消赞需传 isLike=false（原固定 isLike:true，UI 取消但服务端不取消，状态永久漂移）
    const next = !comment.liked
    await commentApi.like(String(comment.commentId), next)
    comment.liked = next
    comment.upNum = Math.max(0, (comment.upNum || 0) + (next ? 1 : -1))
  } catch (e) { console.warn('评论点赞失败', e) }
}
</script>

<style lang="scss">
.comments-page { min-height: 100vh; background: var(--bg-primary); }
.comments-page__list { height: calc(100vh - 120rpx); }
.comments-page__loading, .comments-page__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.comments-page__more, .comments-page__end { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }
.comments-page__item { display: flex; background: var(--bg-card); padding: 24rpx; margin: 0 16rpx 8rpx; border-radius: 12rpx; }
.comments-page__avatar { width: 64rpx; height: 64rpx; border-radius: 50%; background: var(--bg-primary); flex-shrink: 0; }
.comments-page__avatar--fallback { display: flex; align-items: center; justify-content: center; font-size: var(--fs-36); }
.comments-page__replies-toggle { margin-top: 12rpx; font-size: var(--fs-24); color: var(--accent); }
.comments-page__item-body { flex: 1; margin-left: 16rpx; }
.comments-page__item-header { display: flex; align-items: center; gap: 12rpx; margin-bottom: 8rpx; }
.comments-page__item-name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
.comments-page__item-school { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 2rpx 8rpx; border-radius: 6rpx; }
.comments-page__item-text { font-size: var(--fs-28); color: var(--text-primary); line-height: 1.6; display: block; }
.comments-page__item-meta { display: flex; justify-content: space-between; align-items: center; margin-top: 12rpx; }
.comments-page__item-time { font-size: var(--fs-22); color: var(--text-tertiary); }
.comments-page__item-actions { display: flex; gap: 24rpx; font-size: var(--fs-24); color: var(--text-secondary); }
.comments-page__replies { background: var(--bg-primary); border-radius: 12rpx; padding: 16rpx; margin-top: 12rpx; }
.comments-page__reply { font-size: var(--fs-26); color: var(--text-secondary); margin-bottom: 8rpx; }
.comments-page__reply-name { color: var(--accent); font-weight: 500; }
.comments-page__reply-to { color: var(--text-tertiary); }
.comments-page__reply-text { color: var(--text-primary); }
.comments-page__input-bar { position: fixed; bottom: 0; left: 0; right: 0; display: flex; align-items: center; gap: 16rpx; padding: 16rpx 24rpx; background: var(--bg-card); box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.comments-page__input { flex: 1; height: 72rpx; background: var(--bg-primary); border-radius: 36rpx; padding: 0 32rpx; font-size: var(--fs-28); }
.comments-page__send-btn { background: var(--accent); color: #fff; padding: 16rpx 32rpx; border-radius: 36rpx; font-size: var(--fs-28); font-weight: 600; }
</style>
