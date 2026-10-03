<template>
  <view class="v2-detail feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <view v-else-if="state === 'error'" class="feige-phase feige-phase--error">
      <text>{{ errorText }}</text>
      <button class="feige-button v2-detail__retry" @tap="load">重试</button>
    </view>

    <!-- 服务端访问策略拒绝（accessGranted=false 占位返回）：不猜内容，只给认证引导 -->
    <view v-else-if="restricted" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-lock-gray v2-detail__restricted-glyph" /></view>
      <text class="v2-detail__restricted">{{ restrictedText }}</text>
      <text v-if="content?.excerpt" class="v2-detail__excerpt">{{ content.excerpt }}</text>
      <button class="feige-button v2-detail__retry" @tap="goVerify">去完成学生认证</button>
    </view>

    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-detail__restricted-glyph" /></view>
      <text class="feige-empty__title">内容不存在或已删除</text>
    </view>

    <view v-else class="v2-detail__panel">
      <view class="feige-card v2-detail__main">
        <text v-if="content?.title" class="v2-detail__title">{{ content?.title }}</text>

        <!-- 作者区：可进用户主页；匿名/脱敏作者是稳定别名 ID，不代表真实用户，不给互动入口 -->
        <view class="v2-detail__author-row">
          <view class="v2-detail__author" @tap="openAuthorProfile">
            <view class="feige-avatar feige-avatar--md">{{ authorInitial }}</view>
            <view class="v2-detail__author-main">
              <text class="v2-detail__author-handle">{{ content?.author?.handle ?? '匿名' }}</text>
              <text class="v2-detail__author-sub">{{ createdAtText }}</text>
            </view>
          </view>
          <template v-if="showAuthorActions">
            <button
              class="feige-pill"
              :class="{ 'feige-pill--on': following }"
              :disabled="followSubmitting"
              @tap="toggleFollow"
            >{{ following ? '已关注' : '+ 关注' }}</button>
            <button class="feige-pill feige-pill--plain" :disabled="dmSubmitting" @tap="startDm">私信</button>
          </template>
        </view>

        <text class="v2-detail__body">{{ content?.body }}</text>

        <!-- 媒体：mediaIds 逐个换短时效下载链接；失败渲染占位，不假装加载成功 -->
        <view v-if="mediaViews.length > 0" class="v2-detail__media">
          <template v-for="(media, index) in mediaViews" :key="media.mediaId">
            <image
              v-if="media.url"
              class="v2-detail__media-image"
              :src="media.url"
              mode="aspectFill"
              lazy-load
              @error="onMediaError(index)"
            />
            <view v-else class="v2-detail__media-placeholder">
              <view class="feige-i feige-i-image-gray v2-detail__media-glyph" />
              <text>{{ media.failed ? '图片加载失败' : '图片加载中…' }}</text>
            </view>
          </template>
        </view>

        <view class="v2-detail__stats">
          <text>赞 {{ content?.stats?.reactionCount ?? 0 }}</text>
          <text>评 {{ content?.stats?.commentCount ?? 0 }}</text>
          <text>转 {{ content?.stats?.repostCount ?? 0 }}</text>
          <text v-if="(content?.stats?.favoriteCount ?? 0) > 0">藏 {{ content?.stats?.favoriteCount }}</text>
        </view>

        <!-- 互动栏 -->
        <view class="v2-detail__actions">
          <button
            class="v2-detail__action"
            :class="{ 'v2-detail__action--on': likedReactionId }"
            :disabled="likeSubmitting"
            @tap="likeContent"
            @longpress="openReactionPanel"
          >
            <view class="feige-i v2-detail__action-icon" :class="likedReactionId ? 'feige-i-heart-red' : 'feige-i-heart-gray'" />
            <text>{{ likedReactionId ? '已赞' : '赞' }}</text>
          </button>
          <button class="v2-detail__action" @tap="scrollToComments">
            <view class="feige-i feige-i-comment-gray v2-detail__action-icon" />
            <text>评论</text>
          </button>
          <button
            class="v2-detail__action"
            :class="{ 'v2-detail__action--on': favoritedItemId }"
            :disabled="favoriteSubmitting"
            @tap="favoriteContent"
          >
            <view class="feige-i v2-detail__action-icon" :class="favoritedItemId ? 'feige-i-star-gold' : 'feige-i-star-gray'" />
            <text>{{ favoritedItemId ? '已收藏' : '收藏' }}</text>
          </button>
          <button class="v2-detail__action" :disabled="repostSubmitting" @tap="repostFlow">
            <view class="feige-i feige-i-share-gray v2-detail__action-icon" />
            <text>转发</text>
          </button>
          <button class="v2-detail__action v2-detail__action--danger" @tap="reportFlow">
            <view class="feige-i feige-i-flag-red v2-detail__action-icon" />
            <text>举报</text>
          </button>
        </view>

        <!-- 本人内容：编辑（乐观锁）/ 删除（二次确认） -->
        <view v-if="isSelfContent" class="v2-detail__owner-actions">
          <button class="feige-pill feige-pill--plain" @tap="openEditor">
            <view class="v2-detail__pill-with-icon"><view class="feige-i feige-i-edit-indigo v2-detail__pill-icon" /><text>编辑</text></view>
          </button>
          <button class="feige-pill feige-pill--danger" @tap="confirmDelete">删除</button>
        </view>
      </view>

      <view class="feige-card v2-detail__comments">
        <text class="v2-detail__section">评论</text>

        <!-- 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：正文/媒体/互动栏不被整页错误页替换 -->
        <view v-if="commentLoadError" class="v2-detail__comments-error" @tap="retryComments">
          <text>{{ commentLoadError }}</text>
          <text class="v2-detail__comments-retry">· 点击重试</text>
        </view>

        <view class="v2-detail__composer">
          <input
            v-model="commentDraft"
            class="v2-detail__composer-input"
            placeholder="说点什么…（最多 1000 字）"
            :maxlength="2000"
            :disabled="commentSubmitting"
          />
          <button
            class="v2-detail__composer-send"
            :disabled="commentSubmitting || !commentDraft.trim()"
            @tap="submitComment"
          >{{ commentSubmitting ? '发表中…' : '发表' }}</button>
        </view>
        <text v-if="commentDraft" class="v2-detail__composer-count">{{ codePointLength(commentDraft) }}/1000</text>
        <text v-if="commentError" class="v2-detail__composer-error">{{ commentError }}</text>

        <view v-if="comments.length === 0 && !commentLoadError" class="v2-detail__empty">还没有评论</view>
        <view v-for="comment in comments" :id="`c-${comment.id}`" :key="comment.id" class="v2-detail__comment">
          <text class="v2-detail__comment-author">{{ comment.author?.handle ?? '匿名' }}</text>
          <text class="v2-detail__comment-body">{{ comment.body }}</text>
          <view class="v2-detail__comment-foot">
            <text
              v-if="comment.state !== 'DELETED'"
              class="v2-detail__comment-like"
              :class="{ 'v2-detail__comment-like--on': commentLikedReactions[comment.id] }"
              @tap="toggleCommentLike(comment)"
            >{{ commentLikedReactions[comment.id] ? '已赞' : '点赞' }} · {{ comment.reactionCount ?? 0 }}</text>
            <text
              v-if="isSelfComment(comment)"
              class="v2-detail__comment-delete"
              @tap="removeComment(comment)"
            >删除</text>
            <text
              v-if="comment.state !== 'DELETED'"
              class="v2-detail__comment-reply"
              @tap="beginReply(comment)"
            >回复</text>
          </view>
          <view v-if="replyTarget?.commentId === comment.id" class="v2-detail__reply-box">
            <input
              v-model="replyDraft"
              class="v2-detail__composer-input"
              :placeholder="replyTarget.placeholder"
              :maxlength="2000"
              :disabled="replySubmitting"
            />
            <button
              class="v2-detail__composer-send"
              :disabled="replySubmitting || !replyDraft.trim()"
              @tap="submitReply"
            >{{ replySubmitting ? '回复中…' : '回复' }}</button>
          </view>
          <text v-if="replyTarget?.commentId === comment.id && replyError" class="v2-detail__composer-error">{{ replyError }}</text>
          <!-- 楼中楼：replyCount>0 才出现入口；展开后就地分页，不再整表重拉 -->
          <text
            v-if="(comment.replyCount ?? 0) > 0 || expandedReplies[comment.id]"
            class="v2-detail__comment-reply v2-detail__replies-toggle"
            @tap="toggleReplies(comment)"
          >{{ expandedReplies[comment.id] ? '收起回复' : `展开 ${comment.replyCount} 条回复` }}</text>
          <view v-if="expandedReplies[comment.id]" class="v2-detail__replies">
            <text
              v-if="repliesLoading[comment.id] && (repliesByComment[comment.id] ?? []).length === 0"
              class="v2-detail__empty"
            >回复加载中…</text>
            <view v-for="reply in repliesByComment[comment.id] ?? []" :key="reply.id" class="v2-detail__reply">
              <text class="v2-detail__reply-author">{{ reply.author?.handle ?? '匿名' }}</text>
              <text class="v2-detail__reply-body">{{ reply.body }}</text>
            </view>
            <!-- 错误态与空态区分（论坛审查 P2-2）：失败可点重试，不再误显"暂无回复" -->
            <view v-if="repliesError[comment.id]" class="v2-detail__comments-error" @tap="retryReplies(comment)">
              <text>{{ repliesError[comment.id] }}</text>
              <text class="v2-detail__comments-retry">· 点击重试</text>
            </view>
            <text
              v-else-if="!repliesLoading[comment.id] && (repliesByComment[comment.id] ?? []).length === 0"
              class="v2-detail__empty"
            >暂无回复</text>
            <button
              v-if="repliesHasMore[comment.id]"
              class="v2-detail__more"
              :disabled="repliesLoading[comment.id]"
              @tap="loadMoreReplies(comment)"
            >{{ repliesLoading[comment.id] ? '加载中…' : '更多回复' }}</button>
          </view>
        </view>
        <button
          v-if="hasMoreComments"
          class="v2-detail__more"
          :disabled="state === 'submitting'"
          @tap="loadMoreComments"
        >{{ state === 'submitting' ? '加载中…' : '加载更多评论' }}</button>
      </view>
    </view>

    <!-- 本人编辑弹层：PATCH + expectedVersion 乐观锁；409 提示刷新 -->
    <view v-if="editorVisible" class="v2-detail__editor-mask" @tap="closeEditor">
      <view class="v2-detail__editor" @tap.stop>
        <text class="v2-detail__section">编辑内容</text>
        <input v-model="editTitle" class="v2-detail__editor-input" placeholder="标题（可留空）" :disabled="editSubmitting" />
        <textarea
          v-model="editBody"
          class="v2-detail__editor-body"
          placeholder="正文"
          :maxlength="-1"
          :disabled="editSubmitting"
        />
        <text v-if="editError" class="v2-detail__composer-error">{{ editError }}</text>
        <button v-if="editConflict" class="feige-pill feige-pill--plain" @tap="refreshAfterConflict">刷新内容</button>
        <view class="v2-detail__editor-actions">
          <button class="feige-pill feige-pill--plain" :disabled="editSubmitting" @tap="closeEditor">取消</button>
          <button
            class="feige-pill"
            :disabled="editSubmitting || !editBody.trim()"
            @tap="saveEdit"
          >{{ editSubmitting ? '保存中…' : '保存' }}</button>
        </view>
      </view>
    </view>

    <!-- 表态面板（论坛 B7）：长按点赞键弹出，五档语义化回应；已选档位打勾，再点取消 -->
    <view v-if="reactionPanelVisible" class="v2-reaction-panel__mask" @tap="closeReactionPanel">
      <view class="v2-reaction-panel" @tap.stop>
        <button
          v-for="r in REACTIONS"
          :key="r.kind"
          class="v2-reaction-panel__item"
          :class="{ 'v2-reaction-panel__item--on': reactionByKind[r.kind] }"
          :disabled="likeSubmitting"
          @tap="pickReaction(r.kind)"
        >
          <text class="v2-reaction-panel__emoji">{{ r.emoji }}</text>
          <text class="v2-reaction-panel__name">{{ r.name }}</text>
          <text v-if="reactionByKind[r.kind]" class="v2-reaction-panel__check">✓</text>
        </button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容详情。
 * 访问策略：服务端对未认证学生返回占位（accessGranted=false）或 403 学生认证家族错误码，
 * 两种情况都渲染"完成学生认证后可查看"，绝不展示受限正文。
 *
 * 互动口径（契约事实）：
 * - Content 不携带本人表态状态/表态 ID，因此本页只做点赞（react），不做取消赞；
 *   计数以服务端返回（Reaction.totalCounter）为准，页面不维护"已赞"状态。
 * - 关注状态契约里没有"查询与某人的关系"读端点：按钮初始一律"关注"，
 *   动作结果以 setFollow 返回的 FollowState.following 为准，之后按它切换文案。
 * - 所有写操作幂等键由 client 统一生成并在重试中复用（见 services/api/client.ts）。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useShareAppMessage } from '@tarojs/taro'
import { V2ApiError, generateIdempotencyKey } from '../../services/api/client'
import {
  addFavoriteItem,
  CONTENT_PATHS,
  createComment,
  createDmConversation,
  createFavoriteFolder,
  deleteComment,
  deleteContent,
  getContent,
  getMediaDownloadUrl,
  listComments,
  listCommentReplies,
  listFavoriteFolders,
  react,
  removeReaction,
  repostContent,
  replyToComment,
  reportContent,
  setFollow,
  updateContent,
} from '../../services/api/content'
import type { Comment, Content } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'

/** 举报原因：枚举按契约 ReportCreateRequest.reason，文案为展示标签。 */
const REPORT_REASONS = [
  { value: 'PORN', label: '色情低俗' },
  { value: 'VIOLENCE', label: '暴力血腥' },
  { value: 'POLITICAL', label: '违法违规' },
  { value: 'ADVERTISEMENT', label: '垃圾广告' },
  { value: 'HARASSMENT', label: '骚扰辱骂' },
  { value: 'PRIVACY_LEAK', label: '隐私泄露' },
  { value: 'FRAUD', label: '欺诈诈骗' },
  { value: 'OTHER', label: '其他' },
] as const

const state = ref<PagePhase>('loading')
const errorText = ref('')
const content = ref<Content | null>(null)
const restricted = ref(false)
const restrictedText = ref(STUDENT_VERIFY_GUIDE_TEXT)
const comments = ref<Comment[]>([])
const nextCursor = ref<string | null>(null)
const hasMoreComments = ref(false)

// ---------- 楼中楼（GET /comments/{id}/replies，按父评论就地分页） ----------
const repliesByComment = ref<Record<string, Comment[]>>({})
const repliesCursor = ref<Record<string, string | null>>({})
const repliesHasMore = ref<Record<string, boolean>>({})
const expandedReplies = ref<Record<string, boolean>>({})
// 加载/错误态按楼层隔离（论坛审查 P2-2）：此前的全局单飞会让"快速展开第二层"被静默丢弃，
// 错误也被 toast 吞掉后渲染成"暂无回复"，与 replyCount 矛盾
const repliesLoading = ref<Record<string, boolean>>({})
const repliesError = ref<Record<string, string>>({})

// ---------- 身份 / 作者互动 ----------
const selfUserId = ref('')
const following = ref(false)
const followSubmitting = ref(false)
const dmSubmitting = ref(false)

const contentId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

const createdAtText = computed(() => formatDateTime(content.value?.createdAt))
const authorInitial = computed(() => (content.value?.author?.handle || '匿').slice(0, 1).toUpperCase())

/** 匿名/脱敏作者的 authorId 是稳定别名而非真实用户 ID：不提供主页/关注/私信入口。 */
const authorInteractable = computed(() => {
  const author = content.value?.author
  return Boolean(author && !author.anonymous && !author.masked && author.authorId)
})

const isSelfContent = computed(() => {
  const author = content.value?.author
  return Boolean(author && !author.anonymous && selfUserId.value && author.authorId === selfUserId.value)
})

const showAuthorActions = computed(() => authorInteractable.value && !isSelfContent.value)

async function loadSelf(): Promise<void> {
  try {
    const user = await me()
    selfUserId.value = user.userId
  } catch {
    selfUserId.value = ''
  }
}

function openAuthorProfile(): void {
  const author = content.value?.author
  if (!authorInteractable.value || !author) return
  void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${author.authorId}` })
}

/** setFollow 结果以服务端 FollowState 为准；契约没有"查关系"读端点，初始一律按未关注。 */
async function toggleFollow(): Promise<void> {
  const author = content.value?.author
  if (!authorInteractable.value || !author || followSubmitting.value) return
  followSubmitting.value = true
  try {
    const result = await setFollow({ targetUserId: author.authorId, follow: !following.value })
    following.value = result.following
    Taro.showToast({ title: result.following ? '已关注' : '已取消关注', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '关注操作失败'), icon: 'none' })
  } finally {
    followSubmitting.value = false
  }
}

async function startDm(): Promise<void> {
  const author = content.value?.author
  if (!authorInteractable.value || !author || dmSubmitting.value) return
  dmSubmitting.value = true
  try {
    const conversation = await createDmConversation({ peerUserId: author.authorId, source: 'CONTENT' })
    await Taro.navigateTo?.({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '私信会话创建失败'), icon: 'none' })
  } finally {
    dmSubmitting.value = false
  }
}

// ---------- 媒体 ----------
interface MediaView {
  mediaId: string
  url: string
  failed: boolean
}
const mediaViews = ref<MediaView[]>([])

async function loadMedia(loaded: Content): Promise<void> {
  const ids = loaded.mediaIds ?? []
  mediaViews.value = ids.map((mediaId) => ({ mediaId, url: '', failed: false }))
  await Promise.all(ids.map(async (mediaId, index) => {
    try {
      const download = await getMediaDownloadUrl(mediaId)
      if (mediaViews.value[index]?.mediaId === mediaId) mediaViews.value[index].url = download.url
    } catch {
      if (mediaViews.value[index]?.mediaId === mediaId) mediaViews.value[index].failed = true
    }
  }))
}

function onMediaError(index: number): void {
  if (mediaViews.value[index]) mediaViews.value[index].failed = true
}

// ---------- 互动栏 ----------
const likeSubmitting = ref(false)
const favoriteSubmitting = ref(false)
/** 会话内已藏态（FavoriteItem.id = 收藏反应事实 ID）：有值即可取消收藏 */
const favoritedItemId = ref('')
const repostSubmitting = ref(false)

function patchStats(patch: Partial<NonNullable<Content['stats']>>): void {
  if (!content.value) return
  content.value = { ...content.value, stats: { ...(content.value.stats ?? {}), ...patch } }
}

/** 会话内已赞态（Reaction.id）：有值即可取消赞。契约无"我是否赞过"读端点，跨会话以服务端为准（与 feed 同口径）。 */
const likedReactionId = ref('')

// ---------- 表态面板（论坛 B7）：长按点赞键弹出五档语义化回应 ----------
const REACTIONS: Array<{ kind: 'LIKE' | 'AGREE' | 'INSIGHTFUL' | 'FUNNY' | 'SAD'; emoji: string; name: string }> = [
  { kind: 'LIKE', emoji: '❤️', name: '赞' },
  { kind: 'AGREE', emoji: '👍', name: '赞同' },
  { kind: 'INSIGHTFUL', emoji: '💡', name: '有料' },
  { kind: 'FUNNY', emoji: '😄', name: '乐了' },
  { kind: 'SAD', emoji: '😢', name: '心疼' },
]

const reactionPanelVisible = ref(false)
/** 各档生效反应（kind → Reaction.id）：五档相互独立，与生产 uk_(actor,target,kind) 一致 */
const reactionByKind = ref<Record<string, string>>({})

function openReactionPanel(): void {
  reactionPanelVisible.value = true
}

function closeReactionPanel(): void {
  reactionPanelVisible.value = false
}

async function pickReaction(kind: 'LIKE' | 'AGREE' | 'INSIGHTFUL' | 'FUNNY' | 'SAD'): Promise<void> {
  if (!contentId.value || likeSubmitting.value) return
  const existing = reactionByKind.value[kind]
  likeSubmitting.value = true
  const previousCount = content.value?.stats?.reactionCount ?? 0
  try {
    if (existing) {
      patchStats({ reactionCount: Math.max(0, previousCount - 1) })
      await removeReaction(existing)
      const next = { ...reactionByKind.value }
      delete next[kind]
      reactionByKind.value = next
      if (kind === 'LIKE') likedReactionId.value = ''
    } else {
      patchStats({ reactionCount: previousCount + 1 })
      const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind })
      reactionByKind.value = { ...reactionByKind.value, [kind]: reaction.id }
      if (kind === 'LIKE') likedReactionId.value = reaction.id
      if (typeof reaction.totalCounter === 'number') patchStats({ reactionCount: reaction.totalCounter })
    }
    reactionPanelVisible.value = false
  } catch (cause) {
    patchStats({ reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, '表态失败'), icon: 'none' })
  } finally {
    likeSubmitting.value = false
  }
}

async function likeContent(): Promise<void> {
  if (!contentId.value || likeSubmitting.value) return
  likeSubmitting.value = true
  const previousCount = content.value?.stats?.reactionCount ?? 0
  if (likedReactionId.value) {
    // 会话内已赞：再点 = 取消赞（论坛审查 P2-15，此前只进不出、与 feed 同页不同命）
    patchStats({ reactionCount: Math.max(0, previousCount - 1) })
    try {
      await removeReaction(likedReactionId.value)
      likedReactionId.value = ''
      const next = { ...reactionByKind.value }
      delete next.LIKE
      reactionByKind.value = next
    } catch (cause) {
      patchStats({ reactionCount: previousCount })
      Taro.showToast({ title: errorTextOf(cause, '取消赞失败'), icon: 'none' })
    } finally {
      likeSubmitting.value = false
    }
    return
  }
  patchStats({ reactionCount: previousCount + 1 })
  try {
    const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind: 'LIKE' })
    likedReactionId.value = reaction.id
    reactionByKind.value = { ...reactionByKind.value, LIKE: reaction.id }
    // 计数以服务端返回为准，缺失时保持本地 +1 即时反馈
    if (typeof reaction.totalCounter === 'number') patchStats({ reactionCount: reaction.totalCounter })
  } catch (cause) {
    patchStats({ reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, '点赞失败'), icon: 'none' })
  } finally {
    likeSubmitting.value = false
  }
}

/** 评论表态（论坛审查：契约 Comment.reactionCount 此前 UI 未消费）；会话内双态，口径同点赞。 */
const commentLikedReactions = ref<Record<string, string>>({})
const commentLikeSubmitting = ref<Record<string, boolean>>({})

function patchComment(id: string, patch: Partial<Comment>): void {
  comments.value = comments.value.map((item) => (item.id === id ? { ...item, ...patch } : item))
}

async function toggleCommentLike(comment: Comment): Promise<void> {
  if (commentLikeSubmitting.value[comment.id]) return
  commentLikeSubmitting.value = { ...commentLikeSubmitting.value, [comment.id]: true }
  const reactionId = commentLikedReactions.value[comment.id]
  try {
    if (reactionId) {
      await removeReaction(reactionId)
      const rest = { ...commentLikedReactions.value }
      delete rest[comment.id]
      commentLikedReactions.value = rest
      patchComment(comment.id, { reactionCount: Math.max(0, (comment.reactionCount ?? 1) - 1) })
    } else {
      const reaction = await react({ targetType: 'COMMENT', targetId: comment.id, kind: 'LIKE' })
      commentLikedReactions.value = { ...commentLikedReactions.value, [comment.id]: reaction.id }
      patchComment(comment.id, {
        reactionCount: typeof reaction.totalCounter === 'number'
          ? reaction.totalCounter
          : (comment.reactionCount ?? 0) + 1,
      })
    }
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '点赞失败'), icon: 'none' })
  } finally {
    commentLikeSubmitting.value = { ...commentLikeSubmitting.value, [comment.id]: false }
  }
}

/**
 * 收藏：取第一个收藏夹，没有就建"默认收藏"再加条目。
 * 契约的 FavoriteItemCreateRequest.targetType 允许 CONTENT/LISTING/COURSE，
 * 其中 LISTING/COURSE 是服务端 503 未开放能力，本页只提交 CONTENT。
 */
async function favoriteContent(): Promise<void> {
  if (!contentId.value || favoriteSubmitting.value) return
  // 已收藏（会话内）：再点 = 取消收藏。契约没有"我是否收藏过"读端点，状态只能会话内起步，
  // 与点赞同口径；跨会话的"已藏"判定留给收藏夹页。
  if (favoritedItemId.value) {
    await unfavoriteContent()
    return
  }
  favoriteSubmitting.value = true
  try {
    const foldersPage = await listFavoriteFolders({ limit: 20 })
    let folder = foldersPage.items[0]
    if (!folder) folder = await createFavoriteFolder({ name: '默认收藏' })
    const item = await addFavoriteItem(folder.id, { targetType: 'CONTENT', targetId: contentId.value })
    // FavoriteItem.id 即收藏反应事实 ID：持有它才有取消能力（论坛 P1-7 此前只进不出）
    favoritedItemId.value = item.id
    patchStats({ favoriteCount: (content.value?.stats?.favoriteCount ?? 0) + 1 })
    Taro.showToast({ title: `已收藏到「${folder.name}」`, icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '收藏失败'), icon: 'none' })
  } finally {
    favoriteSubmitting.value = false
  }
}

async function unfavoriteContent(): Promise<void> {
  const reactionId = favoritedItemId.value
  if (!reactionId || favoriteSubmitting.value) return
  favoriteSubmitting.value = true
  try {
    await removeReaction(reactionId)
    favoritedItemId.value = ''
    patchStats({ favoriteCount: Math.max(0, (content.value?.stats?.favoriteCount ?? 1) - 1) })
    Taro.showToast({ title: '已取消收藏', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '取消收藏失败'), icon: 'none' })
  } finally {
    favoriteSubmitting.value = false
  }
}

function scrollToComments(): void {
  const result = Taro.pageScrollTo?.({ selector: '.v2-detail__comments', duration: 300 })
  result?.catch?.(() => undefined)
}

async function repostFlow(): Promise<void> {
  if (!contentId.value || repostSubmitting.value) return
  const confirmed = await Taro.showModal({ title: '转发', content: '把这条内容转发到广场？' })
  if (!confirmed?.confirm) return
  repostSubmitting.value = true
  try {
    // 转发总是挂到根内容：转发转发链时服务端按根聚合（repostRoot）
    const rootId = content.value?.repostRoot ?? content.value?.id ?? contentId.value
    const created = await repostContent(contentId.value, { rootContentId: rootId })
    Taro.showToast({ title: '转发成功', icon: 'success' })
    // navigateTo 保留原内容页：redirectTo 会替换栈内当前页，返回键直接跳过被转发的原文，浏览上下文断裂
    await Taro.navigateTo?.({ url: `/v2/pages/content-detail/index?id=${created.id}` })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '转发失败'), icon: 'none' })
  } finally {
    repostSubmitting.value = false
  }
}

async function reportFlow(): Promise<void> {
  if (!contentId.value) return
  let reason: (typeof REPORT_REASONS)[number]['value'] | null = null
  try {
    const picked = await Taro.showActionSheet({ itemList: REPORT_REASONS.map((item) => item.label) })
    reason = REPORT_REASONS[picked.tapIndex]?.value ?? null
  } catch {
    return // 用户取消选择
  }
  if (!reason) return
  const confirmed = await Taro.showModal({ title: '提交举报', content: `确定举报该内容（${REPORT_REASONS.find((item) => item.value === reason)?.label}）？` })
  if (!confirmed?.confirm) return
  try {
    const receipt = await reportContent(contentId.value, { reason })
    Taro.showToast({ title: receipt.status === 'RECEIVED' ? '举报已受理' : '举报已提交', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '举报提交失败'), icon: 'none' })
  }
}

// ---------- 本人编辑 / 删除 ----------
const editorVisible = ref(false)
const editTitle = ref('')
const editBody = ref('')
const editSubmitting = ref(false)
const editError = ref('')
const editConflict = ref(false)

function openEditor(): void {
  editTitle.value = content.value?.title ?? ''
  editBody.value = content.value?.body ?? ''
  editError.value = ''
  editConflict.value = false
  editorVisible.value = true
}

function closeEditor(): void {
  editorVisible.value = false
  editError.value = ''
  editConflict.value = false
}

async function saveEdit(): Promise<void> {
  if (!contentId.value || editSubmitting.value) return
  const title = editTitle.value.trim()
  const body = editBody.value.trim()
  if (!body) return
  editSubmitting.value = true
  editError.value = ''
  editConflict.value = false
  try {
    const updated = await updateContent(contentId.value, {
      body,
      ...(title ? { title } : {}),
      // version 是可选字段：服务端未下发时按 0 提交，错版由服务端 409 兜底
      expectedVersion: content.value?.version ?? 0,
    })
    content.value = updated
    editorVisible.value = false
    await loadMedia(updated)
    Taro.showToast({ title: '已保存', icon: 'success' })
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      editError.value = '内容已被修改，请刷新后重试'
      editConflict.value = true
    } else {
      editError.value = errorTextOf(cause, '保存失败')
    }
  } finally {
    editSubmitting.value = false
  }
}

/** 409 后的"刷新"：重新拉取服务端当前版本并关闭编辑器 */
async function refreshAfterConflict(): Promise<void> {
  editorVisible.value = false
  editError.value = ''
  editConflict.value = false
  await load()
}

async function confirmDelete(): Promise<void> {
  if (!contentId.value) return
  const confirmed = await Taro.showModal({ title: '删除内容', content: '删除后不可恢复，确定删除这条内容吗？' })
  if (!confirmed?.confirm) return
  try {
    await deleteContent(contentId.value)
    Taro.showToast({ title: '已删除', icon: 'none' })
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '删除失败'), icon: 'none' })
  }
}

// ---------- 评论 ----------
const commentDraft = ref('')
const commentSubmitting = ref(false)
const commentDeleting = ref(false)
const commentError = ref('')
const replyTarget = ref<{ commentId: string; placeholder: string } | null>(null)
const replyDraft = ref('')
const replySubmitting = ref(false)
const replyError = ref('')

async function load(): Promise<void> {
  if (!contentId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  restricted.value = false
  try {
    const loaded = await getContent(contentId.value)
    content.value = loaded
    // 契约：命中访问策略时服务端不下发正文，只下发 excerpt 占位
    if (loaded.accessGranted === false || (!loaded.body && loaded.excerpt)) {
      restricted.value = true
      restrictedText.value = STUDENT_VERIFY_GUIDE_TEXT
      state.value = 'success'
      return
    }
    state.value = 'success'
    try {
      await Promise.all([loadComments(), loadMedia(loaded)])
    } catch (cause) {
      // 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：整页错误页会把正文/媒体一起带走
      commentLoadError.value = errorTextOf(cause, '评论加载失败')
    }
  } catch (cause) {
    errorText.value = errorTextOf(cause, '内容加载失败')
    state.value = 'error'
  }
}

async function loadComments(): Promise<void> {
  const page = await listComments(contentId.value, { limit: 20 })
  comments.value = page.items
  nextCursor.value = page.nextCursor
  hasMoreComments.value = page.hasMore && page.nextCursor !== null
}

// 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：此前整篇帖子被打成错误页
const commentLoadError = ref('')

async function retryComments(): Promise<void> {
  commentLoadError.value = ''
  try {
    await loadComments()
  } catch (cause) {
    commentLoadError.value = errorTextOf(cause, '评论加载失败')
  }
}

/** 服务端按码点限长（1000 码点，emoji 按字符计）；maxlength=2000 只挡 UTF-16 传输上限，CJK 长文必须码点预检。 */
function codePointLength(value: string): number {
  return Array.from(value).length
}

const COMMENT_MAX_CODEPOINTS = 1000

async function loadMoreComments(): Promise<void> {
  if (!nextCursor.value || state.value === 'submitting') return
  state.value = 'submitting'
  try {
    const page = await listComments(contentId.value, { limit: 20, cursor: nextCursor.value })
    // 热度序翻页可能因回复数变化轻微重排（服务端游标仍是末位 id）：按 id 去重合并（楼中楼同口径）
    const merged = new Map(comments.value.map((item) => [item.id, item]))
    for (const item of page.items) merged.set(item.id, item)
    comments.value = [...merged.values()]
    nextCursor.value = page.nextCursor
    hasMoreComments.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    // 游标失败必须可见（此前只写 errorText 而它只在 error 分支渲染 = 静默吞掉）；
    // toast 提示 + 保留 hasMore，用户可再点"加载更多"重试
    Taro.showToast({ title: errorTextOf(cause, '评论加载失败'), icon: 'none' })
  } finally {
    state.value = 'success'
  }
}

// 评论/回复的幂等键复用（论坛 P1-21）：同载荷失败重试同键，载荷变化换键。
let commentIdempotencyKey = ''
let commentPayloadSnapshot = ''
let replyIdempotencyKey = ''
let replyPayloadSnapshot = ''

function idempotencyKeyFor(currentKey: string, snapshot: string, payloadSnapshot: string): string {
  if (!currentKey || snapshot !== payloadSnapshot) return generateIdempotencyKey()
  return currentKey
}

async function submitComment(): Promise<void> {
  const body = commentDraft.value.trim()
  if (!body || !contentId.value || commentSubmitting.value) return
  if (codePointLength(body) > COMMENT_MAX_CODEPOINTS) {
    commentError.value = `评论最多 ${COMMENT_MAX_CODEPOINTS} 字（emoji 与生僻字按字符计）`
    return
  }
  commentSubmitting.value = true
  commentError.value = ''
  const payload = { body, anonymous: false }
  const snapshot = JSON.stringify(payload)
  commentIdempotencyKey = idempotencyKeyFor(commentIdempotencyKey, snapshot, commentPayloadSnapshot)
  commentPayloadSnapshot = snapshot
  try {
    const created = await createComment(contentId.value, payload, { idempotencyKey: commentIdempotencyKey })
    commentDraft.value = ''
    commentIdempotencyKey = ''
    commentPayloadSnapshot = ''
    patchStats({ commentCount: (content.value?.stats?.commentCount ?? 0) + 1 })
    // 就地插入（服务端评论流按 id 倒序 = 最新在前，论坛审查 P2-19）：不再整表重拉把阅读位置打回第一页
    comments.value = [created, ...comments.value]
    commentLoadError.value = ''
  } catch (cause) {
    commentError.value = errorTextOf(cause, '评论发表失败')
  } finally {
    commentSubmitting.value = false
  }
}

function beginReply(comment: Comment): void {
  replyTarget.value = {
    commentId: comment.id,
    placeholder: `回复 @${comment.author?.handle ?? '匿名'}：`,
  }
  replyDraft.value = ''
  replyError.value = ''
}

async function submitReply(): Promise<void> {
  const target = replyTarget.value
  const body = replyDraft.value.trim()
  if (!target || !body || replySubmitting.value) return
  if (codePointLength(body) > COMMENT_MAX_CODEPOINTS) {
    replyError.value = `回复最多 ${COMMENT_MAX_CODEPOINTS} 字（emoji 与生僻字按字符计）`
    return
  }
  replySubmitting.value = true
  replyError.value = ''
  const payload = { body, anonymous: false }
  const snapshot = JSON.stringify({ ...payload, parent: target.commentId })
  replyIdempotencyKey = idempotencyKeyFor(replyIdempotencyKey, snapshot, replyPayloadSnapshot)
  replyPayloadSnapshot = snapshot
  try {
    const createdReply = await replyToComment(target.commentId, payload, { idempotencyKey: replyIdempotencyKey })
    replyTarget.value = null
    replyDraft.value = ''
    replyIdempotencyKey = ''
    replyPayloadSnapshot = ''
    comments.value = comments.value.map((item) =>
      item.id === target.commentId ? { ...item, replyCount: (item.replyCount ?? 0) + 1 } : item,
    )
    expandedReplies.value = { ...expandedReplies.value, [target.commentId]: true }
    // 楼层从未展开过（B1.4）：只就地插入会让"更多回复"入口随 hasMore 缺失而消失，
    // 该楼其余回复整个会话不可达——记下未加载态，插入后拉一次首页合并（服务端按
    // id 倒序必然含这条新回复，fetchReplies 的 id 去重保证不重复）。
    const floorNotLoaded = !Array.isArray(repliesByComment.value[target.commentId])
    // 就地插入（回复流按 id 倒序 = 最新在前，论坛审查 P2-1）：此前 fetchReplies(id, null) 把
    // 已翻到第 2/3 页的楼层打回第一页；现在只把新回复插进本地列表，已加载分页原样保留
    repliesByComment.value = {
      ...repliesByComment.value,
      [target.commentId]: [createdReply, ...(repliesByComment.value[target.commentId] ?? [])],
    }
    repliesError.value = { ...repliesError.value, [target.commentId]: '' }
    if (floorNotLoaded) {
      await fetchReplies(target.commentId, null)
    }
    // 滚动定位到被回复的楼层，让"刚发的回复"落在视线里
    Taro.nextTick?.(() => {
      const result = Taro.pageScrollTo?.({ selector: `#c-${target.commentId}`, duration: 300 })
      result?.catch?.(() => undefined)
    })
  } catch (cause) {
    replyError.value = errorTextOf(cause, '回复失败')
  } finally {
    replySubmitting.value = false
  }
}

/** 展开/收起某楼层回复；首次展开拉第一页，之后命中本地缓存不再重复请求。 */
async function toggleReplies(comment: Comment): Promise<void> {
  const id = comment.id
  if (expandedReplies.value[id]) {
    expandedReplies.value = { ...expandedReplies.value, [id]: false }
    return
  }
  expandedReplies.value = { ...expandedReplies.value, [id]: true }
  if (!repliesByComment.value[id]) await fetchReplies(id, null)
}

async function loadMoreReplies(comment: Comment): Promise<void> {
  const cursor = repliesCursor.value[comment.id]
  if (cursor) await fetchReplies(comment.id, cursor)
}

/** 楼层回复加载失败后的就地重试：首页失败重拉第一页，翻页失败带原游标续传。 */
function retryReplies(comment: Comment): void {
  void fetchReplies(comment.id, repliesCursor.value[comment.id] ?? null)
}

async function fetchReplies(commentId: string, cursor: string | null): Promise<void> {
  if (repliesLoading.value[commentId]) return
  // 加载态按楼层隔离：此前全局单飞，快速展开第二层会被静默丢弃并误显"暂无回复"（论坛审查 P2-2）
  repliesLoading.value = { ...repliesLoading.value, [commentId]: true }
  repliesError.value = { ...repliesError.value, [commentId]: '' }
  try {
    const page = cursor
      ? await listCommentReplies(commentId, { limit: 20, cursor })
      : await listCommentReplies(commentId, { limit: 20 })
    // 按 id 去重合并：游标翻页期间有新回复插入时服务端边界会漂移
    const merged = new Map((cursor ? repliesByComment.value[commentId] ?? [] : []).map((r) => [r.id, r]))
    for (const reply of page.items) merged.set(reply.id, reply)
    repliesByComment.value = { ...repliesByComment.value, [commentId]: [...merged.values()] }
    repliesCursor.value = { ...repliesCursor.value, [commentId]: page.nextCursor }
    repliesHasMore.value = { ...repliesHasMore.value, [commentId]: page.hasMore && page.nextCursor !== null }
  } catch (cause) {
    repliesError.value = { ...repliesError.value, [commentId]: errorTextOf(cause, '回复加载失败') }
  } finally {
    repliesLoading.value = { ...repliesLoading.value, [commentId]: false }
  }
}

function goVerify(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' })
}

// 微信分享卡片（论坛审查 Phase 2）：落地页就是本页详情路由；标题优先取标题，正文兜底取首行
useShareAppMessage?.(() => ({
  title: content.value?.title || (content.value?.body ?? '').split('\n')[0]?.slice(0, 40) || '校园圈子',
  path: `/v2/pages/content-detail/index?id=${contentId.value}`,
}))

/** 本人评论判定：脱敏/匿名作者的 authorId 是别名，永不相等；已删评论不再提供删除入口。 */
function isSelfComment(comment: Comment): boolean {
  return Boolean(selfUserId.value && comment.author && !comment.author.masked
    && comment.state !== 'DELETED' && comment.author.authorId === selfUserId.value)
}

/** 删除自己的评论：软删事实。与服务端同口径就地收敛（正文换占位、回复线保留），计数 -1。 */
async function removeComment(comment: Comment): Promise<void> {
  if (commentDeleting.value) return
  const confirmed = await Taro.showModal({ title: '删除评论', content: '删除后其他人将看不到这条评论' })
  if (!confirmed.confirm) return
  commentDeleting.value = true
  try {
    await deleteComment(comment.id)
    comments.value = comments.value.map((item) =>
      item.id === comment.id ? { ...item, body: '[评论已删除]', state: 'DELETED' } : item)
    patchStats({ commentCount: Math.max(0, (content.value?.stats?.commentCount ?? 1) - 1) })
    Taro.showToast({ title: '已删除', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '删除失败'), icon: 'none' })
  } finally {
    commentDeleting.value = false
  }
}

defineExpose({
  state,
  errorText,
  content,
  restricted,
  restrictedText,
  comments,
  hasMoreComments,
  repliesByComment,
  repliesHasMore,
  expandedReplies,
  repliesLoading,
  repliesError,
  selfUserId,
  isSelfContent,
  authorInteractable,
  showAuthorActions,
  following,
  mediaViews,
  commentDraft,
  commentError,
  replyTarget,
  editorVisible,
  editTitle,
  editBody,
  editError,
  editConflict,
  load,
  loadMoreComments,
  toggleReplies,
  loadMoreReplies,
  loadSelf,
  openAuthorProfile,
  toggleFollow,
  startDm,
  likeContent,
  openReactionPanel,
  closeReactionPanel,
  pickReaction,
  reactionPanelVisible,
  reactionByKind,
  favoriteContent,
  repostFlow,
  reportFlow,
  scrollToComments,
  openEditor,
  closeEditor,
  saveEdit,
  refreshAfterConflict,
  confirmDelete,
  submitComment,
  beginReply,
  submitReply,
  isSelfComment,
  removeComment,
  commentDeleting,
  favoritedItemId,
  onMediaError,
  CONTENT_PATHS,
})

onMounted(() => {
  void load()
  void loadSelf()
})
</script>

<style lang="scss">
.v2-reaction-panel__mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  z-index: 1200;
}
.v2-reaction-panel {
  position: fixed;
  left: 50%;
  bottom: 180rpx;
  transform: translateX(-50%);
  display: flex;
  gap: 8rpx;
  padding: 16rpx 20rpx;
  background: #fff;
  border-radius: 48rpx;
  box-shadow: 0 8rpx 32rpx rgba(0, 0, 0, 0.18);
  animation: v2-reaction-pop 0.15s ease-out;
}
@keyframes v2-reaction-pop {
  from { transform: translateX(-50%) scale(0.85); opacity: 0; }
  to { transform: translateX(-50%) scale(1); opacity: 1; }
}
.v2-reaction-panel__item {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 8rpx 16rpx;
  background: transparent;
  line-height: 1.2;
}
.v2-reaction-panel__emoji { font-size: 44rpx; }
.v2-reaction-panel__name { font-size: 20rpx; color: #646a73; }
.v2-reaction-panel__item--on { background: #fff1f0; border-radius: 24rpx; }
.v2-reaction-panel__check {
  position: absolute;
  top: 0;
  right: 4rpx;
  font-size: 20rpx;
  color: #e6543a;
}
.v2-detail {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  box-sizing: border-box;

  &__restricted-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__restricted { font-size: 30rpx; color: var(--feige-text); font-weight: 700; }
  &__excerpt { font-size: 25rpx; color: var(--feige-text-tertiary); }
  &__retry { margin: 8rpx auto 0; width: 280rpx; }
  &__panel { display: flex; flex-direction: column; gap: 22rpx; }
  &__main {
    padding: 32rpx;
    display: flex; flex-direction: column; gap: 18rpx;
  }
  &__title { font-size: 38rpx; font-weight: 700; color: var(--feige-text); line-height: 1.35; }
  &__author-row { display: flex; align-items: center; gap: 16rpx; }
  &__author { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
  &__author-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
  &__author-handle { font-size: 26rpx; color: var(--feige-text); font-weight: 700; }
  &__author-sub { font-size: 22rpx; color: var(--feige-text-tertiary); }
  &__body { font-size: 29rpx; color: var(--feige-text); line-height: 1.75; word-break: break-word; }
  &__stats { display: flex; gap: 32rpx; font-size: 23rpx; color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__actions { display: flex; gap: 14rpx; flex-wrap: wrap; border-top: 1rpx solid var(--feige-border); padding-top: 22rpx; }
  &__action {
    display: inline-flex; align-items: center; gap: 8rpx;
    margin: 0; padding: 0 26rpx; height: 64rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    font-size: 24rpx; border: 0; border-radius: var(--feige-radius-full);
    transition: transform 120ms ease;
    &:active { transform: scale(0.96); }
    &[disabled] { opacity: 0.5; }
    &::after { border: 0; }
    &--on { color: var(--feige-primary); background: var(--feige-primary-soft); }
    &--danger { color: var(--feige-danger); }
  }
  &__action-icon { width: 28rpx; height: 28rpx; }
  &__pill-with-icon { display: inline-flex; align-items: center; gap: 8rpx; }
  &__pill-icon { width: 26rpx; height: 26rpx; }
  &__owner-actions { display: flex; gap: 16rpx; justify-content: flex-end; border-top: 1rpx solid var(--feige-border); padding-top: 22rpx; }
  &__media { display: flex; flex-direction: column; gap: 12rpx; }
  &__media-glyph { width: 44rpx; height: 44rpx; margin-bottom: 12rpx; }
  &__media-image { width: 100%; height: 400rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); }
  &__media-placeholder {
    width: 100%; height: 400rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted);
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    color: var(--feige-text-tertiary); font-size: 24rpx;
  }
  &__comments { padding: 32rpx; display: flex; flex-direction: column; gap: 18rpx; }
  &__section { font-size: 31rpx; font-weight: 700; color: var(--feige-text); }
  &__composer { display: flex; gap: 16rpx; }
  &__composer-input {
    flex: 1; height: 76rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: 26rpx; box-sizing: border-box; color: var(--feige-text);
  }
  &__composer-send {
    width: 140rpx; height: 76rpx; line-height: 76rpx;
    background: var(--feige-primary-grad); color: #fff;
    border: 0; border-radius: var(--feige-radius-md); font-size: 26rpx; padding: 0;
    box-shadow: 0 6rpx 16rpx rgba(79, 70, 229, 0.24);
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__composer-error { font-size: 24rpx; color: var(--feige-danger); }
  &__composer-count { font-size: 21rpx; color: var(--feige-text-tertiary); align-self: flex-end; }
  &__comments-error { display: flex; gap: 12rpx; align-items: center; padding: 12rpx 0; font-size: 24rpx; color: var(--feige-danger); }
  &__comments-retry { color: var(--feige-primary); font-weight: 600; }
  &__comment-like { font-size: 24rpx; color: var(--feige-text-secondary); }
  &__comment-like--on { color: var(--feige-danger); font-weight: 700; }
  &__empty { font-size: 25rpx; color: var(--feige-text-tertiary); text-align: center; padding: 28rpx 0; }
  &__comment { display: flex; flex-direction: column; gap: 8rpx; border-bottom: 1rpx solid var(--feige-border); padding-bottom: 18rpx; }
  &__comment-author { font-size: 24rpx; color: var(--feige-primary); font-weight: 600; }
  &__comment-body { font-size: 28rpx; color: var(--feige-text); line-height: 1.6; }
  &__comment-foot { display: flex; justify-content: flex-end; gap: 20rpx; }
  &__comment-reply { font-size: 24rpx; color: var(--feige-text-secondary); }
  &__comment-delete { font-size: 24rpx; color: var(--feige-danger); }
  &__reply-box { display: flex; gap: 16rpx; }
  &__replies-toggle { color: var(--feige-primary); font-weight: 600; }
  &__replies {
    display: flex; flex-direction: column; gap: 14rpx;
    margin: 4rpx 0 4rpx 36rpx; padding: 20rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-md);
  }
  &__reply { display: flex; flex-direction: column; gap: 4rpx; }
  &__reply-author { font-size: 22rpx; color: var(--feige-primary); font-weight: 600; }
  &__reply-body { font-size: 26rpx; color: var(--feige-text); }
  &__more {
    background: transparent; color: var(--feige-primary); font-size: 25rpx;
    border: 0; margin: 0; padding: 8rpx; line-height: 1.5;
    &::after { border: 0; }
    &[disabled] { opacity: 0.5; color: var(--feige-text-tertiary); }
  }
  &__editor-mask {
    position: fixed; inset: 0; background: rgba(9, 12, 20, 0.55);
    display: flex; align-items: center; justify-content: center; z-index: 30; padding: 48rpx;
  }
  &__editor {
    width: 100%; background: var(--feige-surface); border-radius: var(--feige-radius-xl); padding: 36rpx;
    display: flex; flex-direction: column; gap: 20rpx;
    box-shadow: var(--feige-shadow-hover);
  }
  &__editor-input {
    height: 80rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: 28rpx; box-sizing: border-box; color: var(--feige-text);
  }
  &__editor-body {
    width: 100%; height: 320rpx; padding: 24rpx 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: 28rpx; box-sizing: border-box; color: var(--feige-text); line-height: 1.6;
  }
  &__editor-actions { display: flex; gap: 16rpx; justify-content: flex-end; }
}
</style>
