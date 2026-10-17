<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-publish feige-page">
    <view v-if="state === 'error'" class="feige-phase feige-phase--error">
      <text>{{ errorText }}</text>
      <button class="feige-button v2-publish__retry" @tap="retryPublish">重试发布</button>
      <text class="v2-publish__hint">草稿已保留，重试不会丢失内容</text>
    </view>

    <view v-else-if="state === 'success'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-check-green v2-publish__ok-glyph" /></view>
      <text class="feige-empty__title">发布成功</text>
      <!-- Threads"发完即走"口径：完成键回信息流（主行动），再发一篇降为次行动 -->
      <button class="feige-button v2-publish__done" @tap="finishToFeed">完成</button>
      <button class="feige-pill feige-pill--plain v2-publish__retry" @tap="resetForAnother">再发一篇</button>
    </view>

    <view v-else class="v2-publish__panel">
      <!-- Threads 顶栏（2026-10-07 实测 composer 三段式）：取消 | 标题 | 占位；发布键在底部栏 -->
      <view class="v2-publish__topbar">
        <text class="v2-publish__cancel" @tap="cancelCompose">取消</text>
        <text class="v2-publish__title">发帖</text>
        <view class="v2-publish__topbar-spacer" />
      </view>
      <!-- 类型胶囊行：校园场景必要差异（Threads 无类型），标题下独立一行 -->
      <view class="v2-publish__kinds-row">
        <view class="v2-publish__kinds">
          <text
            v-for="kind in KIND_OPTIONS"
            :key="kind.value"
            class="v2-publish__kind"
            :class="{ 'v2-publish__kind--active': form.kind === kind.value }"
            @tap="selectKind(kind.value)"
          >{{ kind.label }}</text>
        </view>
      </view>

      <!-- Threads 作者行：头像 + 昵称 + 话题入口（实测"添加话题"在名字行右侧，主文字色文字钮） -->
      <view class="v2-publish__who">
        <view class="feige-avatar feige-avatar--md">{{ authorInitial }}</view>
        <text class="v2-publish__who-name">{{ nickname || '校园同学' }}{{ form.anonymous ? '（匿名）' : '' }}</text>
        <text
          v-if="topicOptions.length > 0"
          class="v2-publish__who-topic feige-press"
          @tap="scrollToTopics"
        ># 话题</text>
      </view>

      <!--
        图片附件（Threads/IG composer 缩略图网格口径）：契约 ContentCreateRequest.mediaIds
        已开放（maxItems 9，用途固定 purpose=CONTENT_IMAGE），POST 即可携带（ContentType#supportsMedia=true）。
        选图 → 逐张 /media 三步直传拿真实 mediaId，提交时随 createContent 请求体带上；
        失败可重试/移除，绝不伪造 mediaId。
      -->
      <view v-if="canAttachMedia" class="v2-publish__media">
        <view v-for="item in mediaItems" :key="item.key" class="v2-publish__media-item">
          <image
            v-if="item.filePath || item.remoteUrl"
            class="v2-publish__media-thumb"
            :src="item.filePath || item.remoteUrl"
            mode="aspectFill"
          />
          <!-- 草稿还原项：本地临时路径已失效，缩略图还没取回来时用"已上传"占位，
               不让用户看到裂图，也不让格子从列表里消失 -->
          <view v-else class="v2-publish__media-thumb v2-publish__media-thumb--placeholder">
            <text>已上传</text>
          </view>
          <view v-if="item.status === 'uploading'" class="v2-publish__media-mask">
            <view class="feige-spinner v2-publish__media-spinner" />
          </view>
          <view v-else-if="item.status === 'failed'" class="v2-publish__media-mask" @tap="retryMediaItem(item.key)">
            <text>失败·点击重试</text>
          </view>
          <view class="v2-publish__media-remove feige-press" @tap="removeMediaItem(item.key)"><text>×</text></view>
        </view>
      </view>

      <input
        v-if="form.kind !== 'POST'"
        v-model="form.title"
        :maxlength="120"
        class="v2-publish__input"
        placeholder="标题（选填）"
      />
      <textarea
        v-model="form.body"
        class="v2-publish__textarea"
        placeholder="有什么新鲜事？"
        :maxlength="5000"
        :focus="false"
      />

      <view v-if="topicSuggest.length > 0" class="v2-publish__topic-suggest">
        <view
          v-for="topic in topicSuggest"
          :key="topic.id"
          class="v2-publish__topic-suggest-row feige-press"
          @tap="pickTopicSuggestion(topic)"
        >
          <view class="feige-i feige-i-trend-green v2-publish__topic-suggest-icon" />
          <text class="v2-publish__topic-suggest-name"># {{ topic.name }}</text>
          <text class="v2-publish__topic-suggest-count">{{ topic.contentCount }} 条内容</text>
        </view>
      </view>

      <view v-if="mentionSuggest.length > 0" class="v2-publish__topic-suggest">
        <view
          v-for="user in mentionSuggest"
          :key="user.userId"
          class="v2-publish__topic-suggest-row feige-press"
          @tap="pickMentionSuggestion(user)"
        >
          <view class="feige-avatar feige-avatar--md">{{ user.handle.slice(0, 1).toUpperCase() }}</view>
          <text class="v2-publish__topic-suggest-name">@ {{ user.handle }}</text>
        </view>
      </view>

      <!-- Threads 式底部固定创作栏（2026-10-07 实测 composer）：左侧工具常驻，右侧字数环 + 发布胶囊（无正文置灰）。
           emoji 面板停靠在工具行上方（IG composer 键盘同位），不再混入页面滚动流 -->
      <view class="v2-publish__bottombar" :class="{ 'v2-publish__bottombar--h5nav': h5Runtime }">
        <feige-emoji-picker
          v-if="emojiOpen"
          class="v2-publish__emoji-dock"
          @insert="(face) => (form.body += face)"
          @backspace="form.body = form.body.slice(0, -1)"
        />
        <view class="v2-publish__bottombar-row">
          <view class="v2-publish__toolbar">
            <view
              v-if="canAttachMedia && mediaItems.length < MAX_MEDIA_COUNT"
              class="v2-publish__tool feige-press"
              :class="{ 'v2-publish__tool--disabled': mediaUploading }"
              @tap="choosePublishImages"
            >
              <view class="feige-i feige-i-image-gray v2-publish__tool-icon" />
              <text class="v2-publish__tool-label">{{ mediaItems.length }}/{{ MAX_MEDIA_COUNT }}</text>
            </view>
            <view class="v2-publish__tool feige-press" @tap="emojiOpen = !emojiOpen">
              <view class="feige-i feige-i-smile-gray v2-publish__emoji-toggle" />
            </view>
            <view class="v2-publish__tool feige-press" @tap="form.anonymous = !form.anonymous">
              <view class="v2-publish__checkbox" :class="{ 'v2-publish__checkbox--on': form.anonymous }">
                <!-- CSS 勾（border 绘制）：消费 --feige-bg，深浅主题自动反色，不依赖固定色图标 -->
                <view v-if="form.anonymous" class="v2-publish__checkbox-check" />
              </view>
              <text class="v2-publish__tool-label">匿名发布</text>
            </view>
            <view class="v2-publish__tool feige-press" @tap="scheduleOpen = true">
              <view class="feige-i feige-i-clock-orange v2-publish__tool-icon" :class="{ 'v2-publish__tool-icon--on': scheduledAt !== null }" />
              <text class="v2-publish__tool-label" :class="{ 'v2-publish__tool-label--on': scheduledAt !== null }">{{ scheduledAt === null ? '定时' : scheduledAtText }}</text>
            </view>
          </view>
          <!-- 字数进度环（Threads composer 口径）：随剩余字数消耗；近上限变金色/红色并显示余量数字 -->
          <view v-if="bodyLength > 0" class="v2-publish__ring" :class="ringToneClass" :style="{ background: ringBackground }">
            <view class="v2-publish__ring-mask" />
            <text v-if="bodyRemaining <= RING_NUM_THRESHOLD" class="v2-publish__ring-num">{{ bodyRemaining }}</text>
          </view>
          <button
            class="v2-publish__post-btn"
            :disabled="state === 'submitting' || !form.body.trim()"
            @tap="handlePublish"
          >{{ state === 'submitting' ? '发布中…' : '发布' }}</button>
        </view>
      </view>

      <!-- 串文续写提示（串文 v1）：路由参数带入串根时展示 -->
      <view v-if="threadRootId" class="v2-publish__thread-banner">
        <text>正在续写串 · 发布后将追加到该串末尾</text>
      </view>

      <!-- 写一段（串文，Threads 实测口径）：正文下方可把多帖串成一条链；每段独立编辑，按序追加。
           服务端闸：threadRootId 仅对 POST 成立，故仅 kind=POST 时提供；首段无路由串根时，
           提交后以返回的 content.id 作为后续段的串根，实现一次会话内连发成串。 -->
      <view v-if="canAddThreadSegment" class="v2-publish__thread">
        <view v-for="(seg, index) in threadSegments" :key="index" class="v2-publish__thread-seg">
          <text class="v2-publish__thread-seg-index">{{ index + 1 }}</text>
          <textarea
            v-model="threadSegments[index]"
            class="v2-publish__textarea v2-publish__thread-seg-input"
            :placeholder="`续写第 ${index + 1} 段…`"
            :maxlength="BODY_MAX_LENGTH"
          />
          <text class="v2-publish__thread-seg-remove feige-press" @tap="removeThreadSegment(index)">移除</text>
        </view>
        <view class="v2-publish__thread-add feige-press" @tap="addThreadSegment">
          <view class="feige-i feige-i-plus-indigo v2-publish__thread-add-icon" />
          <text>写一段</text>
        </view>
        <text class="v2-publish__thread-note">串文会按顺序发布为一条链，读者可从头读到尾</text>
      </view>

      <!-- 话题选择（话题系统 v1）：最多 10 个，接口缺席/失败时整行自然不出现 -->
      <view v-if="topicOptions.length > 0" class="v2-publish__topics">
        <view
          v-for="topic in topicOptions"
          :key="topic.id"
          class="v2-publish__topic-chip feige-press"
          :class="{ 'v2-publish__topic-chip--on': selectedTopicIds.includes(topic.id) }"
          @tap="toggleTopic(topic.id)"
        >
          <text># {{ topic.name }}</text>
        </view>
      </view>

      <!-- 可见范围（V69）：PUBLIC / SCHOOL_ONLY / VERIFIED_ONLY；默认仅本校（服务端同口径） -->
      <view class="v2-publish__visibility">
        <view
          v-for="option in VISIBILITY_OPTIONS"
          :key="option.value"
          class="v2-publish__visibility-chip feige-press"
          :class="{ 'v2-publish__visibility-chip--on': form.visibility === option.value }"
          @tap="form.visibility = option.value"
        >
          <text>{{ option.label }}</text>
        </view>
        <text class="v2-publish__visibility-hint">{{ currentVisibilityHint }}</text>
      </view>

      <!-- 投票选项编辑器（投票机制 2026-10-06）：仅 POLL 类型出现；2~4 项，发布后不可变 -->
      <view v-if="form.kind === 'POLL'" class="v2-publish__poll">
        <view v-for="(option, index) in pollOptionInputs" :key="index" class="v2-publish__poll-row">
          <input
            v-model="pollOptionInputs[index]"
            class="v2-publish__poll-input"
            :placeholder="`选项 ${index + 1}`"
            maxlength="64"
          />
          <text
            v-if="pollOptionInputs.length > MIN_POLL_OPTIONS"
            class="v2-publish__poll-remove feige-press"
            @tap="removePollOption(index)"
          >移除</text>
        </view>
        <text
          v-if="pollOptionInputs.length < MAX_POLL_OPTIONS"
          class="v2-publish__poll-add feige-press"
          @tap="addPollOption"
        >＋ 添加选项（{{ pollOptionInputs.length }}/{{ MAX_POLL_OPTIONS }}）</text>
      </view>

      <!-- 定时发布抽屉（Threads 式）：到点前内容保持不可见，审核通过后由平台调度扫描自动发布 -->
      <FeigeBottomSheet :visible="scheduleOpen" raised title="定时发布" @close="scheduleOpen = false">
        <text class="v2-publish__schedule-note">到点前内容保持不可见；审核通过后到点自动发布</text>
        <view class="v2-publish__schedule-pickers">
          <picker mode="date" :value="scheduleDate" :start="todayIso" @change="onScheduleDate">
            <view class="v2-publish__schedule-field"><text>{{ scheduleDate || '选择日期' }}</text></view>
          </picker>
          <picker mode="time" :value="scheduleTime" @change="onScheduleTime">
            <view class="v2-publish__schedule-field"><text>{{ scheduleTime || '选择时间' }}</text></view>
          </picker>
        </view>
        <view class="v2-publish__schedule-quick">
          <text class="v2-publish__schedule-chip" @tap="quickSchedule(20, 0)">今晚 20:00</text>
          <text class="v2-publish__schedule-chip" @tap="quickScheduleTomorrow(8, 0)">明早 08:00</text>
          <text v-if="scheduledAt !== null" class="v2-publish__schedule-chip v2-publish__schedule-chip--clear" @tap="clearSchedule">清除</text>
        </view>
        <button class="v2-publish__schedule-save" :disabled="scheduledAt === null" @tap="scheduleOpen = false">
          {{ scheduledAt === null ? '先选择时间' : '确定' }}
        </button>
      </FeigeBottomSheet>

      <text v-if="draftRestored" class="v2-publish__hint">已恢复上次未发布的草稿（已上传的图片已一并保留）</text>
      <text v-if="validationText" class="v2-publish__error">{{ validationText }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：发帖。
 * 草稿策略：表单每次变更即落 Taro storage（key 固定），发布成功才清除；
 * 发布失败（含组件重建/切后台被杀）重新进入时恢复草稿，正文不丢。
 * "图片"类型：契约 ContentCreateRequest.mediaIds（maxItems 9，purpose 固定 CONTENT_IMAGE）
 * 承接媒体——选图后逐张走 /media 三步直传（uploadMediaFile），成功收集 mediaId，
 * 提交时放进 createContent 请求体；上传失败/仍在上传的图片不允许混进发布结果，
 * 必须重试或移除，避免"以为图发了其实没发"。图片附件里**已上传成功的那批**随草稿落
 * mediaId（服务端事实，跨进程存活），提交失败重进即还原、不必重传（论坛 P2-6）；
 * 只有本地临时路径、还没传完的那批仍从空列表开始（小程序临时路径不保证跨进程存活）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import Taro, { getCurrentPages } from '@tarojs/taro'
import { createContent, getMediaDownloadUrl, listFollows, topicsPager, type TopicSummary } from '../../services/api/content'
import { generateIdempotencyKey } from '../../services/api/client'
import type { Content } from '../../services/api/content'
import { uploadMediaFile } from '../../services/api/media'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, type PagePhase } from '../shared/page-utils'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import { me } from '../../services/api/identity'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const nickname = ref('')
const authorInitial = computed(() => (nickname.value || '同').slice(0, 1).toUpperCase())

// ---------- 话题选择（话题系统 v1）：契约 ContentCreateRequest.topicIds maxItems=10 ----------
const MAX_TOPIC_COUNT = 10
const topicOptions = ref<TopicSummary[]>([])
const selectedTopicIds = ref<string[]>([])

function toggleTopic(id: string): void {
  const current = selectedTopicIds.value
  if (current.includes(id)) {
    selectedTopicIds.value = current.filter((existing) => existing !== id)
    return
  }
  if (current.length >= MAX_TOPIC_COUNT) {
    void Taro.showToast({ title: `最多选择 ${MAX_TOPIC_COUNT} 个话题`, icon: 'none' })
    return
  }
  selectedTopicIds.value = [...current, id]
}

async function loadTopicOptions(): Promise<void> {
  try {
    const first = await topicsPager({ limit: 20 }).next()
    topicOptions.value = first?.items ?? []
  } catch {
    // 话题未配置/接口异常：选择行不渲染，发布流程不受影响
  }
}

// ---------- # 内联话题联想（Threads 对齐）：正文出现“#前缀”时出联想，选中改写文本并挂 topicIds ----------
const TOPIC_SUGGEST_LIMIT = 6
const topicSuggest = computed(() => {
  const query = topicQueryOf(form.value.body)
  if (query === null) return []
  const lower = query.toLowerCase()
  return topicOptions.value
    .filter((topic) => topic.name.toLowerCase().includes(lower))
    .filter((topic) => !selectedTopicIds.value.includes(topic.id))
    .slice(0, TOPIC_SUGGEST_LIMIT)
})

/** 取正文最后一个“#”到结尾的前缀（不含空白）；无“#”、已断词或超长返回 null。 */
function topicQueryOf(body: string): string | null {
  const hashAt = body.lastIndexOf('#')
  if (hashAt < 0) return null
  const query = body.slice(hashAt + 1)
  if (query.length === 0 || query.length > 20 || /\s/.test(query)) return null
  return query
}

function pickTopicSuggestion(topic: TopicSummary): void {
  const body = form.value.body
  const hashAt = body.lastIndexOf('#')
  if (hashAt < 0) return
  form.value.body = body.slice(0, hashAt + 1) + topic.name + ' '
  if (!selectedTopicIds.value.includes(topic.id) && selectedTopicIds.value.length < MAX_TOPIC_COUNT) {
    selectedTopicIds.value = [...selectedTopicIds.value, topic.id]
  }
}

// ---------- @ 提及联想（本地已关注版）：@+字符 → 已关注用户过滤（零后端） ----------
const MENTION_SUGGEST_LIMIT = 6
const mentionFollows = ref<Array<{ userId: string; handle: string }>>([])
const mentionFollowsLoaded = ref(false)
const mentionSuggest = computed(() => {
  const query = mentionQueryOf(form.value.body)
  if (query === null) return []
  const lower = query.toLowerCase()
  return mentionFollows.value
    .filter((user) => user.handle.toLowerCase().includes(lower))
    .slice(0, MENTION_SUGGEST_LIMIT)
})

/** 取正文最后一个“@”到结尾的前缀（不含空白）；无“@”、已断词或超长返回 null。
 *  刚打出“@”时 query 为空串也返回空串（Threads 口径：打 @ 即出联想列表，不必先输字母）。 */
function mentionQueryOf(body: string): string | null {
  const atAt = body.lastIndexOf('@')
  if (atAt < 0) return null
  const query = body.slice(atAt + 1)
  if (query.length > 20 || /\s/.test(query)) return null
  return query
}

async function ensureMentionFollows(): Promise<void> {
  if (mentionFollowsLoaded.value) return
  mentionFollowsLoaded.value = true
  try {
    const page = await listFollows({ relation: 'FOLLOWING', limit: 50 })
    mentionFollows.value = (page.items ?? []).map((item) => ({ userId: item.userId, handle: item.handle }))
  } catch {
    mentionFollowsLoaded.value = false // 失败允许下次触发重试
  }
}

function pickMentionSuggestion(user: { userId: string; handle: string }): void {
  const body = form.value.body
  const atAt = body.lastIndexOf('@')
  if (atAt < 0) return
  form.value.body = body.slice(0, atAt + 1) + user.handle + ' '
}

// 串文续写（串文 v1）：路由参数携带串根；仅本次会话有效，不落草稿
const threadRootId = ref('')

// ---------- 写一段（串文，Threads 实测口径：一帖多段按序成链） ----------
// 仅 POST 支持（服务端闸：只有 POST 可入串）。首段为主帖，后续段依次 threadRootId 归一根。
const MAX_THREAD_SEGMENTS = 10
const threadSegments = ref<string[]>([])
/** 仅 POST 类型提供"写一段"：与 selectKind 里 threadRootId 的清退口径一致。 */
const canAddThreadSegment = computed(() => form.value.kind === 'POST')

function addThreadSegment(): void {
  if (threadSegments.value.length >= MAX_THREAD_SEGMENTS - 1) {
    void Taro.showToast({ title: `一条串最多 ${MAX_THREAD_SEGMENTS} 段`, icon: 'none' })
    return
  }
  threadSegments.value = [...threadSegments.value, '']
}

function removeThreadSegment(index: number): void {
  threadSegments.value = threadSegments.value.filter((_, at) => at !== index)
}

onMounted(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  threadRootId.value = String(params?.threadRootId ?? '')
  restoreDraft()
  // 五态映射：草稿为空 → empty（待填写）；有草稿 → loading（就绪待发布）
  state.value = form.value.body.trim().length > 0 ? 'loading' : 'empty'
  void loadTopicOptions()
  void (async () => {
    try {
      nickname.value = (await me()).nickname
    } catch {
      nickname.value = ''
    }
  })()
})

type ContentKind = components['schemas']['ContentKind']
type ContentCreateInput = components['schemas']['ContentCreateRequest']

const DRAFT_KEY = 'v2_publish_draft_v2'
/**
 * 附件草稿（论坛 P2-6）：只落"已上传成功"的那部分——`mediaId` 是**服务端事实**，
 * 跨进程存活；而本地 `filePath`（小程序临时路径）不保证存活，所以不落。此前附件整块
 * 不进草稿，直传已经成功的图在提交失败后全部白费，用户重进只能重选重传，服务端则留下
 * 一批再也没人引用的孤儿媒体。落 mediaId 后：重进即还原这批图，提交失败不必重传。
 */
const DRAFT_MEDIA_KEY = 'v2_publish_draft_media_v2'
/** 待提交的幂等键与其载荷快照：失败重试同载荷复用同键（论坛 P1-21），载荷变化即换键。 */
let pendingIdempotencyKey = ''
let pendingPayloadSnapshot = ''

/** 契约上限：ContentCreateRequest.mediaIds maxItems=9。 */
const MAX_MEDIA_COUNT = 9
/* H5 端全局底栏（61PX）避让标记：weapp 无全局底栏不启用 */
const h5Runtime = process.env.TARO_ENV === 'h5'

/** 单张待发布图片的本地状态：上传中 / 已上传（有真实 mediaId）/ 失败（可重试或移除）。 */
type PublishMediaItem = {
  key: string
  filePath: string
  status: 'uploading' | 'done' | 'failed'
  mediaId?: string
  /** 草稿还原项的缩略图：`filePath` 只在本次会话内有效，还原后按 mediaId 现取短时效下载地址。 */
  remoteUrl?: string
  errorText?: string
}

const KIND_OPTIONS: { value: ContentKind; label: string }[] = [
  { value: 'POST', label: '帖子' },
  { value: 'QUESTION', label: '提问' },
  { value: 'PHOTO', label: '图片' },
  // 投票（2026-10-06 投票机制重建）：2~4 个固化选项，发布后不可变；选项口径同契约 pollOptions
  { value: 'POLL', label: '投票' },
  // 论坛 P1-17 拍板落地：QUESTION/PHOTO 已在 ContentType 扩列（同 POST 的审核/媒体口径）。
]

/** 投票选项契约口径：minItems 2 / maxItems 4 / 单项 ≤64 码点（服务端同口径二次校验）。 */
const MIN_POLL_OPTIONS = 2
const MAX_POLL_OPTIONS = 4
const pollOptionInputs = ref<string[]>(['', ''])

function addPollOption(): void {
  if (pollOptionInputs.value.length >= MAX_POLL_OPTIONS) return
  pollOptionInputs.value = [...pollOptionInputs.value, '']
}

function removePollOption(index: number): void {
  if (pollOptionInputs.value.length <= MIN_POLL_OPTIONS) return
  pollOptionInputs.value = pollOptionInputs.value.filter((_, at) => at !== index)
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const validationText = ref('')
const draftRestored = ref(false)
const published = ref<Content | null>(null)
const form = ref<{ kind: ContentKind; title: string; body: string; anonymous: boolean;
  visibility: ContentVisibility }>({
  kind: 'POST',
  title: '',
  body: '',
  anonymous: false,
  // 可见范围默认"仅本校"（服务端同口径缺省）；"仅认证用户可见"由服务端校验作者认证状态。
  visibility: 'SCHOOL_ONLY',
})

/** 帖级可见范围（契约 Visibility）：VERIFIED_ONLY 需作者已认证，服务端有终审。 */
type ContentVisibility = 'PUBLIC' | 'SCHOOL_ONLY' | 'VERIFIED_ONLY'
const VISIBILITY_OPTIONS: Array<{ value: ContentVisibility; label: string; hint: string }> = [
  { value: 'PUBLIC', label: '所有人可见', hint: '公开内容，跨校访客也可能看到' },
  { value: 'SCHOOL_ONLY', label: '仅本校可见', hint: '只有本校同学能看到这条帖子' },
  { value: 'VERIFIED_ONLY', label: '仅认证用户可见', hint: '发布后仅通过学生认证的同学可见（你需已完成认证）' },
]
const mediaItems = ref<PublishMediaItem[]>([])
let mediaKeySeq = 0

const currentVisibilityHint = computed(() =>
  VISIBILITY_OPTIONS.find((option) => option.value === form.value.visibility)?.hint ?? '')

// @ 联想触发（本地已关注版）：正文出现“@前缀”时按需拉取已关注列表
watch(() => form.value.body, (body) => {
  if (mentionQueryOf(body) !== null) void ensureMentionFollows()
})

function canAttachMediaForKind(kind: ContentKind): boolean {
  return kind === 'POST' || kind === 'QUESTION' || kind === 'PHOTO'
}

const canAttachMedia = computed(() => canAttachMediaForKind(form.value.kind))
const mediaUploading = computed(() => mediaItems.value.some((item) => item.status === 'uploading'))

// ---------- 字数进度环（Threads composer 口径，2026-10-07 实测）----------
// 契约 ContentCreateRequest.body maxLength=20000，本页产品上限 5000；环消耗 = 已用/上限，
// 用量 >80% 转金色、>95% 转红色（Threads 近上限口径），余量 ≤500 时环内显示数字。
const BODY_MAX_LENGTH = 5000
const RING_WARN_RATIO = 0.8
const RING_DANGER_RATIO = 0.95
const RING_NUM_THRESHOLD = 500
const bodyLength = computed(() => form.value.body.length)
const bodyRemaining = computed(() => Math.max(0, BODY_MAX_LENGTH - bodyLength.value))
const ringToneClass = computed(() => {
  const used = bodyLength.value / BODY_MAX_LENGTH
  if (used > RING_DANGER_RATIO) return 'v2-publish__ring--danger'
  if (used > RING_WARN_RATIO) return 'v2-publish__ring--warn'
  return ''
})
const ringBackground = computed(() => {
  const remainingPercent = (bodyRemaining.value / BODY_MAX_LENGTH) * 100
  const tone = ringToneClass.value === 'v2-publish__ring--danger'
    ? 'var(--feige-danger)'
    : ringToneClass.value === 'v2-publish__ring--warn'
      ? 'var(--feige-gold)'
      : 'var(--feige-text-tertiary)'
  return `conic-gradient(${tone} ${remainingPercent.toFixed(2)}%, var(--feige-surface-muted) 0)`
})

watch(form, () => {
  if (state.value === 'success') return
  Taro.setStorageSync(DRAFT_KEY, JSON.stringify(form.value))
}, { deep: true })

/**
 * 附件草稿随 mediaItems 落盘：只留 {@code status==='done' && mediaId} 的项。
 * 上传中/失败的项没有服务端事实可留（只有一个本次会话有效的临时路径），落盘也没法还原。
 */
watch(mediaItems, (items) => {
  if (state.value === 'success') return
  const uploaded = items
    .filter((item) => item.status === 'done' && item.mediaId)
    .map((item) => ({ key: item.key, mediaId: item.mediaId as string }))
  try {
    if (uploaded.length === 0) Taro.removeStorageSync(DRAFT_MEDIA_KEY)
    else Taro.setStorageSync(DRAFT_MEDIA_KEY, JSON.stringify(uploaded))
  } catch {
    // 落盘失败不阻塞发布：附件草稿是尽力而为，正文草稿不受影响
  }
}, { deep: true })

/** 还原"已上传成功"的附件为 done 态（filePath 留空，缩略图另取），损坏时按空列表处理。 */
function restoreDraftMedia(): PublishMediaItem[] {
  try {
    const raw = Taro.getStorageSync(DRAFT_MEDIA_KEY)
    if (typeof raw !== 'string' || raw.length === 0) return []
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    const restored: PublishMediaItem[] = []
    for (const entry of parsed) {
      if (entry === null || typeof entry !== 'object') continue
      const candidate = entry as { key?: unknown; mediaId?: unknown }
      if (typeof candidate.key !== 'string' || typeof candidate.mediaId !== 'string') continue
      if (!candidate.mediaId) continue
      restored.push({ key: candidate.key, filePath: '', status: 'done', mediaId: candidate.mediaId })
      if (restored.length >= MAX_MEDIA_COUNT) break
    }
    return restored
  } catch {
    Taro.removeStorageSync(DRAFT_MEDIA_KEY)
    return []
  }
}

/** 还原项的缩略图（尽力而为）：取不到（如仍在审核）保留"已上传"占位，绝不因此阻断发布。 */
async function resolveDraftMediaThumbs(): Promise<void> {
  for (const item of [...mediaItems.value]) {
    if (!item.mediaId || item.filePath || item.remoteUrl) continue
    try {
      const download = await getMediaDownloadUrl(item.mediaId)
      updateItem(item.key, { remoteUrl: download.url })
    } catch {
      // 取不到预览地址：格子显示"已上传"，发布时服务端仍会做终审
    }
  }
}

function selectKind(kind: ContentKind): void {
  if (form.value.kind === kind) return
  form.value.kind = kind
  // 媒体仅随支持媒体的类型提交：切换到不支持媒体的类型时放弃未发布附件，避免静默带入
  if (!canAttachMediaForKind(kind)) mediaItems.value = []
  // 串文续写仅对 POST 成立（服务端闸：只有 POST 可入串）：切走即退出续写模式，
  // 否则载荷里的 threadRootId 会换来一句迷惑的 400
  if (kind !== 'POST') threadRootId.value = ''
}

function restoreDraft(): void {
  try {
    const raw = Taro.getStorageSync(DRAFT_KEY)
    if (typeof raw === 'string' && raw.length > 0) {
      const parsed: unknown = JSON.parse(raw)
      if (
        parsed !== null && typeof parsed === 'object'
        && 'kind' in parsed && 'title' in parsed && 'body' in parsed && 'anonymous' in parsed
      ) {
        const draft = parsed as { kind: ContentKind; title: string; body: string; anonymous: boolean;
          visibility?: ContentVisibility }
        // 旧草稿无 visibility 字段（上线前的草稿落盘）：恢复时补服务端同口径缺省
        form.value = { ...draft, visibility: draft.visibility ?? 'SCHOOL_ONLY' }
        draftRestored.value = form.value.body.trim().length > 0
      }
    }
  } catch {
    // 草稿损坏时按空草稿处理，绝不阻塞发帖
    Taro.removeStorageSync(DRAFT_KEY)
  }
  // 附件：已上传成功的那批（有 mediaId）还原为 done 态，缩略图按 mediaId 现取；
  // 只有本地 path、还没传完的那批无法跨进程还原，仍从空列表开始（论坛 P2-6）。
  mediaItems.value = restoreDraftMedia()
  if (mediaItems.value.length > 0) void resolveDraftMediaThumbs()
  // 附件也算草稿内容：正文为空但图还在时同样要提示，否则用户以为什么都没恢复
  draftRestored.value = draftRestored.value || mediaItems.value.length > 0
}

// ---------- 图片上传（CONTENT_IMAGE → mediaIds） ----------

function choosePublishImages(): void {
  if (mediaUploading.value) return
  const remaining = MAX_MEDIA_COUNT - mediaItems.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      void uploadImages(result.tempFiles.map((file) => file.tempFilePath))
    },
    fail: () => {
      // 用户取消选图：不是失败，不打断表单
    },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  for (const filePath of filePaths) {
    if (mediaItems.value.length >= MAX_MEDIA_COUNT) return
    const key = `m-${Date.now()}-${mediaKeySeq += 1}`
    mediaItems.value = [...mediaItems.value, { key, filePath, status: 'uploading' }]
    await uploadOne(key, filePath)
  }
}

async function uploadOne(key: string, filePath: string): Promise<void> {
  updateItem(key, { status: 'uploading', errorText: undefined })
  try {
    const media = await uploadMediaFile({ filePath, purpose: 'CONTENT_IMAGE' })
    updateItem(key, { status: 'done', mediaId: media.id, errorText: undefined })
  } catch (cause) {
    updateItem(key, { status: 'failed', errorText: errorTextOf(cause, '图片上传失败，请重试') })
  }
}

function updateItem(key: string, patch: Partial<PublishMediaItem>): void {
  mediaItems.value = mediaItems.value.map((item) => (item.key === key ? { ...item, ...patch } : item))
}

function retryMediaItem(key: string): void {
  const item = mediaItems.value.find((entry) => entry.key === key)
  if (!item || item.status === 'uploading') return
  void uploadOne(item.key, item.filePath)
}

function removeMediaItem(key: string): void {
  mediaItems.value = mediaItems.value.filter((item) => item.key !== key)
}

// ---------- 发布 ----------

function validate(): string {
  if (!form.value.body.trim()) return '正文不能为空'
  if (canAttachMedia.value) {
    if (mediaUploading.value) return '图片上传中，请稍候再发布'
    if (mediaItems.value.some((item) => item.status === 'failed')) return '有图片未上传成功，请重试或移除后再发布'
  }
  // 投票选项本地先按契约口径校验（2~4 项非空互异），与 handlePublish 构造载荷同口径（论坛审查
  // 2026-10-12 P2-5）：这段校验原先放在 state='submitting' 之后、失败即置 state='error'，而 error
  // 分支只渲染 errorText（此处为空串）→ 用户落进无原因、无返回编辑入口的空白错误页。改到校验链里，
  // 与"正文不能为空"同路径：validationText 就地显示，编辑器保持可见。
  if (form.value.kind === 'POLL') {
    const options = pollOptionInputs.value.map((option) => option.trim()).filter(Boolean)
    if (options.length < MIN_POLL_OPTIONS || options.length > MAX_POLL_OPTIONS) {
      return `投票需要 ${MIN_POLL_OPTIONS}~${MAX_POLL_OPTIONS} 个选项`
    }
    if (new Set(options).size !== options.length) return '投票选项不能重复'
  }
  return ''
}

// ---------- 定时发布（过审持有模型：契约 scheduledAt，到点由平台调度自动发布） ----------
const scheduleOpen = ref(false)
const scheduledAt = ref<Date | null>(null)
const scheduleDate = ref('')
const scheduleTime = ref('')
const emojiOpen = ref(false)

const todayIso = computed(() => {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
})

const scheduledAtText = computed(() => (scheduledAt.value
  ? `${scheduledAt.value.getMonth() + 1}/${scheduledAt.value.getDate()} ${String(scheduledAt.value.getHours()).padStart(2, '0')}:${String(scheduledAt.value.getMinutes()).padStart(2, '0')}`
  : ''))

function onScheduleDate(e: { detail: { value: string } }): void {
  scheduleDate.value = e.detail.value
  syncScheduledAt()
}

function onScheduleTime(e: { detail: { value: string } }): void {
  scheduleTime.value = e.detail.value
  syncScheduledAt()
}

function syncScheduledAt(): void {
  if (!scheduleDate.value || !scheduleTime.value) {
    scheduledAt.value = null
    return
  }
  const [y, m, d] = scheduleDate.value.split('-').map(Number)
  const [hh, mm] = scheduleTime.value.split(':').map(Number)
  const at = new Date(y, m - 1, d, hh, mm)
  scheduledAt.value = Number.isFinite(at.getTime()) ? at : null
}

function quickSchedule(hour: number, minute: number): void {
  const now = new Date()
  const at = new Date(now.getFullYear(), now.getMonth(), now.getDate(), hour, minute)
  if (at.getTime() <= now.getTime()) at.setDate(at.getDate() + 1)
  applySchedule(at)
}

function quickScheduleTomorrow(hour: number, minute: number): void {
  const now = new Date()
  const at = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1, hour, minute)
  applySchedule(at)
}

function applySchedule(at: Date): void {
  scheduleDate.value = `${at.getFullYear()}-${String(at.getMonth() + 1).padStart(2, '0')}-${String(at.getDate()).padStart(2, '0')}`
  scheduleTime.value = `${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')}`
  scheduledAt.value = at
}

function clearSchedule(): void {
  scheduledAt.value = null
  scheduleDate.value = ''
  scheduleTime.value = ''
}

async function handlePublish(): Promise<void> {
  const problem = validate()
  if (problem) {
    validationText.value = problem
    return
  }
  // 定时发布（过审持有模型）：到点前内容保持不可见，审核通过后由平台调度扫描自动发布。
  // 客户端只做本地时钟的粗校验（服务端以服务端时钟为准裁决未来/最远 30 天）。
  if (scheduledAt.value && scheduledAt.value.getTime() <= Date.now()) {
    validationText.value = '定时时刻已过去，请重新选择'
    return
  }
  if (state.value === 'submitting') return
  validationText.value = ''
  state.value = 'submitting'
  try {
    const payload: ContentCreateInput = {
      kind: form.value.kind,
      body: form.value.body,
      anonymous: form.value.anonymous,
      visibility: form.value.visibility,
    }
    if (form.value.title.trim().length > 0) payload.title = form.value.title.trim()
    const mediaIds = mediaItems.value
      .filter((item) => item.status === 'done' && item.mediaId)
      .map((item) => item.mediaId as string)
    if (canAttachMedia.value && mediaIds.length > 0) payload.mediaIds = mediaIds
    if (selectedTopicIds.value.length > 0) payload.topicIds = [...selectedTopicIds.value]
    if (scheduledAt.value) payload.scheduledAt = scheduledAt.value.toISOString()
    // 串文续写（串文 v1）：路由参数携带的串根进载荷（服务端校验同作者/POST/已发布并归一根）
    if (threadRootId.value) payload.threadRootId = threadRootId.value
    // 投票选项（POLL 专属）：口径已在 validate() 校验通过，这里只按契约口径构造载荷
    // （2~4 项、去空白）；服务端 ContentRecord 同口径兜底。
    if (form.value.kind === 'POLL') {
      payload.pollOptions = pollOptionInputs.value.map((option) => option.trim()).filter(Boolean)
    }

    // 幂等键跨重试复用（论坛 P1-21）：弱网下请求超时但服务端已落库时，"重试发布"若换新键
    // 会被当成新命令，产生重复帖子。口径：同一份载荷重试必须带同一个键（服务端按首次结果
    // 幂等重放）；用户改动了载荷再提交 = 新命令，换新键。
    const snapshot = JSON.stringify(payload)
    if (!pendingIdempotencyKey || snapshot !== pendingPayloadSnapshot) {
      pendingIdempotencyKey = generateIdempotencyKey()
      pendingPayloadSnapshot = snapshot
    }

    published.value = await createContent(payload, { skipRetry: true, idempotencyKey: pendingIdempotencyKey })
    // 发布成功才算草稿使命完成；失败一律保留
    pendingIdempotencyKey = ''
    pendingPayloadSnapshot = ''
    Taro.removeStorageSync(DRAFT_KEY)
    Taro.removeStorageSync(DRAFT_MEDIA_KEY)
    // 串文续段（Threads 口径）：主帖已发布，逐段以主帖为串根追加；某段失败即止并如实告警
    // （不静默丢弃：已发成的段仍有效，未发的段内容保留在输入框由用户自行处理）
    if (form.value.kind === 'POST' && threadSegments.value.some((seg) => seg.trim())) {
      const rootId = threadRootId.value || published.value?.id || ''
      const remaining = threadSegments.value.filter((seg) => seg.trim())
      if (rootId) {
        let sentAny = false
        for (let index = 0; index < remaining.length; index += 1) {
          const segmentPayload: ContentCreateInput = {
            kind: 'POST',
            body: remaining[index],
            anonymous: form.value.anonymous,
            visibility: form.value.visibility,
            threadRootId: rootId,
          }
          try {
            await createContent(segmentPayload, { skipRetry: true, idempotencyKey: generateIdempotencyKey() })
            sentAny = true
          } catch (cause) {
            threadSegments.value = remaining.slice(index)
            draftRestored.value = false
            Taro.showToast({ title: errorTextOf(cause, '续段发布失败，已保留未发出的段'), icon: 'none', duration: 3000 })
            break
          }
        }
        if (sentAny) threadSegments.value = []
      } else {
        // 无串根（首段末返回 id 的极端情况）：如实告知续段未发，不伪装成功
        Taro.showToast({ title: '续段未发布：缺少串根标识', icon: 'none', duration: 3000 })
      }
    }
    if (scheduledAt.value) {
      // 定时语义如实呈现：审核通过但未到点前内容不可见，到点由平台调度自动发布
      void Taro.showToast({ title: `已定时 ${scheduledAtText.value}，过审后到点自动发布`, icon: 'none', duration: 3000 })
    }
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '发布失败，草稿已保留')
    state.value = 'error'
  }
}

function retryPublish(): void {
  void handlePublish()
}

function resetForAnother(): void {
  form.value = { kind: 'POST', title: '', body: '', anonymous: false, visibility: 'SCHOOL_ONLY' }
  mediaItems.value = []
  threadSegments.value = []
  Taro.removeStorageSync(DRAFT_MEDIA_KEY)
  draftRestored.value = false
  published.value = null
  pendingIdempotencyKey = ''
  pendingPayloadSnapshot = ''
  state.value = 'empty'
}

/** 离开编辑器（Threads"发完即走"口径）：有页面栈（weapp navigateTo 进入）则返回；
 *  H5 底栏原地换页进入时栈里只有本页，切回 feed。 */
function leaveComposer(): void {
  if (getCurrentPages().length > 1) {
    void Taro.navigateBack({ delta: 1 }).catch(() => undefined)
    return
  }
  void Taro.switchTab({ url: '/v2/pages/feed/index' })
}

function cancelCompose(): void {
  resetForAnother()
  leaveComposer()
}

/** 发布成功页"完成"：直接回信息流（草稿已在成功时清除，无需重置表单）。 */
function finishToFeed(): void {
  leaveComposer()
}

/** 作者行"话题"入口（Threads"添加话题"同位）：滚到话题选择区，无话题数据时不渲染入口。 */
function scrollToTopics(): void {
  if (topicOptions.value.length === 0) return
  const result = Taro.pageScrollTo?.({ selector: '.v2-publish__topics', duration: 240 })
  result?.catch?.(() => undefined)
}

defineExpose({
  state,
  errorText,
  validationText,
  draftRestored,
  form,
  published,
  mediaItems,
  mediaUploading,
  MAX_MEDIA_COUNT,
  emojiOpen,
  scheduleOpen,
  threadSegments,
  canAddThreadSegment,
  addThreadSegment,
  removeThreadSegment,
  choosePublishImages,
  retryMediaItem,
  removeMediaItem,
  handlePublish,
  restoreDraft,
  selectKind,
  finishToFeed,
  DRAFT_KEY,
})
</script>

<style lang="scss">
.v2-publish {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  /* 底部留白 ≥ 固定创作栏实际高度（工具行 + 可见范围选择行 + 刘海安全区），
     滚动到底时最后的内容行不被底栏遮挡 */
  padding-bottom: calc(320rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__ok-glyph { width: 52rpx; height: 52rpx; }
  &__done { margin: 8rpx auto 0; width: 260rpx; }
  &__retry { margin: 6rpx auto 0; }
  /* composer 入场（Threads 弹层口径）：内容上滑淡现，底部创作栏从屏幕外升入 */
  &__panel {
    display: flex; flex-direction: column; gap: 24rpx;
    animation: feige-composer-in 0.26s cubic-bezier(0.22, 1, 0.36, 1);
  }
  /* ── Threads 顶栏三段式（2026-10-07 实测）：取消(17px 常规) | 标题(16px/700) | 占位 ── */
  &__topbar { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; margin-bottom: 20rpx; }
  &__cancel { flex-shrink: 0; font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }
  &__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  /* 顶部右侧占位（发布键已按 Threads 口径移至底部栏）：与取消键等宽保持标题居中 */
  &__topbar-spacer { flex-shrink: 0; width: 68rpx; height: 1rpx; }
  /* 类型胶囊行：校园场景必要差异，标题下独立一行 */
  &__kinds-row { display: flex; justify-content: center; margin-bottom: 4rpx; }
  /* 发布键（Threads composer 口径）：可用态 CTA 蓝；禁用态灰底灰字（浅 #EFEFEF/#999、深 #262626/#666），
     可读但明显弱于可用态 */
  &__post-btn {
    width: auto; flex-shrink: 0;
    margin: 0; padding: 0 44rpx; height: 68rpx; line-height: 68rpx;
    background: var(--feige-cta); color: #ffffff;
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 700;
    white-space: nowrap;
    transition: transform 120ms ease;
    &:active { transform: scale(0.97); }
    &::after { border: 0; }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-tertiary); transform: none; }
  }
  /* 字数进度环（Threads composer 口径）：conic-gradient 随余量消耗，近上限换色并显示数字 */
  &__ring {
    position: relative;
    flex-shrink: 0;
    width: 52rpx; height: 52rpx; border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
  }
  &__ring-mask {
    position: absolute; inset: 5rpx; border-radius: 50%;
    background: var(--feige-bg);
  }
  &__ring-num {
    position: relative;
    font-size: calc(18rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    font-variant-numeric: tabular-nums;
  }
  &__ring--warn .v2-publish__ring-num { color: var(--feige-gold); }
  &__ring--danger .v2-publish__ring-num { color: var(--feige-danger); font-weight: 700; }
  &__who { display: flex; align-items: center; gap: 16rpx; margin-bottom: 8rpx; }
  &__who-name { flex: 1; min-width: 0; font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  /* 作者行"话题"入口（Threads"添加话题"同位）：主文字色文字钮，无底色胶囊 */
  &__who-topic { flex-shrink: 0; font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 400; padding: 4rpx 8rpx; }
  &__textarea {
    width: 100%; min-height: 420rpx; padding: 8rpx 0;
    background: transparent; border: 0;
    font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55; box-sizing: border-box;
    /* H5：Taro 会把 textarea 标签选择器改写为外层 taro-textarea-core，
       内层真正的 <textarea class="taro-textarea"> 需要用类选择器穿透（UA 白底根因） */
    .taro-textarea {
      background: transparent; border: 0; outline: none; resize: none;
      width: 100%; min-height: inherit;
      font: inherit; color: var(--feige-text); line-height: inherit;
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  /* ── # 内联话题联想（Threads 对齐） ── */
  &__topic-suggest {
    margin-top: 8rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-md);
    overflow: hidden;
  }
  &__topic-suggest-row {
    display: flex; align-items: center; gap: 14rpx;
    padding: 18rpx 20rpx;
    &:active { background: var(--feige-surface); }
  }
  &__topic-suggest-icon { width: 32rpx; height: 32rpx; }
  &__topic-suggest-name { flex: 1; font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__topic-suggest-count { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  /* 标题（选填，仅非 POST 类型）：Threads 无框输入口径——透明底、无边框，与正文同排版 */
  &__input {
    width: 100%; padding: 8rpx 0;
    background: transparent; border: 0;
    font-size: calc(30rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
    font-weight: 600;
    /* H5：穿透原生 input 的 UA 样式（同 textarea） */
    input {
      flex: 1; min-width: 0; height: 100%; background: transparent; border: 0; outline: none; padding: 0;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); font-weight: 400; }
    }
  }
  /* ── Threads 式底部固定创作栏：工具行常驻左下、字数环 + 发布键常驻右下；
        emoji 面板停靠在工具行上方并通栏（IG 键盘同位）；入场从屏幕外升入 ── */
  &__bottombar {
    position: fixed;
    left: 0; right: 0; bottom: 0;
    z-index: 20;
    display: flex; flex-direction: column; gap: 8rpx;
    background: var(--feige-bg);
    border-top: 1rpx solid var(--feige-border);
    padding: 12rpx 28rpx calc(12rpx + env(safe-area-inset-bottom));
    animation: feige-composer-bar-in 0.3s cubic-bezier(0.22, 1, 0.36, 1);
    /* H5 全局底栏（61PX）避让：整条抬到其上方；weapp 不启用 */
    &--h5nav { bottom: 61PX; }
  }
  @keyframes feige-composer-in {
    from { transform: translateY(14rpx); opacity: 0; }
    to { transform: translateY(0); opacity: 1; }
  }
  @keyframes feige-composer-bar-in {
    from { transform: translateY(100%); opacity: 0; }
    to { transform: translateY(0); opacity: 1; }
  }
  /* emoji 面板通栏：抵消 bottombar 左右 padding，与系统键盘同宽 */
  &__emoji-dock { margin: 0 -28rpx; }
  &__bottombar-row { display: flex; align-items: center; gap: 20rpx; }
  &__toolbar {
    flex: 1;
    min-width: 0;
    display: flex; align-items: center; gap: 36rpx;
  }
  &__topics {
    display: flex; flex-wrap: wrap; gap: 16rpx;
    padding: 20rpx 8rpx 0;
  }
  &__thread-banner {
    margin: 20rpx 8rpx 0;
    padding: 16rpx 24rpx;
    background: var(--feige-primary-soft);
    border-radius: var(--feige-radius-lg);
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    color: var(--feige-primary);
  }
  /* 写一段（串文）：正文下方按序追加段落；每段带序号、无框输入、可移除 */
  &__thread { margin: 4rpx 8rpx 0; display: flex; flex-direction: column; gap: 16rpx; }
  &__thread-seg {
    display: flex; align-items: flex-start; gap: 16rpx;
    padding-top: 16rpx;
    border-top: 1rpx solid var(--feige-border);
  }
  &__thread-seg-index {
    flex-shrink: 0; width: 40rpx; height: 40rpx; border-radius: 50%;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 700;
    display: flex; align-items: center; justify-content: center;
  }
  &__thread-seg-input { flex: 1; min-height: 160rpx; }
  &__thread-seg-remove {
    flex-shrink: 0; padding-top: 8rpx;
    font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  }
  &__thread-add {
    display: flex; align-items: center; gap: 12rpx;
    align-self: flex-start;
    padding: 12rpx 26rpx;
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
  }
  &__thread-add-icon { width: 30rpx; height: 30rpx; }
  &__thread-add text { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__thread-note {
    font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  }
  &__topic-chip {
    padding: 10rpx 24rpx;
    background: var(--feige-surface-muted);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  &__topic-chip--on {
    background: var(--feige-primary-soft);
    border-color: var(--feige-primary-lighter);
    color: var(--feige-primary);
    font-weight: 600;
  }
  &__visibility {
    display: flex;
    flex-wrap: wrap;
    gap: 12rpx;
    align-items: center;
    padding: 20rpx 8rpx 0;
  }
  &__visibility-chip {
    padding: 10rpx 24rpx;
    background: var(--feige-surface-muted);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  &__visibility-chip--on {
    background: var(--feige-primary-soft);
    border-color: var(--feige-primary-lighter);
    color: var(--feige-primary);
    font-weight: 600;
  }
  &__visibility-hint {
    width: 100%;
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__poll {
    display: flex; flex-direction: column; gap: 16rpx;
    padding: 20rpx 8rpx 0;
  }
  &__poll-row { display: flex; align-items: center; gap: 16rpx; }
  &__poll-input {
    flex: 1; height: 76rpx; padding: 0 24rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-lg);
    font-size: calc(27rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
  }
  &__poll-remove { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__poll-add { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__tool { display: inline-flex; align-items: center; gap: 12rpx; }
  &__tool--disabled { opacity: 0.45; }
  &__tool-icon { width: 40rpx; height: 40rpx; }
  &__tool-icon--on { filter: none; }
  &__tool-label { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; white-space: nowrap; }
  &__tool-label--on { color: var(--feige-gold); font-weight: 700; }
  &__emoji-toggle { width: 40rpx; height: 40rpx; }

  /* ── 定时发布抽屉（壳与动画走 FeigeBottomSheet，此处只留内容件） ── */
  &__schedule-note { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); margin-bottom: 18rpx; }
  &__schedule-pickers { display: flex; gap: 16rpx; margin-bottom: 18rpx; }
  &__schedule-field {
    flex: 1; height: 84rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-md);
    text { font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-variant-numeric: tabular-nums; }
  }
  &__schedule-quick { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__schedule-chip {
    padding: 12rpx 26rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
    font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-weight: 600;
  }
  &__schedule-chip--clear { color: var(--feige-danger); }
  &__schedule-save {
    align-self: flex-end;
    margin: 0; padding: 0 44rpx; height: 68rpx; line-height: 68rpx;
    background: var(--feige-cta); color: #ffffff;
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
  }

  &__kinds {
    flex: 0 0 auto;
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
  }
  &__kind {
    flex: 1; text-align: center; padding: 14rpx 22rpx; border-radius: var(--feige-radius-full);
    box-sizing: border-box; white-space: nowrap;
    font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-surface); color: var(--feige-primary); box-shadow: 0 2rpx 8rpx rgba(16, 24, 40, 0.08); }
  }
  /* ── 图片附件缩略图网格（Threads/IG composer 口径，与详情页回复弹层同一形态）── */
  &__media { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__media-item {
    position: relative;
    width: 132rpx; height: 132rpx;
    border-radius: var(--feige-radius-md);
    overflow: hidden;
    background: var(--feige-surface-muted);
  }
  &__media-thumb { width: 100%; height: 100%; display: block; }
  /* 草稿还原项的占位：本地路径已失效、缩略图未取回时的兜底，不能让格子空成裂图 */
  &__media-thumb--placeholder {
    display: flex; align-items: center; justify-content: center;
    font-size: 20rpx; color: var(--feige-text-tertiary);
    background: var(--feige-surface-muted);
  }
  &__media-mask {
    position: absolute; inset: 0;
    background: rgba(0, 0, 0, 0.45);
    display: flex; align-items: center; justify-content: center;
    text { color: #ffffff; font-size: calc(20rpx * var(--feige-font-scale, 1)); }
  }
  &__media-spinner {
    width: 40rpx; height: 40rpx;
    border-width: 4rpx;
    border-color: rgba(255, 255, 255, 0.35);
    border-top-color: #ffffff;
  }
  &__media-remove {
    position: absolute; top: 4rpx; right: 4rpx;
    width: 40rpx; height: 40rpx; border-radius: 50%;
    background: rgba(0, 0, 0, 0.55);
    display: flex; align-items: center; justify-content: center;
    text { color: #ffffff; font-size: 30rpx; line-height: 1; margin-top: -4rpx; }
  }
  &__option-btn {
    height: 80rpx; line-height: 80rpx; background: var(--feige-primary-soft); color: var(--feige-primary);
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__row {
    display: flex; align-items: center; gap: 14rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
  }
  &__checkbox {
    width: 40rpx; height: 40rpx; border-radius: 12rpx;
    border: 2rpx solid var(--feige-border-strong); background: var(--feige-surface);
    display: flex; align-items: center; justify-content: center;
    &--on { background: var(--feige-text); border-color: transparent; }
  }
  &__checkbox-check {
    width: 20rpx; height: 12rpx;
    border-left: 4rpx solid var(--feige-bg);
    border-bottom: 4rpx solid var(--feige-bg);
    transform: rotate(-45deg);
    margin-top: -4rpx;
  }
  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__primary {
    height: 92rpx; line-height: 92rpx; background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-lg); font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
}
</style>

