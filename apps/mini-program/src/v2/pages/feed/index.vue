<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════════════════════════════════════════════════════════════════
       页面三层结构（壳低代码 + 芯硬编码）：
         ① 顶部壳 v2-feed__shell-top  —— 可配区：当前硬编码默认布局（logo/搜索/发布），
                                        后续由低代码 PageHeader/BannerCarousel 替换渲染
         ② 业务芯 v2-feed__core      —— 硬编码：信息流列表（tab/话题行/帖子流/骨架/空错态），不动
         ③ 底部壳 v2-feed__shell-bottom —— 可配区：运营位插槽，后续由低代码 OperationSlot 渲染
       暗色模式一律走 --feige-* CSS 变量，不在壳层写死色值。
       ══════════════════════════════════════════════════════════════════ -->
  <view class="v2-feed feige-page">
    <!-- ── ① 顶部壳（可配区）：Threads 式极简顶栏——左侧标志字，右侧搜索；H5 底栏已有发布键，发布胶囊仅 weapp（原生 tabbar 尚无发布槽）。
         当前硬编码默认布局；壳区提取为独立 template 区块，后续整区替换为低代码 PageHeader 配置渲染。 -->
    <view class="v2-feed__shell-top">
      <!-- 低代码接管：编辑侧为 feed-slot 发布了区块 → 用 PageHeader/BannerCarousel 等块渲染；否则走硬编码顶栏 -->
      <view v-if="shellActive" class="v2-feed__shell-lowcode">
        <view
          v-for="region in shellRegions"
          :key="region.id"
          class="v2-feed__shell-region"
          :style="regionStyle(region.layout)"
        >
          <lowcode-node
            v-for="bound in region.nodes"
            :key="bound.node.id"
            :node="bound.node"
            :theme="lowcodeTheme"
            :resolve-asset="resolveShellAsset"
            @action="onShellAction"
            @render-issue="onShellRenderIssue"
            @form-field="onShellFormField"
            @navigate="onShellNavigate"
          />
        </view>
      </view>
      <view v-else class="v2-feed__topbar">
        <text class="v2-feed__logo">{{ t('mini.feed.logo') }}</text>
        <!-- 通栏搜索入口（项6）：圆角搜索框样式，非输入框——点按/聚焦即跳搜索页；
             真正的输入与三维 tab 在 /v2/pages-trade/search/index。 -->
        <view class="v2-feed__search-entry feige-press" @tap="openSearch">
          <view class="feige-i feige-i-search-gray v2-feed__search-entry-icon" />
          <text class="v2-feed__search-entry-ph">{{ t('mini.feed.searchPlaceholder') }}</text>
        </view>
        <view v-if="feigeWeappRuntime" class="v2-feed__publish-wrap">
            <view class="v2-feed__publish-pill feige-press" @tap="openPublish"><text>{{ t('mini.feed.publishCta') }}</text></view>
            <view v-if="publishBubbleVisible" class="v2-feed__publish-bubble feige-press" @tap="dismissPublishBubble">
              <text>{{ t('mini.onboarding.publishBubble') }}</text>
              <view class="v2-feed__publish-bubble-arrow" />
            </view>
          </view>
      </view>
    </view>

    <!-- 新手三步引导卡片（纯前端，本地标记控制；看完/跳过后不再显示） -->
    <OnboardingGuide />

    <!-- ── ② 业务芯（硬编码，不动）：tab 切换 + 话题行 + 帖子信息流（含骨架/空态/错态/翻页）── -->
    <view class="v2-feed__core">
    <view class="v2-feed__tabs">
      <view v-for="tab in TABS" :key="tab.key" class="v2-feed__tab" :class="{ 'v2-feed__tab--active': activeTab === tab.key }" @tap="switchTab(tab.key)">
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <!-- 话题入口（F1 顶部减法）：四宫格快捷入口已撤下——跑腿/二手是独立产品线，入口在"我的"与宽屏右侧面板；
         切校是身份动作，入口在"我的 → 切换学校"。信息流顶部只保留一个轻量话题行，不再用四张卡把首页变成导航页 -->
    <view class="v2-feed__topic-entry feige-press" @tap="openTopics">
      <view class="feige-i feige-i-trend-green v2-feed__topic-entry-icon" />
      <text class="v2-feed__topic-entry-label">{{ t('mini.feed.topics') }}</text>
      <text class="v2-feed__topic-entry-hint">{{ t('mini.feed.topicsHint') }}</text>
      <view class="feige-i feige-i-chevron-grayLight v2-feed__topic-entry-arrow" />
    </view>

    <!-- 骨架屏：首屏 loading 不再闪全屏 spinner，直接铺 4 帖骨架（头像圆块 + 标题条 + 正文条 + 图片块），
         用 --feige-surface-muted 浅灰块 + 轻微呼吸；与真实帖子同布局，数据到达后无缝替换 -->
    <view v-if="state === 'loading'" class="v2-feed__skeleton">
      <view v-for="n in 4" :key="n" class="v2-feed__post v2-feed__post--skeleton">
        <view class="v2-feed__post-avatar-col"><view class="v2-feed__sk v2-feed__sk-avatar" /></view>
        <view class="v2-feed__post-main">
          <view class="v2-feed__sk v2-feed__sk-line v2-feed__sk-line--head" />
          <view class="v2-feed__sk v2-feed__sk-line" />
          <view class="v2-feed__sk v2-feed__sk-line v2-feed__sk-line--short" />
          <view class="v2-feed__sk v2-feed__sk-media" />
        </view>
      </view>
    </view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-comment-gray"
      :title="activeTab === 'FOLLOWING' ? t('mini.feed.emptyFollowingTitle') : t('mini.feed.emptyRecommendTitle')"
      :copy="activeTab === 'FOLLOWING' ? t('mini.feed.emptyFollowingCopy') : t('mini.feed.emptyRecommendCopy')"
    >
      <button
        v-if="activeTab === 'FOLLOWING'"
        class="feige-button v2-feed__retry"
        @tap="switchTab('RECOMMEND')"
      >{{ t('mini.feed.goDiscover') }}</button>
      <button v-else class="feige-button v2-feed__retry" @tap="openPublish">{{ t('mini.feed.goPublish') }}</button>
    </FeigeEmpty>
    <view v-else id="feed-list" class="v2-feed__list">
      <!-- 顶部等高占位：回收掉的卡片由这块空盒撑住，页面高度与下方卡片位置都不变 -->
      <view v-if="spacerTop > 0" class="v2-feed__recycled" :style="{ height: `${spacerTop}px` }" />
      <!-- 局部 loading（F1-f）：切 Tab 拉取期间保留旧列表 + 顶部细刷新条，不闪全屏空白 -->
      <view v-if="refreshing" class="v2-feed__refreshing"><view class="v2-feed__refreshing-bar" /><text>{{ t('mini.misc.refreshRefreshing') }}</text></view>
      <view
        v-for="(item, index) in renderedItems"
        :key="item.id"
        class="v2-feed__post"
        :class="{
          'v2-feed__post--first': renderStart + index === 0,
          'v2-feed__post--selected': selectMode && selectedIds.includes(item.id),
        }"
        @longpress="onPostLongPress(item)"
        @tap="onCardTap(item)"
      >
        <!-- 批量模式的选中点：只在多选态出现，平时不占位 -->
        <view
          v-if="selectMode"
          class="v2-feed__select-dot"
          :class="{ 'v2-feed__select-dot--on': selectedIds.includes(item.id) }"
        >
          <text v-if="selectedIds.includes(item.id)" class="v2-feed__select-tick">✓</text>
        </view>
        <view class="v2-feed__post-avatar-col" @tap.stop="openAuthor(item)">
          <view class="feige-avatar feige-avatar--md" :class="{ 'v2-feed__avatar--img': cardOf(item).display.avatarSrc }">
            <image v-if="cardOf(item).display.avatarSrc" class="v2-feed__avatar-img" :src="cardOf(item).display.avatarSrc!" mode="aspectFill" />
            <template v-else>{{ cardOf(item).display.initial }}</template>
          </view>
        </view>
        <view class="v2-feed__post-main">
          <view class="v2-feed__post-head">
            <view class="v2-feed__post-id" @tap.stop="openAuthor(item)">
              <text class="v2-feed__author">{{ cardOf(item).display.name }}</text>
              <!-- 匿名 + 认证标（§3.6）：匿名时认证状态不展示（masked 行为保留） -->
              <view v-if="item.author?.verification === 'VERIFIED' && !cardOf(item).display.isAnonymous" class="feige-i feige-i-verified-blue v2-feed__verified" />
              <!-- 匿名小角标（§3.4）：灰色 pill，仿 pin-tag；persona 名本身已是化名，角标给"这是匿名内容"的明示 -->
              <text v-if="cardOf(item).display.isAnonymous" class="v2-feed__anon-tag">{{ t('mini.anon.badge') }}</text>
              <text v-if="cardOf(item).badge" class="v2-feed__pin-tag">{{ cardOf(item).badge }}</text>
              <!-- 内容状态标签（F3 §5.1 第 8 条）：学校信息流按租户收窄、逐条策略判定，
                   作者本人能在此看到自己未过审/已下架的内容。不加这枚标签，它们和已发布
                   的帖子长得一模一样——作者会以为"已经发出去了"。与详情/个人主页同一枚工具。 -->
              <text v-if="!isPublicContentState(item.state)" class="v2-feed__state-tag">{{ contentStateLabel(item.state) }}</text>
              <text class="v2-feed__post-time">· {{ relativeTimeOf(item.createdAt) }}</text>
            </view>
            <view class="v2-feed__post-more" @tap.stop="openCardMenu(item)"><view class="feige-i feige-i-more-gray v2-feed__post-more-icon" /></view>
          </view>
          <!-- 转发引用块（Threads 引用式转发）：列表摘要只带 repostOf ID，不嵌原帖作者/正文，
               故这里只渲染"@转发者 转发了一条帖子 + 查看原帖"的极简骨架，不编造原帖摘要 -->
          <view v-if="item.kind === 'REPOST'" class="v2-feed__repost-quote" @tap.stop="openDetail(item.id)">
            <view class="v2-feed__repost-quote-bar" />
            <view class="v2-feed__repost-quote-body">
              <text class="v2-feed__repost-quote-label">{{ cardOf(item).repostLabel }} {{ t('mini.tpl.reposted-a-post') }}</text>
              <text class="v2-feed__repost-quote-hint">{{ t('mini.tpl.view-original-post') }}</text>
            </view>
          </view>
          <text v-if="item.title" class="v2-feed__post-title">{{ item.title }}</text>
          <text class="v2-feed__post-body">{{ cardOf(item).body }}</text>
          <!-- 投票帖骨架：列表摘要恒不带 poll 计数（契约：poll 仅详情/写回执出口出现），
               未投票态一律渲染均匀灰条；计票与交互接详情后补 -->
          <view v-if="item.kind === 'POLL' && (item.pollOptions?.length ?? 0) > 0" class="v2-feed__poll" @tap.stop>
            <view v-for="(option, pi) in item.pollOptions" :key="pi" class="v2-feed__poll-option">
              <text class="v2-feed__poll-label">{{ option }}</text>
            </view>
          </view>
          <!-- 组局卡（组局 a1）：列表轻量摘要——组局标签 + 时间/地点 + 报名 x/y（满员如实标注）；
               报名动作只在详情页，卡片不打断信息流手势 -->
          <view v-if="item.kind === 'PARTY' && item.party" class="v2-feed__party" @tap.stop>
            <view class="v2-feed__party-head">
              <text class="v2-feed__party-tag">{{ t('mini.tpl.party') }}</text>
              <text v-if="cardOf(item).partyFull" class="v2-feed__party-state">{{ t('mini.tpl.full') }}</text>
              <text v-else class="v2-feed__party-count">{{ t('mini.tpl.signed-up') }} {{ item.party.signedUpCount }}/{{ item.party.capacity }}</text>
            </view>
            <view class="v2-feed__party-when">
              <view class="feige-i feige-i-clock-gray v2-feed__party-icon" /><text>{{ cardOf(item).partyWhen }}</text>
            </view>
            <view class="v2-feed__party-where">
              <view class="feige-i feige-i-location-gray v2-feed__party-icon" /><text>{{ item.party.location }}</text>
            </view>
          </view>
          <!-- 媒体（2026-10-09 实测 threads.com）：单图全宽按比例；多图为横向轮播（首图 88% 近全宽、
               下一张从右侧露边、首图带 1/N 计数胶囊）。媒体区双击点赞：单击 280ms 后跳详情，双击表态 + 心形爆裂。
               访问策略受限（accessGranted=false）：正文已替换为认证引导，媒体一并不渲染——否则图照发等于内容照看。 -->
          <view v-if="item.accessGranted !== false && cardOf(item).covers.length === 1" class="v2-feed__post-cover-wrap">
            <image class="v2-feed__post-cover" :src="cardOf(item).covers[0]" mode="aspectFill" lazy-load @tap.stop="onMediaTap(item)" @error="onMediaError(item, 0)" />
            <view v-if="burstIds.has(item.id)" class="v2-feed__burst"><view class="feige-i feige-i-heart-red v2-feed__burst-heart" /></view>
          </view>
          <view v-else-if="item.accessGranted !== false && cardOf(item).covers.length > 1" class="v2-feed__carousel">
            <scroll-view class="v2-feed__carousel-scroll" scroll-x :show-scrollbar="false">
              <view
                v-for="(url, i) in cardOf(item).covers"
                :key="i"
                class="v2-feed__carousel-cell"
                @tap.stop="onMediaTap(item)"
              >
                <image class="v2-feed__carousel-img" :src="url" mode="aspectFill" lazy-load @error="onMediaError(item, i)" />
                <view v-if="i === 0" class="v2-feed__carousel-counter">
                  <text>1/{{ cardOf(item).covers.length }}</text>
                </view>
              </view>
            </scroll-view>
            <view v-if="burstIds.has(item.id)" class="v2-feed__burst"><view class="feige-i feige-i-heart-red v2-feed__burst-heart" /></view>
          </view>
          <!-- 话题 chips（话题系统 a1）：列表出口回带解析后的话题名；tap 进话题流 -->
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
              <view class="feige-i v2-feed__act-icon" :class="[cardOf(item).liked ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-feed__act-icon--pop': cardOf(item).liked }]" />
              <text v-if="(item.stats?.reactionCount ?? 0) > 0" class="v2-feed__act-count" :class="{ 'v2-feed__act-count--liked': cardOf(item).liked }">{{ formatCount(item.stats?.reactionCount) }}</text>
            </view>
            <view class="v2-feed__act feige-press" @tap.stop="openDetail(item.id)">
              <view class="feige-i feige-i-comment-gray v2-feed__act-icon" />
              <text v-if="(item.stats?.commentCount ?? 0) > 0" class="v2-feed__act-count">{{ formatCount(item.stats?.commentCount) }}</text>
            </view>
            <!-- 转发（Threads ↻ 同位）：点按弹「转发」菜单，选转发立即执行 -->
            <view class="v2-feed__act feige-press" @tap.stop="openRepostSheet(item)">
              <view class="feige-i v2-feed__act-icon" :class="cardOf(item).reposted ? 'feige-i-repost-green' : 'feige-i-repost-gray'" />
              <text v-if="cardOf(item).repostCount > 0" class="v2-feed__act-count">{{ formatCount(cardOf(item).repostCount) }}</text>
            </view>
            <!-- 分享：两端统一弹分享面板（微信好友/朋友圈/保存海报/复制链接）。
                 weapp 的t('mini.tpl.wechat-friends')行是面板内 open-type=share 按钮（原生转发卡片携带本帖路径）；
                 H5 的微信/朋友圈走保存海报路径。图标为纸飞机（无托盘框，Threads 同款） -->
            <button class="v2-feed__act v2-feed__share-btn" @tap.stop="onShareTap(item)">
              <view class="feige-i feige-i-send-gray v2-feed__act-icon" />
            </button>
          </view>
        </view>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view><view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view><view v-else-if="!exhausted" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view><view v-else class="feige-more feige-more--end">{{ t('mini.tpl.you-are-up-to-date') }}</view>
    </view>
    </view><!-- /② 业务芯 -->

    <!-- ── ③ 底部壳（可配区）：运营位插槽，位于 tabbar 上方。
         当前为空占位 view（零高度、不占视觉）；低代码运营配置发布后，
         此区块由 LowcodeOperationSlot 渲染（活动卡/推广位/通知条），业务芯不感知。 -->
    <view class="v2-feed__shell-bottom">
      <view class="v2-feed__shell-slot" />
    </view>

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
        <text>{{ t('mini.common.searchAction') }}</text>
      </view>
      <view class="v2-feed__aside-panel">
        <text class="v2-feed__aside-title">{{ t('mini.tpl.campus-services') }}</text>
        <view class="v2-feed__aside-item" @tap="openErrand">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-bolt-indigo v2-feed__aside-glyph" /></view>
          <text>{{ t('mini.profile.errand') }}</text>
        </view>
        <view class="v2-feed__aside-item" @tap="openSecondhand">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-tag-indigo v2-feed__aside-glyph" /></view>
          <text>{{ t('mini.tpl.secondhand-finds') }}</text>
        </view>
        <view class="v2-feed__aside-item" @tap="goNotifications">
          <view class="v2-feed__aside-ico"><view class="feige-i feige-i-bell-indigo v2-feed__aside-glyph" /></view>
          <text>{{ t('mini.profile.notifications') }}</text>
        </view>
      </view>
    </view>
    <!-- 发布入口：二选一动作面板（发帖 / 发布组局）。
         （2026-10-24 组局发布闭环恢复：发布页已支持组局表单，kind=PARTY 不再是死链。） -->
    <feige-action-sheet
      :visible="publishSheetOpen"
      :actions="publishSheetActions"
      @select="onPublishPick"
      @close="publishSheetOpen = false"
    />

    <feige-action-sheet
      :visible="menuVisible"
      :actions="menuActions"
      @select="onMenuPick"
      @close="menuVisible = false"
    />

    <!-- 管理面板（长按帖子直出）：能力驱动、动作随条目状态取反、零级联（stagger=0）
         让它第一帧就能点；普通菜单里不再掺管理动作，普通用户也永远看不到这组 key。 -->
    <FeigeActionSheet
      :visible="adminSheetVisible"
      :actions="adminSheetActions"
      :stagger="0"
      @select="onAdminSheetPick"
      @close="adminSheetVisible = false"
    />

    <!-- 批量处置（多选）：底部条只在多选态出现；动作走第二份 sheet，避免菜单过长 -->
    <view v-if="selectMode" class="v2-feed__batch-bar">
      <text class="v2-feed__batch-count">{{ t('mini.tpl.batch-selected', { p1: selectedCount }) }}</text>
      <view class="v2-feed__batch-exit feige-press" @tap="exitBatchMode">{{ t('mini.tpl.batch-exit') }}</view>
      <view
        class="v2-feed__batch-go feige-press"
        :class="{ 'v2-feed__batch-go--disabled': selectedCount === 0 || batchBusy }"
        @tap="selectedCount > 0 && !batchBusy && (batchSheetVisible = true)"
      >{{ batchBusy ? t('mini.common.submitting') : t('mini.tpl.batch-dispose') }}</view>
    </view>

    <FeigeActionSheet
      :visible="batchSheetVisible"
      :actions="batchActions"
      :stagger="0"
      @select="onBatchPick"
      @close="batchSheetVisible = false"
    />

    <!-- 撤销条（处置后 6s 内可回滚）：比每次弹确认框少一次打断，且真的能救回误操作 -->
    <view v-if="undoState" class="v2-feed__undo feige-press" @tap="runUndo">
      <text class="v2-feed__undo-text">{{ undoState.text }}</text>
      <text class="v2-feed__undo-action">{{ t('mini.common.undo') }}</text>
    </view>

    <!-- 禁言时长子菜单：主菜单选「禁言用户」后弹出（FeigeActionSheet 只支持扁平动作，
         子菜单用第二份 sheet 承接，选中时长后才真正调 adminMuteUser） -->
    <FeigeActionSheet
      :visible="muteSheetVisible"
      :actions="muteSheetActions"
      @select="onMuteDurationPick"
      @close="muteSheetVisible = false"
    />

    <!-- 收藏选夹面板（P3-5）：收藏前显式选目标夹/新建，不再静默落进第一个夹 -->
    <FavoriteFolderSheet
      :visible="favoriteSheetOpen"
      @close="favoriteSheetOpen = false"
      @select="onFavoriteFolderSelected"
    />

    <!-- 转发附言面板（运行后端要求转发必带附言）：Threads 引用式转发口径 -->
    <FeigeBottomSheet :visible="repostSheetOpen" :title="t('mini.tpl.repost-to-my-profile')" @close="repostSheetOpen = false">
      <textarea v-model="repostComment" placeholder-class="feige-ph"
        cursor-spacing="20"
        class="feige-textarea"
        :maxlength="2000"
        :placeholder="t('mini.tpl.add-a-note')"
        :disabled="repostSubmitting"
      />
      <button
        class="feige-button feige-button--block v2-feed__repost-submit"
        :disabled="repostSubmitting || !repostComment.trim()"
        @tap="confirmRepost"
      >{{ repostSubmitting ? t('mini.tpl.reposting') : t('mini.tpl.confirm-repost') }}</button>
    </FeigeBottomSheet>

    <!-- 「为什么看到这条」（F1-h）：规则化解释，不编造个性化话术 -->
    <FeigeBottomSheet :visible="whyVisible" :title="t('mini.tpl.why-you-see-this')" @close="whyVisible = false">
      <view class="v2-feed__why">
        <text class="v2-feed__why-text">{{ whyText }}</text>
        <text class="v2-feed__why-note">{{ t('mini.tpl.the-feed-is-not-personalized-published-campus-co') }}</text>
      </view>
    </FeigeBottomSheet>

    <!-- 举报向导（Threads 对齐）：分类 → 确认 → 提交（提交后平台核实处理） -->
    <FeigeBottomSheet :visible="reportSheetOpen" :title="t('mini.tpl.report-this-content')" @close="closeReportSheet">
      <template v-if="reportPickedReason === null">
        <view
          v-for="item in REPORT_REASONS"
          :key="item.value"
          class="feige-sheet__item"
          @tap="reportPickedReason = item.value"
        >
          <view class="feige-i feige-i-flag-red feige-sheet__icon" />
          <text class="feige-sheet__label">{{ reasonText(item.value) }}</text>
        </view>
      </template>
      <template v-else>
        <text class="v2-feed__report-confirm-text">{{ t('mini.tpl.report') }}{{ reportReasonLabel }}{{ t('mini.tpl.for-this-content-the-platform-will-verify-after-') }}</text>
        <!-- 补充说明（契约 ReportCreateRequest.detail，可空；服务端按 500 码点判定超限 400）：
             前端按码点截断，不发明上限外的规则；留空即只按原因提交。 -->
        <textarea v-model="reportDetail" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-feed__report-detail"
          :maxlength="REPORT_DETAIL_MAX_CODEPOINTS"
          :placeholder="t('mini.feed.reportDetailPlaceholder')"
        />
        <text class="v2-feed__report-detail-count">{{ reportDetailCount }}/{{ REPORT_DETAIL_MAX_CODEPOINTS }}</text>
        <button
          class="v2-feed__report-submit"
          :disabled="reportSubmitting"
          @tap="submitFeedReport"
        >{{ reportSubmitting ? t('mini.common.submitting') : t('mini.tpl.submit-report') }}</button>
      </template>
    </FeigeBottomSheet>

    <!-- 分享海报（H5）：帖子卡 + 二维码（码内容=本帖详情 H5 链接），扫码直达帖子与评论；
         weapp 不经此弹层——分享钮 open-type=share 直走原生转发卡片 -->
    <FeigeBottomSheet :visible="shareSheetOpen" :title="t('mini.tpl.share-this-post')" @close="closeShareSheet">
      <view v-if="shareSheetItem" class="v2-feed__share-wrap">
        <!-- 用户拍板的三选项结构：微信好友 / 朋友圈 / 保存海报。
             weapp：微信好友=面板内 open-type=share 原生转发按钮（转发卡片携带本帖路径）；
             朋友圈=右上角菜单引导（showShareMenu 已开启）；保存海报=canvas 出图存相册。
             H5：微信/朋友圈统一走"保存海报"路径（海报带帖子二维码，存图后发送/发布即达），
             如实标注不伪装原生分享。 -->
        <button v-if="isWeapp" open-type="share" class="feige-sheet__item v2-feed__share-sheet-btn">
          <view class="feige-i feige-i-message-gray feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.wechat-friends') }}</text>
        </button>
        <view v-else class="feige-sheet__item" @tap="savePosterImage">
          <view class="feige-i feige-i-message-gray feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.wechat-friends') }}<text class="v2-feed__share-sub"> {{ t('mini.tpl.send-after-saving-the-poster') }}</text></text>
        </view>
        <view class="feige-sheet__item" @tap="onMomentsTap">
          <view class="feige-i feige-i-trend-green feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.moments') }}<text class="v2-feed__share-sub"> · {{ isWeapp ? t('mini.tpl.tap-at-top-right-share-to-moments') : t('mini.tpl.save-the-poster-then-post') }}</text></text>
        </view>
        <view class="feige-sheet__item" @tap="_savePoster">
          <view class="feige-i feige-i-image-gray feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.save-poster') }}</text>
        </view>
        <view class="feige-sheet__item" @tap="copyShareLink">
          <view class="feige-i feige-i-share-gray feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.copy-link') }}</text>
        </view>
        <!-- weapp 海报：canvas 2d 现画现存（预览即产物）；H5 海报为 data URL 图片 -->
        <canvas v-if="isWeapp" id="sharePosterCanvas" type="2d" class="v2-feed__share-poster-canvas" />
        <image v-else-if="sharePosterDataUrl" class="v2-feed__share-poster-img" :src="sharePosterDataUrl" mode="widthFix" />
        <view v-else class="v2-feed__share-poster-loading">{{ t('mini.tpl.generating-poster') }}</view>
      </view>
    </FeigeBottomSheet>
    <!-- 底部第二运营位（feed-bottom-slot）：独立发布，未发布为空，不改变现有页面 -->
    <LowcodeShell page-key="feed-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
import { forumDraftScope } from '../../stores/forum-draft-owner'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { syncTabBar } from '../../shared/tabbar-sync'
import { mapWithConcurrency, uniqueInOrder } from '../../shared/concurrency'

/**
 * V2 首页瀑布流（Threads 式排版：无边框流式帖子 + 图标操作行 + 相对时间）。
 * 互动口径（契约事实）：Content/FeedItem 不携带本人表态状态与表态 ID，
 * 点赞只能乐观更新 + 失败回滚；react 成功返回的 Reaction.id 存在本页会话内，
 * 用于本页会话内的取消赞（removeReaction）。重新进入页面后"已赞"状态以服务端为准（当前无法查询）。
 * 匿名/脱敏作者的 authorId 是稳定别名 ID，不代表真实用户，不提供用户主页跳转。
 */
import { computed, defineAsyncComponent, onMounted, onUnmounted, provide, reactive, ref, shallowRef } from 'vue'
import Taro, { useDidShow, usePageScroll, usePullDownRefresh, useReachBottom, useShareAppMessage } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
// qrcode（~35KB min）仅在分享海报时按需动态 import，不进 feed 主包 chunk。
import { addFavoriteItem, deleteContent, feedPager, getMediaDownloadUrl, getMediaDownloadUrls, react, removeReaction, repostContent, reportContent, type Content } from '../../services/api/content'
import { V2ApiError, type CursorPager } from '../../services/api/client'
import { me } from '../../services/api/identity'
// R-15 第二刀：登录态只读消费 session store（不写 storage、不改变数据获取逻辑）。
import { useSessionStore } from '../../stores/session'
import { errorTextOf, formatCount, relativeTimeCn as relativeTimeOf, studentVerifyGuideText, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromProfile } from '../shared/account-restriction'
import { contentDetailPath, contentStateLabel, isPublicContentState } from '../shared/content-status'
import { recallFeedScroll, rememberFeedScroll } from '../shared/feed-scroll-memory'
import { decideRecycle, RECYCLE_WINDOW_CHUNKS } from '../shared/list-window'
import { buildShareLink } from '../../shared/share-link'
import { copyFailureHint, copyText } from '../../shared/clipboard'
// 匿名展示统一口径（§3.4/§4.6）：persona 名/卡通头像/可互动守卫全走共享 helper
import { authorDisplay, canInteractWithAuthor, type AuthorDisplayLabels } from '../../shared/anonymous-display'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeActionSheet, { type SheetAction } from '../shared/FeigeActionSheet.vue'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import FavoriteFolderSheet from '../shared/FavoriteFolderSheet.vue'
import { REPORT_REASONS, reportReasonLabel as reasonText, type ReportReasonValue } from '../shared/report-reasons'
import { isReportInCooldown, markReportSubmitted } from '../shared/report-guard'
import ReactionPanel from '../shared/ReactionPanel.vue'
import { REACTIONS, reactionKey, type ReactionKind } from '../shared/reactions'
import { loadReactionKindSettings, type ReactionKindSettings, DEFAULT_PUBLIC_KINDS } from '../shared/reaction-kinds'
import { hideContentId, loadHiddenContentIds } from '../shared/hidden-contents'
import { setAdminRole } from '../shared/admin-mode'
import { can } from '../shared/abilities'
import { adminReason } from '../shared/admin-reasons'
import { showReasonModal } from '../shared/editable-modal'
import { alertAccountRestrictionOnEnter } from '../shared/account-restriction'
import OnboardingGuide from '../shared/OnboardingGuide.vue'
import { dismissPublishBubble, publishBubbleVisible } from '../../shared/onboarding'
// ── 顶部壳低代码化（pageKey=feed-slot）：编辑侧下发区块后接管①顶部壳；
// 未发布 / 拉取失败 / 校验未过 → regions 为空，完全沿用下面的硬编码顶栏，功能与样式零变化。
// 低代码组件库（32 个块）只在编辑侧真发布了 feed-slot 时才需要：
// 用异步组件 + 动态 import，避免把整库打进首页入口（实测静态引入会把入口从 731KB 顶到 1.15MiB）。
// v-if 为 false 时组件不渲染 → 该 chunk 根本不下载。
const LowcodeNode = defineAsyncComponent(() => import('../../lowcode/render/LowcodeNode.vue'))
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { LOWCODE_PENDING_ACTIONS_KEY } from '../../lowcode/render/pending-actions'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'
import { reportRenderError } from '../../shared/error-reporter'
// 海报共享绘制原语（方向 A · 2026-10-28）：本页帖子海报与二手商品海报共用同一组
// 常量/换行/QR 矩阵/保存流程；坐标与尺寸已由 index.weapp.spec.ts 锁定，不得改。
import {
  POSTER_H,
  POSTER_W,
  paintBrandHeader,
  paintQrFallbackText,
  paintQrGuide,
  paintQrMatrix,
  posterQrY,
  wrapPosterBody,
  type PosterCtx,
} from '../../shared/poster/poster-shared'
import { downloadH5Poster, saveWeappCanvasPoster } from '../../shared/poster/poster-save'
import { resolvePosterQrSource } from '../../shared/poster/poster-qr'
import { refreshWeappNotifDot } from '../../shared/tabbar-badge'
import {
  adminBanUser,
  adminBatchContentAction,
  adminDeleteContent,
  adminFeatureContent,
  adminHideContent,
  adminMuteUser,
  adminPinContent,
  adminRestoreContent,
  adminUnfoldContent,
  MUTE_DURATION_LABEL_KEYS,
  muteDurationLabel,
  type MuteDuration,
} from '../../services/api/admin'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.tpl.square')
const sessionStore = useSessionStore()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// ── ①顶部壳低代码（pageKey=feed-slot）──
// 只有编辑侧真发布了该 pageKey 的区块才接管顶栏；任何异常都回落硬编码，首页不可能因此白屏。
const lowcodeShell = useLowcodePage('feed-slot', {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform: taroActionPlatform(),
  onRenderIssue: (issue, context) => reportRenderError(context.pageKey, context.releaseId, issue),
})
// 直接渲染 LowcodeNode，不经过 LowcodeShell；同一 page 的进行中集合要在这里给节点。
provide(LOWCODE_PENDING_ACTIONS_KEY, lowcodeShell.pendingActionIds)
const shellRegions = lowcodeShell.regions
const lowcodeTheme = lowcodeShell.theme
const shellActive = computed(() => shellRegions.value.length > 0)
function resolveShellAsset(assetId: string): string | Promise<string> {
  return resolveLowcodeAsset(assetId)
}
function onShellAction(payload: { actionId: string; item?: Record<string, unknown> }): void {
  if (payload.item === undefined) lowcodeShell.runAction(payload.actionId)
  else lowcodeShell.runAction(payload.actionId, payload.item)
}
function onShellRenderIssue(issue: { kind: string; message: string }): void {
  lowcodeShell.reportRenderIssue(issue)
}
function onShellFormField(payload: { key: string; value: string }): void {
  lowcodeShell.setFormField(payload.key, payload.value)
}
function onShellNavigate(payload: { url: string }): void {
  void Taro.navigateTo({ url: payload.url })
}

const TABS = [{ key: 'RECOMMEND', label: t('mini.tpl.for-you') }, { key: 'HOT', label: t('mini.tpl.hot') }, { key: 'FOLLOWING', label: t('mini.common.followingLabel') }, { key: 'SCHOOL', label: t('mini.tpl.campus') }] as const
type TabKey = (typeof TABS)[number]['key']
const state = ref<PagePhase>('loading'); const errorText = ref(''); const errorKind = ref<PageErrorKind>('error'); const activeTab = ref<TabKey>('RECOMMEND')
/** 列表项本地视图：在服务端 Content 上折叠会话内表态态（__liked/__reposted）。
 *  shallowRef + 不可变更新：点赞/转发只替换这一条卡片对象引用，其余项引用不变，
 *  v-for diff 只重渲该卡片，setData 只下发变更卡片路径（不再整列表重渲）。 */
type FeedItem = Content & { __liked?: boolean; __reposted?: boolean }
const items = shallowRef<FeedItem[]>([])
/**
 * 分批渲染（P2-1 第三步，缓解而非虚拟化）：items 可以攒到几百条（翻十几页 + 切 Tab 回填），
 * 但微信端每张卡片都是真实节点，一次渲染 300 张就是上千节点 + 一次上千个节点的 diff。
 *
 * 这里只把"模板上挂多少个"截到 RENDER_CHUNK，滚到已渲染区尾部再放行下一批：
 * - 首帧只渲染 60 张，从详情页返回/切 Tab 回填时不再整列表重渲；
 * - 未渲染的条目仍在 `items` 里（翻页、去重、撤销、乐观更新口径完全不变），只是不上屏；
 * - 滚过渲染区尾部（由 schedulePrefetch 实测的列表高度判定）就 +60。
 *
 * **这不是虚拟列表**：已经渲染过的卡片不会回收，往下滚到第 300 条时 DOM 仍然是 300 张。
 * 真正的回收要换 `scroll-view` + 绝对定位 + 测高，属另一处骨架改造（见文档 §5.3）。
 */
const RENDER_CHUNK = 60
/**
 * 每页条数（P2-1）：从 10 提到 20。
 *
 * 滚动体感的最大来源不是算得快不快，而是**每次翻页要等一次往返**：10 条一页时滑两屏就撞上
 * 一次加载态，翻页条一闪、后面的卡跟着跳。20 条一页把往返次数砍半。它与渲染上限是两个
 * 独立旋钮——`RENDER_CHUNK` 管"一次挂多少张上屏"，这里只管"一次要多少条数据"，所以首帧
 * 并没有变重。代价是单次响应体变大（摘要在契约里已截断，增量在十几 KB 级）。
 */
const FEED_PAGE_SIZE = 20
const renderLimit = ref(RENDER_CHUNK)
/**
 * 顶部回收（P2-1 的第三方案，亦即"不跳位置的回收"）：
 *
 * 分批渲染只管"往下放"，滚到第 300 条时 DOM 仍是 300 张——长列表往回翻找某帖再长按处置，
 * 每帧都要背着 300 张卡做 diff，处置面板的响应就被拖钝了。
 *
 * 这里在**窗口起点之前**留一条等高占位：回收掉顶部 60 张时，把这 60 张的**实测高度**累加成
 * 一条 spacer，页面总高度不变、下面每张卡的 y 坐标不变，所以**滚动位置不需要补偿**——
 * 换成"回收后再 pageScrollTo 补偿"会出现一次可见跳动，而跳动正落在管理员找帖的那一下，
 * 跳一下就可能点错行。
 *
 * 与真正的虚拟列表的区别：底部尚未放行的条目不做占位（仍按 `RENDER_CHUNK` 一批批放行），
 * 所以并不追求"DOM 永远只有一屏"；它只保证**已经滑过去的部分不再占 DOM**。
 */
const renderStart = ref(0)
const spacerTop = ref(0)
/** 上次实测时间：回收需要全窗口矩形查询，节流到 500ms 一次。 */
let lastRecycleAt = 0
const renderedItems = computed(() => items.value.slice(renderStart.value, renderStart.value + renderLimit.value))
const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false)
let pager: CursorPager<Content> | null = null
let loadGeneration = 0
/** F1-f：切 Tab 保留局部滚动位置与各自列表。缓存 = 每个 tab 的 items/翻页器/到底标志；
 *  滚动位置**不在这里**——它必须跨页面实例存活（H5 深链接返回会重建 feed），见 feed-scroll-memory。 */
interface TabSnapshot { items: FeedItem[]; pager: CursorPager<Content> | null; exhausted: boolean }
const tabSnapshots: Partial<Record<TabKey, TabSnapshot>> = {}
/** 局部 loading：拉取期间保留旧列表 + 顶部刷新条，区别于整页 loading 的空白闪断。 */
const refreshing = ref(false)
/** 本实例首屏是否已落定（成功或失败都算）：决定 useDidShow 该立刻还位置还是交给 settleScrollRestore。 */
let firstLoadSettled = false
/**
 * 待还期。**初值 true**：首屏落定前一律不采信滚动事件。两种脏数据都靠它挡住——
 * ① 新实例此刻只有加载骨架，任何 scrollTop 都是骨架的产物，不是用户的位置；
 * ② 平台在重建后可能先抛一个 scrollTop=0，照记就会把待还的位置抹掉，
 *    于是这次还原变成"静默无效"（看着有代码、实际永远不生效）。
 */
let restorePending = true
/** 预取水位（P2-1）：滚过这条线提前拉下一页；0 = 不预取（未测量/已到底/切换中）。 */
let prefetchAt = 0
/** 已渲染列表的实测高度与视口高度：分批渲染放行与预取水位共用同一份测量结果。 */
let listHeight = 0
let viewportHeight = 667

/** 把当前 tab 记住的位置还回去；无论有没有位置可还都要结算 restorePending（否则记账被永久关掉）。 */
function applyRememberedScroll(): void {
  restorePending = false
  const scrollTop = recallFeedScroll(activeTab.value)
  if (scrollTop <= 0) return
  // 分批渲染与"还回原位"天然冲突：只挂了 60 张卡时页高不够，pageScrollTo 会被夹到渲染区底部，
  // 看着"回到了某个位置"其实是还错了地方。要还到深处就先全部挂出来——这一渲染本来就是
  // "从详情页返回"的那一次，代价与改动前相同（改动前也是全渲染），不是新增开销。
  if (renderLimit.value < items.value.length) renderLimit.value = items.value.length
  // 回收状态一并清掉：占位会顶住顶部，pageScrollTo 的坐标是按"整页原点"算的，
  // 留着 spacer 就等于把目标位置整体下移了一段（还位置偏差正好等于占位高度）。
  renderStart.value = 0
  spacerTop.value = 0
  void Promise.resolve(Taro.pageScrollTo?.({ scrollTop, duration: 0 })).catch(() => undefined)
}

/**
 * 首屏落定后结算一次挂起的待还。失败态没有列表可还、位置也已作废，但**必须**结算掉
 * `restorePending`：不然一次加载失败会把滚动记账永久关闭（用户之后怎么滚都记不下位置）。
 */
function settleScrollRestore(): void {
  firstLoadSettled = true
  if (!restorePending) return
  if (state.value === 'error') { restorePending = false; return }
  applyRememberedScroll()
}
// 「没兴趣」本地隐藏集合（P3-4）：加载/追加时按它过滤，刷新不再复现；设备本地、上限 300 条
const hiddenIds = shallowRef<Set<string>>(new Set())
// 会话内反应表：`${contentId}:${kind}` → react 返回的 Reaction.id（LIKE 与四档语义回应同表）；
// 契约无"我是否表态过"读端点，跨页面/重进后以服务端为准。渲染态折叠进卡片 __liked 本地标志。
const reactionIds = shallowRef<Record<string, string>>({})
const likeSubmittingIds = new Set<string>()
const coverUrls = shallowRef<Record<string, string>>({}); let coverGeneration = 0
const selfUserId = ref('')

/** 卡片管理菜单（Threads 式底部抽屉）：复制链接/收藏/不感兴趣/为什么看到/举报；自己的帖子提供删除。 */
const menuVisible = ref(false)
const menuTarget = ref<Content | null>(null)
const menuActions = computed<SheetAction[]>(() => {
  const own = menuTarget.value && isOwnPost(menuTarget.value)
  // 管理动作**不再**混进这张普通菜单（12 项级联到 550ms，且对普通用户是噪音）。
  // 管理动作走长按独立的 {@link adminSheetActions}，见下方"管理面板"。
  return [
    { key: 'copy', get label() { return t('mini.enums.data.copy-link') }, icon: 'feige-i-share-gray' },
    { key: 'favorite', label: t('mini.common.favorite'), icon: 'feige-i-star-gray' },
    { key: 'hide', label: t('mini.tpl.not-interested'), icon: 'feige-i-warn-gray' },
    // F1-h：推荐流可解释性入口（第一期规则化原因，不要求 ML 模型）
    { key: 'why', get label() { return t('mini.enums.data.why-you-see-this') }, icon: 'feige-i-search-gray' },
    ...(own ? [{ key: 'delete', label: t('mini.common.delete'), icon: 'feige-i-trash-red', danger: true }] : [{ key: 'report', label: t('mini.common.report'), icon: 'feige-i-flag-red', danger: true }]),
  ]
})

// ---------- 管理面板（长按直出，能力驱动） ----------
// 与普通菜单彻底分离：普通用户永远看不到这组动作；有权限的人长按帖子即出，
// 且按"条目当前状态"给出**反向**动作（置顶↔取消置顶、加精↔取消加精、折叠↔取消折叠、
// 删除↔恢复），修掉审查 P0-2 的"只能单向操作、刷新后无从恢复"。
const adminSheetVisible = ref(false)
const adminSheetTarget = ref<Content | null>(null)

/** 本会话内的处置乐观标记：列表契约不下发 isPinned/featured/folded，操作后靠它翻出反向动作。 */
interface AdminPatch { pinned?: boolean; featured?: boolean; folded?: boolean; removed?: boolean }
const adminPatches = reactive<Record<string, AdminPatch>>({})

/** 处置理由（进 operation_audit，给人看；不再用统一的一句话把审计压平）。 */

/** 防连点：同一帖子同一动作只允许一次在途请求（长按面板容易连点）。 */
const adminInflight = new Set<string>()

function adminPatchOf(item: Content): AdminPatch {
  return adminPatches[item.id] ?? {}
}

/** 当前条目可用的管理动作（按权限 + 当前状态动态生成）。 */
function adminActionsOf(item: Content): SheetAction[] {
  const patch = adminPatchOf(item)
  const actions: SheetAction[] = []
  if (can('forum.contents')) {
    if (patch.removed) {
      actions.push({ key: 'admin-restore', label: t('mini.tpl.restore-post'), icon: 'feige-i-lock-gray' })
    } else {
      actions.push(patch.folded
        ? { key: 'admin-unfold', label: t('mini.tpl.unfold-post'), icon: 'feige-i-lock-gray' }
        : { key: 'admin-hide', label: t('mini.enums.data.hide-post'), icon: 'feige-i-lock-gray' })
      actions.push({ key: 'admin-delete', label: t('mini.enums.data.delete-post'), icon: 'feige-i-trash-red', danger: true })
      actions.push(patch.pinned
        ? { key: 'admin-unpin', label: t('mini.tpl.unpin-post'), icon: 'feige-i-trend-green' }
        : { key: 'admin-pin', label: t('mini.enums.data.pin-post'), icon: 'feige-i-trend-green' })
      actions.push(patch.featured
        ? { key: 'admin-unfeature', label: t('mini.tpl.unfeature-post'), icon: 'feige-i-star-gold' }
        : { key: 'admin-feature', label: t('mini.enums.data.feature-post'), icon: 'feige-i-star-gold' })
    }
  }
  // 匿名/脱敏作者的 authorId 是别名，不承载真实用户——禁言/拉黑/查看主页对它无意义。
  if (can('users.act') && canOpenAuthor(item)) {
    actions.push(
      { key: 'admin-mute', label: t('mini.common.muteUser'), icon: 'feige-i-clock-orange' },
      { key: 'admin-ban', label: t('mini.common.blacklistUser'), icon: 'feige-i-warn-red', danger: true },
      { key: 'admin-view-user', label: t('mini.enums.data.view-profile'), icon: 'feige-i-user-gray' },
    )
  }
  // 多选批量处置：仍从长按进来（不在信息流顶部放常驻管理按钮，避免昭示管理员身份）。
  if (can('forum.contents')) {
    actions.push({ key: 'admin-batch', label: t('mini.tpl.batch-select'), icon: 'feige-i-check-gray' })
  }
  return actions
}

const adminSheetActions = computed<SheetAction[]>(() => {
  const target = adminSheetTarget.value
  return target ? adminActionsOf(target) : []
})

// ---------- 批量处置（多选）----------
//
// 端点 POST /api/v2/admin/content/batch-action（契约 adminContentBatchAction）：1~100 条，
// 逐条执行、失败收进 failedIds（**不整批回滚**），所以结果必须按 successCount/failedIds 如实播报。
// 入口仍在长按菜单里（不在信息流顶部挂常驻按钮），避免把"这个号是管理员"写在列表上。
const selectMode = ref(false)
const selectedIds = ref<string[]>([])
const batchSheetVisible = ref(false)
const batchBusy = ref(false)
const selectedCount = computed(() => selectedIds.value.length)

const BATCH_ACTIONS = ['delete', 'restore', 'pin', 'unpin'] as const
type BatchAction = typeof BATCH_ACTIONS[number]

const batchActions = computed<SheetAction[]>(() => [
  { key: 'delete', label: t('mini.tpl.batch-delete'), icon: 'feige-i-trash-red', danger: true },
  { key: 'restore', label: t('mini.tpl.batch-restore'), icon: 'feige-i-lock-gray' },
  { key: 'pin', label: t('mini.tpl.batch-pin'), icon: 'feige-i-trend-green' },
  { key: 'unpin', label: t('mini.tpl.batch-unpin'), icon: 'feige-i-trend-green' },
])

/** 具体理由：批量动作按动作给不同审计句，不用一句"批量处置"把审计压平。 */
const BATCH_REASON_KEY: Record<BatchAction, Parameters<typeof adminReason>[1]> = {
  delete: 'delete', restore: 'restore', pin: 'pin', unpin: 'unpin',
}

function enterBatchMode(seedId?: string): void {
  if (!can('forum.contents')) return
  selectMode.value = true
  selectedIds.value = seedId ? [seedId] : []
  void Taro.vibrateShort?.()
}

function exitBatchMode(): void {
  selectMode.value = false
  selectedIds.value = []
  batchSheetVisible.value = false
}

function toggleSelect(id: string): void {
  selectedIds.value = selectedIds.value.includes(id)
    ? selectedIds.value.filter((entry) => entry !== id)
    : [...selectedIds.value, id]
}

/** 卡片点击在批量模式下改为"选中/取消选中"，不跳详情（避免误触把长按选择打散）。 */
function onCardTap(item: Content): void {
  if (selectMode.value) {
    toggleSelect(item.id)
    return
  }
  openDetail(item.id)
}

async function onBatchPick(action: string): Promise<void> {
  batchSheetVisible.value = false
  if (!selectMode.value || !BATCH_ACTIONS.includes(action as BatchAction) || batchBusy.value) return
  const ids = [...selectedIds.value]
  if (ids.length === 0) return
  const confirmed = await showReasonModal(
    t('mini.tpl.batch-confirm-title'),
    t('mini.tpl.batch-confirm-body', { p1: ids.length }),
    t('mini.tpl.admin-reason-editable-hint'),
  )
  if (!confirmed.confirm) return
  const key = action as BatchAction
  batchBusy.value = true
  try {
    const receipt = await adminBatchContentAction({
      action: key,
      ids,
      reason: confirmed.text || adminReason(t, BATCH_REASON_KEY[key]),
    })
    const failed = receipt.failedIds?.length ?? 0
    if (failed === 0) {
      feigeToast(t('mini.tpl.batch-done', { p1: receipt.successCount }))
    } else {
      feigeToast(t('mini.tpl.batch-partial', { p1: receipt.successCount, p2: failed }))
    }
    if (key === 'delete') {
      const failedIds = new Set(receipt.failedIds ?? [])
      items.value = items.value.filter((entry) => !ids.includes(entry.id) || failedIds.has(entry.id))
    }
    exitBatchMode()
    // 成功的那些已在服务端落库：静默回源刷新（按 id 合并，不清空已翻页的尾部）
    void load({ silent: true })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    batchBusy.value = false
  }
}

function onPostLongPress(item: Content): void {
  // 批量模式下长按不再弹管理菜单：点按已经在选中/取消，长按再弹菜单会让多选状态失控
  if (selectMode.value) {
    toggleSelect(item.id)
    return
  }
  if (adminActionsOf(item).length === 0) {
    openCardMenu(item)
    return
  }
  void Taro.vibrateShort?.()
  adminSheetTarget.value = item
  adminSheetVisible.value = true
}

// ---------- 撤销条（处置后 6s 内可一键回滚；比"确认弹窗"少了每次的打断） ----------
const undoState = ref<{ text: string; run: () => Promise<void> } | null>(null)
let undoTimer: ReturnType<typeof setTimeout> | null = null

function showUndo(text: string, run: () => Promise<void>): void {
  if (undoTimer) clearTimeout(undoTimer)
  undoState.value = { text, run }
  undoTimer = setTimeout(() => { undoState.value = null }, 6000)
}

async function runUndo(): Promise<void> {
  const entry = undoState.value
  undoState.value = null
  if (!entry) return
  try {
    await entry.run()
    feigeToast(t('mini.tpl.restored'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  }
}

/** 写审计并收敛 UI：成功后落乐观标记 + 给撤销入口；失败把服务端原因原样上屏。 */
async function commitAdminAction(
  item: Content,
  key: string,
  call: () => Promise<unknown>,
  patch: AdminPatch,
  successText: string,
  undoCall?: () => Promise<unknown>,
): Promise<void> {
  const lock = `${item.id}:${key}`
  if (adminInflight.has(lock)) return
  adminInflight.add(lock)
  try {
    await call()
    Object.assign(adminPatches[item.id] ?? (adminPatches[item.id] = {}), patch)
    if (patch.removed) items.value = items.value.filter((entry) => entry.id !== item.id)
    feigeToast(successText)
    if (undoCall) {
      showUndo(successText, async () => {
        await undoCall()
        Object.assign(adminPatches[item.id] ?? (adminPatches[item.id] = {}), { removed: false, folded: false })
      })
    }
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    adminInflight.delete(lock)
  }
}

async function onAdminSheetPick(key: string): Promise<void> {
  const item = adminSheetTarget.value
  adminSheetVisible.value = false
  if (!item) return
  const id = item.id
  if (key === 'admin-batch') {
    enterBatchMode(id)
    return
  }
  if (key === 'admin-hide') {
    await commitAdminAction(item, key, () => adminHideContent(id, adminReason(t, 'fold')), { folded: true },
      t('mini.tpl.post-hidden'), () => adminUnfoldContent(id, adminReason(t, 'unfold')))
    return
  }
  if (key === 'admin-unfold') {
    await commitAdminAction(item, key, () => adminUnfoldContent(id, adminReason(t, 'unfold')), { folded: false },
      t('mini.tpl.unfolded'))
    return
  }
  if (key === 'admin-delete') {
    // 确认与理由合一：可编辑确认框里写一句（留空则用默认理由），不额外多一层弹窗
    const confirmed = await showReasonModal(
      t('mini.tpl.deleted-by-admin'),
      t('mini.tpl.this-cannot-be-undone-delete-this-post'),
      t('mini.tpl.admin-reason-editable-hint'),
    )
    if (!confirmed.confirm) return
    const reason = confirmed.text || adminReason(t, 'delete')
    await commitAdminAction(item, key, () => adminDeleteContent(id, reason), { removed: true },
      t('mini.common.deleted'), () => adminRestoreContent(id, adminReason(t, 'restore')))
    return
  }
  if (key === 'admin-restore') {
    await commitAdminAction(item, key, () => adminRestoreContent(id, adminReason(t, 'restore')), { removed: false },
      t('mini.tpl.restored'))
    return
  }
  if (key === 'admin-pin') {
    await commitAdminAction(item, key, () => adminPinContent(id, true, adminReason(t, 'pin')), { pinned: true },
      t('mini.common.pinned'), () => adminPinContent(id, false, adminReason(t, 'unpin')))
    return
  }
  if (key === 'admin-unpin') {
    await commitAdminAction(item, key, () => adminPinContent(id, false, adminReason(t, 'unpin')), { pinned: false },
      t('mini.tpl.unpinned'))
    return
  }
  if (key === 'admin-feature') {
    await commitAdminAction(item, key, () => adminFeatureContent(id, true, adminReason(t, 'feature')), { featured: true },
      t('mini.tpl.featured'), () => adminFeatureContent(id, false, adminReason(t, 'unfeature')))
    return
  }
  if (key === 'admin-unfeature') {
    await commitAdminAction(item, key, () => adminFeatureContent(id, false, adminReason(t, 'unfeature')), { featured: false },
      t('mini.tpl.unfeatured'))
    return
  }
  if (key === 'admin-mute') {
    muteSheetTarget.value = item
    muteSheetVisible.value = true
    return
  }
  if (key === 'admin-ban') {
    const authorId = item.author?.authorId
    if (!authorId) return
    const confirmed = await showReasonModal(
      t('mini.common.blacklistUser'),
      t('mini.tpl.block-user-confirm', { p1: item.author?.handle || t('mini.tpl.this-user') }),
      t('mini.tpl.admin-reason-editable-hint'),
    )
    if (!confirmed.confirm) return
    const reason = confirmed.text || adminReason(t, 'ban')
    await commitAdminAction(item, key, () => adminBanUser(authorId, true, reason), {},
      t('mini.tpl.user-blocked'), () => adminBanUser(authorId, false, adminReason(t, 'unban')))
    return
  }
  if (key === 'admin-view-user') openAuthor(item)
}


// ---------- 禁言时长子菜单 ----------
const muteSheetVisible = ref(false)
const muteSheetTarget = ref<Content | null>(null)
const muteSheetActions = computed<SheetAction[]>(() =>
  (Object.keys(MUTE_DURATION_LABEL_KEYS) as MuteDuration[]).map((duration) => ({
    key: `mute-${duration}`,
    label: muteDurationLabel(t, duration),
    icon: 'feige-i-clock-orange',
  })),
)

/** 管理动作统一出口：成功 toast、失败把服务端原因（或 TODO 未接入原因）原样上屏。 */
async function runAdminAction(action: Promise<unknown>, successText: string): Promise<void> {
  try {
    await action
    feigeToast(successText)
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  }
}

function onMuteDurationPick(key: string): void {
  muteSheetVisible.value = false
  const target = muteSheetTarget.value
  const duration = key.replace('mute-', '') as MuteDuration
  muteSheetTarget.value = null
  if (!target || !MUTE_DURATION_LABEL_KEYS[duration]) return
  const authorId = target.author?.authorId
  if (!authorId) return
  void runAdminAction(adminMuteUser(authorId, duration, adminReason(t, 'mute')), t('mini.tpl.muted-p1', { p1: muteDurationLabel(t, duration) }))
}

/**
 * 「为什么看到这条」的规则化解释（F1-h 第一期）：只陈述系统真正在做的事。
 *
 * <p>RECOMMEND 与 SCHOOL 当前是同一作用域（本校已发布内容按时间倒序，服务端
 * {@code V2ContentFeedController.listFeed} 已如实登记），因此**不能**给出"因为你感兴趣"
 * 这类机器学习话术——那是编造。可陈述的只有来源（关注关系/本校时间序）、排序口径与话题归属。
 * 将来接入个性化候选后再补"相似内容"一档。
 */
function whyReasonOf(item: Content): string {
  if (isOwnPost(item)) return t('mini.tpl.this-is-your-post-it-appears-in-your-own-list')
  if (activeTab.value === 'FOLLOWING') {
    // 关注流解释里的作者名同样走统一口径：匿名帖出 persona（不泄漏真实 handle）
    return t('mini.tpl.following-feed-reason', { p1: cardOf(item).display.name })
  }
  if (activeTab.value === 'HOT') {
    return t('mini.tpl.hot-feed-reason')
  }
  const topicName = item.topics?.[0]?.name
  if (topicName) return t('mini.tpl.from-campus-topic-p1-newest-first', { p1: (topicName) })
  return t('mini.tpl.latest-campus-content-newest-first')
}

/** 「为什么看到这条」面板：一次性说明，不做交互（没有负反馈埋点时不开空头承诺）。 */
const whyVisible = ref(false)
const whyText = ref('')

/**
 * 本人帖子判定。
 * 2026-11-01 匿名改版：契约 Content 已下发 {@code ownedByViewer}（匿名帖对本人仍可
 * 识别）——在场均优先采信它，本人匿名帖从此能出「删除」入口；旧服务端不下发该字段
 * （undefined）时保持旧口径回退：authorId 相等且非匿名。
 */
function isOwnPost(item: Content): boolean {
  if (item.ownedByViewer !== undefined) return item.ownedByViewer === true
  return Boolean(selfUserId.value) && !item.author?.anonymous && item.author?.authorId === selfUserId.value
}

function openCardMenu(item: Content): void {
  void Taro.vibrateShort?.() // 长按弹卡片菜单：轻震动确认手势被识别（测试/不支持环境静默跳过）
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

function closeShareSheet(): void {
  shareSheetOpen.value = false
  pendingShareItem.value = null
}

async function onShareTap(item: Content): Promise<void> {
  shareSheetItem.value = item
  shareSheetOpen.value = true
  sharePosterDataUrl.value = ''
  // 微信好友的原生转发卡片按帖携带（onShareAppMessage 读它）
  pendingShareItem.value = item
  if (isWeapp) {
    // 面板 v-if 渲染 canvas 后再取节点绘制
    Taro.nextTick(() => {
      if (posterTimer !== null) clearTimeout(posterTimer)
      posterTimer = setTimeout(() => {
        posterTimer = null
        drawWeappPoster(item)
      }, 120)
    })
    return
  }
  // 二维码内容=本帖详情的 H5 链接：扫码/识别即打开该帖（含评论）。
  // 双码策略（项3）：优先 wxacode，后端未配置/未落定时降级链接二维码，如实提示。
  // 二维码生成失败海报仍出（码区留空、不伪装成功），失败信息只进控制台。
  // link 为 null（H5 端不会发生）时按空串处理，走进既有的失败降级分支。
  const link = buildShareLink(contentDetailPath(item.id)) ?? ''
  const { source, degraded } = await resolvePosterQrSource({ link, pagePath: contentDetailPath(item.id) })
  if (degraded) feigeToast(t('mini.feed.wxacodeFallback'))
  if (source.kind === 'wxacode') {
    drawSharePoster(item, source.imageUrl)
    return
  }
  import('qrcode').then(({ default: QRCode }) =>
    QRCode.toDataURL(link, { margin: 2, width: 360, color: { dark: '#141414', light: '#ffffff' } })
      .then((qrUrl) => drawSharePoster(item, qrUrl))
      .catch(() => drawSharePoster(item, '')),
  ).catch(() => drawSharePoster(item, ''))
}

function onMomentsTap(): void {
  if (isWeapp) {
    feigeToast(t('mini.tpl.tap-at-top-right-share-to-moments'))
    return
  }
  savePosterImage()
}

/** 保存海报分流：H5=data URL 下载；weapp=canvas 出临时图存相册。 */
function _savePoster(): void {
  if (isWeapp) saveWeappPoster()
  else savePosterImage()
}

/** 海报共用绘制（两端同布局）：白底 + 品牌头 + 作者 + 正文摘录；二维码区块由端侧回调绘制。 */
function paintPoster(ctx: PosterCtx, W: number, H: number, item: Content, drawQr: (c: PosterCtx) => void): void {
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, W, H)
  paintBrandHeader(ctx, W, t('mini.tpl.feige-campus'), t('mini.tpl.from-feige-campus'))
  // 作者（匿名帖画 persona 匿名名，不落真实 handle——海报是可传播离线产物，泄露面最大）
  ctx.fillStyle = '#141414'
  ctx.font = '700 32px sans-serif'
  const authorLine = displayOf(item)
  ctx.fillText(authorLine.isAnonymous ? authorLine.name : `@${authorLine.name}`, 44, 156)
  // 正文
  ctx.fillStyle = '#3c3c43'
  ctx.font = '400 28px sans-serif'
  wrapPosterBody(ctx, bodyOf(item), W - 88, 13).forEach((l, i) => ctx.fillText(l, 44, 208 + i * 44))
  drawQr(ctx)
}

/** 二维码区块 + 引导文案（画在海报左下）。 */
function drawQrGuide(ctx: PosterCtx, H: number): void {
  paintQrGuide(ctx, H, t('mini.tpl.scan-to-open-this-post'), t('mini.tpl.jump-to-post-content-and-comments'))
}

/** canvas 合成分享海报（仅 H5 调用）：品牌头 + 作者 + 正文摘录 + 二维码图片。 */
function drawSharePoster(item: Content, qrDataUrl: string): void {
  const W = POSTER_W
  const H = POSTER_H
  const canvas = document.createElement('canvas')
  canvas.width = W
  canvas.height = H
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const done = (): void => { sharePosterDataUrl.value = canvas.toDataURL('image/png') }
  const drawQrFallback = (): void => {
    paintQrFallbackText(ctx, H, t('mini.tpl.failed-to-generate-qr-code-copy-the-link-to-shar'))
    done()
  }
  const drawQr = qrDataUrl
    ? (): void => {
        const qrImg = new Image()
        qrImg.onload = () => {
          ctx.drawImage(qrImg, 44, posterQrY(H), 216, 216)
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
    .exec(async (res) => {
      const canvas = (res?.[0] as { node?: { width: number; height: number; getContext: (t: '2d') => PosterCtx } } | undefined)?.node
      if (!canvas) return
      const W = POSTER_W
      const H = POSTER_H
      const dpr = Taro.getSystemInfoSync().pixelRatio || 2
      canvas.width = W * dpr
      canvas.height = H * dpr
      const ctx = canvas.getContext('2d')
      ctx.scale(dpr, dpr)
      // weapp 未注入 TARO_APP_H5_ORIGIN 时 link 为 null：按空串处理，drawQr 的
      // try/catch 会落入"二维码生成失败，可复制链接分享"的降级文案（X-16）。
      const link = buildShareLink(contentDetailPath(item.id)) ?? ''
      // 双码策略（项3）：优先 wxacode 图片；未配置/未落定时降级链接码矩阵（现有行为）。
      const { source, degraded } = await resolvePosterQrSource({ link, pagePath: contentDetailPath(item.id) })
      if (degraded) feigeToast(t('mini.feed.wxacodeFallback'))
      // qrcode 按需动态加载（~35KB），不进 feed 主包 chunk；加载失败走降级文案。
      // 取命名空间而非 .default：@types/qrcode 按命名导出建模（exports.create/toCanvas/toDataURL），
      // webpack 对 browser.js 的 exports.X 赋值同样认这些命名导出，运行时两种写法等价。
      let QRCode: typeof import('qrcode') | undefined
      try {
        QRCode = await import('qrcode')
      } catch { /* 降级到 drawQr 的 catch 分支 */ }
      const drawQr = (): void => {
        try {
          if (source.kind === 'wxacode') {
            // wxacode 图片（weapp tempFilePath）：先画链接矩阵垫底，图片 onload 后盖画；
            // 图片加载失败则保留矩阵（双码降级，不 crash）。
            const canvasNode = canvas as { createImage?: () => { src: string; onload: () => void; onerror: () => void } }
            const img = canvasNode.createImage?.()
            if (img) {
              img.onload = () => {
                // 用 drawImage 自身的入参类型，避免在 TS 文件里写 no-undef 不认识的 DOM 全局类型名。
                ctx.drawImage(img as unknown as Parameters<typeof ctx.drawImage>[0], 44, posterQrY(H), 216, 216)
                drawQrGuide(ctx, H)
              }
              img.onerror = () => drawLinkMatrix()
              img.src = source.imageUrl
              return
            }
          }
          drawLinkMatrix()
        } catch {
          paintQrFallbackText(ctx, H, t('mini.tpl.failed-to-generate-qr-code-copy-the-link-to-shar'))
        }
        function drawLinkMatrix(): void {
          if (!QRCode) throw new Error('qrcode unavailable')
          const qr = QRCode.create(link)
          paintQrMatrix(ctx, qr.modules, 216, 44, posterQrY(H))
          drawQrGuide(ctx, H)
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
        feigeToast(t('mini.tpl.poster-not-generated-open-again'))
        return
      }
      void saveWeappCanvasPoster(canvas, {
        saved: t('mini.feed.posterSaved'),
        saveFailed: t('mini.feed.posterSaveFailed'),
      })
    })
}

/** 保存海报（仅 H5）：data URL 转 <a download> 触发下载。 */
function savePosterImage(): void {
  downloadH5Poster(sharePosterDataUrl.value, 'feige-post-share.png', t('mini.tpl.poster-saved'))
}

async function copyShareLink(): Promise<void> {
  const item = shareSheetItem.value
  if (!item) return
  // P3-3：非安全上下文（http 访问）下 navigator.clipboard 不存在，复制必然失败——
  // 统一出口在调用前就判掉并给出「长按选择」的可执行指引，不再只报一句"复制失败"。
  const link = buildShareLink(contentDetailPath(item.id))
  if (!link) {
    // weapp 未注入 TARO_APP_H5_ORIGIN：产不出有效链接就明说，不复制死链（X-16）。
    feigeToast(t('mini.feed.shareUnavailable'))
    return
  }
  const outcome = await copyText(link)
  if (outcome.copied) {
    feigeToast(t('mini.common.linkCopied'))
    closeShareSheet()
  } else {
    feigeToast(copyFailureHint(outcome.reason))
  }
}

async function onMenuPick(key: string): Promise<void> {
  const item = menuTarget.value
  if (!item) return
  if (key === 'copy') {
    // H5 分享路径即内容页路由；weapp 复制完整 H5 链接（无分享卡片 host 配置时不猜短链）。
    // 构造走 shared/share-link：weapp 没有 location 全局，页面里不能直接引用（D-FA-051）。
    const path = contentDetailPath(item.id)
    const link = buildShareLink(path)
    if (!link) {
      feigeToast(t('mini.feed.shareUnavailable'))
      return
    }
    const outcome = await copyText(link)
    feigeToast(outcome.copied ? t('mini.common.linkCopied') : copyFailureHint(outcome.reason))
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
    feigeToast(t('mini.tpl.less-content-like-this-will-be-shown'))
    return
  }
  if (key === 'why') {
    // F1-h：规则化解释（不编造"因为你感兴趣"——当前推荐流无个性化候选，见 whyReasonOf）
    whyText.value = whyReasonOf(item)
    whyVisible.value = true
    return
  }
  if (key === 'report') {
    // Threads 对齐：菜单“举报”→ 打开原因分类向导（不再固定 OTHER 一键即报）
    // 防滥用前端限频：上次提交成功 60s 冷却窗内先提示，不重复开向导（服务端 429 由信封文案兜底）
    if (isReportInCooldown()) {
      feigeToast(t('mini.feed.reportCooldownHint'))
      return
    }
    reportTargetId.value = item.id
    reportPickedReason.value = null
    reportDetail.value = ''
    reportSheetOpen.value = true
    return
  }
  if (key === 'delete') {
    const confirmed = await Taro.showModal({ title: t('mini.feed.deleteTitle'), content: t('mini.feed.deleteContent') })
    if (!confirmed.confirm) return
    try {
      await deleteContent(item.id)
      void Taro.vibrateLong?.() // 删除为不可逆动作：中震动（长震）确认（测试/不支持环境静默跳过）
      items.value = items.value.filter((entry) => entry.id !== item.id)
      feigeToast(t('mini.feed.deleted'))
    } catch (cause) {
      feigeToast(errorTextOf(cause, t('mini.feed.deleteFailed')))
    }
    return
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
    void Taro.vibrateShort?.() // 收藏成功：轻震动反馈（测试/不支持环境静默跳过）
    feigeToast(t('mini.feed.favoriteAdded', { folder: folderName }))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.feed.favoriteFailed')))
  } finally {
    pendingFavoriteId.value = ''
  }
}

// ---------- 举报向导（Threads 对齐）：分类 → 确认 → 提交 ----------
const reportSheetOpen = ref(false)
const reportTargetId = ref('')
const reportPickedReason = ref<ReportReasonValue | null>(null)
const reportReasonLabel = computed(() => (reportPickedReason.value ? reasonText(reportPickedReason.value) : ''))
const reportSubmitting = ref(false)
/** 补充说明码点上限：契约 ReportCreateRequest.detail 按 500 码点判定超限（400），前端同口径截断。 */
const REPORT_DETAIL_MAX_CODEPOINTS = 500
const reportDetail = ref('')
/** 码点计数（Array.from 按码点切分，emoji 不被算成两个字符）。 */
const reportDetailCount = computed(() => Array.from(reportDetail.value.trim()).length)

function closeReportSheet(): void {
  reportSheetOpen.value = false
  reportPickedReason.value = null
  reportDetail.value = ''
}

async function submitFeedReport(): Promise<void> {
  const reason = reportPickedReason.value
  if (!reportTargetId.value || !reason || reportSubmitting.value) return
  reportSubmitting.value = true
  try {
    const detail = reportDetail.value.trim()
    await reportContent(reportTargetId.value, { reason, ...(detail ? { detail } : {}) })
    markReportSubmitted()
    feigeToast(t('mini.feed.reportSubmitted'))
    closeReportSheet()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.feed.reportFailed')))
  } finally {
    reportSubmitting.value = false
  }
}

function bodyOf(item: Content): string { return item.accessGranted === false ? studentVerifyGuideText() : item.excerpt || item.body || '' }

// ---------- 匿名/实名作者展示（统一走 shared/anonymous-display，§4.6 守卫统一） ----------
/** 文案由调用方用既有 i18n key 现取（helper 只管逻辑与资产映射）；模板/computed 内调用保持语言切换响应式。 */
function anonLabels(): AuthorDisplayLabels {
  return {
    anonymousFallbackName: t('mini.tpl.anonymous-classmate'),
    unknownName: t('mini.common.campusClassmate'),
    anonymousFallbackInitial: t('mini.tpl.avatar-fallback-anonymous'),
    initialFallback: t('mini.tpl.avatar-fallback'),
  }
}
/** 卡片作者行/头像列/转发引用块/海报/为什么看到的统一出口。 */
function displayOf(item: Content) { return authorDisplay(item.author ?? null, anonLabels()) }
/** 转发引用块首段：实名保留既有「@handle」形；匿名出 persona 名（化名不加 @，避免暗示可 @ 联想）。 */
function repostQuoteAuthorLabel(item: Content): string {
  const display = displayOf(item)
  return display.isAnonymous ? display.name : `@${display.name}`
}

// ---------- 组局卡（组局 a1）：时间格式化与满员判定；契约列表摘要只带基础四格 ----------
/** 组局时间的短格式：M/D HH:mm（当年内不重复年份，跨年带年——发布器按未来时间约束，通常同年）。 */
function partyWhenOf(item: Content): string {
  const partyAt = item.party?.partyAt
  if (!partyAt) return t('mini.tpl.time-tbd')
  const at = new Date(partyAt)
  if (Number.isNaN(at.getTime())) return t('mini.tpl.time-tbd')
  const now = new Date()
  const yearPart = at.getFullYear() !== now.getFullYear() ? `${at.getFullYear()}/` : ''
  return `${yearPart}${at.getMonth() + 1}/${at.getDate()} ${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')}`
}

/** 满员 = 有效报名数达到上限（服务端同一口径；缺 capacity 视为未满，不编造）。 */
function partyFullOf(item: Content): boolean {
  const party = item.party
  if (!party || typeof party.capacity !== 'number') return false
  return party.signedUpCount >= party.capacity
}

/** 置顶/热门小标签（UI 骨架）：当前 Content 契约尚未下发 isPinned/hotScore，
 *  经宽容 cast 读取；后端接入后该标签自动点亮，列表里不发请求、不编造热度。 */
function pinnedBadgeOf(item: Content): string {
  const ext = item as Content & { isPinned?: boolean; hotScore?: number }
  if (ext.isPinned) return t('mini.common.pin')
  if (typeof ext.hotScore === 'number' && ext.hotScore >= 10) return t('mini.tpl.hot')
  return ''
}

function openDetail(id: string): void { if (id) Taro.navigateTo({ url: contentDetailPath(id) }) }

// ---------- 双击点赞（Threads/IG 手势）：媒体区双击 = 主档表态 + 心形爆裂；单击 280ms 后才跳详情 ----------
// shallowRef：burstIds 每次都整体替换 Set（new Set(...)），从不需要深层追踪成员变化，省一层响应式开销
const burstIds = shallowRef<Set<string>>(new Set())
const DOUBLE_TAP_WINDOW_MS = 320
const MEDIA_NAV_DELAY_MS = 280
// 心形爆裂动画总时长 400ms（见 feige-heart-burst），DOM 节点多留 50ms 收尾即移除
const BURST_LINGER_MS = 450
let lastMediaTapAt = 0
let lastMediaTapId = ''
let mediaNavTimer: ReturnType<typeof setTimeout> | null = null
// 心形爆裂移除 / 海报绘制延迟句柄（AK-05）：登记便于卸载统一清理。
let burstTimer: ReturnType<typeof setTimeout> | null = null
let posterTimer: ReturnType<typeof setTimeout> | null = null

function onMediaTap(item: Content): void {
  const now = Date.now()
  if (item.id === lastMediaTapId && now - lastMediaTapAt < DOUBLE_TAP_WINDOW_MS) {
    lastMediaTapAt = 0
    if (mediaNavTimer !== null) { clearTimeout(mediaNavTimer); mediaNavTimer = null }
    if (!likedOf(item)) void toggleLike(item)
    burstIds.value = new Set([...burstIds.value, item.id])
    if (burstTimer !== null) clearTimeout(burstTimer)
    burstTimer = setTimeout(() => {
      burstTimer = null
      burstIds.value = new Set([...burstIds.value].filter((id) => id !== item.id))
    }, BURST_LINGER_MS)
    return
  }
  lastMediaTapAt = now
  lastMediaTapId = item.id
  if (mediaNavTimer !== null) clearTimeout(mediaNavTimer)
  mediaNavTimer = setTimeout(() => {
    mediaNavTimer = null
    openDetail(item.id)
  }, MEDIA_NAV_DELAY_MS)
}

/** 话题 chip → 话题流页（话题系统 a1）：与详情页同一路由口径。 */
function openTopic(topicId: string, topicName: string): void {
  if (!topicId) return
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topicId}&name=${encodeURIComponent(topicName)}` })
}
/** 点头像/昵称进主页的守卫：匿名/脱敏作者（authorId 是别名）不跳转——收口到共享 helper。 */
function canOpenAuthor(item: Content): boolean { return canInteractWithAuthor(item.author) }
function openAuthor(item: Content): void { if (!canOpenAuthor(item)) return; Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${item.author?.authorId ?? ''}` }) }
/** 局部更新某条卡片：只替换数组里那一项的对象引用，其余项引用不变。
 *  shallowRef 下 v-for 按 key diff，未变更卡片对象引用不变 → 不重渲，setData 只下发该卡片路径。
 *  patch 可为对象或基于当前项派生新对象的函数（便于在乐观/回滚时读旧值）。 */
function patchItem(id: string, patch: Partial<FeedItem> | ((cur: FeedItem) => Partial<FeedItem>)): void {
  const list = items.value
  const idx = list.findIndex((item) => item.id === id)
  if (idx < 0) return
  const current = list[idx]
  const delta = typeof patch === 'function' ? patch(current) : patch
  const next = list.slice()
  next[idx] = { ...current, ...delta }
  items.value = next
}
/** 卡片首图：mediaIds[0] 换短时效下载链接；失败不渲染首图，不打断信息流。 */
function coverUrlOf(item: Content): string { const mediaId = item.mediaIds?.[0]; return mediaId ? (coverUrls.value[mediaId] ?? '') : '' }
/** 全部媒体 URL（多图网格用）：取不到的返回空串由模板过滤。 */
function coverUrlsOf(item: Content): string[] {
  return (item.mediaIds ?? [])
    .filter((mediaId) => !failedMedia.value[mediaId])
    .map((mediaId) => coverUrls.value[mediaId] ?? '')
    .filter((url) => url !== '')
}

/**
 * 卡片视图模型（P2-1 第二部分）：每张卡片的"展示层"算一次，而不是每次渲染都算。
 *
 * 模板里 `cardOf(item).display` 一个卡片要调 6 次、`cardOf(item).covers` 要调 5 次（其中多图那支
 * 还带 `v-for`），而这两个函数每次调用都要新建对象/数组：`authorDisplay` 造一个对象，
 * `coverUrlsOf` 过一遍 filter+map+filter 再造一个数组。列表几十张卡时，一次 setData 就是
 * 几百次对象分配——这是"滑动时偶发掉帧"里属于 JS 侧的那一半。
 *
 * 落成 computed 之后，只有 `items` / 封面链接 / 失败媒体 / 匿名口径真的变了才重算；
 * 其余渲染（点赞、面板开合、多选勾选）直接命中缓存，模板里只剩取字段。
 * 键取 `item.id`：列表按 id 去重（见 loadMore），同一个 id 只有一张卡。
 */
/** 一张卡片在模板里用到的一切派生值（P2-1：每卡只算一次，模板只取字段）。 */
interface CardView {
  display: ReturnType<typeof displayOf>
  covers: string[]
  body: string
  badge: string
  partyWhen: string
  partyFull: boolean
  repostLabel: string
  liked: boolean
  reposted: boolean
  repostCount: number
}

function buildCardView(item: Content): CardView {
  return {
    display: displayOf(item),
    covers: coverUrlsOf(item),
    body: bodyOf(item),
    badge: pinnedBadgeOf(item),
    partyWhen: partyWhenOf(item),
    partyFull: partyFullOf(item),
    repostLabel: repostQuoteAuthorLabel(item),
    liked: likedOf(item),
    reposted: repostedOf(item),
    repostCount: repostCountOf(item),
  }
}

const cardViews = computed(() => {
  const map = new Map<string, CardView>()
  for (const item of items.value) {
    map.set(item.id, buildCardView(item))
  }
  return map
})
/**
 * 取一张卡片的视图模型。缓存未命中（刚 append 进来、computed 还没重算）就当场算一次，
 * 宁可多算这一次也不要给模板返回 undefined —— 模板里是 `cardOf(item).display.name` 这种链式取值。
 */
function cardOf(item: Content): CardView {
  return cardViews.value.get(item.id) ?? buildCardView(item)
}
/** 首图取链的在飞上限：批量端点本身一次请求，这里保留下限是给**批量失败后退化**到逐条时的护栏
 *  （单屏最坏 10 卡片 × 9 图 = 90 个带鉴权请求，一次性扇出会在弱网上互相争抢）。 */
const COVER_RESOLVE_CONCURRENCY = 6
/** coverUrls 内存上限：LRU 淘汰最旧条目，避免长会话无限增长。 */
const COVER_CACHE_LIMIT = 200

/** 超过上限时按插入顺序淘汰最旧条目（JS 对象 string key 保序）。 */
function evictOldestCoverUrls(cache: Record<string, string>): Record<string, string> {
  const keys = Object.keys(cache)
  if (keys.length <= COVER_CACHE_LIMIT) return cache
  const excess = keys.length - COVER_CACHE_LIMIT
  const next = { ...cache }
  for (let i = 0; i < excess; i += 1) delete next[keys[i]]
  return next
}

async function resolveCovers(list: Content[]): Promise<void> {
  const generation = ++coverGeneration
  const session = forumDraftScope().session
  const current = () => generation === coverGeneration && forumDraftScope().session === session
  // 先跨卡片去重：同一媒体挂在多条内容上时只取一次链。
  const missing = uniqueInOrder(
    list.flatMap((item) => (item.accessGranted === false ? [] : item.mediaIds ?? []).filter((mediaId) => !coverUrls.value[mediaId])),
  )
  if (missing.length === 0) return
  // P2-7：一次批量请求换全部链接，取代"逐个 getMediaDownloadUrl"的取链风暴。
  try {
    const batch = await getMediaDownloadUrls(missing, { onImage(id, url) {
      if (current()) coverUrls.value = evictOldestCoverUrls({ ...coverUrls.value, [id]: url })
    } })
    if (!current()) return
    const next = { ...coverUrls.value }
    for (const [mediaId, entry] of Object.entries(batch.urls ?? {})) {
      next[mediaId] = entry.url
    }
    // rejected 的媒体标记为失败格：模板据此少一张图，与逐条失败时的呈现一致。
    for (const rejected of batch.rejected ?? []) {
      failedMedia.value = { ...failedMedia.value, [rejected.mediaId]: true }
    }
    coverUrls.value = evictOldestCoverUrls(next)
  } catch {
    if (!current()) return
    // 批量端点失败（老后端不认识该路由等）→ 退化到逐条取链，保持既有体验不回归。
    await mapWithConcurrency(missing, COVER_RESOLVE_CONCURRENCY, async (mediaId) => {
      if (!current()) return mediaId
      try {
        const download = await getMediaDownloadUrl(mediaId)
        if (current()) coverUrls.value = evictOldestCoverUrls({ ...coverUrls.value, [mediaId]: download.url })
      } catch {
        // 单项失败就是"该格少一张图"，不打断其余项，也不改页面态。
      }
      return mediaId
    })
  }
}
/** 表态重复（409 REACTION_DUPLICATE）：说明服务端已有表态，前端乐观态与服务端不一致。
 *  静默吞掉——以服务端计数为准，不弹错误 toast，避免跨会话重进时误报"点赞失败"。 */
function isReactionDuplicate(cause: unknown): boolean {
  return cause instanceof V2ApiError
    && (cause.httpStatus === 409 || cause.code === 'REACTION_DUPLICATE')
}

async function toggleLike(item: Content): Promise<void> {
  // B7-2：tap = 主档（论坛设置 reaction.primaryKind，默认 LIKE）
  const kind = primaryKind.value
  const id = item.id
  if (!id || likeSubmittingIds.has(id)) return
  likeSubmittingIds.add(id)
  const previousCount = item.stats?.reactionCount ?? 0
  const primaryKey = reactionKey(id, kind)
  const wasLiked = Boolean(reactionIds.value[primaryKey])
  // 触感：仅在"点赞"（点亮）时给轻震动，取消赞不震；双击媒体区点赞同样经此路径
  if (!wasLiked) void Taro.vibrateShort?.()
  // 乐观更新：立即翻转这一条卡片的心形与计数，不等接口；失败回滚到 prevCount/wasLiked。
  patchItem(id, (cur) => ({
    __liked: !wasLiked,
    stats: { ...(cur.stats ?? {}), reactionCount: wasLiked ? Math.max(0, previousCount - 1) : previousCount + 1 },
  }))
  try {
    if (wasLiked) {
      await removeReaction(reactionIds.value[primaryKey])
      const next = { ...reactionIds.value }
      delete next[primaryKey]
      reactionIds.value = next
    } else {
      const reaction = await react({ targetType: 'CONTENT', targetId: id, kind })
      reactionIds.value = { ...reactionIds.value, [primaryKey]: reaction.id }
    }
  } catch (cause) {
    patchItem(id, (cur) => ({
      __liked: wasLiked,
      stats: { ...(cur.stats ?? {}), reactionCount: previousCount },
    }))
    if (!isReactionDuplicate(cause)) {
      feigeToast(errorTextOf(cause, kind === 'LIKE' ? t('mini.common.likeFailed') : t('mini.common.reactFailed')))
    }
  } finally {
    likeSubmittingIds.delete(id)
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
const likedOf = (item: Content): boolean => Boolean((item as FeedItem).__liked)

// ---------- 媒体加载失败优雅降级（Threads 口径：坏图安静消失，不留裂图）----------
const failedMedia = shallowRef<Record<string, true>>({})
function onMediaError(item: Content, index: number): void {
  const mediaId = item.mediaIds?.[index]
  if (!mediaId || failedMedia.value[mediaId]) return
  failedMedia.value = { ...failedMedia.value, [mediaId]: true }
}

// ---------- 转发（运行后端要求转发必带附言，2026-10-09 实测「转发必须填写附言」）：
// 点 ↻ 打开附言面板（Threads 引用式转发口径），确认后 repostContent 带 comment 提交 ----------
const repostSubmittingIds = new Set<string>()
const repostSheetOpen = ref(false)
const repostSheetTarget = ref<Content | null>(null)
const repostComment = ref('')
const repostSubmitting = computed(() => repostSubmittingIds.has(repostSheetTarget.value?.id ?? ''))

// 转发态折叠进卡片 __reposted 本地标志，避免整列表重渲
const repostedOf = (item: Content): boolean => Boolean((item as FeedItem).__reposted)

function repostCountOf(item: Content): number {
  const base = item.stats?.repostCount ?? 0
  return (item as FeedItem).__reposted ? base + 1 : base
}

function openRepostSheet(item: Content): void {
  if (!item.id || repostSubmittingIds.has(item.id)) return
  if (repostedOf(item)) {
    // 引用帖已建：重复点按不重复转发（撤销需删除引用帖，走内容管理入口）
    feigeToast(t('mini.tpl.already-reposted-this-content'))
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
    feigeToast(t('mini.tpl.a-note-is-required-to-repost'))
    return
  }
  repostSubmittingIds.add(item.id)
  try {
    await repostContent(item.id, { rootContentId: item.id, comment })
    patchItem(item.id, { __reposted: true })
    repostSheetOpen.value = false
    repostSheetTarget.value = null
    repostComment.value = ''
    feigeToast(t('mini.tpl.reposted-to-your-profile'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.repost-failed-try-again-later')))
  } finally {
    repostSubmittingIds.delete(item.id)
  }
}

function openReactionPanel(item: Content): void {
  void Taro.vibrateShort?.() // 长按点赞键弹表态面板：轻震动（测试/不支持环境静默跳过）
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
  const wasActive = Boolean(reactionIds.value[key])
  const previousCount = item.stats?.reactionCount ?? 0
  const isPrimary = kind === primaryKind.value
  // 乐观更新：立即翻转这一条卡片；只有选主档时才同步心形本地标志
  patchItem(item.id, (cur) => ({
    ...(isPrimary ? { __liked: !wasActive } : {}),
    stats: { ...(cur.stats ?? {}), reactionCount: wasActive ? Math.max(0, previousCount - 1) : previousCount + 1 },
  }))
  try {
    if (wasActive) {
      await removeReaction(reactionIds.value[key])
      const next = { ...reactionIds.value }
      delete next[key]
      reactionIds.value = next
    } else {
      const reaction = await react({ targetType: 'CONTENT', targetId: item.id, kind })
      reactionIds.value = { ...reactionIds.value, [key]: reaction.id }
    }
    reactionTarget.value = null
  } catch (cause) {
    patchItem(item.id, (cur) => ({
      ...(isPrimary ? { __liked: wasActive } : {}),
      stats: { ...(cur.stats ?? {}), reactionCount: previousCount },
    }))
    if (!isReactionDuplicate(cause)) {
      feigeToast(errorTextOf(cause, t('mini.common.reactFailed')))
    }
  } finally {
    likeSubmittingIds.delete(item.id)
  }
}
function openSearch(): void { Taro.navigateTo({ url: '/v2/pages-trade/search/index?scope=all' }) }
function goNotifications(): void { Taro.navigateTo({ url: '/v2/pages-trade/notifications/index' }) }
// 发布入口（2026-10-24 组局发布闭环恢复）：二选一动作面板——发帖 / 发布组局。
// 此前因发布页不支持组局表单，kind=PARTY 跳转是死链而撤下；发布页补齐组局字段后恢复。
const publishSheetOpen = ref(false)
const publishSheetActions = computed<SheetAction[]>(() => [
  { key: 'post', label: t('mini.enums.data.post') },
  { key: 'party', label: t('mini.tpl.publish-party') },
])
function openPublish(): void { publishSheetOpen.value = true; dismissPublishBubble() }
function onPublishPick(key: string): void {
  publishSheetOpen.value = false
  if (key === 'party') {
    void Taro.navigateTo({ url: '/v2/pages/publish/index?kind=PARTY' })
    return
  }
  void Taro.navigateTo({ url: '/v2/pages/publish/index' })
}
function openErrand(): void { Taro.navigateTo({ url: '/v2/pages-trade/errand-order/index' }) }
function openSecondhand(): void { Taro.navigateTo({ url: '/v2/pages-trade/secondhand-order/index' }) }
// 切校入口已随 F1 顶部减法移至「我的 → 切换学校」（身份动作不属于信息流顶部）
/** 话题广场入口（话题系统 a1）：让 topics 页从孤儿页变为可达。 */
function openTopics(): void { Taro.navigateTo({ url: '/v2/pages/topics/index' }) }
// 微信分享（论坛审查 Phase 2）：卡片改为 open-type=share 按钮。
// 分享卡片按帖携带：tap 时记下待分享帖，onShareAppMessage 读它构造标题与落地路径；
// 未点过具体帖（右上角菜单转发）回退信息流本页。weapp 另开朋友圈入口（showShareMenu）。
const pendingShareItem = ref<Content | null>(null)
useShareAppMessage(() => {
  const item = pendingShareItem.value
  if (!item) return { title: t('mini.common.campusCircle'), path: '/v2/pages/feed/index' }
  return {
    title: (item.title || bodyOf(item) || t('mini.common.campusCircle')).slice(0, 40),
    path: contentDetailPath(item.id),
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
async function load(options?: { silent?: boolean; fresh?: boolean; keepList?: boolean }): Promise<void> {
  const silent = options?.silent === true
  // fresh 只给「下拉刷新」这类显式姿态用：翻页器首页默认吃 5 秒读缓存，
  // 用户主动下拉时若命中缓存，等于提交了刷新动作却什么都没发生（论坛 P2-8）。
  const fresh = options?.fresh === true
  // keepList 只给「切到未访问过的 Tab」用：旧列表留在原处 + 顶部刷新条，不闪全屏空白（F1-f）。
  // 只在确有列表可留时生效；error/empty 态没有可保留的内容，照常整页 loading。
  const keepList = options?.keepList === true && state.value === 'success' && items.value.length > 0
  const generation = ++loadGeneration
  if (!silent) {
    if (!keepList) state.value = 'loading'
    refreshing.value = keepList
    errorText.value = ''
  }
  // 静默刷新时列表已翻过页：首屏结果只做"按 id 合并"，不换 pager、不改游标，
  // 否则用户从详情返回后已加载的尾部整段消失、滚动位置被夹到新列表底部。
  const merging = silent && items.value.length > 0
  if (!merging) {
    moreError.value = ''
    exhausted.value = false
    pager = feedPager({ tab: activeTab.value, limit: FEED_PAGE_SIZE }, fresh ? { skipCache: true } : undefined)
  }
  const requestPager = merging ? feedPager({ tab: activeTab.value, limit: FEED_PAGE_SIZE }, fresh ? { skipCache: true } : undefined) : pager!
  try {
    const page = await requestPager.next()
    if (generation !== loadGeneration) return
    hiddenIds.value = loadHiddenContentIds()
    const fetched = (page?.items ?? []).filter((entry) => !hiddenIds.value.has(entry.id))
    if (merging) {
      const known = new Set(items.value.map((entry) => entry.id))
      const freshById = new Map(fetched.map((entry) => [entry.id, entry]))
      items.value = [
        ...fetched.filter((entry) => !known.has(entry.id)),
        ...items.value.map((entry) => freshById.get(entry.id) ?? entry),
      ]
      state.value = 'success'
      void resolveCovers(items.value)
    } else {
      items.value = fetched
      renderLimit.value = RENDER_CHUNK
      renderStart.value = 0
      spacerTop.value = 0
      exhausted.value = !page?.hasMore
      state.value = items.value.length ? 'success' : 'empty'
      void resolveCovers(items.value)
    }
    refreshing.value = false
    // 首屏落定：此刻列表已渲染、页高到位，挂起的待还位置能还到正确偏移（F1-6 跨实例）。
    settleScrollRestore()
    // 预取水位要等首屏 DOM 落地后才量得准
    schedulePrefetch()
  } catch (cause) {
    if (generation !== loadGeneration) return
    refreshing.value = false
    if (!silent) {
      const info = describePageError(cause, t('mini.feed.loadFailed'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
    // 失败也要结算：没有列表可还，但必须把 restorePending 关掉，否则记账被永久停掉。
    settleScrollRestore()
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
    // 按 id 去重：游标漂移（新内容插入导致位点重复）会返回已渲染条目，重复 key 会破坏列表。
    const known = new Set(items.value.map((entry) => entry.id))
    const appended = page.items.filter((entry) => !hiddenIds.value.has(entry.id) && !known.has(entry.id))
    items.value = [...items.value, ...appended]
    exhausted.value = !page.hasMore
    void resolveCovers(page.items)
    schedulePrefetch()
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

/**
 * 预取水位（P2-1）：滚动到这条线就提前拉下一页，让请求藏进滚动里而不是在页底空等。
 *
 * 位置由"列表实际高度 − 视口高度 − 400px"算出来，而不是写死一个像素：卡片高度随有无图、
 * 有无话题变化，写死的水位在"全是纯文字"时永远不触发、在"图很多"时又会拉得太早。
 * 量不到（选择器未就绪 / H5 骨架期 / 无此节点）就把水位清零——宁可退回原来的触底加载，
 * 也不要因为一个测量失败提前把下一页拉进内存。
 */
/**
 * 分批渲染放行（配合 RENDER_CHUNK）：滚到已渲染区尾部就再挂一批上屏。
 *
 * 没量到高度（首帧还没渲染完 / 端上量不到 / 单测环境）时按"到底了"处理——宁可多挂一批，
 * 也不能让用户滚到渲染区尾部却看不到内容（那是比掉帧更严重的问题）。
 */
function maybeInflate(scrollTop: number): void {
  if (renderLimit.value >= items.value.length) return
  if (listHeight <= 0 || scrollTop + viewportHeight >= listHeight - 600) {
    renderLimit.value += RENDER_CHUNK
    schedulePrefetch()
  }
}

/**
 * 逐卡实测高度（回收用）：一次 selectAll 拿回当前窗口所有卡片的矩形。
 *
 * 端上能力缺失（H5 骨架期 / 单测环境）返回空数组，调用方据此**放弃回收**——
 * 回收需要精确高度，量不到就宁可多背几张 DOM，也不能拿估算高度去撑占位（那会让页面变短、
 * 位置下移，等于自己制造跳动）。
 */
function measurePostHeights(): Promise<number[]> {
  return new Promise((resolve) => {
    try {
      const createQuery = Taro.createSelectorQuery as unknown as (() => {
        selectAll: (selector: string) => {
          boundingClientRect: (callback: (rects: Array<{ height?: number } | null> | null) => void) => { exec: (cb?: () => void) => void }
        }
      }) | undefined
      if (typeof createQuery !== 'function') {
        resolve([])
        return
      }
      let done = false
      const finish = (value: number[]): void => {
        if (done) return
        done = true
        resolve(value)
      }
      const selection = createQuery().selectAll('#feed-list .v2-feed__post')
      void selection.boundingClientRect((rects) => {
        const list = Array.isArray(rects) ? rects : []
        finish(list.map((rect) => Number(rect?.height) || 0))
      }).exec(() => finish([]))
    } catch {
      resolve([])
    }
  })
}

/**
 * 顶部回收：把已经滑出视口的那一批换成一条等高占位。
 *
 * 三道闸：① 窗口至少两批（否则会把正在看的卡片换成空白）；② 顶部那批必须**完全**滑出视口
 * （拿实测高度当门槛，不能凭 scrollTop 拍脑袋）；③ 量不到高度就放弃。
 * 回收后**不补偿滚动**——spacer 高度等于被回收卡片的实测总和，位置天然不动。
 */
async function maybeRecycleTop(scrollTop: number): Promise<void> {
  if (renderedItems.value.length < RENDER_CHUNK * RECYCLE_WINDOW_CHUNKS) return
  // 节流：measurePostHeights 是一次全窗口矩形查询，每个 scroll 事件都查会自己变成卡顿源
  if (Date.now() - lastRecycleAt < 500) return
  lastRecycleAt = Date.now()
  const heights = await measurePostHeights()
  // 判定交给共享内核（pages/shared/list-window.ts）：门槛按"占位 + 本批实测高度"累计，
  // 连续回收时不能用绝对 scrollTop 拍脑袋，否则第二批起会收掉仍在视口里的卡片。
  const decision = decideRecycle({
    windowLength: renderedItems.value.length,
    chunkSize: RENDER_CHUNK,
    heights,
    spacerTop: spacerTop.value,
    scrollTop,
  })
  if (!decision.drop) return
  spacerTop.value += decision.droppedHeight
  renderStart.value += RENDER_CHUNK
  // 窗口整体下移，预取水位要按新的列表高度重算
  prefetchAt = 0
  schedulePrefetch()
}

/**
 * 往回滚时把占位还原成真实卡片：否则用户向上翻会撞见一块空白。
 *
 * 用"离占位底部还有一屏半"作门槛提前还原，让真实卡片先渲染好再到眼前，避免还原瞬间被看见。
 */
function maybeRestoreRecycled(scrollTop: number): void {
  if (renderStart.value === 0) return
  if (scrollTop > spacerTop.value - viewportHeight * 1.5) return
  renderStart.value = 0
  spacerTop.value = 0
}

function schedulePrefetch(): void {
  if (exhausted.value) {
    prefetchAt = 0
    return
  }
  try {
    const nextTick = Taro.nextTick as unknown as ((callback: () => void) => void) | undefined
    const createQuery = Taro.createSelectorQuery as unknown as (() => {
      select: (selector: string) => { boundingClientRect: () => void }
      exec: (callback: (res: Array<{ height?: number } | null>) => void) => void
    }) | undefined
    // 端上能力缺失（H5 骨架期 / 单测环境）就安静退回触底加载，不因为一次测量把翻页搅坏
    if (typeof nextTick !== 'function' || typeof createQuery !== 'function') {
      prefetchAt = 0
      return
    }
    // 等这一次渲染落地再量：量早了拿到的是上一批卡片的高度，水位会算小、预取会变晚。
    nextTick(() => {
      try {
        const query = createQuery()
        query.select('#feed-list').boundingClientRect()
        query.exec((res) => {
          const height = res?.[0]?.height ?? 0
          if (height <= 0) {
            listHeight = 0
            prefetchAt = 0
            return
          }
          let viewport = 667
          try {
            viewport = Taro.getSystemInfoSync().windowHeight || 667
          } catch {
            // 取不到视口高度时用 667 兜底（常见 iPhone 逻辑高度），只影响提前多少，不影响正确性
          }
          listHeight = height
          viewportHeight = viewport
          prefetchAt = Math.max(0, height - viewport - 400)
        })
      } catch {
        prefetchAt = 0
      }
    })
  } catch {
    prefetchAt = 0
  }
}

function switchTab(tab: TabKey): void {
  if (tab === activeTab.value) return
  // 1. 当前 tab 的列表与翻页器存档（patchItem 替换数组引用，缓存与当前列表共享同一引用，状态天然一致）
  tabSnapshots[activeTab.value] = { items: items.value, pager, exhausted: exhausted.value }
  activeTab.value = tab
  const snapshot = tabSnapshots[tab]
  if (snapshot) {
    // 2a. 回切已访问过的 tab：即时恢复，不发请求、不 loading，滚动位置还原（F1-f）
    items.value = snapshot.items
      renderLimit.value = RENDER_CHUNK
    renderStart.value = 0
    spacerTop.value = 0
    pager = snapshot.pager
    exhausted.value = snapshot.exhausted
    moreError.value = ''
    refreshing.value = false
    state.value = snapshot.items.length ? 'success' : 'empty'
    const scrollTop = recallFeedScroll(tab)
    if (scrollTop > 0) {
      void Promise.resolve(Taro.pageScrollTo?.({ scrollTop, duration: 0 })).catch(() => undefined)
    }
    return
  }
  // 2b. 首次访问的 tab：局部 loading（保留旧列表不闪空白），拉取期间顶部刷新条
  void load({ keepList: true })
}

useReachBottom(() => {
  // 到底了：先把还堵在渲染区外的卡片放上屏（那是用户已经翻到、只是没挂出来的内容），
  // 再拉下一页。反过来会先发请求，用户面前还是一片"到底了"。
  if (renderLimit.value < items.value.length) {
    renderLimit.value += RENDER_CHUNK
    schedulePrefetch()
    return
  }
  void loadMore()
})

// F1-f：按 tab 记录滚动位置（回切已访问 tab 时还原；不参与渲染，故不做响应式）
usePageScroll((event) => {
  // 待还期间不记账：路由收起/重建 feed 时会先抛一个 scrollTop=0，照记就会把待还的位置抹掉，
  // 于是"返回原位置"变成"静默无效"——这条守卫就是让下面那次还原真的能落地。
  if (restorePending) return
  rememberFeedScroll(activeTab.value, event.scrollTop)
  // 往回翻：先把顶部占位还原成真实卡片，别让用户撞见一块空白
  maybeRestoreRecycled(event.scrollTop)
  // 分批渲染先放行：渲染区尾部还没挂出来的卡片堵在前面，预取也就没意义
  maybeInflate(event.scrollTop)
  // 顶部回收：把已经滑出视口的批次换成等高占位（位置不动，DOM 少背一批）
  void maybeRecycleTop(event.scrollTop)
  // 预取（P2-1 的一部分）：离底还有一屏时就开始拉下一页，而不是等"触底"再拉。触底触发会在
  // 滑到页底的那一帧才发请求，用户必然看到一次白等；提前一屏把这次等待藏进滚动里。
  // loadMore 自带 loadingMore/exhausted/state 三重闸，重复调用安全。
  if (prefetchAt > 0 && event.scrollTop >= prefetchAt) {
    prefetchAt = 0
    void loadMore()
  }
})

/**
 * F1 任务 6：从详情页返回（或任何覆盖页退出）后恢复原滚动位置。
 *
 * 两种形态要分开处理：
 * - **实例还活着**（weapp 隐藏 tab、H5 被路由收起）：页面仍在，页高到位，立刻还位置。
 * - **实例被重建**（H5 从深链接详情返回，feed 重新挂载）：此刻只有加载骨架，页高还没
 *   起来，`pageScrollTo` 会被夹到骨架的高度上——看着"回到了顶部"，其实是还错了地方。
 *   故由 settleScrollRestore 在首屏落定后再还（见 load）。
 *
 * 位置从模块作用域的 feed-scroll-memory 取，而不是本组件实例：这正是缺口所在。
 */
useDidShow(() => {
  // 首屏还没落定：什么都不做，settleScrollRestore 会在落定后接手（那时页高才到位）。
  if (!firstLoadSettled) return
  applyRememberedScroll()
})

// 切回 tab 静默刷新：未读数/新内容不过夜。正在加载或出错态不打扰（错误态已有重试按钮）。
// 自定义 tabBar 同步（weapp）：写当前槽位 + 重算色板（设置页换皮肤后回来不能停在旧色）
useDidShow(() => {
  syncTabBar('home')
})
// 通知未读红点（weapp 自定义 tabBar）：60 秒节流拉一次未读数，红点状态写回 tabBar 组件
// （组件纯展示、不带请求逻辑——API base/令牌都在应用层，红点口径与 H5 一致：有未读即亮）
// 动作本体抽到 shared/tabbar-badge.ts：#59 之后"轮询到点"与"实时帧到达"是同一个动作的两个触发器，
// 复制两份迟早让红点在两处口径之间分叉。
let notifDotAt = 0
useDidShow(() => {
  if (process.env.TARO_ENV !== 'weapp') return
  // R-15 第二刀：登录态只读自 session store（token 指纹/登录态单一来源）——
  // 未登录不请求未读数，避免一次注定 401 的请求（无红点口径不变）。
  sessionStore.syncFromStorage()
  if (!sessionStore.authenticated) return
  const now = Date.now()
  if (now - notifDotAt < 60000) return
  notifDotAt = now
  void refreshWeappNotifDot()
})
useDidShow(() => {
  // 静默刷新不动用 fresh：这里只做"不过夜"的兜底，读缓存的 5 秒 TTL 本身就是它的新鲜度上界；
  // 强制回源会让首次进入（onMounted 之后紧跟一次 onShow）把同一首页多拉一次。
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})

// 下拉刷新：整页重新拉取（绕过读缓存），结束时收起下拉动画。
// keepList:true——下拉期间保留旧列表，只在顶部显示细刷新条，不闪骨架屏/白屏。
usePullDownRefresh(() => {
  void load({ fresh: true, keepList: true }).finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

defineExpose({ state, errorText, errorKind, activeTab, items, hiddenIds, loadingMore, moreError, exhausted, refreshing, tabSnapshots, whyVisible, whyText, whyReasonOf, reactionIds, reactionTarget, coverUrls, selfUserId, favoriteSheetOpen, pendingFavoriteId, onFavoriteFolderSelected, openCardMenu, load, loadMore, switchTab, bodyOf, coverUrlOf, likedOf, repostedOf, repostCountOf, canOpenAuthor, openAuthor, openDetail, toggleLike, openRepostSheet, confirmRepost, openReactionPanel, closeReactionPanel, pickReaction, panelKinds, primaryKind, partyWhenOf, partyFullOf, openPublish, publishSheetOpen, publishSheetActions, onPublishPick,
  // 批量处置（多选）
  selectMode, selectedIds, selectedCount, batchSheetVisible, batchBusy, batchActions,
  enterBatchMode, exitBatchMode, toggleSelect, onCardTap, onBatchPick })

onMounted(() => {
  void load()
  // 档位设置：渲染不等配置（全默认先行），到达后即时收敛面板与主档
  void loadReactionKindSettings().then((settings) => { kindSettings.value = settings })
  void (async () => {
    try {
      const user = await me()
      selfUserId.value = user.userId
      applyRestrictionFromProfile(user)
      // 管理视角由服务端角色直接驱动：管理员打开即管，普通用户/角色被回收自动关闭（2026-11-01 改造）
      setAdminRole(user.role)
    } catch {
      selfUserId.value = ''
    }
  })()
  // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）
  alertAccountRestrictionOnEnter()
})

// 卸载收口（AK-05）：H5 路由切走/页面回收后，撤销复位、媒体导航、爆裂移除、海报绘制四个到点回调不再触碰已卸载状态；
// weapp tab 页常驻不卸载，此处为 H5 兜底，常驻场景下回调落到仍有效的响应式状态。
onUnmounted(() => {
  if (undoTimer) { clearTimeout(undoTimer); undoTimer = null }
  if (mediaNavTimer !== null) { clearTimeout(mediaNavTimer); mediaNavTimer = null }
  if (burstTimer !== null) { clearTimeout(burstTimer); burstTimer = null }
  if (posterTimer !== null) { clearTimeout(posterTimer); posterTimer = null }
})
</script>

<style lang="scss">
.v2-feed {
  padding: 0 0 calc(56rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}
/* ── 三层壳容器：纯结构分区，不带视觉样式；可配区后续整区替换为低代码组件，不影响业务芯布局 ── */
.v2-feed__shell-top,
.v2-feed__shell-bottom { width: 100%; }
/* 底部运营位插槽（OperationSlot 预留位）：空占位零高度不占视觉；
   配置内容注入后由低代码 OperationSlot 组件自带样式接管，色值一律走 --feige-* 变量 */
.v2-feed__shell-slot { min-height: 0; }
/* ── Threads 式极简顶栏 ── */
.v2-feed__topbar {
  display: flex; align-items: center; gap: 20rpx;
  padding: 20rpx 32rpx 16rpx;
}
.v2-feed__logo {
  flex-shrink: 0;
  font-size: calc(46rpx * var(--feige-font-scale, 1)); font-weight: 900; font-style: italic;
  letter-spacing: -2rpx; color: var(--feige-text);
}
/* 通栏搜索入口（项6）：圆角搜索框样式，点按跳搜索页 */
.v2-feed__search-entry {
  flex: 1; min-width: 0;
  display: flex; align-items: center; gap: 12rpx;
  height: 64rpx; padding: 0 24rpx;
  background: var(--feige-field-bg);
  border-radius: var(--feige-radius-full);
}
.v2-feed__search-entry-icon { flex-shrink: 0; width: 30rpx; height: 30rpx; }
.v2-feed__search-entry-ph {
  flex: 1; min-width: 0;
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  /* 占位文字落在 #f2f2f2 输入面上：tertiary #767676 只有 4.06:1，用占位档 #6b6b6b = 4.60:1 */
  color: var(--feige-text-placeholder);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.v2-feed__publish-pill {
  padding: 14rpx 30rpx; border-radius: var(--feige-btn-radius);
  background: var(--feige-btn-bg); color: var(--feige-btn-text);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
  text { color: var(--feige-btn-text); }
}
/* 发布按钮一次性气泡：相对 publish-wrap 定位，箭头朝上指向胶囊；展示一次后写存储 */
.v2-feed__publish-wrap { position: relative; }
.v2-feed__publish-bubble {
  position: absolute; top: 88rpx; right: 0; z-index: 30;
  width: 320rpx; padding: 16rpx 20rpx; border-radius: var(--feige-radius-md);
  background: var(--feige-primary); color: var(--feige-primary-contrast);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.4;
  box-shadow: var(--feige-shadow-primary);
  animation: v2-feed-bubble-in 260ms cubic-bezier(0.22, 1, 0.36, 1);
}
.v2-feed__publish-bubble-arrow {
  position: absolute; top: -12rpx; right: 36rpx;
  width: 0; height: 0;
  border-left: 12rpx solid transparent; border-right: 12rpx solid transparent;
  border-bottom: 12rpx solid var(--feige-primary);
}
/* 同 OnboardingGuide：气泡只做位移，不依赖 opacity 起跳（动画被冻结在起始帧时气泡会整块隐形） */
@keyframes v2-feed-bubble-in {
  from { transform: translateY(-8rpx); }
  to { transform: translateY(0); }
}
/* 撤销条：处置后悬浮在底部安全区上方，点一次即回滚（6s 自动消失） */
.v2-feed__undo {
  position: fixed; left: 28rpx; right: 28rpx;
  bottom: calc(env(safe-area-inset-bottom) + 32rpx + var(--h5-bottomnav-h, 0px));
  z-index: 900;
  display: flex; align-items: center; justify-content: space-between; gap: 24rpx;
  padding: 22rpx 28rpx; border-radius: var(--feige-radius-md);
  background: var(--feige-text); color: var(--feige-bg);
  box-shadow: 0 12rpx 32rpx rgba(0, 0, 0, 0.18);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
}
.v2-feed__undo-text { flex: 1; opacity: 0.86; }
.v2-feed__undo-action { font-weight: 700; color: var(--feige-primary, #000000); }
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
/* ── 「为什么看到这条」（F1-h）：规则化解释面板 ── */
.v2-feed__why { display: flex; flex-direction: column; gap: 14rpx; padding: 8rpx 4rpx 4rpx; }
.v2-feed__why-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; }
.v2-feed__why-note { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
/* ── 局部刷新条（F1-f）：切 Tab 拉取期间保留旧列表，顶部一条细进度提示 ── */
.v2-feed__refreshing {
  display: flex; align-items: center; gap: 12rpx;
  padding: 14rpx 32rpx 6rpx;
  color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.v2-feed__refreshing-bar {
  width: 28rpx; height: 28rpx; border-radius: 50%; flex: none;
  border: 3rpx solid var(--feige-border);
  border-top-color: var(--feige-primary);
  animation: v2-feed-spin 720ms linear infinite;
}
@keyframes v2-feed-spin { to { transform: rotate(360deg); } }
/* ── 话题入口（F1 顶部减法）：一行轻量入口，取代原四宫格快捷卡 ── */
.v2-feed__topic-entry {
  display: flex; align-items: center; gap: 14rpx;
  margin: 4rpx 32rpx 8rpx; padding: 18rpx 22rpx;
  background: var(--feige-surface-muted); border-radius: var(--feige-radius-md);
}
.v2-feed__topic-entry-icon { width: 32rpx; height: 32rpx; flex: none; }
.v2-feed__topic-entry-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-feed__topic-entry-hint {
  flex: 1; min-width: 0; text-align: right;
  /* 这行说明文字压在 #efefef 灰卡上：tertiary #767676 只有 3.95:1，改用 secondary #666 = 4.93:1 */
  color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1));
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.v2-feed__topic-entry-arrow { width: 24rpx; height: 24rpx; flex: none; }
/* ── Threads 式帖子流：无边框，帖与帖之间 border-top 发丝线（2026-10-09 实测 threads.com：
      每帖 border-top 0.667px，首帖无线；首帖无线靠相邻选择器天然成立，末帖也不再拖线） ── */
.v2-feed__list { display: flex; flex-direction: column; }
/* 顶部回收占位盒：容器是 flex 列，子项默认 flex-shrink:1 会把这个"高度"压掉——
   一旦被压缩，页面总高变短、下方卡片整体上移，等于自己制造跳动。必须 flex:none 钉死。 */
.v2-feed__recycled { flex: none; width: 100%; }
.v2-feed__post {
  display: flex; gap: 20rpx;
  padding: 24rpx 28rpx;
  position: relative;
}
/* 批量多选：选中卡整体压一层浅底，选中点在右侧固定位置（不影响卡片原有排版） */
.v2-feed__post--selected { background: var(--feige-surface-muted); }
.v2-feed__select-dot {
  position: absolute; right: 12rpx; top: 50%; margin-top: -18rpx;
  width: 36rpx; height: 36rpx; border-radius: 50%;
  border: 2rpx solid var(--feige-border); background: var(--feige-bg);
  display: flex; align-items: center; justify-content: center;
}
.v2-feed__select-dot--on { border-color: var(--feige-cta); background: var(--feige-cta); }
.v2-feed__select-tick { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1; color: var(--feige-on-cta); }
/* 批量底部条：吸附在安全区上方，只在多选态出现 */
.v2-feed__batch-bar {
  position: fixed; left: 50%; right: auto; transform: translateX(-50%);
  width: min(calc(100% - 48rpx), calc(var(--h5-app-w) - 48rpx));
  bottom: calc(env(safe-area-inset-bottom) + 20rpx + var(--h5-bottomnav-h, 0px));
  z-index: 950;
  display: flex; align-items: center; gap: 20rpx;
  padding: 20rpx 28rpx; margin: 0;
  border-radius: var(--feige-radius-md);
  background: var(--feige-text); color: var(--feige-bg);
  box-shadow: 0 12rpx 32rpx rgba(0, 0, 0, 0.18);
}
/* 宽屏也只按 375 手机屏宽收口：固定条不能跨视口铺满 */
.v2-feed__batch-count { flex: 1; font-size: calc(26rpx * var(--feige-font-scale, 1)); }
.v2-feed__batch-exit { font-size: calc(26rpx * var(--feige-font-scale, 1)); opacity: 0.75; padding: 8rpx 12rpx; }
.v2-feed__batch-go { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; padding: 8rpx 12rpx; }
.v2-feed__batch-go--disabled { opacity: 0.45; }
.v2-feed__post + .v2-feed__post { border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
/* 列表项淡入：新挂载帖子自下 8rpx 淡入 240ms（翻页/切 Tab 换列表时逐项入场）。
   骨架项自带 pulse 呼吸，用 :not(--skeleton) 排除避免叠加；
   点赞乐观更新只替换卡片对象引用、DOM key 复用，不会重播本动画 */
.v2-feed__post:not(.v2-feed__post--skeleton) {
  animation: v2-feed-post-enter 0.24s ease-out;
}
/* 入场只做位移：卡片是每帖的正文，不能"靠动画结束才可见"。实测动画被节流/冻结时
   from 的 opacity:0 会让整屏帖子保持透明（DOM 完好、截图空白）；去掉 opacity 后
   最坏情况只是整体偏移 8rpx。 */
@keyframes v2-feed-post-enter {
  from { transform: translateY(8rpx); }
  to { transform: translateY(0); }
}
.v2-feed__post--first { padding-top: 20rpx; }
.v2-feed__post-avatar-col { padding-top: 2rpx; }
/* 匿名 persona 卡通头像：图片填满字母头像的圆框（与详情页 v2-detail__avatar--img 同口径） */
.v2-feed__avatar--img { overflow: hidden; }
.v2-feed__avatar-img { width: 100%; height: 100%; border-radius: 50%; display: block; }
.v2-feed__post-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10rpx; }
.v2-feed__post-head { display: flex; align-items: center; justify-content: space-between; }
.v2-feed__post-id { display: flex; align-items: center; gap: 8rpx; min-width: 0; }
.v2-feed__author {
  color: var(--feige-text); font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.v2-feed__verified { width: 26rpx; height: 26rpx; flex-shrink: 0; }
/* 匿名小角标（§3.4）：灰色 pill 仿 pin-tag，介于昵称与置顶标之间 */
.v2-feed__anon-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  white-space: nowrap; flex-shrink: 0;
}
.v2-feed__post-time { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); white-space: nowrap; }
/* ⋯ 菜单钮：官方三点图标（threads.com path），点距与热区保持原口径 */
.v2-feed__post-more { display: flex; align-items: center; padding: 8rpx 0 8rpx 16rpx; flex-shrink: 0; margin-left: auto; }
.v2-feed__post-more-icon { width: 36rpx; height: 36rpx; }
.v2-feed__post-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); line-height: 1.4; }
.v2-feed__post-body {
  color: var(--feige-text); font-size: calc(32rpx * var(--feige-font-scale, 1)); line-height: 1.5;
  /* 卡片正文是多段纯文本的截断预览：pre-wrap 保留空行分段（否则多段被折叠成一整块，
     截断在第 4 行时看不出段落结构）；word-break 是 -webkit-line-clamp 的前置条件。 */
  /* word-break 是 -webkit-line-clamp 的前置条件（2026-11-20 H5 实测）：缺它时，正文里的
     长 URL / 长 token 不折行，整行宽度撑到上千 px 被 overflow:hidden 硬切在卡片右边缘，
     连"…"都不出——看起来像文字被裁掉一截。加上之后长词按字符折行，clamp 才能正常落到第 4 行。*/
  word-break: break-word;
  white-space: pre-wrap;
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 4; overflow: hidden;
}
.v2-feed__post-cover-wrap { position: relative; margin-top: 4rpx; }
/* 单图封面固定 4:3（P2-1）：此前 `widthFix` 要等图片解码完才知道高度，滚动过程中每张图
   落地都会重排一次，是信息流掉帧的主要来源。改成定高框 + aspectFill 后，卡片高度在渲染前
   就是确定的——首屏骨架不再抖动，滚动也不必为图片重排。裁剪发生在框内，视觉上是"统一比例"。 */
.v2-feed__post-cover-wrap { position: relative; width: 100%; padding-bottom: 75%; overflow: hidden; border-radius: var(--feige-radius-md); }
.v2-feed__post-cover {
  position: absolute; left: 0; top: 0; width: 100%; height: 100%;
  border-radius: var(--feige-radius-md);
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
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: var(--feige-primary);
  font-weight: 600;
}
.v2-feed__post-actions { display: flex; align-items: center; gap: 40rpx; margin-top: 16rpx; }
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
.v2-feed__carousel-scroll {
  /* H5 的 scroll-view 内核是 display:inline 且无横轴 overflow：三图卡片会把页面撑到 747px，
     右侧直接被裁掉（实测 page scrollWidth 747 / 宽 360）。回到 block 并显式横滚。 */
  display: block;
  width: 100%;
  white-space: nowrap;
  overflow-x: auto;
  overflow-y: hidden;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
}
.v2-feed__carousel-cell {
  position: relative;
  display: inline-block;
  width: 72%; height: 460rpx;
  margin-right: 16rpx;
  vertical-align: top;
}
.v2-feed__carousel-cell:first-child { width: 88%; }
.v2-feed__carousel-img { width: 100%; height: 100%; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); display: block; }
.v2-feed__carousel-counter {
  position: absolute; right: 12rpx; bottom: 12rpx;
  padding: 4rpx 16rpx;
  border-radius: var(--feige-radius-full);
  background: rgba(0, 0, 0, 0.55);
  text { color: var(--feige-on-media); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-variant-numeric: tabular-nums; }
}
.v2-feed__repost-submit { margin-top: 20rpx; }
/* ── 点赞弹跳动画（Threads 心形：点按按钮 scale 1→1.3→1，200ms，紧凑回弹）── */
.v2-feed__act-icon { width: 40rpx; height: 40rpx; }
.v2-feed__act-icon--pop { animation: v2-feed-heart-pop 0.2s ease; }
@keyframes v2-feed-heart-pop {
  0% { transform: scale(1); }
  50% { transform: scale(1.3); }
  100% { transform: scale(1); }
}
.v2-feed__act-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-feed__act-count--liked { color: var(--feige-danger-text); }
/* ── 双击点赞心形爆裂（Threads/IG 手势反馈）── */
.v2-feed__burst {
  position: absolute; top: 0; right: 0; bottom: 0; left: 0;
  display: flex; align-items: center; justify-content: center;
  pointer-events: none;
  z-index: 2;
}
.v2-feed__burst-heart {
  width: 120rpx; height: 120rpx;
  filter: drop-shadow(0 8rpx 24rpx rgba(0, 0, 0, 0.35));
  animation: feige-heart-burst 0.4s cubic-bezier(0.17, 0.89, 0.32, 1.49) forwards;
}
/* 双击点赞爆裂（Threads/IG 口径，400ms）：scale 0→1.2→1、同步上浮 -20rpx、透明度 0→1→0 */
@keyframes feige-heart-burst {
  0% { transform: scale(0) translateY(0); opacity: 0; }
  45% { transform: scale(1.2) translateY(-20rpx); opacity: 1; }
  100% { transform: scale(1) translateY(-20rpx); opacity: 0; }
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
/* 空状态：Threads 极简——去圆框/描边/投影，淡灰图标居中 */
.v2-feed .feige-empty__icon {
  width: 96rpx; height: 96rpx; border-radius: 0;
  background: transparent; border: 0; box-shadow: none; margin-bottom: 12rpx;
}
.v2-feed__empty-glyph { width: 72rpx; height: 72rpx; opacity: 0.45; }

/* ── 置顶/热门小标签（UI 骨架）：浅灰圆角小胶囊，贴昵称旁 ── */
.v2-feed__pin-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  white-space: nowrap;
}
/* 内容状态标签：与内容详情横幅、个人主页条目标签同一枚（shared/content-status），
   三处同色同形，作者在任何一面看到的状态都不会互相打架 */
.v2-feed__state-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  white-space: nowrap;
}
/* ── 转发引用块（Threads 引用式转发）：浅灰底 + 左侧竖线 ── */
.v2-feed__repost-quote {
  display: flex; gap: 16rpx; margin-top: 4rpx;
  padding: 16rpx 18rpx; border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
}
.v2-feed__repost-quote-bar {
  width: 6rpx; border-radius: 3rpx; flex: none;
  background: var(--feige-text-tertiary); opacity: 0.45;
}
.v2-feed__repost-quote-body { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.v2-feed__repost-quote-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.4; }
.v2-feed__repost-quote-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
/* ── 投票帖骨架：均匀灰条（列表无计票，未投票态）── */
.v2-feed__poll { display: flex; flex-direction: column; gap: 14rpx; margin-top: 6rpx; }
.v2-feed__poll-option {
  padding: 20rpx 22rpx; border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
}
.v2-feed__poll-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.4; }
/* ── 组局卡（组局 a1）：浅底信息块——标签行（组局 + 报名进度/满员）+ 时间/地点行 ── */
.v2-feed__party {
  display: flex; flex-direction: column; gap: 8rpx;
  margin-top: 6rpx; padding: 18rpx 22rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
}
.v2-feed__party-head { display: flex; align-items: center; gap: 14rpx; }
.v2-feed__party-tag {
  padding: 2rpx 16rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-primary-soft); color: var(--feige-primary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
}
.v2-feed__party-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-feed__party-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); font-weight: 600; }
.v2-feed__party-when, .v2-feed__party-where { display: inline-flex; align-items: center; gap: 8rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-feed__party-icon { width: 24rpx; height: 24rpx; }
/* 底部加载更多：更小更淡 */
.v2-feed__list .feige-more { font-size: calc(24rpx * var(--feige-font-scale, 1)); padding: 20rpx 0; opacity: 0.75; }

/* ── 首屏骨架屏：与真实帖子同布局，浅灰块 + 轻微呼吸（全部走 CSS 变量，深浅色自适应）── */
.v2-feed__skeleton { display: flex; flex-direction: column; }
.v2-feed__post--skeleton { cursor: default; }
.v2-feed__sk {
  background: var(--feige-surface-muted);
  border-radius: var(--feige-radius-xs);
  animation: v2-feed-sk-pulse 1.4s ease-in-out infinite;
}
.v2-feed__sk-avatar { width: 72rpx; height: 72rpx; border-radius: 50%; flex: none; }
.v2-feed__sk-line { height: 28rpx; width: 100%; border-radius: var(--feige-radius-xs); }
.v2-feed__sk-line--head { width: 180rpx; }
.v2-feed__sk-line--short { width: 64%; }
.v2-feed__sk-media { width: 100%; height: 320rpx; border-radius: var(--feige-radius-md); margin-top: 8rpx; }
@keyframes v2-feed-sk-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.5; }
}

/* ── 右侧服务面板：桌面三栏已下线，任何宽度都不再显示（小程序形态没有右侧栏）── */
.v2-feed__aside { display: none; }

/* ── 举报向导确认步：补充说明输入（契约 detail，可空） ── */
.v2-feed__report-detail {
  display: block;
  width: 100%;
  box-sizing: border-box;
  margin: 20rpx 0 8rpx;
  padding: 20rpx;
  min-height: 160rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
  color: var(--feige-text);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.v2-feed__report-detail-count {
  display: block;
  text-align: right;
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
.v2-feed__report-confirm-text {
  display: block;
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
  line-height: 1.6;
}
.v2-feed__report-submit {
  text-align: center;
  margin-top: 20rpx;
  width: 100%;
  height: 80rpx;
  line-height: 80rpx;
  border: 0;
  border-radius: var(--feige-radius-full);
  background: var(--feige-cta);
  color: var(--feige-on-cta);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  font-weight: 700;
}

/* ── 分享海报（H5）：canvas 合成的真图片，可长按/保存 ── */
.v2-feed__share-wrap { display: flex; flex-direction: column; }
.v2-feed__share-poster-img {
  width: 100%;
  border-radius: var(--feige-radius-md);
  border: 1PX solid var(--feige-border);
  margin-bottom: 16rpx;
}
/* weapp 海报画布：canvas type="2d" 的 CSS 盒默认 300×150，而绘制缓冲区是 600×840（POSTER_W/H），
   不给尺寸就会把海报压成 2:1 —— H5 走 __share-poster-img（widthFix）看不出这个问题，
   二手订单页的同名画布写了 600rpx×840rpx，这里对齐同一口径（2026-11-22 扫描到）。 */
.v2-feed__share-poster-canvas {
  width: 600rpx;
  height: 840rpx;
  border-radius: var(--feige-radius-md);
  border: 1PX solid var(--feige-border);
  margin-bottom: 16rpx;
  background: var(--feige-surface-muted);
}
.v2-feed__share-poster-loading {
  padding: 120rpx 0;
  text-align: center;
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
  margin-bottom: 16rpx;
}
.v2-feed__share-sub { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-weight: 400; }
</style>
