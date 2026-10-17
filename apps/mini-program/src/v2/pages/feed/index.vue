<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-feed feige-page">
    <!-- Threads 式极简顶栏：左侧标志字，右侧搜索；H5 底栏已有发布键，发布胶囊仅 weapp（原生 tabbar 尚无发布槽） -->
    <view class="v2-feed__topbar">
      <text class="v2-feed__logo">肥哥</text>
      <view class="v2-feed__topbar-right">
        <view class="v2-feed__icon-button feige-press" @tap="openSearch"><view class="feige-i feige-i-search-gray v2-feed__icon" /></view>
        <view v-if="feigeWeappRuntime" class="v2-feed__publish-pill feige-press" @tap="openPublish"><text>＋ 发布</text></view>
      </view>
    </view>

    <view class="v2-feed__tabs">
      <view v-for="tab in TABS" :key="tab.key" class="v2-feed__tab" :class="{ 'v2-feed__tab--active': activeTab === tab.key }" @tap="switchTab(tab.key)">
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <!-- 快捷入口：四板块卡（保留） -->
    <view class="v2-feed__quick-grid">
      <view class="v2-feed__quick-card feige-press" @tap="openErrand">
        <view class="v2-feed__quick-icon v2-feed__quick-icon--indigo"><view class="feige-i feige-i-bolt-indigo v2-feed__quick-glyph" /></view>
        <text class="v2-feed__quick-title">校园跑腿</text>
        <text class="v2-feed__quick-hint">帮你省一点时间</text>
      </view>
      <view class="v2-feed__quick-card feige-press" @tap="openSecondhand">
        <view class="v2-feed__quick-icon v2-feed__quick-icon--green"><view class="feige-i feige-i-tag-indigo v2-feed__quick-glyph" /></view>
        <text class="v2-feed__quick-title">二手好物</text>
        <text class="v2-feed__quick-hint">让闲置继续流动</text>
      </view>
      <view class="v2-feed__quick-card feige-press" @tap="openSchool">
        <view class="v2-feed__quick-icon v2-feed__quick-icon--orange"><view class="feige-i feige-i-building-indigo v2-feed__quick-glyph" /></view>
        <text class="v2-feed__quick-title">切换学校</text>
        <text class="v2-feed__quick-hint">切到你的其他校区</text>
      </view>
      <view class="v2-feed__quick-card feige-press" @tap="openTopics">
        <view class="v2-feed__quick-icon v2-feed__quick-icon--green"><view class="feige-i feige-i-trend-green v2-feed__quick-glyph" /></view>
        <text class="v2-feed__quick-title">话题广场</text>
        <text class="v2-feed__quick-hint">看看大家在聊什么</text>
      </view>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>正在加载校园动态…</text></view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-feed__empty-glyph" /></view>
      <text class="feige-empty__title">这里还很安静</text>
      <text class="feige-empty__copy">发布第一条动态，和同校同学打个招呼。</text>
      <button class="feige-button v2-feed__retry" @tap="openPublish">去发布</button>
    </view>
    <view v-else class="v2-feed__list">
      <view
        v-for="(item, index) in items"
        :key="item.id"
        class="v2-feed__post"
        :class="{ 'v2-feed__post--first': index === 0 }"
        @longpress="openCardMenu(item)"
        @tap="openDetail(item.id)"
      >
        <view class="v2-feed__post-avatar-col" @tap.stop="openAuthor(item)">
          <view class="feige-avatar feige-avatar--md">{{ (item.author?.handle || '同').slice(0, 1).toUpperCase() }}</view>
          <!-- 快速关注徽章（2026-10-13 实测 threads.com 移动 feed）：未关注作者头像右下角"+"，
               点徽章直接关注（不离开信息流）；已关注/本人/匿名脱敏不出现；关系查询失败不亮（不伪装未关注） -->
          <view
            v-if="quickFollowBadgeOf(item)"
            class="v2-feed__follow-badge feige-press"
            :class="{ 'v2-feed__follow-badge--busy': quickFollowingOf(item) }"
            @tap.stop="quickFollow(item)"
          >
            <view class="v2-feed__follow-badge-plus" />
          </view>
        </view>
        <view class="v2-feed__post-main">
          <view class="v2-feed__post-head">
            <view class="v2-feed__post-id" @tap.stop="openAuthor(item)">
              <text class="v2-feed__author">{{ item.author?.handle || '校园同学' }}</text>
              <view v-if="item.author?.verification === 'VERIFIED'" class="feige-i feige-i-verified-blue v2-feed__verified" />
              <text class="v2-feed__post-time">· {{ relativeTimeOf(item.createdAt) }}</text>
            </view>
            <view class="v2-feed__post-more" @tap.stop="openCardMenu(item)"><view class="feige-i feige-i-more-gray v2-feed__post-more-icon" /></view>
          </view>
          <text v-if="item.title" class="v2-feed__post-title">{{ item.title }}</text>
          <text class="v2-feed__post-body">{{ bodyOf(item) }}</text>
          <!-- 媒体（2026-10-09 实测 threads.com）：单图全宽卡；多图为横向轮播（每张 ~56% 宽 3:4 圆角、
               下一张露边、首图带 1/N 计数胶囊）。媒体区双击点赞：单击 280ms 后打开全屏查看器，双击表态 + 心形爆裂 -->
          <view v-if="coverUrlsOf(item).length === 1" class="v2-feed__post-cover-wrap">
            <image class="v2-feed__post-cover" :src="coverUrlsOf(item)[0]" mode="aspectFill" lazy-load @tap.stop="onMediaTap(item, 0)" @error="onMediaError(item, 0)" />
            <view v-if="burstIds.has(item.id)" class="v2-feed__burst"><view class="feige-i feige-i-heart-red v2-feed__burst-heart" /></view>
          </view>
          <view v-else-if="coverUrlsOf(item).length > 1" class="v2-feed__carousel">
            <scroll-view class="v2-feed__carousel-scroll" scroll-x :show-scrollbar="false">
              <view
                v-for="(url, i) in coverUrlsOf(item)"
                :key="i"
                class="v2-feed__carousel-cell"
                @tap.stop="onMediaTap(item, i)"
              >
                <image class="v2-feed__carousel-img" :src="url" mode="aspectFill" lazy-load @error="onMediaError(item, i)" />
                <view v-if="i === 0" class="v2-feed__carousel-counter">
                  <text>1/{{ coverUrlsOf(item).length }}</text>
                </view>
              </view>
            </scroll-view>
            <view v-if="burstIds.has(item.id)" class="v2-feed__burst"><view class="feige-i feige-i-heart-red v2-feed__burst-heart" /></view>
          </view>
          <!-- 话题 chips（话题系统 v1）：列表出口回带解析后的话题名；tap 进话题流 -->
          <view v-if="(item.topics?.length ?? 0) > 0" class="v2-feed__post-topics" @tap.stop>
            <text
              v-for="topic in item.topics"
              :key="topic.id"
              class="v2-feed__post-topic feige-press"
              @tap="openTopic(topic.id, topic.name)"
            ># {{ topic.name }}</text>
          </view>
          <!-- 操作行：Threads 式图标 + 数字，点赞带弹跳动画 -->
          <view class="v2-feed__post-actions">
            <view class="v2-feed__act feige-press" @tap.stop="toggleLike(item)" @longpress.stop="openReactionPanel(item)">
              <view class="feige-i v2-feed__act-icon" :class="[likedOf(item) ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-feed__act-icon--pop': likedOf(item) }]" />
              <text v-if="(item.stats?.reactionCount ?? 0) > 0" class="v2-feed__act-count" :class="{ 'v2-feed__act-count--liked': likedOf(item) }">{{ formatCount(item.stats?.reactionCount) }}</text>
            </view>
            <view class="v2-feed__act feige-press" @tap.stop="openDetail(item.id)">
              <view class="feige-i feige-i-comment-gray v2-feed__act-icon" />
              <text v-if="(item.stats?.commentCount ?? 0) > 0" class="v2-feed__act-count">{{ formatCount(item.stats?.commentCount) }}</text>
            </view>
            <!-- 转发（Threads ↻ 同位）：点按弹「转发」菜单，选转发立即执行 -->
            <view class="v2-feed__act feige-press" @tap.stop="openRepostSheet(item)">
              <view class="feige-i v2-feed__act-icon" :class="repostedOf(item) ? 'feige-i-repost-green' : 'feige-i-repost-gray'" />
              <text v-if="repostCountOf(item) > 0" class="v2-feed__act-count">{{ formatCount(repostCountOf(item)) }}</text>
            </view>
            <!-- 分享：两端统一弹分享面板（微信好友/朋友圈/保存海报/复制链接）。
                 weapp 的"微信好友"行是面板内 open-type=share 按钮（原生转发卡片携带本帖路径）；
                 H5 的微信/朋友圈走保存海报路径。图标为纸飞机（无托盘框，Threads 同款） -->
            <button class="v2-feed__act v2-feed__share-btn" @tap.stop="onShareTap(item)">
              <view class="feige-i feige-i-send-gray v2-feed__act-icon" />
            </button>
          </view>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">正在加载更多…</view><view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view><view v-else-if="!exhausted" class="feige-more" @tap="loadMore">加载更多</view><view v-else class="feige-more feige-more--end">你已经看到最新了</view>
    </view>

    <!-- 删除确认（Threads 实测口径：问句标题 + 一行后果 + 取消/红色动词，底部滑出） -->
    <FeigeConfirmDialog
      :visible="deleteTarget !== null"
      title="删除这条内容？"
      content="删除后不可恢复。"
      confirm-text="删除"
      danger
      @confirm="confirmDeleteContent"
      @close="deleteTarget = null"
    />

    <!-- 全屏媒体查看器（Threads 实测口径：黑底 + 左上 ✕ + 多图边界禁用箭头 + 无计数器） -->
    <FeigeMediaViewer
      :visible="mediaViewerOpen"
      :urls="mediaViewerUrls"
      :start-index="mediaViewerIndex"
      @close="mediaViewerOpen = false"
    />

    <!-- 表态面板（论坛 B7/B7-2 复用详情页组件）：档位集合随论坛设置下发 -->
    <ReactionPanel
      :visible="reactionTarget !== null"
      :active-kinds="reactionActiveKinds"
      :kinds="panelKinds"
      @pick="pickReaction"
      @close="closeReactionPanel"
    />

    <!-- 宽屏（≥900px）Threads 式右侧面板：搜索 + 校园服务（fixed 贴右，窄屏隐藏） -->
    <view class="v2-feed__aside">
      <view class="v2-feed__aside-search" @tap="openSearch">
        <view class="feige-i feige-i-search-gray v2-feed__aside-search-icon" />
        <text>搜索</text>
      </view>
      <view class="v2-feed__aside-panel">
        <text class="v2-feed__aside-title">校园服务</text>
        <view class="v2-feed__aside-item" @tap="openErrand">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-bolt-indigo v2-feed__aside-glyph" /></view>
          <text>校园跑腿</text>
        </view>
        <view class="v2-feed__aside-item" @tap="openSecondhand">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-tag-indigo v2-feed__aside-glyph" /></view>
          <text>二手好物</text>
        </view>
        <view class="v2-feed__aside-item" @tap="goNotifications">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-bell-indigo v2-feed__aside-glyph" /></view>
          <text>通知中心</text>
        </view>
      </view>
    </view>
    <feige-action-sheet
      :visible="menuVisible"
      :actions="menuActions"
      @select="onMenuPick"
      @close="menuVisible = false"
    />

    <!-- 收藏选夹面板（P3-5）：收藏前显式选目标夹/新建，不再静默落进第一个夹 -->
    <FavoriteFolderSheet
      :visible="favoriteSheetOpen"
      @close="favoriteSheetOpen = false"
      @select="onFavoriteFolderSelected"
    />

    <!-- 转发附言面板（运行后端要求转发必带附言）：Threads 引用式转发口径 -->
    <FeigeBottomSheet :visible="repostSheetOpen" title="转发到我的主页" @close="repostSheetOpen = false">
      <textarea
        v-model="repostComment"
        class="feige-textarea"
        :maxlength="2000"
        placeholder="添加附言…"
        :disabled="repostSubmitting"
      />
      <button
        class="feige-button feige-button--block v2-feed__repost-submit"
        :disabled="repostSubmitting || !repostComment.trim()"
        @tap="confirmRepost"
      >{{ repostSubmitting ? '转发中…' : '确认转发' }}</button>
    </FeigeBottomSheet>

    <!-- 举报向导（Threads 对齐）：分类 → 确认 → 提交（提交后平台核实处理） -->
    <FeigeBottomSheet :visible="reportSheetOpen" title="举报这条内容" @close="closeReportSheet">
      <template v-if="reportPickedReason === null">
        <view
          v-for="item in REPORT_REASONS"
          :key="item.value"
          class="feige-sheet__item"
          @tap="reportPickedReason = item.value"
        >
          <view class="feige-i feige-i-flag-red feige-sheet__icon" />
          <text class="feige-sheet__label">{{ item.label }}</text>
        </view>
      </template>
      <template v-else>
        <text class="v2-feed__report-confirm-text">确定以「{{ reportReasonLabel }}」为由举报这条内容？提交后平台将核实处理。</text>
        <button
          class="v2-feed__report-submit"
          :disabled="reportSubmitting"
          @tap="submitFeedReport"
        >{{ reportSubmitting ? '提交中…' : '提交举报' }}</button>
      </template>
    </FeigeBottomSheet>

    <!-- 分享海报（H5）：帖子卡 + 二维码（码内容=本帖详情 H5 链接），扫码直达帖子与评论；
         weapp 不经此弹层——分享钮 open-type=share 直走原生转发卡片 -->
    <FeigeBottomSheet :visible="shareSheetOpen" title="分享这条帖子" @close="shareSheetOpen = false">
      <view v-if="shareSheetItem" class="v2-feed__share-wrap">
        <!-- 用户拍板的三选项结构：微信好友 / 朋友圈 / 保存海报。
             weapp：微信好友=面板内 open-type=share 原生转发按钮（转发卡片携带本帖路径）；
             朋友圈=右上角菜单引导（showShareMenu 已开启）；保存海报=canvas 出图存相册。
             H5：微信/朋友圈统一走"保存海报"路径（海报带帖子二维码，存图后发送/发布即达），
             如实标注不伪装原生分享。 -->
        <button v-if="isWeapp" open-type="share" class="feige-sheet__item v2-feed__share-sheet-btn">
          <view class="feige-i feige-i-message-gray feige-sheet__icon" />
          <text class="feige-sheet__label">微信好友</text>
        </button>
        <view v-else class="feige-sheet__item" @tap="savePosterImage">
          <view class="feige-i feige-i-message-gray feige-sheet__icon" />
          <text class="feige-sheet__label">微信好友<text class="v2-feed__share-sub"> · 保存海报后发送</text></text>
        </view>
        <view class="feige-sheet__item" @tap="onMomentsTap">
          <view class="feige-i feige-i-trend-green feige-sheet__icon" />
          <text class="feige-sheet__label">朋友圈<text class="v2-feed__share-sub"> · {{ isWeapp ? '点右上角「···」→ 分享到朋友圈' : '保存海报后发布' }}</text></text>
        </view>
        <view class="feige-sheet__item" @tap="savePosterImage">
          <view class="feige-i feige-i-image-gray feige-sheet__icon" />
          <text class="feige-sheet__label">保存海报</text>
        </view>
        <view class="feige-sheet__item" @tap="copyShareLink">
          <view class="feige-i feige-i-share-gray feige-sheet__icon" />
          <text class="feige-sheet__label">复制链接</text>
        </view>
        <!-- weapp 海报：canvas 2d 现画现存（预览即产物）；H5 海报为 data URL 图片 -->
        <canvas v-if="isWeapp" id="sharePosterCanvas" type="2d" class="v2-feed__share-poster-canvas" />
        <image v-else-if="sharePosterDataUrl" class="v2-feed__share-poster-img" :src="sharePosterDataUrl" mode="widthFix" />
        <view v-else class="v2-feed__share-poster-loading">海报生成中…</view>
      </view>
    </FeigeBottomSheet>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { mapWithConcurrency, uniqueInOrder } from '../../shared/concurrency'

/**
 * V2 首页瀑布流（Threads 式排版：无边框流式帖子 + 图标操作行 + 相对时间）。
 * 互动口径（契约事实）：Content/FeedItem 不携带本人表态状态与表态 ID，
 * 点赞只能乐观更新 + 失败回滚；react 成功返回的 Reaction.id 存在本页会话内，
 * 用于本页会话内的取消赞（removeReaction）。重新进入页面后"已赞"状态以服务端为准（当前无法查询）。
 * 匿名/脱敏作者的 authorId 是稳定别名 ID，不代表真实用户，不提供用户主页跳转。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh, useReachBottom, useShareAppMessage } from '@tarojs/taro'
import QRCode from 'qrcode'
import { addFavoriteItem, deleteContent, feedPager, getMediaDownloadUrl, getUserRelationship, listNotifications, react, removeReaction, repostContent, reportContent, setFollow, type Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { me } from '../../services/api/identity'
import { errorTextOf, formatCount, relativeTimeCn as relativeTimeOf, STUDENT_VERIFY_GUIDE_TEXT, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { buildShareLink } from '../../shared/share-link'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeActionSheet, { type SheetAction } from '../shared/FeigeActionSheet.vue'
import FeigeConfirmDialog from '../shared/FeigeConfirmDialog.vue'
import FeigeMediaViewer from '../shared/FeigeMediaViewer.vue'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import FavoriteFolderSheet from '../shared/FavoriteFolderSheet.vue'
import { REPORT_REASONS, type ReportReasonValue } from '../shared/report-reasons'
import ReactionPanel from '../shared/ReactionPanel.vue'
import { REACTIONS, reactionKey, type ReactionKind } from '../shared/reactions'
import { loadReactionKindSettings, type ReactionKindSettings, DEFAULT_PUBLIC_KINDS } from '../shared/reaction-kinds'
import { hideContentId, loadHiddenContentIds } from '../shared/hidden-contents'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const TABS = [{ key: 'RECOMMEND', label: '为你推荐' }, { key: 'FOLLOWING', label: '关注' }, { key: 'SCHOOL', label: '本校' }] as const
type TabKey = (typeof TABS)[number]['key']
const state = ref<PagePhase>('loading'); const errorText = ref(''); const errorKind = ref<PageErrorKind>('error'); const activeTab = ref<TabKey>('RECOMMEND'); const items = ref<Content[]>([]); const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false); let pager: CursorPager<Content> | null = null; let loadGeneration = 0
// 「没兴趣」本地隐藏集合（P3-4）：加载/追加时按它过滤，刷新不再复现；设备本地、上限 300 条
const hiddenIds = ref<Set<string>>(new Set())
// 会话内反应表：`${contentId}:${kind}` → react 返回的 Reaction.id（LIKE 与四档语义回应同表）；
// 契约无"我是否表态过"读端点，跨页面/重进后以服务端为准
const reactionIds = ref<Record<string, string>>({})
const likeSubmittingIds = new Set<string>()
const coverUrls = ref<Record<string, string>>({}); let coverGeneration = 0
const selfUserId = ref('')

/** 卡片管理菜单（Threads 式底部抽屉）：复制链接/收藏/不感兴趣/举报；自己的帖子提供删除。 */
const menuVisible = ref(false)
const menuTarget = ref<Content | null>(null)
/** 待删除确认的内容（Threads 式问句确认框挂载点）。 */
const deleteTarget = ref<Content | null>(null)
const menuActions = computed<SheetAction[]>(() => {
  const own = menuTarget.value && isOwnPost(menuTarget.value)
  return [
    { key: 'copy', label: '复制链接', icon: 'feige-i-share-gray' },
    { key: 'favorite', label: '收藏', icon: 'feige-i-star-gray' },
    { key: 'hide', label: '没兴趣', icon: 'feige-i-warn-gray' },
    ...(own ? [{ key: 'delete', label: '删除', icon: 'feige-i-trash-red', danger: true }] : [{ key: 'report', label: '举报', icon: 'feige-i-flag-red', danger: true }]),
  ]
})

function isOwnPost(item: Content): boolean {
  return Boolean(selfUserId.value) && !item.author?.anonymous && item.author?.authorId === selfUserId.value
}

function openCardMenu(item: Content): void {
  menuTarget.value = item
  menuVisible.value = true
}

// ---------- 分享（真分享，两套端各走各的原生能力）----------
// 两端统一弹分享面板（三选项：微信好友/朋友圈/保存海报）：
// weapp：「微信好友」= 面板内 open-type=share 按钮（原生转发卡片携带本帖路径，pendingShareItem
//        在面板打开时记下）；「朋友圈」= 右上角菜单引导；「保存海报」= canvas 2d 出图存相册。
// H5：没有原生转发——「微信好友/朋友圈/保存海报」统一走 canvas 海报路径（带帖子二维码）+ 复制链接。
const shareSheetOpen = ref(false)
const shareSheetItem = ref<Content | null>(null)
const sharePosterDataUrl = ref('')
const isWeapp = process.env.TARO_ENV === 'weapp'

function onShareTap(item: Content): void {
  shareSheetItem.value = item
  shareSheetOpen.value = true
  sharePosterDataUrl.value = ''
  // 微信好友的原生转发卡片按帖携带（onShareAppMessage 读它）
  pendingShareItem.value = item
  if (isWeapp) {
    // 面板 v-if 渲染 canvas 后再取节点绘制
    Taro.nextTick(() => setTimeout(() => drawWeappPoster(item), 120))
    return
  }
  // 二维码内容=本帖详情的 H5 链接：扫码/识别即打开该帖（含评论）。
  // 二维码生成失败海报仍出（码区留空、不伪装成功），失败信息只进控制台。
  const link = buildShareLink(`/v2/pages/content-detail/index?id=${item.id}`)
  QRCode.toDataURL(link, { margin: 2, width: 360, color: { dark: '#141414', light: '#ffffff' } })
    .then((qrUrl) => drawSharePoster(item, qrUrl))
    .catch(() => drawSharePoster(item, ''))
}

function onMomentsTap(): void {
  if (isWeapp) {
    Taro.showToast({ title: '点右上角「···」→ 分享到朋友圈', icon: 'none' })
    return
  }
  savePosterImage()
}

/** 保存海报分流：H5=data URL 下载；weapp=canvas 出临时图存相册。 */
function _savePoster(): void {
  if (isWeapp) saveWeappPoster()
  else savePosterImage()
}

/** canvas 2d 绘制共用上下文形状（H5 ctx 与 weapp canvas 2d ctx 的交集，从 DOM 类型取宽容形状）。 */
type PosterCtx = Pick<
  CanvasRenderingContext2D,
  'fillStyle' | 'font' | 'textAlign' | 'fillRect' | 'fillText' | 'measureText' | 'drawImage' | 'scale'
>

/** 正文自动换行（最多 maxLines 行，末行截断加省略号）。 */
function wrapPosterBody(ctx: PosterCtx, text: string, maxWidth: number, maxLines: number): string[] {
  const lines: string[] = []
  let line = ''
  let truncated = false
  for (const ch of text) {
    if (lines.length >= maxLines) { truncated = true; break }
    if (ch === '\n') { lines.push(line); line = ''; continue }
    if (ctx.measureText(line + ch).width > maxWidth) {
      lines.push(line)
      line = ch
      if (lines.length >= maxLines) { truncated = true; break }
    } else {
      line += ch
    }
  }
  if (truncated && lines.length === maxLines) lines[maxLines - 1] += '…'
  else if (line) lines.push(line)
  return lines
}

/** 海报共用绘制（两端同布局）：品牌头 + 作者 + 正文摘录；二维码区块由端侧回调绘制。 */
function paintPoster(ctx: PosterCtx, W: number, H: number, item: Content, drawQr: (c: PosterCtx) => void): void {
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, W, H)
  // 品牌条
  ctx.fillStyle = '#4f46e5'
  ctx.fillRect(0, 0, W, 10)
  ctx.font = '700 30px sans-serif'
  ctx.fillText('肥哥校园', 44, 76)
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 22px sans-serif'
  ctx.textAlign = 'right'
  ctx.fillText('来自 肥哥校园', W - 44, 76)
  ctx.textAlign = 'left'
  // 作者
  ctx.fillStyle = '#141414'
  ctx.font = '700 32px sans-serif'
  ctx.fillText(`@${item.author?.handle || '校园同学'}`, 44, 156)
  // 正文
  ctx.fillStyle = '#3c3c43'
  ctx.font = '400 28px sans-serif'
  wrapPosterBody(ctx, bodyOf(item), W - 88, 13).forEach((l, i) => ctx.fillText(l, 44, 208 + i * 44))
  drawQr(ctx)
}

/** 二维码区块 + 引导文案（画在海报左下）。 */
function drawQrGuide(ctx: PosterCtx, H: number): void {
  ctx.fillStyle = '#141414'
  ctx.font = '700 26px sans-serif'
  ctx.fillText('扫码打开这条帖子', 292, H - 200)
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 22px sans-serif'
  ctx.fillText('直达帖子内容与评论', 292, H - 164)
}

/** canvas 合成分享海报（仅 H5 调用）：品牌头 + 作者 + 正文摘录 + 二维码图片。 */
function drawSharePoster(item: Content, qrDataUrl: string): void {
  const W = 600
  const H = 840
  const canvas = document.createElement('canvas')
  canvas.width = W
  canvas.height = H
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const done = (): void => { sharePosterDataUrl.value = canvas.toDataURL('image/png') }
  const drawQrFallback = (): void => {
    ctx.fillStyle = '#9aa3b5'
    ctx.font = '400 24px sans-serif'
    ctx.fillText('二维码生成失败，可复制链接分享', 44, H - 60)
    done()
  }
  const drawQr = qrDataUrl
    ? (): void => {
        const qrImg = new Image()
        qrImg.onload = () => {
          ctx.drawImage(qrImg, 44, H - 292, 216, 216)
          drawQrGuide(ctx, H)
          done()
        }
        qrImg.onerror = drawQrFallback
        qrImg.src = qrDataUrl
      }
    : drawQrFallback
  paintPoster(ctx, W, H, item, drawQr)
}

/** weapp：canvas 2d 绘制海报（二维码直接画模块矩阵，QRCode.create 纯 JS 无 DOM 依赖）。 */
function drawWeappPoster(item: Content): void {
  Taro.createSelectorQuery()
    .select('#sharePosterCanvas')
    .fields({ node: true, size: true })
    .exec((res) => {
      const canvas = (res?.[0] as { node?: { width: number; height: number; getContext: (t: '2d') => PosterCtx } } | undefined)?.node
      if (!canvas) return
      const W = 600
      const H = 840
      const dpr = Taro.getSystemInfoSync().pixelRatio || 2
      canvas.width = W * dpr
      canvas.height = H * dpr
      const ctx = canvas.getContext('2d')
      ctx.scale(dpr, dpr)
      const link = buildShareLink(`/v2/pages/content-detail/index?id=${item.id}`)
      const drawQr = (): void => {
        try {
          const qr = QRCode.create(link)
          const size = qr.modules.size
          const qrSize = 216
          const cell = qrSize / size
          const qrX = 44
          const qrY = H - 292
          ctx.fillStyle = '#ffffff'
          ctx.fillRect(qrX - 8, qrY - 8, qrSize + 16, qrSize + 16)
          ctx.fillStyle = '#141414'
          for (let y = 0; y < size; y++) {
            for (let x = 0; x < size; x++) {
              if (qr.modules.get(y, x)) ctx.fillRect(qrX + x * cell, qrY + y * cell, Math.ceil(cell), Math.ceil(cell))
            }
          }
          drawQrGuide(ctx, H)
        } catch {
          ctx.fillStyle = '#9aa3b5'
          ctx.font = '400 24px sans-serif'
          ctx.fillText('二维码生成失败，可复制链接分享', 44, H - 60)
        }
      }
      paintPoster(ctx, W, H, item, drawQr)
    })
}

/** weapp：canvas 导出临时图并存相册（相册权限拒绝时如实提示）。 */
function saveWeappPoster(): void {
  Taro.createSelectorQuery()
    .select('#sharePosterCanvas')
    .fields({ node: true })
    .exec((res) => {
      const canvas = (res?.[0] as { node?: unknown } | undefined)?.node
      if (!canvas) {
        Taro.showToast({ title: '海报未生成，请重新打开', icon: 'none' })
        return
      }
      Taro.canvasToTempFilePath({ canvas, fileType: 'png' } as never)
        .then((out) => Taro.saveImageToPhotosAlbum({ filePath: out.tempFilePath }))
        .then(() => Taro.showToast({ title: '海报已保存到相册', icon: 'none' }))
        .catch(() => Taro.showToast({ title: '保存失败（需要相册权限）', icon: 'none' }))
    })
}

/** 保存海报（仅 H5）：data URL 转 <a download> 触发下载。 */
function savePosterImage(): void {
  const url = sharePosterDataUrl.value
  if (!url || typeof document === 'undefined') return
  const a = document.createElement('a')
  a.href = url
  a.download = 'feige-post-share.png'
  document.body.appendChild(a)
  a.click()
  a.remove()
  Taro.showToast({ title: '海报已保存', icon: 'none' })
}

async function copyShareLink(): Promise<void> {
  const item = shareSheetItem.value
  if (!item) return
  try {
    await Taro.setClipboardData({ data: buildShareLink(`/v2/pages/content-detail/index?id=${item.id}`) })
    Taro.showToast({ title: '链接已复制', icon: 'none' })
    shareSheetOpen.value = false
  } catch {
    Taro.showToast({ title: '复制失败', icon: 'none' })
  }
}

async function onMenuPick(key: string): Promise<void> {
  const item = menuTarget.value
  if (!item) return
  if (key === 'copy') {
    // H5 分享路径即内容页路由；weapp 复制完整 H5 链接（无分享卡片 host 配置时不猜短链）。
    // 构造走 shared/share-link：weapp 没有 location 全局，页面里不能直接引用（D-FA-051）。
    const path = `/v2/pages/content-detail/index?id=${item.id}`
    try {
      await Taro.setClipboardData({ data: buildShareLink(path) })
      Taro.showToast({ title: '链接已复制', icon: 'none' })
    } catch {
      Taro.showToast({ title: '复制失败', icon: 'none' })
    }
    return
  }
  if (key === 'favorite') {
    // P3-5：不再静默落进第一个收藏夹——先弹选夹面板，落点由用户显式选择
    pendingFavoriteId.value = item.id
    favoriteSheetOpen.value = true
    return
  }
  if (key === 'hide') {
    hiddenIds.value = hideContentId(item.id)
    items.value = items.value.filter((entry) => entry.id !== item.id)
    Taro.showToast({ title: '已减少此类内容', icon: 'none' })
    return
  }
  if (key === 'report') {
    // Threads 对齐：菜单“举报”→ 打开原因分类向导（不再固定 OTHER 一键即报）
    reportTargetId.value = item.id
    reportPickedReason.value = null
    reportSheetOpen.value = true
    return
  }
  if (key === 'delete') {
    // Threads 实测口径：删除先过确认框（问句 + 后果 + 取消/红色动词），确认后才执行
    deleteTarget.value = item
    return
  }
}

/** 删除确认（Threads 式问句确认框）通过后执行：整卡移除 + toast；失败保留原位。 */
async function confirmDeleteContent(): Promise<void> {
  const item = deleteTarget.value
  deleteTarget.value = null
  if (!item) return
  try {
    await deleteContent(item.id)
    items.value = items.value.filter((entry) => entry.id !== item.id)
    Taro.showToast({ title: '已删除', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '删除失败'), icon: 'none' })
  }
}

// ---------- 快速关注徽章（2026-10-13 实测 threads.com 移动 feed：未关注作者头像带"+"，点即关注） ----------
// 状态源 = GET /users/{id}/relationship 的真实读数（契约 UserRelationship.following）。
// undefined = 还没查到或查失败 → 不显示徽章（不把"查不到"伪装成"未关注"）；
// 徽章仅用于"直接关注"捷径，主人页按钮与主页关注态不受其影响。
const followState = ref<Record<string, boolean>>({})
const quickFollowingIds = ref<Set<string>>(new Set())
const followQueryInFlight = new Set<string>()

function quickFollowBadgeOf(item: Content): boolean {
  const author = item.author
  if (!author || author.anonymous || author.masked) return false
  if (!selfUserId.value || author.authorId === selfUserId.value) return false
  return followState.value[author.authorId] === false
}

function quickFollowingOf(item: Content): boolean {
  const author = item.author
  if (!author) return false
  return quickFollowingIds.value.has(author.authorId)
}

/** 对可见列表里"未定关注态"的作者批量补查关系（并发 3、去重；失败留 undefined 不亮徽章）。 */
function ensureFollowStates(list: Content[]): void {
  if (!selfUserId.value) return
  const targets = uniqueInOrder(
    list
      .filter((item) => {
        const author = item.author
        if (!author || author.anonymous || author.masked) return false
        if (author.authorId === selfUserId.value) return false
        return followState.value[author.authorId] === undefined && !followQueryInFlight.has(author.authorId)
      })
      .map((item) => item.author!.authorId),
  )
  if (targets.length === 0) return
  for (const id of targets) followQueryInFlight.add(id)
  void mapWithConcurrency(targets, 3, async (authorId) => {
    try {
      const relationship = await getUserRelationship(authorId)
      followState.value = { ...followState.value, [authorId]: Boolean(relationship.following) }
    } catch {
      // 查询失败：保持 undefined（不亮徽章、不伪装）
    } finally {
      followQueryInFlight.delete(authorId)
    }
  })
}

/** 点头像"+"徽章直接关注（Threads 快速关注口径）：乐观消徽章，失败回滚并如实提示。 */
async function quickFollow(item: Content): Promise<void> {
  const author = item.author
  if (!author || quickFollowingIds.value.has(author.authorId)) return
  quickFollowingIds.value = new Set([...quickFollowingIds.value, author.authorId])
  try {
    const result = await setFollow({ targetUserId: author.authorId, follow: true })
    followState.value = { ...followState.value, [author.authorId]: result.following }
    Taro.showToast({ title: '已关注', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '关注失败'), icon: 'none' })
  } finally {
    const next = new Set(quickFollowingIds.value)
    next.delete(author.authorId)
    quickFollowingIds.value = next
  }
}

// ---------- 收藏选夹（P3-5）：菜单「收藏」先弹面板，选定目标夹后才写入 ----------
const favoriteSheetOpen = ref(false)
const pendingFavoriteId = ref('')

async function onFavoriteFolderSelected(folderId: string, folderName: string): Promise<void> {
  const targetId = pendingFavoriteId.value
  favoriteSheetOpen.value = false
  if (!targetId) return
  try {
    await addFavoriteItem(folderId, { targetType: 'CONTENT', targetId })
    Taro.showToast({ title: `已收藏到「${folderName}」`, icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '收藏失败'), icon: 'none' })
  } finally {
    pendingFavoriteId.value = ''
  }
}

// ---------- 举报向导（Threads 对齐）：分类 → 确认 → 提交 ----------
const reportSheetOpen = ref(false)
const reportTargetId = ref('')
const reportPickedReason = ref<ReportReasonValue | null>(null)
const reportReasonLabel = computed(() => REPORT_REASONS.find((item) => item.value === reportPickedReason.value)?.label ?? '')
const reportSubmitting = ref(false)

function closeReportSheet(): void {
  reportSheetOpen.value = false
  reportPickedReason.value = null
}

async function submitFeedReport(): Promise<void> {
  const reason = reportPickedReason.value
  if (!reportTargetId.value || !reason || reportSubmitting.value) return
  reportSubmitting.value = true
  try {
    await reportContent(reportTargetId.value, { reason })
    Taro.showToast({ title: '举报已提交，感谢你的反馈', icon: 'none' })
    closeReportSheet()
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '举报提交失败'), icon: 'none' })
  } finally {
    reportSubmitting.value = false
  }
}

function bodyOf(item: Content): string { return item.accessGranted === false ? STUDENT_VERIFY_GUIDE_TEXT : item.excerpt || item.body || '' }

function openDetail(id: string): void { if (id) Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${id}` }) }

// ---------- 双击点赞（Threads/IG 手势）：媒体区双击 = 主档表态 + 心形爆裂；单击 280ms 后才跳详情 ----------
const burstIds = ref<Set<string>>(new Set())
const DOUBLE_TAP_WINDOW_MS = 320
const MEDIA_NAV_DELAY_MS = 280
const BURST_LINGER_MS = 700
let lastMediaTapAt = 0
let lastMediaTapId = ''
let mediaNavTimer: ReturnType<typeof setTimeout> | null = null

function onMediaTap(item: Content, index: number): void {
  const now = Date.now()
  if (item.id === lastMediaTapId && now - lastMediaTapAt < DOUBLE_TAP_WINDOW_MS) {
    lastMediaTapAt = 0
    if (mediaNavTimer !== null) { clearTimeout(mediaNavTimer); mediaNavTimer = null }
    if (!likedOf(item)) void toggleLike(item)
    burstIds.value = new Set([...burstIds.value, item.id])
    setTimeout(() => {
      burstIds.value = new Set([...burstIds.value].filter((id) => id !== item.id))
    }, BURST_LINGER_MS)
    return
  }
  lastMediaTapAt = now
  lastMediaTapId = item.id
  if (mediaNavTimer !== null) clearTimeout(mediaNavTimer)
  mediaNavTimer = setTimeout(() => {
    mediaNavTimer = null
    // Threads 实测口径：点 feed 图片 → 全屏媒体查看器（点正文才进详情）
    openFeedMediaViewer(item, index)
  }, MEDIA_NAV_DELAY_MS)
}

// ---------- 全屏媒体查看器（Threads 实测口径：点图进查看器，非进详情） ----------
const mediaViewerOpen = ref(false)
const mediaViewerIndex = ref(0)
const mediaViewerUrls = ref<string[]>([])
function openFeedMediaViewer(item: Content, index: number): void {
  const urls = coverUrlsOf(item)
  if (urls.length === 0) return
  mediaViewerUrls.value = urls
  mediaViewerIndex.value = Math.min(Math.max(index, 0), urls.length - 1)
  mediaViewerOpen.value = true
}

/** 话题 chip → 话题流页（话题系统 v1）：与详情页同一路由口径。 */
function openTopic(topicId: string, topicName: string): void {
  if (!topicId) return
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topicId}&name=${encodeURIComponent(topicName)}` })
}
function canOpenAuthor(item: Content): boolean { return Boolean(item.author && !item.author.anonymous && !item.author.masked && item.author.authorId) }
function openAuthor(item: Content): void { if (!canOpenAuthor(item)) return; Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${item.author?.authorId ?? ''}` }) }
function applyStats(id: string, patch: { reactionCount?: number }): void { const target = items.value.find((item) => item.id === id); if (!target) return; target.stats = { ...(target.stats ?? {}), ...patch } }
/** 卡片首图：mediaIds[0] 换短时效下载链接；失败不渲染首图，不打断信息流。 */
function coverUrlOf(item: Content): string { const mediaId = item.mediaIds?.[0]; return mediaId ? (coverUrls.value[mediaId] ?? '') : '' }
/** 全部媒体 URL（多图网格用）：取不到的返回空串由模板过滤。 */
function coverUrlsOf(item: Content): string[] {
  return (item.mediaIds ?? [])
    .filter((mediaId) => !failedMedia.value[mediaId])
    .map((mediaId) => coverUrls.value[mediaId] ?? '')
    .filter((url) => url !== '')
}
/** 首图取链的在飞上限：单屏最坏 10 卡片 × 9 图 = 90 个带鉴权请求，
 *  一次性扇出会在弱网上互相争抢（首图更慢）并把瞬时压力全打给服务端（论坛 P2-7）。 */
const COVER_RESOLVE_CONCURRENCY = 6

async function resolveCovers(list: Content[]): Promise<void> {
  const generation = ++coverGeneration
  // 先跨卡片去重：同一媒体挂在多条内容上时只取一次链（原实现只在"已解析"时跳过，
  // 同一批扇出里重复的 mediaId 仍会各发一次请求）。
  const missing = uniqueInOrder(
    list.flatMap((item) => (item.mediaIds ?? []).filter((mediaId) => !coverUrls.value[mediaId])),
  )
  await mapWithConcurrency(missing, COVER_RESOLVE_CONCURRENCY, async (mediaId) => {
    const download = await getMediaDownloadUrl(mediaId)
    if (generation === coverGeneration) coverUrls.value = { ...coverUrls.value, [mediaId]: download.url }
    return mediaId
  })
  // 单项取链失败（rejected）就是"该格少一张图"，不打断其余项，也不改页面态。
}
async function toggleLike(item: Content): Promise<void> {
  // B7-2：tap = 主档（论坛设置 reaction.primaryKind，默认 LIKE）
  const kind = primaryKind.value
  if (!item.id || likeSubmittingIds.has(item.id)) return
  likeSubmittingIds.add(item.id)
  const previousCount = item.stats?.reactionCount ?? 0
  const primaryKey = reactionKey(item.id, kind)
  const reactionId = reactionIds.value[primaryKey]
  applyStats(item.id, { reactionCount: reactionId ? Math.max(0, previousCount - 1) : previousCount + 1 })
  try {
    if (reactionId) {
      await removeReaction(reactionId)
      const next = { ...reactionIds.value }
      delete next[primaryKey]
      reactionIds.value = next
    } else {
      const reaction = await react({ targetType: 'CONTENT', targetId: item.id, kind })
      reactionIds.value = { ...reactionIds.value, [primaryKey]: reaction.id }
    }
  } catch (cause) {
    applyStats(item.id, { reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, kind === 'LIKE' ? '点赞失败' : '表态失败'), icon: 'none' })
  } finally {
    likeSubmittingIds.delete(item.id)
  }
}

// ---------- 表态面板（论坛 B7/B7-2）：长按点赞键弹出，档位随论坛设置；与详情页同一组件 ----------
const reactionTarget = ref<Content | null>(null)
/** 论坛设置下发的档位集合：未加载完成按全默认渲染 */
const kindSettings = ref<ReactionKindSettings>({ publicKinds: [...DEFAULT_PUBLIC_KINDS], primaryKind: 'LIKE' })
const panelKinds = computed(() => REACTIONS.filter((entry) => kindSettings.value.publicKinds.includes(entry.kind)))
const primaryKind = computed<ReactionKind>(() => {
  const configured = kindSettings.value.primaryKind
  return kindSettings.value.publicKinds.includes(configured) ? configured : kindSettings.value.publicKinds[0]
})
const likedOf = (item: Content): boolean => Boolean(reactionIds.value[reactionKey(item.id, primaryKind.value)])

// ---------- 媒体加载失败优雅降级（Threads 口径：坏图安静消失，不留裂图）----------
const failedMedia = ref<Record<string, true>>({})
function onMediaError(item: Content, index: number): void {
  const mediaId = item.mediaIds?.[index]
  if (!mediaId || failedMedia.value[mediaId]) return
  failedMedia.value = { ...failedMedia.value, [mediaId]: true }
}

// ---------- 转发（运行后端要求转发必带附言，2026-10-09 实测「转发必须填写附言」）：
// 点 ↻ 打开附言面板（Threads 引用式转发口径），确认后 repostContent 带 comment 提交 ----------
const repostedIds = ref<Set<string>>(new Set())
const repostSubmittingIds = new Set<string>()
const repostSheetOpen = ref(false)
const repostSheetTarget = ref<Content | null>(null)
const repostComment = ref('')
const repostSubmitting = computed(() => repostSubmittingIds.has(repostSheetTarget.value?.id ?? ''))

const repostedOf = (item: Content): boolean => repostedIds.value.has(item.id)

function repostCountOf(item: Content): number {
  const base = item.stats?.repostCount ?? 0
  return repostedIds.value.has(item.id) ? base + 1 : base
}

function openRepostSheet(item: Content): void {
  if (!item.id || repostSubmittingIds.has(item.id)) return
  if (repostedIds.value.has(item.id)) {
    // 引用帖已建：重复点按不重复转发（撤销需删除引用帖，走内容管理入口）
    Taro.showToast({ title: '已转发过这条内容', icon: 'none' })
    return
  }
  repostSheetTarget.value = item
  repostComment.value = ''
  repostSheetOpen.value = true
}

async function confirmRepost(): Promise<void> {
  const item = repostSheetTarget.value
  const comment = repostComment.value.trim()
  if (!item?.id || repostSubmittingIds.has(item.id)) return
  if (!comment) {
    Taro.showToast({ title: '转发必须填写附言', icon: 'none' })
    return
  }
  repostSubmittingIds.add(item.id)
  try {
    await repostContent(item.id, { rootContentId: item.id, comment })
    repostedIds.value = new Set([...repostedIds.value, item.id])
    repostSheetOpen.value = false
    repostSheetTarget.value = null
    repostComment.value = ''
    Taro.showToast({ title: '已转发到我的主页', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '转发失败，请稍后重试'), icon: 'none' })
  } finally {
    repostSubmittingIds.delete(item.id)
  }
}

function openReactionPanel(item: Content): void {
  reactionTarget.value = item
}

function closeReactionPanel(): void {
  reactionTarget.value = null
}

const reactionActiveKinds = computed(() => {
  const targetId = reactionTarget.value?.id ?? ''
  return Object.fromEntries(REACTIONS.map((r) => [r.kind, Boolean(reactionIds.value[reactionKey(targetId, r.kind)])])) as Record<ReactionKind, boolean>
})

async function pickReaction(kind: ReactionKind): Promise<void> {
  const item = reactionTarget.value
  if (!item || !item.id || likeSubmittingIds.has(item.id)) return
  likeSubmittingIds.add(item.id)
  const key = reactionKey(item.id, kind)
  const reactionId = reactionIds.value[key]
  const previousCount = item.stats?.reactionCount ?? 0
  applyStats(item.id, { reactionCount: reactionId ? Math.max(0, previousCount - 1) : previousCount + 1 })
  try {
    if (reactionId) {
      await removeReaction(reactionId)
      const next = { ...reactionIds.value }
      delete next[key]
      reactionIds.value = next
    } else {
      const reaction = await react({ targetType: 'CONTENT', targetId: item.id, kind })
      reactionIds.value = { ...reactionIds.value, [key]: reaction.id }
    }
    reactionTarget.value = null
  } catch (cause) {
    applyStats(item.id, { reactionCount: previousCount })
    Taro.showToast({ title: errorTextOf(cause, '表态失败'), icon: 'none' })
  } finally {
    likeSubmittingIds.delete(item.id)
  }
}
function openSearch(): void { Taro.navigateTo({ url: '/v2/pages-trade/search/index' }) }
function goNotifications(): void { Taro.navigateTo({ url: '/v2/pages-trade/notifications/index' }) }
function openPublish(): void { Taro.navigateTo({ url: '/v2/pages/publish/index' }) }
function openErrand(): void { Taro.navigateTo({ url: '/v2/pages-trade/errand-order/index' }) }
function openSecondhand(): void { Taro.navigateTo({ url: '/v2/pages-trade/secondhand-order/index' }) }
function openSchool(): void { Taro.navigateTo({ url: '/v2/pages/school-switch/index' }) }
/** 话题广场入口（话题系统 v1）：让 topics 页从孤儿页变为可达。 */
function openTopics(): void { Taro.navigateTo({ url: '/v2/pages/topics/index' }) }
// 微信分享（论坛审查 Phase 2）：卡片改为 open-type=share 按钮。
// 分享卡片按帖携带：tap 时记下待分享帖，onShareAppMessage 读它构造标题与落地路径；
// 未点过具体帖（右上角菜单转发）回退信息流本页。weapp 另开朋友圈入口（showShareMenu）。
const pendingShareItem = ref<Content | null>(null)
useShareAppMessage(() => {
  const item = pendingShareItem.value
  if (!item) return { title: '校园圈子', path: '/v2/pages/feed/index' }
  return {
    title: (item.title || bodyOf(item) || '校园圈子').slice(0, 40),
    path: `/v2/pages/content-detail/index?id=${item.id}`,
  }
})
if (process.env.TARO_ENV === 'weapp') {
  // 朋友圈入口（页面级配置一次）：原生分享面板出现"分享到朋友圈"。
  // menus 参数微信运行时支持、Taro 类型未跟上——经 unknown 断言到运行时形状再调用。
  type WeappShareMenuOptions = { withShareTicket?: boolean; menus?: string[] }
  const showShareMenu = Taro.showShareMenu as unknown as
    | ((options: WeappShareMenuOptions) => Promise<unknown>)
    | undefined
  void Promise.resolve(
    showShareMenu?.({ withShareTicket: false, menus: ['shareAppMessage', 'shareTimeline'] }),
  ).catch(() => undefined)
}
/**
 * 首屏/切 Tab 加载。`silent` 供 useDidShow 静默刷新：不翻整页 loading、失败保留旧列表，
 * 避免每次切回 tab 都闪一次全屏 loading（本地数据仍在，刷新失败不打断浏览）。
 */
async function load(options?: { silent?: boolean; fresh?: boolean }): Promise<void> {
  const silent = options?.silent === true
  // fresh 只给「下拉刷新」这类显式姿态用：翻页器首页默认吃 5 秒读缓存，
  // 用户主动下拉时若命中缓存，等于提交了刷新动作却什么都没发生（论坛 P2-8）。
  const fresh = options?.fresh === true
  const generation = ++loadGeneration
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  exhausted.value = false
  pager = feedPager({ tab: activeTab.value, limit: 10 }, fresh ? { skipCache: true } : undefined)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    hiddenIds.value = loadHiddenContentIds()
    items.value = (page?.items ?? []).filter((entry) => !hiddenIds.value.has(entry.id))
    exhausted.value = !page?.hasMore
    state.value = items.value.length ? 'success' : 'empty'
    void resolveCovers(items.value)
    void ensureFollowStates(items.value)
  } catch (cause) {
    if (generation !== loadGeneration) return
    if (!silent) {
      const info = describePageError(cause, '内容加载失败')
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items.filter((entry) => !hiddenIds.value.has(entry.id))]
    exhausted.value = !page.hasMore
    void resolveCovers(page.items)
    void ensureFollowStates(items.value)
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function switchTab(tab: TabKey): void {
  if (tab !== activeTab.value) {
    activeTab.value = tab
    void load()
  }
}

useReachBottom(() => void loadMore())

// 切回 tab 静默刷新：未读数/新内容不过夜。正在加载或出错态不打扰（错误态已有重试按钮）。
// 自定义 tabBar 激活态同步（weapp）：tab 页 onShow 时把当前槽位写回原生 tabBar 组件
useDidShow(() => {
  const page = Taro.getCurrentInstance()?.page as unknown as { getTabBar?: () => { setData?: (d: Record<string, unknown>) => void } } | undefined
  page?.getTabBar?.()?.setData?.({ active: 'home' })
})
// 通知未读红点（weapp 自定义 tabBar）：60 秒节流拉一次未读数，红点状态写回 tabBar 组件
// （组件纯展示、不带请求逻辑——API base/令牌都在应用层，红点口径与 H5 一致：有未读即亮）
let notifDotAt = 0
useDidShow(() => {
  if (process.env.TARO_ENV !== 'weapp') return
  const now = Date.now()
  if (now - notifDotAt < 60000) return
  notifDotAt = now
  void (async () => {
    try {
      const page = Taro.getCurrentInstance()?.page as unknown as { getTabBar?: () => { setData?: (d: Record<string, unknown>) => void } } | undefined
      const tabBar = page?.getTabBar?.()
      if (!tabBar) return
      const pageData = await listNotifications({ limit: 1 })
      tabBar.setData?.({ notifDot: (pageData.unreadCount ?? 0) > 0 })
    } catch {
      // 未登录/离线：不显示红点（不伪装已核实）
    }
  })()
})
useDidShow(() => {
  // 静默刷新不动用 fresh：这里只做"不过夜"的兜底，读缓存的 5 秒 TTL 本身就是它的新鲜度上界；
  // 强制回源会让首次进入（onMounted 之后紧跟一次 onShow）把同一首页多拉一次。
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})

// 下拉刷新：整页重新拉取（绕过读缓存），结束时收起下拉动画
usePullDownRefresh(() => {
  void load({ fresh: true }).finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

defineExpose({ state, errorText, errorKind, activeTab, items, hiddenIds, loadingMore, moreError, exhausted, reactionIds, reactionTarget, coverUrls, selfUserId, favoriteSheetOpen, pendingFavoriteId, onFavoriteFolderSelected, openCardMenu, deleteTarget, confirmDeleteContent, followState, quickFollowBadgeOf, quickFollow, ensureFollowStates, mediaViewerOpen, mediaViewerIndex, mediaViewerUrls, openFeedMediaViewer, onMediaTap, load, loadMore, switchTab, bodyOf, coverUrlOf, likedOf, repostedOf, repostCountOf, canOpenAuthor, openAuthor, openDetail, toggleLike, openRepostSheet, confirmRepost, openReactionPanel, closeReactionPanel, pickReaction, panelKinds, primaryKind })

onMounted(() => {
  void load()
  // 档位设置：渲染不等配置（全默认先行），到达后即时收敛面板与主档
  void loadReactionKindSettings().then((settings) => { kindSettings.value = settings })
  void (async () => {
    try {
      selfUserId.value = (await me()).userId
      // 身份就绪后再补查关注态：徽章判定依赖"非本人"，me() 未回来前不查也不亮
      void ensureFollowStates(items.value)
    } catch {
      selfUserId.value = ''
    }
  })()
})
</script>

<style lang="scss">
.v2-feed {
  padding: 0 0 calc(56rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
/* ── Threads 式极简顶栏 ── */
.v2-feed__topbar {
  display: flex; align-items: center; justify-content: space-between;
  padding: 20rpx 32rpx 16rpx;
}
.v2-feed__logo {
  font-size: calc(46rpx * var(--feige-font-scale, 1)); font-weight: 900; font-style: italic;
  letter-spacing: -2rpx; color: var(--feige-text);
}
.v2-feed__topbar-right { display: flex; align-items: center; gap: 20rpx; }
.v2-feed__icon-button {
  width: 64rpx; height: 64rpx; display: flex; align-items: center; justify-content: center;
  border-radius: 50%;
}
.v2-feed__icon { width: 34rpx; height: 34rpx; }
.v2-feed__publish-pill {
  padding: 14rpx 30rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-text); color: var(--feige-bg);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
  text { color: var(--feige-bg); }
}
/* ── 极简文字 tab ── */
.v2-feed__tabs { display: flex; gap: 36rpx; padding: 8rpx 32rpx 0; }
/* Threads 式选中指示：主文字色下划线贴字宽（2026-10-07 实测 threads.com 顶部双 tab） */
.v2-feed__tab {
  position: relative; color: var(--feige-text-tertiary); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
  padding-bottom: 14rpx; transition: color 120ms ease;
}
.v2-feed__tab--active { color: var(--feige-text); font-weight: 800; }
.v2-feed__tab--active::after {
  content: '';
  position: absolute; left: 0; right: 0; bottom: 0;
  height: 4rpx; border-radius: 2rpx;
  background: var(--feige-text);
}
/* ── 三板块快捷卡（保留）── */
.v2-feed__quick-grid { display: flex; gap: 14rpx; padding: 16rpx 32rpx 24rpx; }
/* 宽屏（≥900px）：快捷卡收起——入口已在左侧导航栏与右侧面板，主列只留帖子流 */
@media screen and (min-width: 900px) {
  .v2-feed__quick-grid { display: none; }
}
.v2-feed__quick-card {
  flex: 1; min-width: 0; padding: 22rpx 18rpx;
  background: var(--feige-surface-muted); border-radius: 20rpx;
}
.v2-feed__quick-icon {
  width: 56rpx; height: 56rpx; border-radius: 50%;
  display: flex; align-items: center; justify-content: center;
  background: var(--feige-bg);
  &--green { background: var(--feige-success-bg); }
  &--orange { background: var(--feige-warning-bg); }
}
.v2-feed__quick-glyph { width: 30rpx; height: 30rpx; }
.v2-feed__quick-title { display: block; margin-top: 16rpx; font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-feed__quick-hint { display: block; margin-top: 6rpx; color: var(--feige-text-tertiary); font-size: calc(19rpx * var(--feige-font-scale, 1)); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
/* ── Threads 式帖子流：无边框，帖与帖之间 border-top 发丝线（2026-10-09 实测 threads.com：
      每帖 border-top 0.667px，首帖无线；首帖无线靠相邻选择器天然成立，末帖也不再拖线） ── */
.v2-feed__list { display: flex; flex-direction: column; }
.v2-feed__post {
  display: flex; gap: 20rpx;
  padding: 26rpx 32rpx 22rpx;
}
.v2-feed__post + .v2-feed__post { border-top: 1rpx solid var(--feige-hairline); }
.v2-feed__post--first { padding-top: 16rpx; }
.v2-feed__post-avatar-col { position: relative; padding-top: 2rpx; }
/* 快速关注徽章（threads.com 2026-10-13 实测口径）：头像右下角主色小圆 + 白色加号，
   与头像同基准叠放；--busy 半透明表示提交中 */
.v2-feed__follow-badge {
  position: absolute;
  right: -8rpx; bottom: -8rpx;
  width: 38rpx; height: 38rpx; border-radius: 50%;
  background: var(--feige-cta);
  border: 3rpx solid var(--feige-bg);
  display: flex; align-items: center; justify-content: center;
  transition: transform 120ms ease;
  &:active { transform: scale(0.88); }
  &--busy { opacity: 0.5; }
}
.v2-feed__follow-badge-plus { position: relative; width: 18rpx; height: 18rpx; }
.v2-feed__follow-badge-plus::before,
.v2-feed__follow-badge-plus::after {
  content: '';
  position: absolute;
  background: #ffffff;
  border-radius: 2rpx;
}
.v2-feed__follow-badge-plus::before { left: 0; top: calc(9rpx - 1.5rpx); width: 18rpx; height: 3rpx; }
.v2-feed__follow-badge-plus::after { top: 0; left: calc(9rpx - 1.5rpx); width: 3rpx; height: 18rpx; }
.v2-feed__post-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10rpx; }
.v2-feed__post-head { display: flex; align-items: center; justify-content: space-between; }
.v2-feed__post-id { display: flex; align-items: center; gap: 8rpx; min-width: 0; }
.v2-feed__author {
  color: var(--feige-text); font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.v2-feed__verified { width: 26rpx; height: 26rpx; flex-shrink: 0; }
.v2-feed__post-time { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); white-space: nowrap; }
/* ⋯ 菜单钮：官方三点图标（threads.com path），点距与热区保持原口径 */
.v2-feed__post-more { display: flex; align-items: center; padding: 8rpx 0 8rpx 16rpx; flex-shrink: 0; margin-left: auto; }
.v2-feed__post-more-icon { width: 36rpx; height: 36rpx; }
.v2-feed__post-title { font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); line-height: 1.4; }
.v2-feed__post-body {
  color: var(--feige-text); font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.45;
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 4; overflow: hidden;
}
.v2-feed__post-cover-wrap { position: relative; margin-top: 4rpx; }
.v2-feed__post-cover {
  width: 100%; height: 420rpx;
  border-radius: 20rpx;
  background: var(--feige-surface-muted);
  display: block;
}
/* ── 多图网格（Threads 规则）── */
/* ── 操作行 ── */
.v2-feed__post-topics { display: flex; flex-wrap: wrap; gap: 12rpx; margin-top: 10rpx; }
.v2-feed__post-topic {
  padding: 6rpx 18rpx;
  background: var(--feige-accent-soft);
  border-radius: var(--feige-radius-full);
  font-size: calc(22rpx * var(--feige-font-scale, 1));
  color: var(--feige-primary);
  font-weight: 600;
}
.v2-feed__post-actions { display: flex; align-items: center; gap: 48rpx; margin-top: 8rpx; }
.v2-feed__act {
  display: inline-flex; align-items: center; gap: 10rpx;
  margin: 0; background: none; border: none; line-height: 1;
  color: var(--feige-text-tertiary);
  /* 热区扩展（Threads 60px 圆热区口径的落地折中）：padding 撑命中区、负 margin 抵消，
     视觉行距不变而点按容错大幅提升 */
  padding: 16rpx 20rpx;
  margin: -16rpx -20rpx;
}
/* ── 多图轮播（2026-10-09 实测 threads.com）：overflow-x 横滚，每张 ~56% 宽（210px@375）、
      3:4 圆角、下一张露边；首图右下 1/N 计数胶囊 ── */
.v2-feed__carousel { position: relative; margin-top: 4rpx; }
.v2-feed__carousel-scroll { width: 100%; white-space: nowrap; }
.v2-feed__carousel-cell {
  position: relative;
  display: inline-block;
  width: 420rpx; height: 560rpx;
  margin-right: 12rpx;
  vertical-align: top;
}
.v2-feed__carousel-img { width: 100%; height: 100%; border-radius: 12rpx; background: var(--feige-surface-muted); display: block; }
.v2-feed__carousel-counter {
  position: absolute; right: 12rpx; bottom: 12rpx;
  padding: 4rpx 16rpx;
  border-radius: var(--feige-radius-full);
  background: rgba(0, 0, 0, 0.55);
  text { color: #ffffff; font-size: calc(20rpx * var(--feige-font-scale, 1)); font-variant-numeric: tabular-nums; }
}
.v2-feed__repost-submit { margin-top: 20rpx; }
/* ── 点赞弹跳动画（Threads 心形 scale 反弹；keyframes 见 app.scss 全局）── */
.v2-feed__act-icon { width: 36rpx; height: 36rpx; }
.v2-feed__act-icon--pop { animation: feige-heart-pop 0.35s cubic-bezier(0.28, 1.7, 0.5, 1); }
.v2-feed__act-count { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-feed__act-count--liked { color: var(--feige-danger); }
/* ── 双击点赞心形爆裂（Threads/IG 手势反馈）── */
.v2-feed__burst {
  position: absolute; inset: 0;
  display: flex; align-items: center; justify-content: center;
  pointer-events: none;
  z-index: 2;
}
.v2-feed__burst-heart {
  width: 120rpx; height: 120rpx;
  filter: drop-shadow(0 8rpx 24rpx rgba(0, 0, 0, 0.35));
  animation: feige-heart-burst 0.7s cubic-bezier(0.17, 0.89, 0.32, 1.49) forwards;
}
@keyframes feige-heart-burst {
  0% { transform: scale(0.2) rotate(-12deg); opacity: 0; }
  30% { transform: scale(1.15) rotate(4deg); opacity: 1; }
  55% { transform: scale(0.95) rotate(0deg); opacity: 1; }
  75% { transform: scale(1.05); opacity: 1; }
  100% { transform: scale(1.35); opacity: 0; }
}
/* 分享钮是原生 button（open-type=share）：重置 UA 边框/底色/宽度，视觉对齐相邻图标 act */
.v2-feed__share-btn {
  font-size: inherit; color: inherit;
  margin: 0; padding: 0;
  width: auto; min-width: 0;
  background: transparent; border: 0; border-radius: 0;
  line-height: 1;
  display: flex; align-items: center;
  &::after { border: 0; }
}
.v2-feed__retry { margin: 8rpx auto 0; width: 240rpx; }
.v2-feed__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }

/* ── 宽屏 Threads 式右侧面板（窄屏隐藏）── */
.v2-feed__aside { display: none; }
@media screen and (min-width: 900px) {
  .v2-feed__aside {
    display: flex;
    flex-direction: column;
    gap: 24rpx;
    position: fixed;
    top: 40px;
    right: 32px;
    width: 320px;
  }
  .v2-feed__aside-search {
    display: flex; align-items: center; gap: 14rpx;
    height: 84rpx; padding: 0 32rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    text { color: var(--feige-text-tertiary); font-size: 27rpx; }
  }
  .v2-feed__aside-search-icon { width: 32rpx; height: 32rpx; }
  .v2-feed__aside-panel {
    background: var(--feige-surface-muted);
    border-radius: 24rpx;
    padding: 28rpx;
    display: flex; flex-direction: column; gap: 8rpx;
  }
  .v2-feed__aside-title {
    font-size: 27rpx; font-weight: 800; color: var(--feige-text);
    padding: 8rpx 16rpx 16rpx;
  }
  .v2-feed__aside-item {
    display: flex; align-items: center; gap: 18rpx;
    padding: 18rpx 16rpx;
    border-radius: 16rpx;
    &:active { background: var(--feige-border); }
    text { font-size: 26rpx; font-weight: 600; color: var(--feige-text); }
  }
  .v2-feed__aside-ico {
    width: 52rpx; height: 52rpx; border-radius: 50%;
    background: var(--feige-bg);
    display: flex; align-items: center; justify-content: center;
  }
  .v2-feed__aside-glyph { width: 28rpx; height: 28rpx; }
}

/* ── 分享海报（H5）：canvas 合成的真图片，可长按/保存 ── */
.v2-feed__share-wrap { display: flex; flex-direction: column; }
.v2-feed__share-poster-img {
  width: 100%;
  border-radius: 16rpx;
  border: 1rpx solid var(--feige-border);
  margin-bottom: 16rpx;
}
.v2-feed__share-poster-loading {
  padding: 120rpx 0;
  text-align: center;
  font-size: calc(25rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
  margin-bottom: 16rpx;
}
.v2-feed__share-sub { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-weight: 400; }
</style>
