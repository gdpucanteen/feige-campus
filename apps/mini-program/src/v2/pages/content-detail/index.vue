<template>
  <view class="v2-detail">
    <view v-if="state === 'loading'" class="v2-detail__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-detail__phase v2-detail__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-detail__retry" @tap="load">重试</button>
    </view>

    <!-- 服务端访问策略拒绝（accessGranted=false 占位返回）：不猜内容，只给认证引导 -->
    <view v-else-if="restricted" class="v2-detail__phase">
      <text class="v2-detail__restricted">{{ restrictedText }}</text>
      <text v-if="content?.excerpt" class="v2-detail__excerpt">{{ content.excerpt }}</text>
      <button class="v2-detail__retry" @tap="goVerify">去完成学生认证</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-detail__phase">内容不存在或已删除</view>

    <view v-else class="v2-detail__panel">
      <view class="v2-detail__main">
        <text v-if="content?.title" class="v2-detail__title">{{ content?.title }}</text>

        <!-- 作者区：可进用户主页；匿名/脱敏作者是稳定别名 ID，不代表真实用户，不给互动入口 -->
        <view class="v2-detail__author-row">
          <view class="v2-detail__author" @tap="openAuthorProfile">
            <view class="v2-detail__author-avatar">{{ authorInitial }}</view>
            <view class="v2-detail__author-main">
              <text class="v2-detail__author-handle">{{ content?.author?.handle ?? '匿名' }}</text>
              <text class="v2-detail__author-sub">{{ createdAtText }}</text>
            </view>
          </view>
          <template v-if="showAuthorActions">
            <button
              class="v2-detail__pill"
              :class="{ 'v2-detail__pill--on': following }"
              :disabled="followSubmitting"
              @tap="toggleFollow"
            >{{ following ? '已关注' : '关注' }}</button>
            <button class="v2-detail__pill v2-detail__pill--plain" :disabled="dmSubmitting" @tap="startDm">私信</button>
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
          <button class="v2-detail__action" :disabled="likeSubmitting" @tap="likeContent">♡ 赞</button>
          <button class="v2-detail__action" @tap="scrollToComments">◌ 评论</button>
          <button class="v2-detail__action" :disabled="favoriteSubmitting" @tap="favoriteContent">☆ 收藏</button>
          <button class="v2-detail__action" :disabled="repostSubmitting" @tap="repostFlow">↗ 转发</button>
          <button class="v2-detail__action v2-detail__action--danger" @tap="reportFlow">举报</button>
        </view>

        <!-- 本人内容：编辑（乐观锁）/ 删除（二次确认） -->
        <view v-if="isSelfContent" class="v2-detail__owner-actions">
          <button class="v2-detail__pill" @tap="openEditor">编辑</button>
          <button class="v2-detail__pill v2-detail__pill--danger" @tap="confirmDelete">删除</button>
        </view>
      </view>

      <view class="v2-detail__comments">
        <text class="v2-detail__section">评论</text>

        <view class="v2-detail__composer">
          <input
            v-model="commentDraft"
            class="v2-detail__composer-input"
            placeholder="说点什么…"
            :disabled="commentSubmitting"
          />
          <button
            class="v2-detail__composer-send"
            :disabled="commentSubmitting || !commentDraft.trim()"
            @tap="submitComment"
          >{{ commentSubmitting ? '发表中…' : '发表' }}</button>
        </view>
        <text v-if="commentError" class="v2-detail__composer-error">{{ commentError }}</text>

        <view v-if="comments.length === 0" class="v2-detail__empty">还没有评论</view>
        <view v-for="comment in comments" :key="comment.id" class="v2-detail__comment">
          <text class="v2-detail__comment-author">{{ comment.author?.handle ?? '匿名' }}</text>
          <text class="v2-detail__comment-body">{{ comment.body }}</text>
          <view class="v2-detail__comment-foot">
            <text class="v2-detail__comment-reply" @tap="beginReply(comment)">回复</text>
          </view>
          <view v-if="replyTarget?.commentId === comment.id" class="v2-detail__reply-box">
            <input
              v-model="replyDraft"
              class="v2-detail__composer-input"
              :placeholder="replyTarget.placeholder"
              :disabled="replySubmitting"
            />
            <button
              class="v2-detail__composer-send"
              :disabled="replySubmitting || !replyDraft.trim()"
              @tap="submitReply"
            >{{ replySubmitting ? '回复中…' : '回复' }}</button>
          </view>
          <text v-if="replyTarget?.commentId === comment.id && replyError" class="v2-detail__composer-error">{{ replyError }}</text>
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
        <button v-if="editConflict" class="v2-detail__pill v2-detail__pill--plain" @tap="refreshAfterConflict">刷新内容</button>
        <view class="v2-detail__editor-actions">
          <button class="v2-detail__pill v2-detail__pill--plain" :disabled="editSubmitting" @tap="closeEditor">取消</button>
          <button
            class="v2-detail__pill"
            :disabled="editSubmitting || !editBody.trim()"
            @tap="saveEdit"
          >{{ editSubmitting ? '保存中…' : '保存' }}</button>
        </view>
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
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import {
  addFavoriteItem,
  CONTENT_PATHS,
  createComment,
  createDmConversation,
  createFavoriteFolder,
  deleteContent,
  getContent,
  getMediaDownloadUrl,
  listComments,
  listFavoriteFolders,
  react,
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
const repostSubmitting = ref(false)

function patchStats(patch: Partial<NonNullable<Content['stats']>>): void {
  if (!content.value) return
  content.value = { ...content.value, stats: { ...(content.value.stats ?? {}), ...patch } }
}

async function likeContent(): Promise<void> {
  if (!contentId.value || likeSubmitting.value) return
  likeSubmitting.value = true
  try {
    const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind: 'LIKE' })
    // Content 不带本人表态状态/ID：无法取消赞；计数以服务端返回为准，缺失时本地 +1 仅作即时反馈
    patchStats({ reactionCount: reaction.totalCounter ?? (content.value?.stats?.reactionCount ?? 0) + 1 })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '点赞失败'), icon: 'none' })
  } finally {
    likeSubmitting.value = false
  }
}

/**
 * 收藏：取第一个收藏夹，没有就建"默认收藏"再加条目。
 * 契约的 FavoriteItemCreateRequest.targetType 允许 CONTENT/LISTING/COURSE，
 * 其中 LISTING/COURSE 是服务端 503 未开放能力，本页只提交 CONTENT。
 */
async function favoriteContent(): Promise<void> {
  if (!contentId.value || favoriteSubmitting.value) return
  favoriteSubmitting.value = true
  try {
    const foldersPage = await listFavoriteFolders({ limit: 20 })
    let folder = foldersPage.items[0]
    if (!folder) folder = await createFavoriteFolder({ name: '默认收藏' })
    await addFavoriteItem(folder.id, { targetType: 'CONTENT', targetId: contentId.value })
    patchStats({ favoriteCount: (content.value?.stats?.favoriteCount ?? 0) + 1 })
    Taro.showToast({ title: `已收藏到「${folder.name}」`, icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '收藏失败'), icon: 'none' })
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
    await Promise.all([loadComments(), loadMedia(loaded)])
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

async function loadMoreComments(): Promise<void> {
  if (!nextCursor.value || state.value === 'submitting') return
  state.value = 'submitting'
  try {
    const page = await listComments(contentId.value, { limit: 20, cursor: nextCursor.value })
    comments.value = [...comments.value, ...page.items]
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

async function submitComment(): Promise<void> {
  const body = commentDraft.value.trim()
  if (!body || !contentId.value || commentSubmitting.value) return
  commentSubmitting.value = true
  commentError.value = ''
  try {
    await createComment(contentId.value, { body, anonymous: false })
    commentDraft.value = ''
    patchStats({ commentCount: (content.value?.stats?.commentCount ?? 0) + 1 })
    await loadComments()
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
  replySubmitting.value = true
  replyError.value = ''
  try {
    await replyToComment(target.commentId, { body, anonymous: false })
    replyTarget.value = null
    replyDraft.value = ''
    await loadComments()
  } catch (cause) {
    replyError.value = errorTextOf(cause, '回复失败')
  } finally {
    replySubmitting.value = false
  }
}

function goVerify(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' })
}

defineExpose({
  state,
  errorText,
  content,
  restricted,
  restrictedText,
  comments,
  hasMoreComments,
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
  loadSelf,
  openAuthorProfile,
  toggleFollow,
  startDm,
  likeContent,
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
  onMediaError,
  CONTENT_PATHS,
})

onMounted(() => {
  void load()
  void loadSelf()
})
</script>

<style lang="scss">
.v2-detail {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; } }
  &__restricted { font-size: 32rpx; color: #1f2329; font-weight: 600; }
  &__excerpt { font-size: 26rpx; color: #8f959e; }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__main {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__title { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__author-row { display: flex; align-items: center; gap: 16rpx; }
  &__author { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
  &__author-avatar {
    width: 64rpx; height: 64rpx; display: flex; align-items: center; justify-content: center;
    border-radius: 50%; background: #eef0ff; color: #4f46e5; font-size: 26rpx; font-weight: 700;
  }
  &__author-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
  &__author-handle { font-size: 26rpx; color: #1f2329; font-weight: 600; }
  &__author-sub { font-size: 22rpx; color: #8f959e; }
  &__stats { display: flex; gap: 32rpx; font-size: 24rpx; color: #646a73; }
  &__actions { display: flex; gap: 12rpx; flex-wrap: wrap; border-top: 2rpx solid #f0f1f5; padding-top: 20rpx; }
  &__action {
    margin: 0; padding: 0 24rpx; height: 60rpx; line-height: 60rpx;
    background: #f5f6fa; color: #4e5969; font-size: 24rpx; border-radius: 30rpx;
    &[disabled] { opacity: 0.5; }
    &--danger { color: #d03050; }
  }
  &__pill {
    margin: 0; padding: 0 24rpx; height: 56rpx; line-height: 56rpx;
    background: #4f46e5; color: #fff; font-size: 24rpx; border-radius: 28rpx;
    &[disabled] { opacity: 0.5; }
    &--on { background: #eef0ff; color: #4f46e5; }
    &--plain { background: #f5f6fa; color: #4e5969; }
    &--danger { background: #fff; color: #d03050; border: 2rpx solid #d03050; }
  }
  &__owner-actions { display: flex; gap: 16rpx; justify-content: flex-end; border-top: 2rpx solid #f0f1f5; padding-top: 20rpx; }
  &__media { display: flex; flex-direction: column; gap: 12rpx; }
  &__media-image { width: 100%; height: 360rpx; border-radius: 12rpx; background: #f0f1f5; }
  &__media-placeholder {
    width: 100%; height: 360rpx; border-radius: 12rpx; background: #f0f1f5;
    display: flex; align-items: center; justify-content: center; color: #8f959e; font-size: 24rpx;
  }
  &__comments { background: #fff; border-radius: 16rpx; padding: 32rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__section { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__composer { display: flex; gap: 16rpx; }
  &__composer-input {
    flex: 1; height: 72rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 26rpx; box-sizing: border-box;
  }
  &__composer-send {
    width: 130rpx; height: 72rpx; line-height: 72rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 26rpx; padding: 0;
    &[disabled] { opacity: 0.5; }
  }
  &__composer-error { font-size: 24rpx; color: #d03050; }
  &__empty { font-size: 26rpx; color: #8f959e; text-align: center; padding: 24rpx 0; }
  &__comment { display: flex; flex-direction: column; gap: 8rpx; border-bottom: 2rpx solid #f0f1f5; padding-bottom: 16rpx; }
  &__comment-author { font-size: 24rpx; color: #4f46e5; }
  &__comment-body { font-size: 28rpx; color: #1f2329; }
  &__comment-foot { display: flex; justify-content: flex-end; }
  &__comment-reply { font-size: 24rpx; color: #4e5969; }
  &__reply-box { display: flex; gap: 16rpx; }
  &__more { background: #fff; color: #4f46e5; font-size: 26rpx; }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
  &__editor-mask {
    position: fixed; inset: 0; background: rgba(31, 35, 41, 0.5);
    display: flex; align-items: center; justify-content: center; z-index: 30; padding: 48rpx;
  }
  &__editor {
    width: 100%; background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 20rpx;
  }
  &__editor-input {
    height: 76rpx; padding: 0 24rpx; border: 2rpx solid #e5e6eb;
    border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__editor-body {
    width: 100%; height: 320rpx; padding: 20rpx 24rpx; border: 2rpx solid #e5e6eb;
    border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__editor-actions { display: flex; gap: 16rpx; justify-content: flex-end; }
}
</style>
