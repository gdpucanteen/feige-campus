<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-detail feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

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
        <!-- 主帖：Threads 式排版——作者行置顶（头像+粗昵称+灰时间+关注胶囊），正文白底黑字大号 -->
        <view class="v2-detail__author-row">
          <view class="v2-detail__author" @tap="openAuthorProfile">
            <view class="feige-avatar feige-avatar--md">{{ authorInitial }}</view>
            <view class="v2-detail__author-main">
              <view class="v2-detail__author-id">
                <text class="v2-detail__author-handle">{{ content?.author?.handle ?? '匿名' }}</text>
                <view v-if="content?.author?.verification === 'VERIFIED'" class="feige-i feige-i-verified-indigo v2-detail__author-verified" />
              </view>
              <text class="v2-detail__author-sub">{{ relativeCreatedAt }}</text>
            </view>
          </view>
          <template v-if="showAuthorActions">
            <button
              class="v2-detail__follow-btn"
              :class="{ 'v2-detail__follow-btn--on': following }"
              :disabled="followSubmitting"
              @tap="toggleFollow"
            >{{ following ? '已关注' : '关注' }}</button>
          </template>
          <button v-if="showAuthorActions" class="v2-detail__dm-btn" :disabled="dmSubmitting" @tap="startDm">私信</button>
        </view>

        <text v-if="content?.title" class="v2-detail__title">{{ content?.title }}</text>
        <text class="v2-detail__body">{{ content?.body }}</text>

        <!-- 话题 chips（话题系统 v1）：tap 进话题流；anonymous/脱敏内容同样展示（话题是公共事实） -->
        <view v-if="(content?.topics?.length ?? 0) > 0" class="v2-detail__topics">
          <text
            v-for="topic in content?.topics"
            :key="topic.id"
            class="v2-detail__topic-chip feige-press"
            @tap="openTopic(topic.id, topic.name)"
          ># {{ topic.name }}</text>
        </view>

        <!-- 投票卡（投票机制 2026-10-06）：tap 选项即投票/改票；本人票高亮 + 计数条 -->
        <view v-if="poll" class="v2-detail__poll">
          <view
            v-for="option in poll.options"
            :key="option.id"
            class="v2-detail__poll-option feige-press"
            :class="{
              'v2-detail__poll-option--mine': poll.myOptionId === option.id,
              'v2-detail__poll-option--voting': pollVoting,
            }"
            @tap="castVote(option.id)"
          >
            <view class="v2-detail__poll-bar" :style="{ width: pollBarWidth(option) }" />
            <view class="v2-detail__poll-row">
              <view v-if="poll.myOptionId === option.id" class="feige-i feige-i-check-indigo v2-detail__poll-mine" />
              <text class="v2-detail__poll-label">{{ option.label }}</text>
              <text class="v2-detail__poll-count">{{ option.voteCount }}</text>
            </view>
          </view>
          <text class="v2-detail__poll-total">{{ poll.totalVoters }} 人投票<template v-if="poll.myOptionId">· 你投了「{{ myOptionLabel }}」</template></text>
        </view>

        <!-- 串文链（V60 串文 v1）：当前帖之后（含自身作为首环）的追加帖，叙事正序 -->
        <view v-if="threadItems.length > 0" class="v2-detail__thread">
          <text class="v2-detail__thread-title">本串 · {{ threadItems.length }} 条续写</text>
          <view
            v-for="item in threadItems"
            :key="item.id"
            class="v2-detail__thread-item feige-press"
            @tap="openDetail(item.id)"
          >
            <text class="v2-detail__thread-author">{{ item.author?.handle || '校园同学' }}</text>
            <text class="v2-detail__thread-body">{{ item.excerpt || item.title || '' }}</text>
          </view>
        </view>

        <!-- 媒体：右缩进卡（与头像列对齐），多图双列（Threads 口径）；失败渲染占位 -->
        <view v-if="mediaViews.length > 0" class="v2-detail__media" :class="{ 'v2-detail__media--multi': mediaViews.length > 1 }">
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
          <text>{{ createdAtText }}</text>
          <text v-if="(content?.stats?.viewCount ?? 0) > 0">{{ content?.stats?.viewCount }} 次浏览</text>
          <!-- 互动明细：作者本人点开看"谁赞过"（非作者点击由服务端 403，如实 toast） -->
          <text v-if="(content?.stats?.reactionCount ?? 0) > 0" class="v2-detail__stats-actors" @tap="openReactionActors">{{ content?.stats?.reactionCount }} 赞</text>
          <text v-if="(content?.stats?.repostCount ?? 0) > 0">{{ content?.stats?.repostCount }} 转发</text>
        </view>

        <!-- 本人内容：编辑（乐观锁）/ 删除（二次确认） -->
        <view v-if="isSelfContent" class="v2-detail__owner-actions">
          <button class="feige-pill feige-pill--plain" @tap="openEditor">
            <view class="v2-detail__pill-with-icon"><view class="feige-i feige-i-edit-indigo v2-detail__pill-icon" /><text>编辑</text></view>
          </button>
          <button v-if="content?.kind === 'POST'" class="feige-pill feige-pill--plain" @tap="appendToThread">
            <view class="v2-detail__pill-with-icon"><view class="feige-i feige-i-plus-indigo v2-detail__pill-icon" /><text>续一条</text></view>
          </button>
          <button class="feige-pill feige-pill--danger" @tap="confirmDelete">删除</button>
        </view>
      </view>

      <!-- 评论区：Threads 式流式列表（无边框卡），楼中楼为灰底圆角块 -->
      <view class="v2-detail__comments">
        <view class="v2-detail__comments-head">
          <text class="v2-detail__section">{{ comments.length > 0 ? `${comments.length} 条回复` : '回复' }}</text>
          <!-- Threads 式排序切换（对标 "↑↓ 热门 ∨"）：热门=HOTTEST / 最新=NEWEST，服务端排序 -->
          <text class="v2-detail__sort" @tap="switchCommentSort">
            ↑↓ {{ commentSort === 'HOTTEST' ? '热门' : '最新' }} <text class="v2-detail__sort-caret">∨</text>
          </text>
        </view>

        <!-- 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：正文/媒体/互动栏不被整页错误页替换 -->
        <view v-if="commentLoadError" class="v2-detail__comments-error" @tap="retryComments">
          <text>{{ commentLoadError }}</text>
          <text class="v2-detail__comments-retry">· 点击重试</text>
        </view>

        <view v-if="comments.length === 0 && !commentLoadError" class="v2-detail__empty">还没有回复，抢个沙发</view>
        <view v-for="comment in comments" :id="`c-${comment.id}`" :key="comment.id" class="v2-detail__comment">
          <view class="v2-detail__comment-row">
            <view class="v2-detail__comment-avatar-col">
              <view class="feige-avatar feige-avatar--sm">{{ (comment.author?.handle ?? '匿').slice(0, 1).toUpperCase() }}</view>
            </view>
            <view class="v2-detail__comment-main">
              <view class="v2-detail__comment-head">
                <text class="v2-detail__comment-author">{{ comment.author?.handle ?? '匿名' }}</text>
                <text class="v2-detail__comment-time">{{ relativeTimeOf(comment.createdAt) }}</text>
              </view>
              <text class="v2-detail__comment-body">{{ comment.body }}</text>
              <view class="v2-detail__comment-foot">
                <text
                  v-if="comment.state !== 'DELETED'"
                  class="v2-detail__comment-like"
                  :class="{ 'v2-detail__comment-like--on': commentLikedReactions[comment.id] }"
                  @tap="toggleCommentLike(comment)"
                >{{ commentLikedReactions[comment.id] ? '❤️' : '♡' }} {{ comment.reactionCount ?? 0 }}</text>
                <text
                  v-if="comment.state !== 'DELETED'"
                  class="v2-detail__comment-reply"
                  @tap="openReplySheet(comment)"
                >回复</text>
                <text
                  v-if="isSelfComment(comment)"
                  class="v2-detail__comment-delete"
                  @tap="removeComment(comment)"
                >删除</text>
              </view>
              <!-- 楼中楼：Threads 式——每条回复带头像+竖线缩进 -->
              <view
                v-if="(comment.replyCount ?? 0) > 0 || expandedReplies[comment.id]"
                class="v2-detail__replies-block"
              >
                <text
                  v-if="(comment.replyCount ?? 0) > 0 && !expandedReplies[comment.id]"
                  class="v2-detail__replies-toggle"
                  @tap="toggleReplies(comment)"
                >—— 展开 {{ comment.replyCount }} 条回复</text>
                <template v-else>
                  <view v-for="reply in repliesByComment[comment.id] ?? []" :key="reply.id" class="v2-detail__reply">
                    <view class="v2-detail__reply-col">
                      <view class="feige-avatar v2-detail__reply-avatar">{{ (reply.author?.handle ?? '匿').slice(0, 1).toUpperCase() }}</view>
                      <view class="v2-detail__reply-line" />
                    </view>
                    <view class="v2-detail__reply-main">
                      <view class="v2-detail__reply-head">
                        <text class="v2-detail__reply-author">{{ reply.author?.handle ?? '匿名' }}</text>
                        <text class="v2-detail__comment-time">{{ relativeTimeOf(reply.createdAt) }}</text>
                      </view>
                      <text class="v2-detail__reply-body">{{ reply.body }}</text>
                    </view>
                  </view>
                  <text v-if="repliesLoading[comment.id] && (repliesByComment[comment.id] ?? []).length === 0" class="v2-detail__reply-body v2-detail__reply-body--muted">回复加载中…</text>
                  <view v-if="repliesError[comment.id]" class="v2-detail__comments-error" @tap="retryReplies(comment)">
                    <text>{{ repliesError[comment.id] }}</text>
                    <text class="v2-detail__comments-retry">· 点击重试</text>
                  </view>
                  <text
                    v-if="repliesHasMore[comment.id]"
                    class="v2-detail__replies-toggle"
                    @tap="loadMoreReplies(comment)"
                  >—— 查看更多回复</text>
                  <text
                    v-else
                    class="v2-detail__replies-toggle"
                    @tap="toggleReplies(comment)"
                  >—— 收起回复</text>
                </template>
              </view>
            </view>
          </view>
        </view>
        <button
          v-if="hasMoreComments"
          class="v2-detail__more"
          :disabled="state === 'submitting'"
          @tap="loadMoreComments"
        >{{ state === 'submitting' ? '加载中…' : '加载更多回复' }}</button>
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

    <!-- Threads 式底部：胶囊"添加回复"输入栏 + 分隔 + 图标操作行，合一个固定底栏 -->
    <view class="v2-detail__bottombar">
      <view class="v2-detail__replybar" @tap="focusComposer">
        <view class="feige-avatar v2-detail__replybar-avatar">{{ (selfNickname || '我').slice(0, 1) }}</view>
        <text class="v2-detail__replybar-hint">{{ replyTarget ? `回复 @${replyTarget.handle}…` : '添加回复…' }}</text>
      </view>
      <view v-if="replyTarget" class="v2-detail__replytarget">
        <text>正在回复 @{{ replyTarget.handle }}</text>
        <text class="v2-detail__replytarget-cancel" @tap="cancelReply">取消</text>
      </view>
      <view class="v2-detail__actionbar">
        <button
          class="v2-detail__bar-btn"
          :class="{ 'v2-detail__bar-btn--on': primaryActive }"
          :disabled="likeSubmitting"
          @tap="likeContent"
          @longpress="openReactionPanel"
        >
          <view class="feige-i v2-detail__bar-icon" :class="primaryActive ? 'feige-i-heart-red' : 'feige-i-heart-gray'" />
        </button>
        <button class="v2-detail__bar-btn" @tap="focusComposer">
          <view class="feige-i feige-i-comment-gray v2-detail__bar-icon" />
          <text v-if="(content?.stats?.commentCount ?? 0) > 0" class="v2-detail__bar-count">{{ content?.stats?.commentCount }}</text>
        </button>
        <button
          class="v2-detail__bar-btn"
          :class="{ 'v2-detail__bar-btn--on': favoritedItemId }"
          :disabled="favoriteSubmitting"
          @tap="favoriteContent"
        >
          <view class="feige-i v2-detail__bar-icon" :class="favoritedItemId ? 'feige-i-star-gold' : 'feige-i-star-gray'" />
        </button>
        <button class="v2-detail__bar-btn" :disabled="repostSubmitting" @tap="repostFlow">
          <view class="feige-i feige-i-share-gray v2-detail__bar-icon" />
          <text v-if="(content?.stats?.repostCount ?? 0) > 0" class="v2-detail__bar-count">{{ content?.stats?.repostCount }}</text>
        </button>
        <button class="v2-detail__bar-btn v2-detail__bar-btn--danger" @tap="reportFlow">
          <view class="feige-i feige-i-flag-red v2-detail__bar-icon" />
        </button>
      </view>
    </view>

    <!-- 回复弹窗（Threads 式全屏 modal）：顶栏 取消|回复|发布 + 作者行 + 大输入区 + emoji -->
    <view v-if="replySheetVisible" class="v2-detail__sheet-mask">
      <view class="v2-detail__sheet-topbar">
        <text class="v2-detail__sheet-cancel" @tap="closeReplySheet">取消</text>
        <text class="v2-detail__sheet-title">回复</text>
        <button
          class="v2-detail__sheet-post"
          :disabled="(commentSubmitting || replySubmitting) || !composerDraft.trim()"
          @tap="submitComposer"
        >{{ submittingLabel }}</button>
      </view>
      <view class="v2-detail__sheet">
        <view class="v2-detail__sheet-author">
          <view class="feige-avatar feige-avatar--md">{{ (selfNickname || '我').slice(0, 1) }}</view>
          <view class="v2-detail__sheet-author-main">
            <text class="v2-detail__sheet-author-name">{{ selfNickname || '我' }}</text>
            <text v-if="replyTarget" class="v2-detail__sheet-author-sub">回复 @{{ replyTarget.handle }}</text>
          </view>
          <text
            v-if="replyTarget"
            class="v2-detail__replytarget-cancel"
            @tap="cancelReply"
          >取消回复目标</text>
        </view>
        <textarea
          v-model="composerDraft"
          class="v2-detail__sheet-input"
          placeholder="添加回复…"
          :maxlength="2000"
          :disabled="commentSubmitting || replySubmitting"
          :focus="replySheetVisible"
        />
        <text v-if="composerDraft" class="v2-detail__composer-count">{{ codePointLength(composerDraft) }}/1000</text>
        <text v-if="commentError || replyError" class="v2-detail__composer-error">{{ commentError || replyError }}</text>
        <feige-emoji-picker @insert="insertEmoji" @backspace="composerDraft = composerDraft.slice(0, -1)" />
      </view>
    </view>

    <!-- 表态面板（论坛 B7/B7-2）：长按点赞键弹出，档位集合随论坛设置下发 -->
    <ReactionPanel
      :visible="reactionPanelVisible"
      :active-kinds="reactionActiveKinds"
      :kinds="panelKinds"
      :disabled="likeSubmitting"
      @pick="pickReaction"
      @close="closeReactionPanel"
    />

    <!-- 互动明细（作者可见）：点「N 赞」弹出，谁赞过 + 档位；撤回即刻出流 -->
    <view v-if="actorsSheet.visible" class="v2-actors__mask" @tap="closeReactionActors">
      <view class="v2-actors__sheet" @tap.stop>
        <view class="v2-actors__head">
          <text class="v2-actors__title">谁赞过</text>
          <text class="v2-actors__count">{{ content?.stats?.reactionCount ?? 0 }}</text>
        </view>
        <scroll-view scroll-y class="v2-actors__list">
          <view v-for="(actor, index) in actorsSheet.items" :key="`${actor.actorId}:${actor.kind}:${index}`" class="v2-actors__row">
            <view class="feige-avatar feige-avatar--md">{{ (actor.handle || '同').slice(0, 1).toUpperCase() }}</view>
            <text class="v2-actors__name">{{ actor.handle || '已注销账号' }}</text>
            <text class="v2-actors__emoji">{{ reactionEmojiOf(actor.kind) }}</text>
          </view>
          <view v-if="actorsSheet.loading" class="v2-actors__hint">加载中…</view>
          <view v-else-if="actorsSheet.error" class="v2-actors__hint v2-actors__hint--error" @tap="openReactionActors">{{ actorsSheet.error }} · 点击重试</view>
          <view v-else-if="actorsSheet.hasMore" class="v2-actors__hint" @tap="loadMoreReactionActors">加载更多</view>
          <view v-else-if="actorsSheet.items.length === 0" class="v2-actors__hint">还没有表态</view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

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
import { computed, onMounted, reactive, ref } from 'vue'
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
  contentThreadPager,
  votePoll,
  getMediaDownloadUrl,
  listComments,
  listCommentReplies,
  listFavoriteFolders,
  listReactionActors,
  react,
  removeReaction,
  repostContent,
  replyToComment,
  reportContent,
  setFollow,
  updateContent,
} from '../../services/api/content'
import type { Comment, Content, ReactionActor } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
import ReactionPanel from '../shared/ReactionPanel.vue'
import { REACTIONS, type ReactionKind } from '../shared/reactions'
import { loadReactionKindSettings, type ReactionKindSettings, DEFAULT_PUBLIC_KINDS } from '../shared/reaction-kinds'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
const errorKind = ref<PageErrorKind>('error')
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
const selfNickname = ref('')
const following = ref(false)
const followSubmitting = ref(false)
const dmSubmitting = ref(false)

const contentId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

const createdAtText = computed(() => formatDateTime(content.value?.createdAt))

/** Threads 式相对时间（作者行下方灰字）。 */
const relativeCreatedAt = computed(() => {
  const iso = content.value?.createdAt
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return '刚刚'
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟`
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时`
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)} 天`
  const date = new Date(then)
  const now = new Date()
  if (date.getFullYear() === now.getFullYear()) return `${date.getMonth() + 1} 月 ${date.getDate()} 日`
  return `${date.getFullYear()} 年 ${date.getMonth() + 1} 月 ${date.getDate()} 日`
})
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
    selfNickname.value = user.nickname || ''
  } catch {
    selfUserId.value = ''
    selfNickname.value = ''
  }
}

function openAuthorProfile(): void {
  const author = content.value?.author
  if (!authorInteractable.value || !author) return
  void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${author.authorId}` })
}

/** 话题 chip → 话题流页（话题系统 v1）：名字经编码进路由参数，页头直接复用。 */
function openTopic(topicId: string, topicName: string): void {
  if (!topicId) return
  void Taro.navigateTo?.({ url: `/v2/pages/topic-feed/index?id=${topicId}&name=${encodeURIComponent(topicName)}` })
}

// ---------- 串文（V60 串文 v1）：任意一环进来看整条串的追加帖 ----------
// 仅 POST 拉链（链读对任意一环幂等）；空链 = 无追加帖，区块自然不出现。
const threadItems = ref<Content[]>([])
const threadLoading = ref(false)

async function loadThreadChain(loaded: Content): Promise<void> {
  if (loaded.kind !== 'POST') return
  threadLoading.value = true
  try {
    const first = await contentThreadPager(loaded.id, { limit: 50 }).next()
    threadItems.value = first?.items ?? []
  } catch {
    threadItems.value = [] // 链读失败不打断详情主体验
  } finally {
    threadLoading.value = false
  }
}

/** 续一条：跳发布页携带串根（自身为根时用自身 id；串中帖服务端已归一根）。 */
function appendToThread(): void {
  const current = content.value
  if (!current) return
  const root = current.threadRootId ?? current.id
  void Taro.navigateTo?.({ url: `/v2/pages/publish/index?threadRootId=${root}` })
}

/** 串链项 → 对应帖详情（重定向到新详情页）。 */
function openDetail(contentId: string): void {
  if (!contentId) return
  void Taro.navigateTo?.({ url: `/v2/pages/content-detail/index?id=${contentId}` })
}

// ---------- 投票卡（投票机制 2026-10-06）----------
// 本地态独立于 content.poll：votePoll 响应整体替换，避免乐观改计数与服务端真相漂移
const poll = ref<NonNullable<Content['poll']> | null>(null)
const pollVoting = ref(false)

function syncPollFromContent(): void {
  poll.value = content.value?.poll ?? null
}

/** 计数条宽度：总票数为 0 时全部归零宽度（不猜分布）。 */
function pollBarWidth(option: { voteCount: number }): string {
  const total = poll.value?.totalVoters ?? 0
  return total > 0 ? `${Math.round((option.voteCount / total) * 100)}%` : '0%'
}

const myOptionLabel = computed(() =>
  poll.value?.options.find((option) => option.id === poll.value?.myOptionId)?.label ?? '')

async function castVote(optionId: string): Promise<void> {
  const current = poll.value
  if (!current || pollVoting.value) return
  if (current.myOptionId === optionId) return // 同票重复提交：服务端幂等，客户端直接短路
  // 访问闸在服务端（canInteract(VOTE) 以先能读为前置）；受限视图整块替换内容区，投票卡不会出现
  pollVoting.value = true
  try {
    const next = await votePoll(content.value!.id, optionId, { idempotencyKey: generateIdempotencyKey() })
    poll.value = next
    // 投票计数变化同步回 stats 展示位（若有）：详情 stats 无投票位，无需 patch
  } catch (cause) {
    void Taro.showToast?.({ title: errorTextOf(cause, '投票失败，请稍后重试'), icon: 'none' })
  } finally {
    pollVoting.value = false
  }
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

// ---------- 表态面板（论坛 B7/B7-2）：长按点赞键弹出档位面板，tap 主档 ----------
const reactionPanelVisible = ref(false)
/** 各档生效反应（kind → Reaction.id）：五档相互独立，与生产 uk_(actor,target,kind) 一致 */
const reactionByKind = ref<Partial<Record<ReactionKind, string>>>({})
/** 论坛设置下发的档位集合（B7-2）：未加载完成按全默认渲染，配置到达后面板即时收敛 */
const kindSettings = ref<ReactionKindSettings>({ publicKinds: [...DEFAULT_PUBLIC_KINDS], primaryKind: 'LIKE' })
const panelKinds = computed(() => REACTIONS.filter((entry) => kindSettings.value.publicKinds.includes(entry.kind)))
const primaryKind = computed<ReactionKind>(() => {
  const configured = kindSettings.value.primaryKind
  return kindSettings.value.publicKinds.includes(configured) ? configured : kindSettings.value.publicKinds[0]
})
/** 主按钮激活态：主档有生效反应即点亮（B7-2 起主档可配置，不再硬编码 LIKE） */
const primaryActive = computed(() => Boolean(reactionByKind.value[primaryKind.value]))
const reactionActiveKinds = computed(() =>
  Object.fromEntries(REACTIONS.map((r) => [r.kind, Boolean(reactionByKind.value[r.kind])])) as Record<ReactionKind, boolean>,
)

function openReactionPanel(): void {
  reactionPanelVisible.value = true
}

function closeReactionPanel(): void {
  reactionPanelVisible.value = false
}

async function pickReaction(kind: ReactionKind): Promise<void> {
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
    } else {
      patchStats({ reactionCount: previousCount + 1 })
      const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind })
      reactionByKind.value = { ...reactionByKind.value, [kind]: reaction.id }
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

// ---------- 互动明细（作者可见）：点「N 赞」弹出，谁赞过 + 档位 ----------

const actorsSheet = reactive({
  visible: false,
  loading: false,
  error: '',
  cursor: '' as string | null,
  hasMore: false,
  items: [] as ReactionActor[],
})

/** 档位 → 面板同源 emoji（REACTIONS 单一事实源）。 */
function reactionEmojiOf(kind: string): string {
  return REACTIONS.find((entry) => entry.kind === kind)?.emoji ?? '👍'
}

async function fetchReactionActors(cursor: string | null): Promise<void> {
  if (!contentId.value || actorsSheet.loading) return
  actorsSheet.loading = true
  actorsSheet.error = ''
  try {
    const page = await listReactionActors('CONTENT', contentId.value, {
      cursor: cursor ?? undefined,
      limit: 20,
    })
    actorsSheet.items = cursor ? [...actorsSheet.items, ...page.items] : page.items
    actorsSheet.cursor = page.nextCursor ?? null
    actorsSheet.hasMore = page.hasMore
  } catch (cause) {
    // 403（非作者）/404 与其他失败一样如实内联，不整页打断
    actorsSheet.error = errorTextOf(cause, '互动明细加载失败')
  } finally {
    actorsSheet.loading = false
  }
}

function openReactionActors(): void {
  actorsSheet.visible = true
  actorsSheet.items = []
  actorsSheet.cursor = null
  actorsSheet.hasMore = false
  void fetchReactionActors(null)
}

function loadMoreReactionActors(): void {
  if (!actorsSheet.hasMore || actorsSheet.cursor === null) return
  void fetchReactionActors(actorsSheet.cursor)
}

function closeReactionActors(): void {
  actorsSheet.visible = false
}

async function likeContent(): Promise<void> {
  // B7-2：tap = 主档（论坛设置 reaction.primaryKind，默认 LIKE）；再点 = 取消（P2-15）
  const kind = primaryKind.value
  if (!contentId.value || likeSubmitting.value) return
  likeSubmitting.value = true
  const previousCount = content.value?.stats?.reactionCount ?? 0
  const activeId = reactionByKind.value[kind]
  if (activeId) {
    patchStats({ reactionCount: Math.max(0, previousCount - 1) })
    try {
      await removeReaction(activeId)
      const next = { ...reactionByKind.value }
      delete next[kind]
      reactionByKind.value = next
    } catch (cause) {
      patchStats({ reactionCount: previousCount })
      Taro.showToast({ title: errorTextOf(cause, kind === 'LIKE' ? '取消赞失败' : '取消表态失败'), icon: 'none' })
    } finally {
      likeSubmitting.value = false
    }
    return
  }
  patchStats({ reactionCount: previousCount + 1 })
  try {
    const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind })
    reactionByKind.value = { ...reactionByKind.value, [kind]: reaction.id }
    // 计数以服务端返回为准，缺失时保持本地 +1 即时反馈
    if (typeof reaction.totalCounter === 'number') patchStats({ reactionCount: reaction.totalCounter })
  } catch (cause) {
    patchStats({ reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, kind === 'LIKE' ? '点赞失败' : '表态失败'), icon: 'none' })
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

/** Threads 式底部抽屉回复弹窗：统一承接"主评论"与"楼中楼回复"的输入。 */
const replySheetVisible = ref(false)
/** 弹窗内草稿：目标为主评论时提交走 submitComment，为楼中楼时走 submitReply。 */
const composerDraft = ref('')
const submittingLabel = computed(() => replySubmitting.value ? '回复中…' : commentSubmitting.value ? '发表中…' : (replyTarget.value ? '回复' : '发布'))

/** 相对时间（Threads 口径）：评论区/楼中楼复用。 */
function relativeTimeOf(iso: string | undefined): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return '刚刚'
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)}m`
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)}h`
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)}d`
  const date = new Date(then)
  return `${date.getMonth() + 1}月${date.getDate()}日`
}

function openReplySheet(comment: { id: string; author?: { handle?: string } | null }): void {
  beginReply(comment as Comment)
  replySheetVisible.value = true
  composerDraft.value = ''
}

function focusComposer(): void {
  replySheetVisible.value = true
}

function closeReplySheet(): void {
  replySheetVisible.value = false
  composerDraft.value = ''
  commentError.value = ''
  replyError.value = ''
}

function cancelReply(): void {
  replyTarget.value = null
  replyDraft.value = ''
}

function insertEmoji(face: string): void {
  composerDraft.value += face
}

/** 抽屉提交：目标为主评论 → 主评论流；为楼中楼 → 楼中楼流。草稿同步回各自的会话内引用。 */
async function submitComposer(): Promise<void> {
  const text = composerDraft.value.trim()
  if (!text) return
  if (replyTarget.value) {
    replyDraft.value = text
    await submitReply()
    if (!replyError.value) closeReplySheet()
    return
  }
  commentDraft.value = text
  await submitComment()
  if (!commentError.value) closeReplySheet()
}
const commentDeleting = ref(false)
const commentError = ref('')
const replyTarget = ref<{ commentId: string; placeholder: string; handle: string } | null>(null)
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
    syncPollFromContent()
    void loadThreadChain(loaded)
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
    const info = describePageError(cause, '内容加载失败')
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

// ---------- 评论排序（Threads "↑↓ 热门 ∨" 同款切换，服务端 HOTTEST/NEWEST 排序） ----------
const commentSort = ref<'HOTTEST' | 'NEWEST'>('HOTTEST')

function switchCommentSort(): void {
  commentSort.value = commentSort.value === 'HOTTEST' ? 'NEWEST' : 'HOTTEST'
  void retryComments()
}

async function loadComments(): Promise<void> {
  const page = await listComments(contentId.value, { limit: 20, sort: commentSort.value })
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
    handle: comment.author?.handle ?? '匿名',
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
  actorsSheet,
  openReactionActors,
  loadMoreReactionActors,
  panelKinds,
  primaryKind,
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
  // 档位设置：渲染不等配置（全默认先行），到达后即时收敛面板与主档
  void loadReactionKindSettings().then((settings) => { kindSettings.value = settings })
})
</script>

<style lang="scss">
/* ─────────────────────────────────────────────
   Threads 式详情页
   ───────────────────────────────────────────── */
.v2-detail {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 0 0 calc(420rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

/* 主帖（无卡片，纯流式） */
.v2-detail__panel { display: flex; flex-direction: column; }
.v2-detail__main { padding: 28rpx 32rpx 20rpx; display: flex; flex-direction: column; gap: 20rpx; }
.v2-detail__restricted-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
.v2-detail__restricted { font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; }
.v2-detail__excerpt { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__retry { margin: 8rpx auto 0; width: 280rpx; }

.v2-detail__author-row { display: flex; align-items: center; gap: 16rpx; }
.v2-detail__author { display: flex; align-items: center; gap: 18rpx; flex: 1; min-width: 0; }
.v2-detail__author-id { display: flex; align-items: center; gap: 8rpx; }
.v2-detail__author-verified { width: 26rpx; height: 26rpx; }
.v2-detail__author-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
.v2-detail__author-handle { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; white-space: nowrap; }
.v2-detail__author-sub { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); white-space: nowrap; }

/* Threads 式小胶囊按钮：反色实心（关注）/ 描边（私信） */
/* H5 注意：taro-button-core 自带微信兼容的块级默认宽 + shadow 内建 min-width，
   不压回去会把 flex 行里的作者列挤成一字竖排（运行时冒烟实测）。
   max-width 封顶 + 作者列 nowrap：宁可裁剪也不竖排。 */
.v2-detail__follow-btn,
.v2-detail__dm-btn {
  width: fit-content;
  min-width: 0;
  max-width: 160rpx;
  padding-left: 24rpx;
  padding-right: 24rpx;
}
.v2-detail__follow-btn {
  margin: 0; padding: 0 30rpx; height: 60rpx; line-height: 60rpx;
  background: var(--feige-text); color: var(--feige-bg);
  border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { opacity: 0.45; }
}
.v2-detail__follow-btn--on { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
.v2-detail__dm-btn {
  margin: 0; padding: 0 30rpx; height: 60rpx; line-height: 60rpx;
  background: transparent; color: var(--feige-text);
  border: 2rpx solid var(--feige-border-strong); border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { opacity: 0.45; }
}

.v2-detail__title { font-size: calc(38rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); line-height: 1.3; }
.v2-detail__body { font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; word-break: break-word; }
.v2-detail__topics { display: flex; flex-wrap: wrap; gap: 14rpx; margin-top: 16rpx; }
.v2-detail__topic-chip {
  padding: 8rpx 22rpx;
  background: var(--feige-primary-soft);
  border-radius: var(--feige-radius-full);
  font-size: calc(23rpx * var(--feige-font-scale, 1));
  color: var(--feige-primary);
  font-weight: 600;
}
.v2-detail__poll {
  display: flex; flex-direction: column; gap: 14rpx;
  margin-top: 20rpx;
}
.v2-detail__poll-option {
  position: relative; overflow: hidden;
  border: 1rpx solid var(--feige-border);
  border-radius: var(--feige-radius-lg);
  padding: 18rpx 22rpx;
}
.v2-detail__poll-option--mine { border-color: var(--feige-primary-lighter); background: var(--feige-primary-soft); }
.v2-detail__poll-option--voting { opacity: 0.55; }
.v2-detail__poll-bar {
  position: absolute; left: 0; top: 0; bottom: 0;
  background: var(--feige-accent-soft);
  transition: width 240ms ease;
}
.v2-detail__poll-option--mine .v2-detail__poll-bar { background: var(--feige-primary-lighter); opacity: 0.28; }
.v2-detail__poll-row { position: relative; display: flex; align-items: center; gap: 12rpx; }
.v2-detail__poll-mine { width: 28rpx; height: 28rpx; flex-shrink: 0; }
.v2-detail__poll-label { flex: 1; font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-detail__poll-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-variant-numeric: tabular-nums; }
.v2-detail__poll-total { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__thread { display: flex; flex-direction: column; gap: 12rpx; margin-top: 24rpx; }
.v2-detail__thread-title { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
.v2-detail__thread-item {
  display: flex; flex-direction: column; gap: 6rpx;
  padding: 18rpx 22rpx;
  background: var(--feige-accent-soft);
  border-radius: var(--feige-radius-lg);
}
.v2-detail__thread-author { font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
.v2-detail__thread-body {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5;
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 3; overflow: hidden;
}
.v2-detail__stats { display: flex; gap: 20rpx; font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-detail__stats-actors { text-decoration: underline; text-underline-offset: 6rpx; text-decoration-color: var(--feige-border-strong); }

/* 互动明细（作者可见）：底部弹层，头像首字 + 展示名 + 档位 emoji */
.v2-actors__mask { position: fixed; inset: 0; background: rgba(0, 0, 0, 0.45); z-index: 1210; }
.v2-actors__sheet {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  max-height: 62vh;
  display: flex;
  flex-direction: column;
  background: var(--feige-surface);
  border-radius: 36rpx 36rpx 0 0;
  box-shadow: var(--feige-shadow-hover);
  padding-bottom: env(safe-area-inset-bottom);
}
.v2-actors__head { display: flex; align-items: baseline; gap: 12rpx; padding: 28rpx 32rpx 16rpx; border-bottom: 2rpx solid var(--feige-border); }
.v2-actors__title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-actors__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-actors__list { max-height: 50vh; padding: 8rpx 32rpx 24rpx; box-sizing: border-box; }
.v2-actors__row { display: flex; align-items: center; gap: 20rpx; padding: 18rpx 0; border-bottom: 2rpx solid var(--feige-border); }
.v2-actors__row:last-child { border-bottom: none; }
.v2-actors__name { flex: 1; min-width: 0; font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-actors__emoji { font-size: calc(32rpx * var(--feige-font-scale, 1)); flex-shrink: 0; }
.v2-actors__hint { padding: 24rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  &--error { color: var(--feige-danger); }
}
.v2-detail__pill-with-icon { display: inline-flex; align-items: center; gap: 8rpx; }
.v2-detail__pill-icon { width: 26rpx; height: 26rpx; }
.v2-detail__owner-actions { display: flex; gap: 16rpx; justify-content: flex-end; padding-top: 6rpx; }

/* 媒体：右缩进（与头像列对齐）圆角卡，Threads 口径 16px 圆角 */
.v2-detail__media { display: flex; flex-direction: column; gap: 12rpx; margin-left: 90rpx; }
.v2-detail__media--multi {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8rpx;
}
.v2-detail__media--multi .v2-detail__media-image,
.v2-detail__media--multi .v2-detail__media-placeholder { height: 340rpx; }
.v2-detail__media-glyph { width: 44rpx; height: 44rpx; margin-bottom: 12rpx; }
.v2-detail__media-image { width: 100%; height: 440rpx; border-radius: 32rpx; background: var(--feige-surface-muted); }
.v2-detail__media-placeholder {
  width: 100%; height: 440rpx; border-radius: 32rpx; background: var(--feige-surface-muted);
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}

/* 评论区：Threads 式流式（无卡片框） */
.v2-detail__comments {
  padding: 12rpx 32rpx 24rpx; display: flex; flex-direction: column; gap: 8rpx;
  border-top: 1rpx solid var(--feige-border);
}
.v2-detail__comments-head { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-detail__sort { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); padding: 8rpx 0; }
.v2-detail__sort-caret { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__section { font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-tertiary); padding: 12rpx 0 8rpx; }
.v2-detail__comment { padding: 18rpx 0; border-bottom: 1rpx solid var(--feige-border); }
.v2-detail__comment:last-of-type { border-bottom: 0; }
.v2-detail__comment-row { display: flex; align-items: flex-start; gap: 16rpx; }
.v2-detail__comment-avatar-col { padding-top: 2rpx; }
.v2-detail__comment-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
.v2-detail__comment-head { display: flex; align-items: center; gap: 10rpx; }
.v2-detail__comment-author { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; }
.v2-detail__comment-time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__comment-body { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; word-break: break-word; }
.v2-detail__comment-foot { display: flex; align-items: center; gap: 30rpx; padding-top: 4rpx; }
.v2-detail__comment-like { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-detail__comment-like--on { color: var(--feige-danger); font-weight: 700; }
.v2-detail__comment-reply { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-weight: 600; }
.v2-detail__comment-delete { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__empty { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-align: center; padding: 36rpx 0; }

/* 楼中楼：Threads 式——头像下挂 2px 灰竖线缩进（不用灰底块），小头像 28px */
.v2-detail__comment-avatar-col { padding-top: 2rpx; position: relative; }
.v2-detail__comment-avatar-col::after {
  content: '';
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
  top: calc(56rpx + 8rpx);
  bottom: -12rpx;
  width: 4rpx;
  border-radius: 4rpx;
  background: var(--feige-border-strong);
}
.v2-detail__comment:last-of-type .v2-detail__comment-avatar-col::after { display: none; }
.v2-detail__replies-block {
  margin-top: 8rpx;
  display: flex; flex-direction: column; gap: 14rpx;
}
.v2-detail__replies-toggle { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-weight: 600; }
.v2-detail__reply { display: flex; align-items: flex-start; gap: 14rpx; }
.v2-detail__reply-col { display: flex; flex-direction: column; align-items: center; flex-shrink: 0; }
.v2-detail__reply-avatar { width: 56rpx; height: 56rpx; font-size: 21rpx; }
.v2-detail__reply-line { flex: 1; width: 4rpx; border-radius: 4rpx; background: var(--feige-border-strong); margin-top: 4rpx; min-height: 24rpx; }
.v2-detail__reply-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
.v2-detail__reply-head { display: flex; align-items: center; gap: 10rpx; }
.v2-detail__reply-author { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; }
.v2-detail__reply-body { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; word-break: break-word; }
.v2-detail__reply-body--muted { color: var(--feige-text-tertiary); }

.v2-detail__comments-error { display: flex; gap: 12rpx; align-items: center; padding: 12rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
.v2-detail__comments-retry { color: var(--feige-text-secondary); font-weight: 600; }
.v2-detail__more {
  background: transparent; color: var(--feige-text-secondary); font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600;
  border: 0; margin: 0; padding: 12rpx 0; line-height: 1.5;
  &::after { border: 0; }
  &[disabled] { opacity: 0.5; }
}

/* ── 底部固定栏：胶囊回复条 + emoji + 图标操作行 ── */
.v2-detail__bottombar {
  position: fixed;
  left: 0; right: 0; bottom: 0;
  z-index: 20;
  background: var(--feige-bg);
  border-top: 1rpx solid var(--feige-border);
  padding: 16rpx 32rpx 14rpx;
  padding-bottom: calc(14rpx + env(safe-area-inset-bottom));
  display: flex; flex-direction: column; gap: 12rpx;
}
/* 平板三栏（≥900px）：底栏与中间列同宽对齐（避开左侧导航栏） */
@media screen and (min-width: 900px) {
  .v2-detail__bottombar {
    left: calc(44PX + (100vw - 88PX - 640PX) / 2) !important;
    right: auto;
    width: 640PX;
  }
}
.v2-detail__replybar {
  height: 88rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted);
  display: flex; align-items: center; gap: 16rpx; padding: 0 24rpx;
}
.v2-detail__replybar-avatar { width: 52rpx; height: 52rpx; font-size: 22rpx; flex-shrink: 0; }
.v2-detail__replybar-hint { color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1)); }
.v2-detail__replytarget {
  display: flex; align-items: center; justify-content: space-between;
  font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
  background: var(--feige-surface-muted);
  border-radius: var(--feige-radius-md);
  padding: 8rpx 20rpx;
}
.v2-detail__replytarget-cancel { color: var(--feige-text-secondary); font-weight: 700; padding: 4rpx 8rpx; }
.v2-detail__emoji-panel { display: flex; flex-wrap: wrap; gap: 16rpx; padding: 8rpx 4rpx; }
.v2-detail__emoji { font-size: calc(42rpx * var(--feige-font-scale, 1)); line-height: 1.25; }
.v2-detail__actionbar { display: flex; align-items: center; justify-content: space-around; gap: 8rpx; }
.v2-detail__bar-btn {
  display: inline-flex; align-items: center; gap: 8rpx;
  margin: 0; padding: 8rpx 26rpx;
  background: transparent; border: 0;
  color: var(--feige-text-tertiary);
  line-height: 1.2;
  &::after { border: 0; }
  &[disabled] { opacity: 0.5; }
  &--on { color: var(--feige-danger); }
  &--danger { color: var(--feige-danger); }
}
.v2-detail__bar-icon { width: 40rpx; height: 40rpx; }
.v2-detail__bar-count { font-size: calc(23rpx * var(--feige-font-scale, 1)); font-variant-numeric: tabular-nums; }
.v2-detail__composer-count { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); align-self: flex-end; }
.v2-detail__composer-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }

/* ── 回复弹窗（Threads 式全屏 modal：顶栏"取消|回复|发布" + 作者行 + 大输入区 + emoji 面板）── */
.v2-detail__sheet-mask {
  position: fixed; inset: 0;
  background: var(--feige-bg);
  z-index: 80;
  display: flex; flex-direction: column;
  animation: feige-fade-in 0.18s ease-out;
}
@keyframes feige-fade-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
.v2-detail__sheet {
  width: 100%;
  flex: 1;
  background: var(--feige-bg);
  padding: 20rpx 32rpx calc(28rpx + env(safe-area-inset-bottom));
  display: flex; flex-direction: column; gap: 16rpx;
  animation: feige-sheet-up 0.22s cubic-bezier(0.22, 1, 0.36, 1);
}
@keyframes feige-sheet-up {
  from { transform: translateY(30rpx); opacity: 0.4; }
  to { transform: translateY(0); opacity: 1; }
}
.v2-detail__sheet-grip { display: none; }
.v2-detail__sheet-quote {
  display: flex; align-items: center; justify-content: space-between;
  font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
}
.v2-detail__sheet-input {
  width: 100%; flex: 1; min-height: 200rpx;
  font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55;
  background: transparent;
}
/* 全屏 modal 顶栏：取消 | 回复 | 发布（Threads composer 三段式） */
.v2-detail__sheet-topbar {
  display: flex; align-items: center; justify-content: space-between;
  padding: 24rpx 32rpx 12rpx;
  border-bottom: 1rpx solid var(--feige-border);
  flex-shrink: 0;
}
.v2-detail__sheet-cancel {
  font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
  padding: 8rpx 0;
}
.v2-detail__sheet-title {
  font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text);
}
.v2-detail__sheet-author {
  display: flex; align-items: center; gap: 18rpx; flex-shrink: 0;
}
.v2-detail__sheet-author-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2rpx; }
.v2-detail__sheet-author-name { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-detail__sheet-author-sub { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__sheet-post {
  margin: 0; padding: 0 44rpx; height: 68rpx; line-height: 68rpx;
  background: var(--feige-text); color: var(--feige-bg);
  border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { opacity: 0.35; }
}

/* 编辑弹层（保留） */
.v2-detail__editor-mask {
  position: fixed; inset: 0; background: rgba(0, 0, 0, 0.45);
  display: flex; align-items: center; justify-content: center; z-index: 30; padding: 48rpx;
}
.v2-detail__editor {
  width: 100%; background: var(--feige-bg); border-radius: 32rpx; padding: 36rpx;
  display: flex; flex-direction: column; gap: 20rpx;
}
.v2-detail__editor-input {
  height: 80rpx; padding: 0 28rpx;
  background: var(--feige-surface-muted);
  border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
}
.v2-detail__editor-body {
  width: 100%; height: 320rpx; padding: 24rpx 28rpx;
  background: var(--feige-surface-muted);
  border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text); line-height: 1.6;
}
.v2-detail__editor-actions { display: flex; gap: 16rpx; justify-content: flex-end; }
</style>
