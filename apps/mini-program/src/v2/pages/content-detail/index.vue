<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-detail feige-page">
    <view v-if="state === 'loading'" class="v2-detail__skeleton">
      <view class="v2-detail__skeleton-card">
        <view class="v2-detail__skeleton-author">
          <view class="v2-detail__skeleton-avatar" />
          <view class="v2-detail__skeleton-lines">
            <view class="v2-detail__skeleton-line v2-detail__skeleton-line--sm" />
            <view class="v2-detail__skeleton-line v2-detail__skeleton-line--xs" />
          </view>
        </view>
        <view class="v2-detail__skeleton-line v2-detail__skeleton-line--title" />
        <view class="v2-detail__skeleton-line" />
        <view class="v2-detail__skeleton-line" />
        <view class="v2-detail__skeleton-line v2-detail__skeleton-line--short" />
        <view class="v2-detail__skeleton-media" />
      </view>
    </view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <!-- 服务端访问策略拒绝（accessGranted=false 占位返回）：不猜内容，只给认证引导 -->
    <FeigeEmpty v-else-if="restricted" icon="feige-i-lock-gray" :title="restrictedText">
      <text v-if="content?.excerpt" class="v2-detail__excerpt">{{ content.excerpt }}</text>
      <button class="feige-button v2-detail__retry" @tap="goVerify">{{ readRemedy?.label ?? t('mini.contentDetail.verifyCta') }}</button>
    </FeigeEmpty>

    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-comment-gray"
      :title="t('mini.contentDetail.empty')"
    />

    <view v-else class="v2-detail__panel">
      <!-- ═══════════════════════════════════════════════════════════
           顶部运营壳（低代码可配区 / top shell slot）
           —— 默认不渲染；发布 content-detail-shell 后在主帖卡上方插入公告/运营位
           —— 主帖卡保持原生，避免把作者行/投票/串文等业务逻辑搬进低代码
           ═══════════════════════════════════════════════════════════ -->
      <LowcodeShell page-key="content-detail-shell" />
      <!-- 不设"管理模式"提示条：管理身份来自后台授权，不需要在正文顶部长期昭示 -->

      <!-- ═══════════════════════════════════════════════════════════
           主帖卡（原生业务芯，不在壳槽位内）
           —— 作者行/标题/正文/话题/投票/串文/媒体/动作行/统计/本人操作
           —— 节点级外观由上方 content-detail-shell 与页面皮肤共同覆盖
           ═══════════════════════════════════════════════════════════ -->
      <view class="feige-card v2-detail__main" @longpress="onPostLongPress">
        <!-- 主帖：Threads 式排版——作者行置顶（头像+粗昵称+灰时间+关注胶囊），正文白底黑字大号 -->
        <view class="v2-detail__author-row">
          <view class="v2-detail__author" @tap="openAuthorProfile">
            <view class="feige-avatar feige-avatar--md" :class="{ 'v2-detail__avatar--img': mainAuthorDisplay.avatarSrc }">
              <image v-if="mainAuthorDisplay.avatarSrc" class="v2-detail__avatar-img" :src="mainAuthorDisplay.avatarSrc" mode="aspectFill" />
              <template v-else>{{ mainAuthorDisplay.initial }}</template>
            </view>
            <view class="v2-detail__author-main">
              <view class="v2-detail__author-id">
                <text class="v2-detail__author-handle">{{ mainAuthorDisplay.name }}</text>
                <!-- 匿名 + 认证标（§3.6）：匿名时认证状态不展示（masked 行为保留） -->
                <view v-if="content?.author?.verification === 'VERIFIED' && !mainAuthorDisplay.isAnonymous" class="feige-i feige-i-verified-blue v2-detail__author-verified" />
                <!-- 匿名角标（§3.4 详情页主帖作者行同 feed 口径）：persona 名已是化名，角标给明示 -->
                <text v-if="mainAuthorDisplay.isAnonymous" class="v2-detail__anon-tag">{{ t('mini.anon.badge') }}</text>
              </view>
              <text class="v2-detail__author-sub">{{ relativeCreatedAt }}</text>
              <!-- 本人匿名帖辅助行（§3.4/§3.6 本人视角）：作者必须随时能看到读者看到的化名，
                   否则日后翻自己的帖子/追评时会认不出"这是哪条"。化名取读者视角统一出口。 -->
              <text v-if="selfAnonDisplayedVisible" class="v2-detail__anon-displayed">{{ t('mini.anon.displayed-as', { name: anonDisplayedAsName }) }}</text>
            </view>
          </view>
          <template v-if="showAuthorActions">
            <button
              class="v2-detail__follow-btn"
              :class="{ 'v2-detail__follow-btn--on': following }"
              :disabled="followSubmitting"
              @tap="toggleFollow"
            >{{ following ? t('mini.chat.toastFollowed') : t('mini.chat.follow') }}</button>
          </template>
          <button v-if="showAuthorActions" class="v2-detail__dm-btn" :disabled="dmSubmitting" @tap="startDm">{{ t('mini.common.dmLabel') }}</button>
          <!-- 主帖 ⋯（threads.com 实测：更多菜单在帖子右上，收藏/举报/复制链接在此） -->
          <view class="v2-detail__author-more feige-press" :aria-label="t('mini.common.moreLabel')" @tap.stop="moreSheetVisible = true">
            <view class="feige-i feige-i-more-gray v2-detail__author-more-icon" />
          </view>
        </view>

        <!-- 作者视角的非公开态（审核中/已下架）：服务端 statusGate 只对作者放行非 PUBLISHED 内容、
             其余读者先被拒，所以这枚横幅天然只出现在作者自己面前，不需要在前端再判身份 -->
        <view v-if="!isPublicContentState(content?.state)" class="v2-detail__state-banner">
          <text class="v2-detail__state-text">{{ contentStateLabel(content?.state) }}</text>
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

        <view v-if="content?.lostAndFound" class="v2-detail__party">
          <text>{{ content.lostAndFound.orientation === 'LOST' ? t('mini.publish.lostItem') : t('mini.publish.foundItem') }}</text>
          <text>{{ content.lostAndFound.itemCategory }}</text>
          <text>{{ formatDateTime(content.lostAndFound.occurredAt) }}</text>
          <text v-if="content.lostAndFound.resolved">{{ t('mini.publish.itemReturned') }}</text>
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
          <text class="v2-detail__poll-total">{{ poll.totalVoters }} {{ t('mini.tpl.voted') }}<template v-if="poll.myOptionId">{{ t('mini.tpl.you-voted-for') }}{{ myOptionLabel }}」</template></text>
        </view>

        <!-- 组局卡（组局 v1 发布闭环 2026-10-24）：仅 kind=PARTY 出现；
             展示时间/地点/报名进度，作者本人不显示报名按钮（服务端 403）。 -->
        <view v-if="party" class="v2-detail__party">
          <view class="v2-detail__party-head">
            <text class="v2-detail__party-tag">{{ t('mini.tpl.party') }}</text>
            <text v-if="party.closedAt" class="v2-detail__party-full">{{ t('mini.tpl.partyClosed') }}</text>
            <text v-else-if="party.full" class="v2-detail__party-full">{{ t('mini.tpl.party-full') }}</text>
            <text
              v-else
              class="v2-detail__party-count"
              @tap="openPartyRoster"
            >{{ t('mini.tpl.party-signed-up-count', { p1: party.signedUpCount, p2: party.capacity }) }}</text>
          </view>
          <view v-if="partyAtText" class="v2-detail__party-row">
            <view class="feige-i feige-i-clock-gray v2-detail__party-icon" /><text>{{ partyAtText }}</text>
          </view>
          <view class="v2-detail__party-row">
            <view class="feige-i feige-i-location-gray v2-detail__party-icon" /><text>{{ party.location }}</text>
          </view>
          <view class="v2-detail__party-actions">
            <button
              v-if="!isSelfContent"
              class="v2-detail__party-btn feige-press"
              :class="{ 'v2-detail__party-btn--joined': party.viewerJoined }"
              :disabled="partyActionSubmitting || party.full || !!party.closedAt"
              @tap="onPartyAction"
            >{{ partyActionLabel }}</button>
            <button
              v-if="isSelfContent && !party.closedAt"
              class="v2-detail__party-btn v2-detail__party-btn--close feige-press"
              :disabled="partyCloseSubmitting"
              @tap="onPartyClose"
            >{{ t('mini.tpl.partyCloseSignup') }}</button>
            <button
              v-if="isSelfContent"
              class="v2-detail__party-btn feige-press"
              @tap="openPartyRoster"
            >{{ t('mini.tpl.partyRoster') }}</button>
          </view>
        </view>

        <!-- 组局报名名册（P0-8）：组织者/管理员查看，按加入时间升序。
             用 scroll-view 而不是 view+overflow：小程序 WebView 里 view 的 overflow 不响应触摸滚动，
             名册超过 max-height 时后面的人根本划不出来（"只能看到前 8 个"）。 -->
        <view v-if="rosterOpen" class="v2-detail__roster-mask" @tap="closePartyRoster">
          <scroll-view
            class="v2-detail__roster"
            :class="{ 'v2-detail__roster--long': rosterMembers.length > 8 }"
            scroll-y
            :show-scrollbar="false"
            @tap.stop
          >
            <text class="v2-detail__roster-title">{{ t('mini.tpl.partyRoster') }}</text>
            <view v-if="rosterLoading" class="v2-detail__roster-row"><text>{{ t('mini.common.loading') }}</text></view>
            <view v-else-if="rosterError" class="v2-detail__roster-row"><text class="v2-detail__roster-error">{{ rosterError }}</text></view>
            <view v-else-if="rosterMembers.length === 0" class="v2-detail__roster-row"><text>{{ t('mini.tpl.partyRosterEmpty') }}</text></view>
            <view v-for="(member, index) in rosterMembers" :key="member.accountId" class="v2-detail__roster-row feige-press" @tap="openPartyMember(member.accountId)">
              <text class="v2-detail__roster-no">{{ index + 1 }}</text>
              <text class="v2-detail__roster-name">{{ t('mini.tpl.partyMemberNo', { no: member.accountId.slice(0, 8) }) }}</text>
              <text class="v2-detail__roster-time">{{ member.joinedAt }}</text>
            </view>
          </scroll-view>
        </view>

        <!-- 串文链（V60 串文 v1）：当前帖之后（含自身作为首环）的追加帖，叙事正序。
             Threads 式串联排版：小头像 + 竖向连接线 + 昵称/正文行（对标 threads.com 作者续串的串联视图） -->
        <view v-if="threadItems.length > 0" class="v2-detail__thread">
          <text class="v2-detail__thread-title">{{ t('mini.tpl.this-thread') }} {{ threadItems.length }} {{ t('mini.tpl.continuations') }}</text>
          <view
            v-for="item in threadItems"
            :key="item.id"
            class="v2-detail__thread-item feige-press"
            @tap="openDetail(item.id)"
          >
            <view class="v2-detail__thread-avatar-col">
              <view class="feige-avatar feige-avatar--sm v2-detail__thread-avatar" :class="{ 'v2-detail__avatar--img': threadDisplayOf(item).avatarSrc }">
                <image v-if="threadDisplayOf(item).avatarSrc" class="v2-detail__avatar-img" :src="threadDisplayOf(item).avatarSrc" mode="aspectFill" />
                <template v-else>{{ threadDisplayOf(item).initial }}</template>
              </view>
            </view>
            <view class="v2-detail__thread-main">
              <text class="v2-detail__thread-author">{{ threadDisplayOf(item).name }}</text>
              <text class="v2-detail__thread-body">{{ item.excerpt || item.title || '' }}</text>
            </view>
          </view>
        </view>

        <!-- 媒体：右缩进卡（与头像列对齐）；多图为横向轮播（threads.com 实测：单张 ~56% 宽 3:4、
             下一张露边、首图带 1/N 计数胶囊）；失败渲染占位。
             手势只认双击点赞（F3 §5.1 第 7 条）——此处不绑长按、单击也无其他语义，故不与任何动作并列。 -->
        <view
          v-if="mediaViews.length > 0"
          class="v2-detail__media"
          :class="{ 'v2-detail__media--multi': mediaViews.length > 1 }"
          @tap="onMediaTap"
        >
          <scroll-view v-if="mediaViews.length > 1" class="v2-detail__media-scroll" scroll-x :show-scrollbar="false">
            <view v-for="(media, index) in mediaViews" :key="media.mediaId" class="v2-detail__media-cell">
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
                <text>{{ media.failed ? t('mini.lowcode.imageLoadFailed') : t('mini.tpl.image-loading') }}</text>
              </view>
              <view v-if="index === 0" class="v2-detail__media-counter">
                <text>1/{{ mediaViews.length }}</text>
              </view>
            </view>
          </scroll-view>
          <template v-else>
            <image
              v-if="mediaViews[0]?.url"
              class="v2-detail__media-image v2-detail__media-image--single"
              :src="mediaViews[0]?.url"
              mode="widthFix"
              lazy-load
              @error="onMediaError(0)"
            />
            <view v-else class="v2-detail__media-placeholder">
              <view class="feige-i feige-i-image-gray v2-detail__media-glyph" />
              <text>{{ mediaViews[0]?.failed ? t('mini.lowcode.imageLoadFailed') : t('mini.tpl.image-loading') }}</text>
            </view>
          </template>
        </view>

        <!-- 主帖动作行（threads.com 实测：正文下内联、图标+计数；长按点赞键仍弹五档表态面板） -->
        <view class="v2-detail__actrow">
          <button
            class="v2-detail__act feige-press"
            :class="{ 'v2-detail__act--on': primaryActive }"
            :disabled="likeSubmitting"
            @tap="likeContent"
            @longpress="openReactionPanel"
          >
            <view class="feige-i v2-detail__act-icon" :class="[primaryActive ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-detail__act-icon--pop': primaryActive }]" />
            <text v-if="(content?.stats?.reactionCount ?? 0) > 0" :key="`rc-${content?.stats?.reactionCount}`" class="v2-detail__act-count v2-detail__act-count--bump" :class="{ 'v2-detail__act-count--on': primaryActive }">{{ formatCount(content?.stats?.reactionCount) }}</text>
          </button>
          <button class="v2-detail__act feige-press" @tap="focusComposer">
            <view class="feige-i feige-i-comment-gray v2-detail__act-icon" />
            <text v-if="(content?.stats?.commentCount ?? 0) > 0" :key="`cc-${content?.stats?.commentCount}`" class="v2-detail__act-count v2-detail__act-count--bump">{{ formatCount(content?.stats?.commentCount) }}</text>
          </button>
          <button class="v2-detail__act feige-press" :disabled="repostSubmitting" @tap="openRepostSheet">
            <view class="feige-i feige-i-repost-gray v2-detail__act-icon" />
            <text v-if="(content?.stats?.repostCount ?? 0) > 0" :key="`rp-${content?.stats?.repostCount}`" class="v2-detail__act-count v2-detail__act-count--bump">{{ formatCount(content?.stats?.repostCount) }}</text>
          </button>
          <!-- 主动作与信息流卡片统一为「赞 / 评论 / 转发 / 分享」四键（F1-g）。
               详情页的分享走复制链接（本页已有的统一出口）；列表页另带海报/朋友圈的完整分享面板，
               属页面能力差异，不是主动作集合差异——四键的可见性与顺序两端一致。 -->
          <button class="v2-detail__act v2-detail__share-btn feige-press" @tap="copyContentLink">
            <view class="feige-i feige-i-share-gray v2-detail__act-icon" />
          </button>
        </view>

        <view v-if="actionFailure" class="v2-detail__composer-feedback">
          <text>{{ actionFailure.text }}</text>
          <text class="v2-detail__action-remedy v2-detail__composer-remedy feige-press"
            @tap="openActionRemedy">{{ actionFailure.label }}</text>
        </view>
        <view class="v2-detail__stats">
          <text>{{ createdAtText }}</text>
          <text v-if="(content?.stats?.viewCount ?? 0) > 0">{{ formatCount(content?.stats?.viewCount) }} {{ t('mini.tpl.views') }}</text>
          <text v-if="(content?.stats?.viewerCount ?? 0) > 0" class="v2-detail__meta-item">{{ t('mini.tpl.viewersLine', { count: content?.stats?.viewerCount ?? 0 }) }}<template v-if="(content?.stats?.newViewerCount ?? 0) > 0">{{ t('mini.tpl.newViewersLine', { count: content?.stats?.newViewerCount ?? 0 }) }}</template></text>
          <!-- 互动明细：作者本人点开看t('mini.tpl.who-liked')（非作者点击由服务端 403，如实 toast）；计数已在上方动作行 -->
          <text v-if="(content?.stats?.reactionCount ?? 0) > 0" class="v2-detail__stats-actors" @tap="openReactionActors">{{ t('mini.tpl.see-who-liked') }}</text>
        </view>

        <!-- 本人内容：编辑（乐观锁）/ 删除（二次确认） -->
        <view v-if="isSelfContent" class="v2-detail__owner-actions">
          <button class="feige-pill feige-pill--plain" @tap="openEditor">
            <view class="v2-detail__pill-with-icon"><view class="feige-i feige-i-edit-indigo v2-detail__pill-icon" /><text>{{ t('mini.common.edit') }}</text></view>
          </button>
          <button v-if="content?.kind === 'POST'" class="feige-pill feige-pill--plain" @tap="appendToThread">
            <view class="v2-detail__pill-with-icon"><view class="feige-i feige-i-plus-indigo v2-detail__pill-icon" /><text>{{ t('mini.tpl.continue-thread') }}</text></view>
          </button>
          <button class="feige-pill feige-pill--danger" @tap="confirmDelete">{{ t('mini.common.delete') }}</button>
        </view>
      </view>
      <!-- ═══════════════════════════════════════════════════════════
           顶部壳 end
           ═══════════════════════════════════════════════════════════ -->

      <!-- ═══════════════════════════════════════════════════════════
           业务芯（硬编码 / business core）：评论列表 —— 保持不动
           ═══════════════════════════════════════════════════════════ -->
      <!-- 评论区：Threads 式流式列表（无边框卡），楼中楼为灰底圆角块 -->
      <view class="v2-detail__comments">
        <view class="v2-detail__comments-head">
          <!-- 回复数取服务端总数（stats.commentCount），不取 comments.length：
               列表一页只挂 20 层，用已加载数会让「心 5 / 3 条回复」在同一个页面里互相打脸；
               有更多页时下面还有「加载更多回复」，总数 + 可展开才对得上。 -->
          <text class="v2-detail__section">{{ replyCountHeadline }}</text>
          <!-- Threads 式排序切换（对标 "↑↓ 热门 ∨"）：热门=HOTTEST / 最新=NEWEST，服务端排序 -->
          <text class="v2-detail__sort" @tap="switchCommentSort">
            ↑↓ {{ commentSort === 'HOTTEST' ? t('mini.tpl.hot') : t('mini.tpl.latest') }} <text class="v2-detail__sort-caret">∨</text>
          </text>
        </view>

        <!-- 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：正文/媒体/互动栏不被整页错误页替换 -->
        <view v-if="commentLoadError" class="v2-detail__comments-error" @tap="onCommentsErrorTap">
          <text>{{ commentLoadError }}</text>
          <text v-if="discussionRemedy" class="v2-detail__comments-retry">{{ discussionRemedy.label }}</text>
          <text v-else-if="!commentsGone" class="v2-detail__comments-retry">{{ t('mini.tpl.tap-to-retry') }}</text>
        </view>

        <!-- 通知点进来但目标评论定位不到：明说"已删除或不可见"，不让用户对着帖子自己找 -->
        <view v-if="anchorMissing || anchorDeleted" id="anchor-notice" class="v2-detail__anchor-notice">
          <text>{{ t('mini.contentDetail.commentAnchorMissing') }}</text>
        </view>

        <view v-if="anchorError" class="v2-detail__comments-error" @tap="loadAnchorContext(anchorRetrySide)">{{ anchorError }} · {{ t('mini.tpl.tap-to-retry') }}</view>
        <view v-if="anchorContext" class="v2-detail__replies-toggle" @tap="leaveAnchor">{{ t('mini.contentDetail.backToComments') }}</view>
        <view v-if="pinnedComment && !anchorContext" class="v2-detail__pinned-comment feige-press" @tap="jumpToPinnedComment">
          <view class="v2-detail__pinned-comment-head">
            <text class="v2-detail__pinned-comment-label">
              {{ t(pinSource === 'ADMIN' ? 'mini.contentDetail.adminPinnedComment' : 'mini.contentDetail.authorPinnedComment') }}
            </text>
            <text class="v2-detail__pinned-comment-author">{{ commentDisplayNameOf(pinnedComment) }}</text>
          </view>
          <text class="v2-detail__pinned-comment-body">{{ pinnedComment.body }}</text>
          <text class="v2-detail__pinned-comment-link">{{ t('mini.contentDetail.tapToViewOriginal') }}</text>
        </view>
        <view v-if="renderedComments.length === 0 && !commentLoadError" class="v2-detail__empty">{{ t('mini.tpl.no-replies-yet-be-the-first') }}</view>
        <view v-for="comment in renderedComments" :id="`c-${comment.id}`" :key="comment.id" class="v2-detail__comment" :class="{ 'v2-detail__comment--expanded': expandedReplies[comment.id], 'v2-detail__comment--anchored': anchorFocusedDomId === `c-${comment.id}` }">
          <view class="v2-detail__comment-row" @longpress="openCommentMenu(comment)">
            <view class="v2-detail__comment-avatar-col feige-press" @tap="openCommenter(comment)">
              <view class="feige-avatar feige-avatar--sm" :class="{ 'v2-detail__avatar--img': commentAvatarUrlOf(comment) }">
                <image v-if="commentAvatarUrlOf(comment)" class="v2-detail__avatar-img" :src="commentAvatarUrlOf(comment)!" mode="aspectFill" />
                <template v-else>{{ commentAvatarInitialOf(comment) }}</template>
              </view>
            </view>
            <view class="v2-detail__comment-main">
              <!-- Threads 头部顺序（2026-10-07 实测）：昵称(常规字重，可点进主页) + 时间 + t('mini.tpl.author')标 -->
              <view class="v2-detail__comment-head">
                <text class="v2-detail__comment-author" @tap="openCommenter(comment)">{{ commentDisplayNameOf(comment) }}</text>
                <text class="v2-detail__comment-time">{{ relativeTimeOf(comment.createdAt) }}</text>
                <text v-if="isOpComment(comment)" class="v2-detail__comment-op">{{ t('mini.tpl.author') }}</text>
              </view>
              <text
                class="v2-detail__comment-body"
                :class="{ 'v2-detail__comment-body--clamped': isCommentCollapsed(comment) }"
                @tap="toggleCommentCollapse(comment)"
              >{{ comment.body }}</text>
              <text
                v-if="isCommentLong(comment)"
                class="v2-detail__comment-expand feige-press"
                @tap="toggleCommentCollapse(comment)"
              >{{ isCommentCollapsed(comment) ? t('mini.lowcode.collapseClose') : t('mini.lowcode.collapseOpen') }}</text>
              <!-- 评论配图（V64）：短时效签名链接，失败格占位；已删楼层只留占位文案不渲染图 -->
              <view v-if="comment.state !== 'DELETED' && (comment.mediaIds?.length ?? 0) > 0" class="v2-detail__comment-media">
                <template v-for="mediaId in comment.mediaIds" :key="mediaId">
                  <image
                    v-if="commentMediaUrls[mediaId]"
                    class="v2-detail__comment-media-img"
                    :src="commentMediaUrls[mediaId]"
                    mode="aspectFill"
                    lazy-load
                  />
                  <view v-else-if="commentMediaFailed[mediaId]" class="v2-detail__comment-media-ph"><text>{{ t('mini.common.loadFailed') }}</text></view>
                  <view v-else class="v2-detail__comment-media-ph"><text>{{ t('mini.tpl.image-loading') }}</text></view>
                </template>
              </view>
              <view class="v2-detail__comment-foot">
                <view
                  v-if="comment.state !== 'DELETED'"
                  class="v2-detail__comment-act feige-press"
                  :class="{ 'v2-detail__comment-act--on': commentLikedReactions[comment.id] }"
                  @tap="toggleCommentLike(comment)"
                >
                  <view class="feige-i v2-detail__comment-act-icon" :class="[commentLikedReactions[comment.id] ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-detail__comment-act-icon--pop': commentLikedReactions[comment.id] }]" />
                  <text v-if="(comment.reactionCount ?? 0) > 0" class="v2-detail__comment-act-count">{{ comment.reactionCount }}</text>
                </view>
                <!-- 回复键 = 气泡图标 + 回复计数（Threads 同款；契约 replyCount 在手） -->
                <view
                  v-if="comment.state !== 'DELETED'"
                  class="v2-detail__comment-act feige-press"
                  @tap="openReplySheet(comment)"
                >
                  <view class="feige-i feige-i-comment-gray v2-detail__comment-act-icon" />
                  <text v-if="(comment.replyCount ?? 0) > 0" class="v2-detail__comment-act-count">{{ comment.replyCount }}</text>
                </view>
                <text
                  v-if="isSelfComment(comment)"
                  class="v2-detail__comment-delete"
                  @tap="removeComment(comment)"
                >{{ t('mini.common.delete') }}</text>
              </view>
              <!-- 收起态开关（Threads/IG 口径）：迷你头像堆叠数据源两级——
                   ①服务端预览 comment.replyAuthors（契约 B1.5 后下发，展开前即可见）
                   ②本地缓存 repliesByComment（会话内已展开过）；两者都无则只出文字 -->
              <view
                v-if="!anchorContext && (comment.replyCount ?? 0) > 0 && !expandedReplies[comment.id]"
                class="v2-detail__replies-toggle feige-press"
                @tap="toggleReplies(comment)"
              >
                <view
                  v-for="mini in miniStackOf(comment)"
                  :key="mini.key"
                  class="feige-avatar v2-detail__replies-mini"
                  :class="{ 'v2-detail__avatar--img': mini.src }"
                >
                  <image v-if="mini.src" class="v2-detail__avatar-img" :src="mini.src" mode="aspectFill" />
                  <template v-else>{{ mini.initial }}</template>
                </view>
                <text>{{ t('mini.tpl.show-replies') }}</text>
              </view>
            </view>
          </view>
          <!-- 楼中楼（Threads 式脊柱）：展开后子回复移出内容列，挂在父头像正下方——
               脊柱从父头像底贯穿到末条子头像中心，子行头像与父头像同轴；不用灰底块 -->
          <view v-if="anchorContext || expandedReplies[comment.id]" class="v2-detail__replies-block">
            <text v-if="anchorContext?.hasNewer" class="v2-detail__replies-toggle" @tap="loadAnchorContext('newer')">{{ t('mini.contentDetail.newerReplies') }}</text>
            <view v-for="reply in anchorContext?.items ?? repliesByComment[comment.id] ?? []" :id="`r-${reply.id}`" :key="reply.id" class="v2-detail__reply" :class="{ 'v2-detail__reply--anchored': anchorFocusedDomId === `r-${reply.id}` }" @longpress.stop="openCommentMenu(reply)">
              <view class="v2-detail__reply-col">
                <view class="feige-avatar v2-detail__reply-avatar feige-press" :class="{ 'v2-detail__avatar--img': commentAvatarUrlOf(reply) }" @tap="openCommenter(reply)">
                  <image v-if="commentAvatarUrlOf(reply)" class="v2-detail__avatar-img" :src="commentAvatarUrlOf(reply)!" mode="aspectFill" />
                  <template v-else>{{ commentAvatarInitialOf(reply) }}</template>
                </view>
              </view>
              <view class="v2-detail__reply-main">
                <view class="v2-detail__reply-head">
                  <text class="v2-detail__reply-author" @tap="openCommenter(reply)">{{ commentDisplayNameOf(reply) }}</text>
                  <text class="v2-detail__comment-time">{{ relativeTimeOf(reply.createdAt) }}</text>
                  <text v-if="isOpComment(reply)" class="v2-detail__comment-op">{{ t('mini.tpl.author') }}</text>
                </view>
                <text
                  class="v2-detail__reply-body"
                  :class="{ 'v2-detail__reply-body--clamped': isCommentCollapsed(reply) }"
                  @tap="toggleCommentCollapse(reply)"
                >
                  <text v-if="replyMentionOf(reply) && reply.replyToCommentId !== comment.id" class="v2-detail__reply-mention">{{ t('mini.tpl.reply-to') }}{{ replyMentionOf(reply) }}：</text>{{ reply.body }}
                </text>
                <text
                  v-if="isCommentLong(reply)"
                  class="v2-detail__comment-expand feige-press"
                  @tap="toggleCommentCollapse(reply)"
                >{{ isCommentCollapsed(reply) ? t('mini.lowcode.collapseClose') : t('mini.lowcode.collapseOpen') }}</text>
                <view v-if="reply.state !== 'DELETED' && (reply.mediaIds?.length ?? 0) > 0" class="v2-detail__comment-media">
                  <template v-for="mediaId in reply.mediaIds" :key="mediaId">
                    <image
                      v-if="commentMediaUrls[mediaId]"
                      class="v2-detail__comment-media-img"
                      :src="commentMediaUrls[mediaId]"
                      mode="aspectFill"
                      lazy-load
                    />
                    <view v-else-if="commentMediaFailed[mediaId]" class="v2-detail__comment-media-ph"><text>{{ t('mini.common.loadFailed') }}</text></view>
                    <view v-else class="v2-detail__comment-media-ph"><text>{{ t('mini.tpl.image-loading') }}</text></view>
                  </template>
                </view>
                <!-- Threads 口径：每条回复都有完整操作行（点赞/回复键），与主评论同构 -->
                <view v-if="reply.state !== 'DELETED'" class="v2-detail__comment-foot">
                  <view
                    class="v2-detail__comment-act feige-press"
                    :class="{ 'v2-detail__comment-act--on': commentLikedReactions[reply.id] }"
                    @tap="toggleCommentLike(reply)"
                  >
                    <view class="feige-i v2-detail__comment-act-icon" :class="[commentLikedReactions[reply.id] ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-detail__comment-act-icon--pop': commentLikedReactions[reply.id] }]" />
                    <text v-if="(reply.reactionCount ?? 0) > 0" class="v2-detail__comment-act-count">{{ reply.reactionCount }}</text>
                  </view>
                  <view class="v2-detail__comment-act feige-press" @tap="openReplyToReply(comment, reply)">
                    <view class="feige-i feige-i-comment-gray v2-detail__comment-act-icon" />
                  </view>
                  <text
                    v-if="isSelfComment(reply)"
                    class="v2-detail__comment-delete"
                    @tap="removeComment(reply)"
                  >{{ t('mini.common.delete') }}</text>
                </view>
              </view>
            </view>
            <text v-if="repliesLoading[comment.id] && (repliesByComment[comment.id] ?? []).length === 0" class="v2-detail__reply-body v2-detail__reply-body--muted">{{ t('mini.tpl.loading-replies') }}</text>
            <view v-if="repliesError[comment.id]" class="v2-detail__comments-error" @tap="retryReplies(comment)">
              <text>{{ repliesError[comment.id] }}</text>
              <text class="v2-detail__comments-retry">{{ t('mini.tpl.tap-to-retry') }}</text>
            </view>
            <text
              v-if="!anchorContext && repliesHasMore[comment.id]"
              class="v2-detail__replies-toggle"
              :class="{ 'v2-detail__replies-toggle--disabled': repliesLoading[comment.id] }"
              @tap="!repliesLoading[comment.id] && loadMoreReplies(comment)"
            >{{ repliesLoading[comment.id] ? t('mini.common.loading') : t('mini.tpl.view-more-replies') }}</text>
            <text
              v-else-if="!anchorContext"
              class="v2-detail__replies-toggle"
              @tap="toggleReplies(comment)"
            >{{ t('mini.tpl.hide-replies') }}</text>
            <text v-if="anchorContext?.hasOlder" class="v2-detail__replies-toggle" @tap="loadAnchorContext('older')">{{ t('mini.contentDetail.olderReplies') }}</text>
          </view>
        </view>
        <button
          v-if="!anchorContext && hasMoreComments"
          class="v2-detail__more"
          :disabled="state === 'submitting'"
          @tap="loadMoreComments"
        >{{ state === 'submitting' ? t('mini.common.loading') : t('mini.tpl.load-more-replies') }}</button>
      </view>
    </view>
    <!-- ═══════════════════════════════════════════════════════════
         业务芯 end（评论列表到此结束）
         ═══════════════════════════════════════════════════════════ -->


    <!-- 本人编辑弹层：PATCH + expectedVersion 乐观锁；409 提示刷新 -->
    <view v-if="editorVisible" class="v2-detail__editor-mask" @tap="closeEditor">
      <view class="v2-detail__editor" @tap.stop>
        <text class="v2-detail__section">{{ t('mini.tpl.edit-content') }}</text>
        <input v-model="editTitle" placeholder-class="feige-ph" cursor-spacing="20" class="v2-detail__editor-input" :placeholder="t('mini.tpl.title-optional')" :disabled="editSubmitting" />
        <textarea v-model="editBody" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-detail__editor-body"
          :placeholder="t('mini.tpl.body')"
          :maxlength="-1"
          :disabled="editSubmitting"
        />
        <text v-if="editError" class="v2-detail__composer-error">{{ editError }}</text>
        <button v-if="editConflict" class="feige-pill feige-pill--plain" @tap="refreshAfterConflict">{{ t('mini.tpl.refresh-content') }}</button>
        <view class="v2-detail__editor-actions">
          <button class="feige-pill feige-pill--plain" :disabled="editSubmitting" @tap="closeEditor">{{ t('mini.common.cancel') }}</button>
          <button
            class="feige-pill"
            :disabled="editSubmitting || !editBody.trim()"
            @tap="saveEdit"
          >{{ editSubmitting ? t('mini.common.saving') : t('mini.tpl.save') }}</button>
        </view>
      </view>
    </view>

    <!-- ═══════════════════════════════════════════════════════════
         底部壳（低代码可配区 / bottom shell slot）：固定底部输入栏
         —— 胶囊"添加回复"入口 + 回复目标指示；后续低代码化可整体替换
         ═══════════════════════════════════════════════════════════ -->
    <!-- Threads 式底部：胶囊"添加回复"输入栏 + 分隔 + 图标操作行，合一个固定底栏；
         H5 端需抬高避让全局底栏（#h5-bottomnav z-index 更高，bottom:0 会被整条盖住） -->
    <!-- 只在正文真的加载出来后出现：加载中/错误态（404、跨校 403、需学生认证）若还留着这条
         "添加回复…"，等于对着一个看不见的内容开输入框——实测需学生认证的 403 帧底部就挂着它。 -->
    <view
      v-if="state === 'success'"
      class="v2-detail__bottombar"
      :class="{ 'v2-detail__bottombar--h5nav': !feigeWeappRuntime }"
    >
      <!-- threads.com 实测：串页底栏只有回复胶囊（头像+占位+配图快捷钮），互动全在主帖内联动作行 -->
      <view class="v2-detail__replybar" @tap="focusComposer">
        <view class="feige-avatar v2-detail__replybar-avatar">{{ (selfNickname || t('mini.common.meLabel')).slice(0, 1) }}</view>
        <text class="v2-detail__replybar-hint">{{ replyTarget ? `${t('mini.tpl.reply-to')}${replyTarget.handle}…` : replyBarPlaceholder }}</text>
        <view class="feige-i feige-i-image-gray v2-detail__replybar-quick" />
      </view>
      <view v-if="replyTarget" class="v2-detail__replytarget">
        <text>{{ t('mini.tpl.replying-to') }}{{ replyTarget.handle }}</text>
        <text class="v2-detail__replytarget-cancel" @tap="clearReplyTarget">{{ t('mini.common.cancel') }}</text>
      </view>
    </view>
    <!-- ═══════════════════════════════════════════════════════════
         底部壳 end
         ═══════════════════════════════════════════════════════════ -->

    <!-- 回复弹窗（Threads 式全屏 modal）：顶栏 取消|回复|发布 + 作者行 + 大输入区 + emoji -->
    <view v-if="replySheetVisible" class="v2-detail__sheet-mask">
      <view class="v2-detail__sheet-topbar">
        <text class="v2-detail__sheet-cancel" @tap="closeReplySheet">{{ t('mini.common.cancel') }}</text>
        <text class="v2-detail__sheet-title">{{ t('mini.common.replyAction') }}</text>
        <button
          class="v2-detail__sheet-post"
          :disabled="(commentSubmitting || replySubmitting) || !composerDraft.trim()"
          @tap="submitComposer"
        >{{ submittingLabel }}</button>
      </view>
      <view class="v2-detail__sheet">
        <view class="v2-detail__sheet-author">
          <view class="feige-avatar feige-avatar--md">{{ (selfNickname || t('mini.common.meLabel')).slice(0, 1) }}</view>
          <view class="v2-detail__sheet-author-main">
            <text class="v2-detail__sheet-author-name">{{ selfNickname || t('mini.common.meLabel') }}</text>
            <text v-if="replyTarget" class="v2-detail__sheet-author-sub">{{ t('mini.tpl.reply-to') }}{{ replyTarget.handle }}</text>
          </view>
          <text
            v-if="replyTarget"
            class="v2-detail__replytarget-cancel"
            @tap="clearReplyTarget"
          >{{ t('mini.tpl.cancel-reply-target') }}</text>
        </view>
        <textarea v-model="composerDraft" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-detail__sheet-input"
          :placeholder="t('mini.tpl.add-a-reply')"
          :maxlength="2000"
          :disabled="commentSubmitting || replySubmitting"
          :focus="replySheetVisible"
        />
        <!-- @ 联想（与发布页同逻辑：本地已关注用户过滤，零后端）：打 @ 即出列表，点选补全 handle -->
        <view v-if="mentionSuggest.length > 0" class="v2-detail__mention-suggest">
          <view
            v-for="user in mentionSuggest"
            :key="user.userId"
            class="v2-detail__mention-suggest-row feige-press"
            @tap="pickMentionSuggestion(user)"
          >
            <view class="feige-avatar feige-avatar--md">{{ user.handle.slice(0, 1).toUpperCase() }}</view>
            <text class="v2-detail__mention-suggest-name">@ {{ user.handle }}</text>
          </view>
        </view>
        <!-- 评论配图（契约 V64）：与发布页同一三步直传；上传中/失败不得混进提交 -->
        <view class="v2-detail__sheet-media">
          <view v-for="item in composerMedia" :key="item.key" class="v2-detail__sheet-media-item">
            <image v-if="item.filePath || item.remoteUrl" class="v2-detail__sheet-media-img" :src="item.filePath || item.remoteUrl" mode="aspectFill" />
            <view v-if="item.status === 'uploading'" class="v2-detail__sheet-media-mask"><text>{{ t('mini.common.uploading') }}</text></view>
            <view v-else-if="item.status === 'failed'" class="v2-detail__sheet-media-mask" @tap="retryComposerMedia(item.key)">
              <text>{{ t('mini.tpl.failed-tap-to-retry') }}</text>
            </view>
            <view v-else class="v2-detail__sheet-media-mask v2-detail__sheet-media-status" @tap="retryComposerMedia(item.key)">
              <text>{{ t(imageStateLabels[item.status]) }}</text>
            </view>
            <view class="v2-detail__sheet-media-remove feige-press" @tap="removeComposerMedia(item.key)"><text>×</text></view>
          </view>
          <!-- 满 9 张/上传中按钮仍渲染但点击无效（守卫在 chooseComposerMedia 里），用户不会困惑入口消失 -->
          <view
            class="v2-detail__sheet-media-add feige-press"
            @tap="chooseComposerMedia"
          >
            <view class="feige-i feige-i-plus-indigo v2-detail__sheet-media-add-icon" />
            <text>{{ composerMedia.length }}/9</text>
          </view>
        </view>
        <text v-if="composerDraft" class="v2-detail__composer-count">{{ codePointLength(composerDraft) }}/1000</text>
        <!-- 提交失败错误条（F3 §5.1 第 3 条）：真实原因 + 「下一步」。
             被限制/未认证/权限不足时只报原因等于把用户留在死胡同里；能一键抵达的原因
             （登录、学生认证）给出动作键，应用内无处可去的原因（拉黑、停用、网络）如实不给键。 -->
        <view v-if="deniedComposerUpload?.remedy" class="v2-detail__composer-errorbar">
          <text class="v2-detail__composer-error">{{ deniedComposerUpload.errorText }}</text>
          <text class="v2-detail__composer-remedy feige-press" @tap="goUploadRemedy">{{ deniedComposerUpload.remedy.label }}</text>
        </view>
        <view v-else-if="commentError || replyError" class="v2-detail__composer-errorbar">
          <text class="v2-detail__composer-error">{{ commentError || replyError }}</text>
          <text
            v-if="composerRemedy"
            class="v2-detail__composer-remedy feige-press"
            @tap="goComposerRemedy"
          >{{ composerRemedy }}</text>
        </view>
        <feige-emoji-picker @insert="insertEmoji" @backspace="composerDraft = deleteLastCodePoint(composerDraft)" />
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
        class="feige-button feige-button--block v2-detail__repost-submit"
        :disabled="repostSubmitting || !repostComment.trim()"
        @tap="confirmRepost"
      >{{ repostSubmitting ? t('mini.tpl.reposting') : t('mini.tpl.confirm-repost') }}</button>
    </FeigeBottomSheet>

    <!-- ⋯ 菜单（Threads 对齐）：收藏/举报收进更多面板 -->
    <FeigeActionSheet
      :visible="moreSheetVisible"
      :actions="moreSheetActions"
      @select="onMoreAction"
      @close="moreSheetVisible = false"
    />

    <!-- 评论长按菜单（Threads 口径）：他人评论可举报，本人评论给删除入口（与行内删除同通道） -->
    <FeigeActionSheet
      :visible="commentMenuVisible"
      :actions="commentMenuActions"
      @select="onCommentMenuPick"
      @close="commentMenuVisible = false"
    />

    <!-- 管理模式·主帖管理菜单：管理模式下长按主帖弹出（隐藏/删除/置顶/加精/禁言/拉黑/查看主页） -->
    <FeigeActionSheet
      :visible="adminPostSheetVisible"
      :actions="adminPostSheetActions"
      @select="onAdminPostPick"
      @close="adminPostSheetVisible = false"
    />

    <!-- 管理模式·禁言时长子菜单：选「禁言用户」后弹出 -->
    <FeigeActionSheet
      :visible="muteSheetVisible"
      :actions="muteSheetActions"
      @select="onMuteDurationPick"
      @close="muteSheetVisible = false"
    />

    <!-- 账号档案抽屉（用户处置卡）：事实来自服务端，解禁/解除禁言各一条反向出口 -->
    <FeigeBottomSheet
      :visible="userCardVisible"
      :title="t('mini.tpl.user-record')"
      show-close
      @close="userCardVisible = false"
    >
      <view class="v2-detail__user-card">
        <view v-if="userCardLoading" class="v2-detail__user-card-loading"><view class="feige-spinner" /></view>
        <feige-error-phase v-else-if="userCardError" :text="userCardError" kind="error" @retry="loadUserCard" />
        <template v-else>
          <view v-for="(line, index) in userCardFacts" :key="index" class="v2-detail__user-card-fact">
            <text>{{ line }}</text>
          </view>
          <view v-if="userCardActions.length > 0" class="v2-detail__user-card-actions">
            <view
              v-for="action in userCardActions"
              :key="action.key"
              class="v2-detail__user-card-action feige-press"
              :class="{ 'v2-detail__user-card-action--busy': userCardBusy === action.key }"
              @tap="runUserCardAction(action.key)"
            >{{ userCardBusy === action.key ? t('mini.common.submitting') : action.label }}</view>
          </view>
          <text v-else class="v2-detail__user-card-hint">{{ t('mini.tpl.user-card-no-action') }}</text>
        </template>
      </view>
    </FeigeBottomSheet>

    <!-- 撤销条（处置后 6s 内可回滚）：点一次即反向调用，误操作不用再走一遍菜单 -->
    <view v-if="undoState" class="v2-detail__undo feige-press" @tap="runUndo">
      <text class="v2-detail__undo-text">{{ undoState.text }}</text>
      <text class="v2-detail__undo-action">{{ t('mini.common.undo') }}</text>
    </view>

    <!-- 举报向导（Threads 对齐）：分类 → 确认 → 提交（提交后平台核实处理） -->
    <FeigeBottomSheet :visible="reportSheetOpen" :title="reportSheetTitle" @close="closeReportSheet">
      <template v-if="reportPickedReason === null">
        <view
          v-for="item in REPORT_REASONS"
          :key="item.value"
          class="feige-sheet__item"
          @tap="pickReportReason(item.value)"
        >
          <view class="feige-i feige-i-flag-red feige-sheet__icon" />
          <text class="feige-sheet__label">{{ reasonText(item.value) }}</text>
        </view>
      </template>
      <template v-else>
        <text class="v2-detail__report-confirm-text">{{ t('mini.tpl.report') }}{{ reportReasonLabel }}{{ t('mini.tpl.for') }}{{ reportTarget?.kind === 'COMMENT' ? t('mini.tpl.this-comment') : t('mini.tpl.this-content') }}{{ t('mini.tpl.the-platform-will-verify-after-submission') }}</text>
        <!-- 补充说明（契约 ReportCreateRequest.detail，可空；服务端按 500 码点判定超限 400） -->
        <textarea v-model="reportDetail" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-detail__report-detail"
          :maxlength="REPORT_DETAIL_MAX_CODEPOINTS"
          :placeholder="t('mini.feed.reportDetailPlaceholder')"
        />
        <text class="v2-detail__report-detail-count">{{ reportDetailCount }}/{{ REPORT_DETAIL_MAX_CODEPOINTS }}</text>
        <button
          class="v2-detail__report-submit"
          :disabled="reportSubmitting"
          @tap="submitReport"
        >{{ reportSubmitting ? t('mini.common.submitting') : t('mini.tpl.submit-report') }}</button>
      </template>
    </FeigeBottomSheet>

    <!-- 互动明细（作者可见）：点「N 赞」弹出，谁赞过 + 档位；撤回即刻出流 -->
    <view v-if="actorsSheet.visible" class="v2-actors__mask" @tap="closeReactionActors">
      <view class="v2-actors__sheet" @tap.stop>
        <view class="v2-actors__head">
          <text class="v2-actors__title">{{ t('mini.tpl.who-liked') }}</text>
          <text class="v2-actors__count">{{ content?.stats?.reactionCount ?? 0 }}</text>
        </view>
        <scroll-view scroll-y class="v2-actors__list">
          <view v-for="(actor, index) in actorsSheet.items" :key="`${actor.actorId}:${actor.kind}:${index}`" class="v2-actors__row">
            <view class="feige-avatar feige-avatar--md">{{ (actor.handle || t('mini.tpl.avatar-fallback')).slice(0, 1).toUpperCase() }}</view>
            <text class="v2-actors__name">{{ actor.handle || t('mini.tpl.deleted-account') }}</text>
            <text class="v2-actors__emoji">{{ reactionEmojiOf(actor.kind) }}</text>
          </view>
          <view v-if="actorsSheet.loading" class="v2-actors__hint">{{ t('mini.common.loading') }}</view>
          <view v-else-if="actorsSheet.error" class="v2-actors__hint v2-actors__hint--error" @tap="openReactionActors">{{ actorsSheet.error }} {{ t('mini.tpl.tap-to-retry') }}</view>
          <view v-else-if="actorsSheet.hasMore" class="v2-actors__hint" @tap="loadMoreReactionActors">{{ t('mini.common.loadMore') }}</view>
          <view v-else-if="actorsSheet.items.length === 0" class="v2-actors__hint">{{ t('mini.tpl.no-reactions-yet') }}</view>
        </scroll-view>
      </view>
    </view>
    <LowcodeShell page-key="content-detail-bottom-slot" />
  </view>
  <PrivacyAuthorizationSheet />
</template>

<script setup lang="ts">
import { useSessionStore } from '../../stores/session'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import PrivacyAuthorizationSheet from '../shared/PrivacyAuthorizationSheet.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

/**
 * V2 平行实现：内容详情。
 * 访问策略：服务端对未认证学生返回占位（accessGranted=false）或 403 学生认证家族错误码，
 * 两种情况都渲染 `STUDENT_VERIFY_GUIDE_TEXT`，绝不展示受限正文。
 *
 * 互动口径（契约事实）：
 * - Content 不携带本人表态状态/表态 ID，因此本页只做点赞（react），不做取消赞；
 *   计数以服务端返回（Reaction.totalCounter）为准，页面不维护"已赞"状态。
 * - 关注状态契约里没有"查询与某人的关系"读端点：按钮初始一律"关注"，点击只发 follow:true
 *   （单向关注语义，不做取消关注翻转），成功或重复关注冲突后按 FollowState.following 切"已关注"。
 * - 所有写操作幂等键由 client 统一生成并在重试中复用（见 services/api/client.ts）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import Taro, { useDidHide, useDidShow, useShareAppMessage } from '@tarojs/taro'
import { forumDraftOwner, forumDraftScope, forumWriteOptions } from '../../stores/forum-draft-owner'
import { forumImageState, imageStateLabels, readForumImageState, type ForumImageState, type ForumImageSource, selectedForumImage, forumUploadInput } from '../shared/forum-image-state'
import { feigeToast } from '../../shared/toast'
import { V2ApiError, generateIdempotencyKey } from '../../services/api/client'
import {
  addFavoriteItem,
  CONTENT_PATHS,
  createComment,
  createDmConversation,
  deleteComment,
  deleteContent,
  getContent,
  contentThreadPager,
  votePoll,
  joinParty,
  quitParty,
  closeParty,
  listPartyMembers,
  type PartyMembersView,
  getMediaDownloadUrl,
  getMediaDownloadUrls,
  listComments,
  listCommentReplies,
  getCommentContext,
  listFollows,
  listReactionActors,
  react,
  removeReaction,
  pinCommentByAuthor,
  unpinCommentByAuthor,
  repostContent,
  replyToComment,
  reportContent,
  reportComment,
  setFollow,
  updateContent,
} from '../../services/api/content'
import { uploadMediaFile } from '../../services/api/media'
import type { Comment, Content, ReactionActor } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, formatCount, formatDateTime, relativeTimeCn as relativeTimeOf, isResourceGone, remedyLabelOf, remedyUrlOf, schoolActionRemedy, studentVerifyGuideText, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromProfile } from '../shared/account-restriction'
import { buildShareLink } from '../../shared/share-link'
import { copyFailureHint, copyText } from '../../shared/clipboard'
import { contentDetailPath, contentStateLabel, isPublicContentState } from '../shared/content-status'
// 匿名展示统一口径（§3.4/§4.6）：persona 名/卡通头像/可互动守卫全走共享 helper，
// 删除本页 2026-10-14 的本地推断层（anonymousAvatar 旧实现把枚举 key 当 URL 用，是臆造）。
import {
  authorDisplay,
  canInteractWithAuthor,
  isAnonymousAuthor as sharedIsAnonymousAuthor,
  type AuthorDisplayLabels,
  type AuthorSnapshotPublic,
} from '../../shared/anonymous-display'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
import FeigeActionSheet from '../shared/FeigeActionSheet.vue'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import FavoriteFolderSheet from '../shared/FavoriteFolderSheet.vue'
import ReactionPanel from '../shared/ReactionPanel.vue'
import { REACTIONS, type ReactionKind } from '../shared/reactions'
import { REPORT_REASONS, reportReasonLabel as reasonText } from '../shared/report-reasons'
import { isReportInCooldown, markReportSubmitted } from '../shared/report-guard'
import { loadReactionKindSettings, type ReactionKindSettings, DEFAULT_PUBLIC_KINDS } from '../shared/reaction-kinds'
import { setAdminRole } from '../shared/admin-mode'
import { can } from '../shared/abilities'
import { adminReason } from '../shared/admin-reasons'
import { showReasonModal } from '../shared/editable-modal'
import { alertAccountRestrictionOnEnter, assertWriteAllowed } from '../shared/account-restriction'
import { requestSubscribe } from '../../shared/subscribe'
import {
  adminBanUser,
  adminDeleteComment,
  adminDeleteContent,
  adminFeatureContent,
  adminGetUserDetail,
  adminHideContent,
  adminMuteUser,
  adminPinContent,
  adminRestoreContent,
  adminUnfoldContent,
  adminUnmuteUser,
  adminListContentComments,
  MUTE_DURATION_LABEL_KEYS,
  muteDurationLabel,
  type AdminUserDetail,
  type MuteDuration,
} from '../../services/api/admin'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.contentDetail')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

/** 举报原因枚举已抽至 shared/report-reasons（feed 卡片菜单共用同一来源）。 */

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const actionFailure = ref<{ text: string; label: string; url: string } | null>(null)
function showActionError(cause: unknown, fallback: string): void {
  const remedy = schoolActionRemedy(cause)
  const text = errorTextOf(cause, fallback)
  actionFailure.value = remedy ? { text, ...remedy } : null
  if (!remedy) feigeToast(text)
}
function openActionRemedy(): void {
  if (actionFailure.value) void Taro.navigateTo({ url: actionFailure.value.url })
}
// shallowRef：Content 体量大（author/poll/topics/mediaIds），整体替换即触发，
// 不做深层代理；patchStats 本就是整体替换 stats 对象。
const content = shallowRef<Content | null>(null)
const restricted = ref(false)
const restrictedText = ref(studentVerifyGuideText())
const readRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)
const discussionRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)
// shallowRef：评论列表点赞/折叠只局部替换命中项，不深层追踪整条评论。
const comments = shallowRef<Comment[]>([])
const pinnedComment = shallowRef<Comment | null>(null)
const pinSource = ref<'AUTHOR' | 'ADMIN' | null>(null)
const nextCursor = ref<string | null>(null)
const hasMoreComments = ref(false)
/**
 * 评论区分批渲染（与信息流同一手法）：评论区可以靠"加载更多"攒到几百层，每层还带回复、
 * 媒体、行内动作，一次全挂就是成百上千节点——管理员逐层处置时最容易感到"点一下要等一下"。
 *
 * 只挂前 COMMENT_CHUNK 层，滚到底再放行；未挂出的楼层仍在 `comments` 里（计数、去重、
 * 定位、乐观插入口径都不变）。被回复楼层的 `pageScrollTo` 定位会先把 limit 推到那一层，
 * 否则"跳到某层"会跳到一个还没上屏的位置（和服务端分页无关，纯前端渲染窗口）。
 */
const COMMENT_CHUNK = 30
const commentRenderLimit = ref(COMMENT_CHUNK)
const anchorContext = shallowRef<Awaited<ReturnType<typeof getCommentContext>> | null>(null)
const renderedComments = computed(() => anchorContext.value ? [anchorContext.value.root] : comments.value.slice(0, commentRenderLimit.value))
const anchorSession = useSessionStore()
const anchorScope = () => {
  const fingerprint = anchorSession.tokenFingerprint
  const session = forumDraftScope().session || fingerprint
  return [session, anchorSession.viewer?.id, anchorSession.tenantCacheKey, contentId.value].join('|')
}
const anchorError = ref('')
const anchorBusy = ref(false)
let pageGeneration = 0
let pageMounted = false
function pageIsCurrent(generation: number): boolean {
  return pageMounted && generation === pageGeneration
}
let anchorRequest = 0
let anchorRetrySide: 'older' | 'newer' | undefined
function leaveAnchor(): void {
  clearAnchorScroll()
  anchorRequest += 1
  pinnedTargetOverride.value = ''
  anchorContext.value = null
  anchorError.value = ''
  anchorBusy.value = false
  anchorDeleted.value = false
  anchorMissing.value = false
  anchorFocusedDomId.value = ''
}

/**
 * 评论标题的回复数：服务端总数优先（`stats.commentCount`），退化到已加载层数。
 * 只在列表里数会和服务端下发的总数打架——同一屏互动行写着心 5、标题写着 3 条回复，
 * 用户没法判断到底有几条。有更多页时标题给总数、下方给「加载更多回复」，口径才自洽。
 */
const replyCountHeadline = computed(() => {
  const total = content.value?.stats?.commentCount ?? 0
  const count = total > 0 ? total : comments.value.length
  return count > 0 ? t('mini.tpl.reply-count', { p1: count }) : t('mini.common.replyAction')
})

// ---------- 楼中楼（GET /comments/{id}/replies，按父评论就地分页） ----------
// 以下 Record 全部整体替换写回，shallowRef 去掉深层代理开销。
const repliesByComment = shallowRef<Record<string, Comment[]>>({})
const repliesCursor = shallowRef<Record<string, string | null>>({})
const repliesHasMore = shallowRef<Record<string, boolean>>({})
const expandedReplies = shallowRef<Record<string, boolean>>({})
// 加载/错误态按楼层隔离（论坛审查 P2-2）：此前的全局单飞会让"快速展开第二层"被静默丢弃，
// 错误也被 toast 吞掉后渲染成"暂无回复"，与 replyCount 矛盾
const repliesLoading = shallowRef<Record<string, boolean>>({})
const repliesError = shallowRef<Record<string, string>>({})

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

/** 通知直达面板：`focus=actors` 进页后自动拉"谁赞过"名单（赞/表态通知）。 */
const focusParam = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.focus ?? ''
})
let actorsFocusHandled = false

/**
 * 通知入口带过来的目标评论（`commentId=`）：评论/回复通知必须落到"具体那一楼"。
 * 只认查询参数——服务端 route 里的 `#c-` 在 H5 hash 路由与 weapp navigateTo 下都到不了页面。
 */
const pinnedTargetOverride = ref('')
const targetCommentId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return pinnedTargetOverride.value || (params?.commentId ?? '').trim()
})

/** 目标评论的定位结果：找到就滚动+闪一下；找不到就明说"已删除/不可见"，不静默停在帖子开头。 */
const anchorMissing = ref(false)
const anchorDeleted = ref(false)
const anchorFocusedDomId = ref('')
let anchorHandled = false
let anchorFlashTimer: ReturnType<typeof setTimeout> | null = null
const anchorScrollTimers: Array<ReturnType<typeof setTimeout>> = []
/** 手写缓动滚动的逐帧 interval 句柄：460ms 自终止，但卸载钩子也要能兜底摘掉（I-8）。 */
const scrollAnimIntervals: Array<ReturnType<typeof setInterval>> = []
const createdAtText = computed(() => formatDateTime(content.value?.createdAt))

/** 作者行下方灰字：与全局同一 Threads 口径（shared relativeTimeCn），不再维护本地副本。 */
const relativeCreatedAt = computed(() => relativeTimeOf(content.value?.createdAt))

/**
 * 匿名身份展示层（2026-11-01 匿名改版）：判定/命名/头像映射全部收口到
 * {@link ../shared/anonymous-display}（单一口径源），本页只保留"取词 + 适配"的薄壳。
 * 旧实现（2026-10-14）的臆造点在此删除：它把契约枚举 key（如 "fox"）当图片 URL 直接
 * 塞给 <image>，且匿名回落链里混入了真实 handle；契约如今真正下发 anonymousName/
 * anonymousAvatar，统一走 helper 的"persona 优先、绝不回落 handle、key→本地 png"口径。
 */
function anonLabels(): AuthorDisplayLabels {
  return {
    anonymousFallbackName: t('mini.tpl.anonymous-classmate'),
    unknownName: t('mini.common.campusClassmate'),
    anonymousFallbackInitial: t('mini.tpl.avatar-fallback-anonymous'),
    initialFallback: t('mini.tpl.avatar-fallback'),
  }
}
/** 主帖/评论/楼中楼/串文链/回复 @ 名的统一出口。 */
function displayOf(author?: AuthorSnapshotPublic | null) {
  return authorDisplay(author ?? null, anonLabels())
}
function threadDisplayOf(item: Content) { return displayOf(item.author) }
/** 匿名或脱敏作者：authorId 是别名，不提供主页/关注/私信入口（共享 helper 同口径）。 */
function isAnonymousAuthor(author?: AuthorSnapshotPublic | null): boolean {
  return sharedIsAnonymousAuthor(author)
}
/** 展示名：匿名 → persona（缺失回落"匿名同学"，绝不回落 handle）；实名 → handle。 */
function displayNameOf(author?: AuthorSnapshotPublic | null): string {
  return displayOf(author).name
}

/**
 * 评论/回复作者的匿名口径合并：契约把"这条评论是匿名"标在 Comment 顶层 `anonymous`，
 * 把脱敏后的 persona 放在 author 快照里。若服务端只标了顶层、author 里残留真实 handle，
 * 直接按 handle 渲染就把真名露在页面上（此时 authorId 已是稳定别名，展示名更不该是真名）。
 * 判定仍交给共享 helper（不在这里另造一套规则），只把顶层标记并进快照。
 */
function commentAuthorSnapshot(comment: Comment): AuthorSnapshotPublic | null {
  const author = comment.author ?? null
  if (!author) return null
  return comment.anonymous && !isAnonymousAuthor(author) ? { ...author, anonymous: true } : author
}

/** 评论/楼中楼回复的展示名出口（与 displayNameOf 同规则，额外并进评论级匿名标记）。 */
function commentDisplayNameOf(comment: Comment): string {
  return displayOf(commentAuthorSnapshot(comment)).name
}
/** 评论/回复头像：同样走合并后的快照——否则匿名评论会渲染出真实头像地址/真名首字母。 */
function commentAvatarUrlOf(comment: Comment): string | undefined {
  return displayOf(commentAuthorSnapshot(comment)).avatarSrc ?? undefined
}
function commentAvatarInitialOf(comment: Comment): string {
  return displayOf(commentAuthorSnapshot(comment)).initial
}

/**
 * 主帖作者行统一出口。本人匿名帖特殊一步（§3.6 本人视角"真实昵称 + 角标 + 对外展示为"）：
 * 服务端按查看者口径对本人下发真实 handle 时（ownedByViewer=true），把展示名换回真实
 * 昵称——读者视角仍是 persona，不受影响；服务端只下发 persona 时自然退化回 persona。
 */
const mainAuthorDisplay = computed(() => {
  const display = displayOf(content.value?.author)
  if (display.isAnonymous && isSelfContent.value && content.value?.author?.handle) {
    const handle = content.value.author.handle
    return { ...display, name: handle, initial: handle.slice(0, 1).toUpperCase() }
  }
  return display
})
const selfAnonDisplayedVisible = computed(() => mainAuthorDisplay.value.isAnonymous && isSelfContent.value)
/** 「对外展示为」里的化名：恒取读者视角（即便本人行显示的是真实昵称）。 */
const anonDisplayedAsName = computed(() => displayOf(content.value?.author).name)

/** 底部回复条占位（Threads 实测"回复{作者名}..."口径）：作者可展示时带名，否则通用文案。 */
const replyBarPlaceholder = computed(() => {
  const author = content.value?.author
  const handle = author && !author.anonymous && !author.masked ? author.handle : ''
  return handle ? t('mini.tpl.reply-to-p1', { p1: (handle) }) : t('mini.tpl.add-a-reply')
})

/** 匿名/脱敏作者的 authorId 是稳定别名而非真实用户 ID：不提供主页/关注/私信入口（共享 helper 同口径）。 */
const authorInteractable = computed(() => canInteractWithAuthor(content.value?.author))

/**
 * 本人内容判定。2026-11-01 匿名改版：契约 Content 已下发 {@code ownedByViewer}
 * （匿名帖对本人仍可识别，用于编辑/删除/角标）——在场优先采信；旧服务端不下发
 * （undefined）时保持旧口径回退：authorId 相等且非匿名。
 */
const isSelfContent = computed(() => {
  const owned = content.value?.ownedByViewer
  if (owned !== undefined) return owned === true
  const author = content.value?.author
  return Boolean(author && !author.anonymous && selfUserId.value && author.authorId === selfUserId.value)
})

const showAuthorActions = computed(() => authorInteractable.value && !isSelfContent.value)

async function loadSelf(): Promise<void> {
  const generation = pageGeneration
  try {
    const user = await me()
    if (!pageIsCurrent(generation)) return
    selfUserId.value = user.userId
    selfNickname.value = user.nickname || ''
    applyRestrictionFromProfile(user)
    // 管理视角由服务端角色直接驱动：管理员打开即管，普通用户/角色被回收自动关闭（2026-11-01 改造）
    setAdminRole(user.role)
    // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）
    alertAccountRestrictionOnEnter()
  } catch {
    if (!pageIsCurrent(generation)) return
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
  const generation = pageGeneration
  if (loaded.kind !== 'POST') return
  threadLoading.value = true
  try {
    const first = await contentThreadPager(loaded.id, { limit: 50 }).next()
    if (!pageIsCurrent(generation)) return
    threadItems.value = first?.items ?? []
  } catch {
    if (pageIsCurrent(generation)) threadItems.value = [] // 链读失败不打断详情主体验
  } finally {
    if (pageIsCurrent(generation)) threadLoading.value = false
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
  void Taro.navigateTo?.({ url: contentDetailPath(contentId) })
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
  actionFailure.value = null
  pollVoting.value = true
  try {
    const next = await votePoll(content.value!.id, optionId, { idempotencyKey: generateIdempotencyKey() })
    poll.value = next
    // 投票计数变化同步回 stats 展示位（若有）：详情 stats 无投票位，无需 patch
  } catch (cause) {
    showActionError(cause, t('mini.contentDetail.voteFailed'))
  } finally {
    pollVoting.value = false
  }
}

// ---------- 组局卡（组局 v1 发布闭环 2026-10-24）----------
// 本地态独立于 content.party：joinParty/quitParty 响应只回 signedUpCount，
// 与详情出口返回的 ContentPartyState（含 viewerJoined/full）合并，避免乐观漂移。
type PartyMember = PartyMembersView['items'][number]
const party = ref<NonNullable<Content['party']> | null>(null)
const partyActionSubmitting = ref(false)

function syncPartyFromContent(): void {
  party.value = content.value?.party ?? null
}

const partyActionLabel = computed(() => {
  if (partyActionSubmitting.value) return t('mini.common.publishing')
  if (party.value?.viewerJoined) return t('mini.tpl.party-quit')
  return t('mini.tpl.party-join')
})

/**
 * 组局时间：契约是 DateTimeRfc3339，直接插值会把 `2026-11-22T09:00:00+08:00` 原样甩给用户
 * （2026-11-20 H5 实测：整行变成机器时间戳，和前面的"🕒"挤在一起）。
 */
const partyAtText = computed(() => formatDateTime(party.value?.partyAt))

async function onPartyAction(): Promise<void> {
  const current = party.value
  if (!current || partyActionSubmitting.value) return
  const contentId = content.value?.id
  if (!contentId) return
  partyActionSubmitting.value = true
  try {
    const receipt = current.viewerJoined
      ? await quitParty(contentId, { idempotencyKey: generateIdempotencyKey() })
      : await joinParty(contentId, { idempotencyKey: generateIdempotencyKey() })
    // 服务端回执只带 signedUpCount：viewerJoined 按本次动作语义翻转，full 按容量重算
    party.value = {
      ...current,
      signedUpCount: receipt.signedUpCount,
      viewerJoined: !current.viewerJoined,
      full: receipt.signedUpCount >= current.capacity,
    }
  } catch (cause) {
    showActionError(cause, t('mini.contentDetail.voteFailed'))
  } finally {
    partyActionSubmitting.value = false
  }
}

// ---------- 组局生命周期（P0-4/8，2026-11-06）----------
// 关闭报名（组织者）：确认后调用 partyClose；关闭后 join 按钮永久禁用、徽标显示「已关闭报名」。
const partyCloseSubmitting = ref(false)

async function onPartyClose(): Promise<void> {
  if (partyCloseSubmitting.value) return
  const contentId = content.value?.id
  if (!contentId) return
  const result = await Taro.showModal?.({
    title: t('mini.tpl.partyCloseSignup'),
    content: t('mini.tpl.partyCloseConfirm'),
  })
  if (!result?.confirm) return
  partyCloseSubmitting.value = true
  try {
    await closeParty(contentId, { idempotencyKey: generateIdempotencyKey() })
    party.value = party.value ? { ...party.value, closedAt: new Date().toISOString() } : null
    feigeToast(t('mini.tpl.partyCloseDone'), { icon: 'success' })
  } catch (cause) {
    showActionError(cause, t('mini.contentDetail.voteFailed'))
  } finally {
    partyCloseSubmitting.value = false
  }
}

// 报名名册（P0-8）：组织者/管理员按需拉取，展示加入顺序；点行跳该成员用户主页。
const rosterOpen = ref(false)
const rosterLoading = ref(false)
const rosterError = ref('')
const rosterMembers = ref<PartyMember[]>([])

async function openPartyRoster(): Promise<void> {
  const contentId = content.value?.id
  if (!contentId || rosterLoading.value) return
  rosterOpen.value = true
  rosterLoading.value = true
  rosterError.value = ''
  try {
    const view = await listPartyMembers(contentId)
    rosterMembers.value = view.items
  } catch (cause) {
    rosterMembers.value = []
    rosterError.value = errorTextOf(cause, t('mini.tpl.partyRosterFailed'))
  } finally {
    rosterLoading.value = false
  }
}

function closePartyRoster(): void {
  rosterOpen.value = false
}

function openPartyMember(accountId: string): void {
  rosterOpen.value = false
  Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${encodeURIComponent(accountId)}` })
}

/**
 * 关注按钮中性态（契约无"查关系"读端点，初始恒显"关注"）：点击只发 follow:true，
 * 不再用 following 初值 false 做翻转——否则对早已关注的作者，点一下会变成 follow:false 误取关。
 * 服务端对重复关注若回冲突类错误，静默吞掉并按"已关注"呈现。
 */
async function toggleFollow(): Promise<void> {
  const author = content.value?.author
  if (!authorInteractable.value || !author || followSubmitting.value) return
  followSubmitting.value = true
  try {
    const result = await setFollow({ targetUserId: author.authorId, follow: true })
    following.value = result.following
    feigeToast(t('mini.chat.toastFollowed'))
  } catch (cause) {
    // 重复关注的冲突类错误（409/CONFLICT/FOLLOW_*）：静默吞掉并标记已关注，不误报失败
    const alreadyFollowing = cause instanceof V2ApiError
      && (cause.httpStatus === 409 || cause.code === 'CONFLICT' || /FOLLOW/i.test(cause.code))
    if (alreadyFollowing) {
      following.value = true
      feigeToast(t('mini.chat.toastFollowed'))
    } else {
      showActionError(cause, t('mini.contentDetail.followFailed'))
    }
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
    showActionError(cause, t('mini.common.dmCreateFailed'))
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
  const generation = pageGeneration
  const session = forumDraftScope().session
  const current = () => pageIsCurrent(generation) && forumDraftScope().session === session
  const ids = loaded.mediaIds ?? []
  mediaViews.value = ids.map((mediaId) => ({ mediaId, url: '', failed: false }))
  const missing = [...new Set(ids)]
  if (missing.length === 0) return
  // P2-7：详情页同样走批量取链，一次换全部图片链接（原为 Promise.all 逐条扇出）。
  try {
    const batch = await getMediaDownloadUrls(missing, { onImage(id, url) {
      const index = ids.indexOf(id)
      if (current() && mediaViews.value[index]?.mediaId === id) mediaViews.value[index].url = url
    } })
    if (!current()) return
    for (const [mediaId, entry] of Object.entries(batch.urls ?? {})) {
      const index = ids.indexOf(mediaId)
      if (index >= 0 && mediaViews.value[index]?.mediaId === mediaId) mediaViews.value[index].url = entry.url
    }
    for (const rejected of batch.rejected ?? []) {
      const index = ids.indexOf(rejected.mediaId)
      if (index >= 0 && mediaViews.value[index]?.mediaId === rejected.mediaId) {
        mediaViews.value[index].failed = true
      }
    }
  } catch {
    if (!current()) return
    // 批量端点不可用（老后端）→ 退化逐条，保持既有占位行为
    await Promise.all(missing.map(async (mediaId) => {
      const index = ids.indexOf(mediaId)
      try {
        const download = await getMediaDownloadUrl(mediaId)
        if (current() && mediaViews.value[index]?.mediaId === mediaId) mediaViews.value[index].url = download.url
      } catch {
        if (current() && mediaViews.value[index]?.mediaId === mediaId) mediaViews.value[index].failed = true
      }
    }))
  }
}

function onMediaError(index: number): void {
  if (mediaViews.value[index]) mediaViews.value[index].failed = true
}

// ---------- 互动栏 ----------
const likeSubmitting = ref(false)
const favoriteSubmitting = ref(false)
/** 会话内已藏态（FavoriteItem.id = 收藏反应事实 ID）：有值即可取消收藏 */
const favoritedItemId = ref('')
/** 收藏选夹面板（P3-5）：收藏前显式选目标夹/新建，不再静默落进第一个夹 */
const favoriteSheetOpen = ref(false)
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
  void Taro.vibrateShort?.() // 长按点赞键弹表态面板：轻震动
  reactionPanelVisible.value = true
}

function closeReactionPanel(): void {
  reactionPanelVisible.value = false
}

/** 表态重复（409 REACTION_DUPLICATE）：静默吞掉，以服务端计数为准，不弹 toast。 */
function isReactionDuplicate(cause: unknown): boolean {
  return cause instanceof V2ApiError
    && (cause.httpStatus === 409 || cause.code === 'REACTION_DUPLICATE')
}

async function pickReaction(kind: ReactionKind): Promise<void> {
  if (!contentId.value || likeSubmitting.value) return
  const existing = reactionByKind.value[kind]
  likeSubmitting.value = true
  const previousCount = content.value?.stats?.reactionCount ?? 0
  const previousActualCount = content.value?.stats?.actualReactionCount ?? previousCount
  try {
    if (existing) {
      patchStats({ reactionCount: Math.max(0, previousCount - 1),
        actualReactionCount: Math.max(0, previousActualCount - 1) })
      await removeReaction(existing)
      const next = { ...reactionByKind.value }
      delete next[kind]
      reactionByKind.value = next
    } else {
      patchStats({ reactionCount: previousCount + 1, actualReactionCount: previousActualCount + 1 })
      const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind })
      reactionByKind.value = { ...reactionByKind.value, [kind]: reaction.id }
      if (typeof reaction.reactionCount === 'number' && typeof reaction.actualReactionCount === 'number') {
        patchStats({ reactionCount: reaction.reactionCount, actualReactionCount: reaction.actualReactionCount })
      }
    }
    reactionPanelVisible.value = false
  } catch (cause) {
    patchStats({ reactionCount: previousCount, actualReactionCount: previousActualCount })
    if (!isReactionDuplicate(cause)) {
      showActionError(cause, t('mini.common.reactFailed'))
    }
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
  const generation = pageGeneration
  if (!pageMounted || !contentId.value || actorsSheet.loading) return
  actorsSheet.loading = true
  actorsSheet.error = ''
  try {
    const page = await listReactionActors('CONTENT', contentId.value, {
      cursor: cursor ?? undefined,
      limit: 20,
    })
    if (!pageIsCurrent(generation)) return
    actorsSheet.items = cursor ? [...actorsSheet.items, ...page.items] : page.items
    actorsSheet.cursor = page.nextCursor ?? null
    actorsSheet.hasMore = page.hasMore
  } catch (cause) {
    // 403（非作者）/404 与其他失败一样如实内联，不整页打断
    if (!pageIsCurrent(generation)) return
    actorsSheet.error = errorTextOf(cause, t('mini.tpl.failed-to-load-interaction-details'))
  } finally {
    if (pageIsCurrent(generation)) actorsSheet.loading = false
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
  const previousActualCount = content.value?.stats?.actualReactionCount ?? previousCount
  const activeId = reactionByKind.value[kind]
  if (activeId) {
    patchStats({ reactionCount: Math.max(0, previousCount - 1),
      actualReactionCount: Math.max(0, previousActualCount - 1) })
    try {
      await removeReaction(activeId)
      const next = { ...reactionByKind.value }
      delete next[kind]
      reactionByKind.value = next
    } catch (cause) {
      patchStats({ reactionCount: previousCount, actualReactionCount: previousActualCount })
      if (!isReactionDuplicate(cause)) {
        showActionError(cause, kind === 'LIKE' ? t('mini.tpl.failed-to-unlike') : t('mini.tpl.failed-to-remove-reaction'))
      }
    } finally {
      likeSubmitting.value = false
    }
    return
  }
  void Taro.vibrateShort?.() // 点赞（点亮）成功路径：轻震动反馈
  patchStats({ reactionCount: previousCount + 1, actualReactionCount: previousActualCount + 1 })
  try {
    const reaction = await react({ targetType: 'CONTENT', targetId: contentId.value, kind })
    reactionByKind.value = { ...reactionByKind.value, [kind]: reaction.id }
    // 计数以服务端返回为准，缺失时保持本地 +1 即时反馈
    if (typeof reaction.reactionCount === 'number' && typeof reaction.actualReactionCount === 'number') {
      patchStats({ reactionCount: reaction.reactionCount, actualReactionCount: reaction.actualReactionCount })
    }
  } catch (cause) {
    patchStats({ reactionCount: previousCount, actualReactionCount: previousActualCount })
    if (!isReactionDuplicate(cause)) {
      showActionError(cause, kind === 'LIKE' ? t('mini.common.likeFailed') : t('mini.common.reactFailed'))
    }
  } finally {
    likeSubmitting.value = false
  }
}

// ---------- 媒体双击点赞（F3 §5.1 第 7 条）：三种手势互不误触 ----------

/** 双击判定窗口：两次点击间隔 ≤ 该值算一次双击，与主流客户端一致。 */
const MEDIA_DOUBLE_TAP_MS = 300
/** 上一次媒体点击时刻；0 表示"没有待配对的上一击"（初值 / 已配对 / 超窗后都回到 0）。 */
let lastMediaTapAt = 0

/**
 * 媒体区手势：只认双击。
 *
 * <p>为什么要在这里做手势分层：媒体区此前没有任何手势，而三种语义必须各归其位——
 * 媒体=双击点赞、主帖动作行=tap 主档 / longpress 弹出档位面板、评论=tap 点赞 /
 * longpress 菜单。任何一处都不并列两种动作，就不存在"长按顺带点了赞"这类误触。
 *
 * <p>为什么不用框架的 dblclick：weapp 没有该事件，H5 与小程序必须共用同一条判定，
 * 否则两端行为分叉——测试也只可能覆盖其中一端。
 */
function onMediaTap(): void {
  const now = Date.now()
  const isDouble = lastMediaTapAt !== 0 && now - lastMediaTapAt <= MEDIA_DOUBLE_TAP_MS
  // 配对成功后清零：三连击不会被算成"第二对"；超窗后也自然回到"待配对"。
  lastMediaTapAt = isDouble ? 0 : now
  if (!isDouble) return
  void doubleTapLike()
}

/** 双击点赞：幂等点亮主档。已点亮则忽略——双击的语义是"赞"，不是"切换"。 */
async function doubleTapLike(): Promise<void> {
  const kind = primaryKind.value
  if (!contentId.value || likeSubmitting.value) return
  // 已点亮直接返回：否则双击的第二下会把刚点上的赞取消掉。
  if (reactionByKind.value[kind]) return
  await likeContent()
}

/** 评论表态（论坛审查：契约 Comment.reactionCount 此前 UI 未消费）；会话内双态，口径同点赞。 */
const commentLikedReactions = shallowRef<Record<string, string>>({})
const commentLikeSubmitting = shallowRef<Record<string, boolean>>({})

/** 局部 patch 一条评论/回复：只替换主评论流里命中那一项、以及楼中楼里命中那一楼层，
 *  不再 map 全部评论 + 重建所有楼层（点赞一次只重渲那一行）。 */
function patchComment(id: string, patch: Partial<Comment>): void {
  const list = comments.value
  const ci = list.findIndex((c) => c.id === id)
  if (ci >= 0) {
    const next = list.slice()
    next[ci] = { ...next[ci], ...patch }
    comments.value = next
  }
  // 楼中楼回复与主评论同为 Comment 实体（Threads 口径：每条回复都有自己的点赞/回复/删除）。
  // 只重写命中的那一楼层，不遍历所有楼层重建数组。
  const repliesMap = repliesByComment.value
  for (const floorId of Object.keys(repliesMap)) {
    const floor = repliesMap[floorId]
    const ri = floor.findIndex((r) => r.id === id)
    if (ri >= 0) {
      const nextFloor = floor.slice()
      nextFloor[ri] = { ...nextFloor[ri], ...patch }
      repliesByComment.value = { ...repliesMap, [floorId]: nextFloor }
      break
    }
  }
}

async function toggleCommentLike(comment: Comment): Promise<void> {
  if (commentLikeSubmitting.value[comment.id]) return
  const existingId = commentLikedReactions.value[comment.id]
  const wasLiked = Boolean(existingId)
  if (!wasLiked) void Taro.vibrateShort?.() // 评论点赞点亮：轻震动
  const previousCount = comment.reactionCount ?? 0
  const previousActualCount = comment.actualReactionCount ?? previousCount
  commentLikeSubmitting.value = { ...commentLikeSubmitting.value, [comment.id]: true }
  // 乐观更新：立即翻转心形与计数，不等接口；失败回滚。
  // '' 为空串（falsy → 心形灰），'optimistic' 为真值（心形红），接口成功后替换为真实 reaction.id。
  commentLikedReactions.value = { ...commentLikedReactions.value, [comment.id]: wasLiked ? '' : 'optimistic' }
  patchComment(comment.id, {
    reactionCount: wasLiked ? Math.max(0, previousCount - 1) : previousCount + 1,
    actualReactionCount: wasLiked ? Math.max(0, previousActualCount - 1) : previousActualCount + 1,
  })
  try {
    if (wasLiked) {
      await removeReaction(existingId)
      const rest = { ...commentLikedReactions.value }
      delete rest[comment.id]
      commentLikedReactions.value = rest
    } else {
      const reaction = await react({ targetType: 'COMMENT', targetId: comment.id, kind: 'LIKE' })
      commentLikedReactions.value = { ...commentLikedReactions.value, [comment.id]: reaction.id }
      if (typeof reaction.reactionCount === 'number' && typeof reaction.actualReactionCount === 'number') {
        patchComment(comment.id, { reactionCount: reaction.reactionCount,
          actualReactionCount: reaction.actualReactionCount })
      }
    }
  } catch (cause) {
    const rest = { ...commentLikedReactions.value }
    if (wasLiked) rest[comment.id] = existingId
    else delete rest[comment.id]
    commentLikedReactions.value = rest
    patchComment(comment.id, { reactionCount: previousCount, actualReactionCount: previousActualCount })
    if (!isReactionDuplicate(cause)) {
      showActionError(cause, t('mini.common.likeFailed'))
    }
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
  // P3-5：收藏前弹选夹面板（此前静默落进第一个收藏夹，多夹用户看到错误落点）
  favoriteSheetOpen.value = true
}

/** 选夹回调：面板选定了目标夹才真正写入；已藏态与计数在写入成功后才更新。 */
async function onFavoriteFolderSelected(folderId: string, folderName: string): Promise<void> {
  favoriteSheetOpen.value = false
  if (!contentId.value || favoriteSubmitting.value) return
  favoriteSubmitting.value = true
  try {
    const item = await addFavoriteItem(folderId, { targetType: 'CONTENT', targetId: contentId.value })
    // FavoriteItem.id 即收藏反应事实 ID：持有它才有取消能力（论坛 P1-7 此前只进不出）
    favoritedItemId.value = item.id
    patchStats({ favoriteCount: (content.value?.stats?.favoriteCount ?? 0) + 1 })
    void Taro.vibrateShort?.() // 收藏成功：轻震动反馈（测试/不支持环境静默跳过）
    feigeToast(t('mini.tpl.saved-to-p1', { p1: (folderName) }))
  } catch (cause) {
    showActionError(cause, t('mini.common.favoriteFailed'))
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
    feigeToast(t('mini.tpl.removed-from-favorites'))
  } catch (cause) {
    showActionError(cause, t('mini.tpl.failed-to-remove-favorite'))
  } finally {
    favoriteSubmitting.value = false
  }
}

function scrollToComments(): void {
  const result = Taro.pageScrollTo?.({ selector: '.v2-detail__comments', duration: 300 })
  result?.catch?.(() => undefined)
}

// ── 转发（2026-10-09 实测 threads.com：点 ↻ 弹「转发/引用」菜单，选「转发」立即执行、
//    无二次确认、留在原页只出 toast。契约仅 repostContent 一个操作，菜单如实单项「转发」；
//    转发总是挂到根内容：转发转发链时服务端按根聚合（repostRoot））──
// ── 转发（运行后端要求转发必带附言，2026-10-09 实测「转发必须填写附言」）：
//    点 ↻ 打开附言面板（Threads 引用式转发口径），确认后带 comment 提交、留在原页只出 toast；
//    转发总是挂到根内容：转发转发链时服务端按根聚合（repostRoot））──
const repostSheetOpen = ref(false)
const repostComment = ref('')

function openRepostSheet(): void {
  if (repostSubmitting.value) return
  repostComment.value = ''
  repostSheetOpen.value = true
}

async function confirmRepost(): Promise<void> {
  const comment = repostComment.value.trim()
  if (!contentId.value || repostSubmitting.value) return
  if (!comment) {
    feigeToast(t('mini.contentDetail.repostNoteRequired'))
    return
  }
  repostSubmitting.value = true
  try {
    const rootId = content.value?.repostRoot ?? content.value?.id ?? contentId.value
    await repostContent(contentId.value, { rootContentId: rootId, comment })
    feigeToast(t('mini.contentDetail.repostSucceeded'), { icon: 'success' })
    repostSheetOpen.value = false
  } catch (cause) {
    showActionError(cause, t('mini.tpl.repost-failed'))
  } finally {
    repostSubmitting.value = false
  }
}

// ---------- 举报向导（Threads 对齐）：分类 sheet → 确认 → 提交（提交后平台核实处理） ----------
const reportSheetOpen = ref(false)
const reportPickedReason = ref<(typeof REPORT_REASONS)[number]['value'] | null>(null)
const reportReasonLabel = computed(() => (reportPickedReason.value ? reasonText(reportPickedReason.value) : ''))
const reportSubmitting = ref(false)
/** 举报目标（Threads 口径：评论可单独举报）：CONTENT=主帖 / COMMENT=评论或楼中楼回复（回复即评论） */
const reportTarget = ref<{ kind: 'CONTENT' | 'COMMENT'; id: string } | null>(null)
const reportSheetTitle = computed(() => reportTarget.value?.kind === 'COMMENT' ? t('mini.tpl.report-this-comment') : t('mini.tpl.report-this-content'))
/** 补充说明码点上限：契约 ReportCreateRequest.detail 按 500 码点判定超限（400），前端同口径截断。 */
const REPORT_DETAIL_MAX_CODEPOINTS = 500
const reportDetail = ref('')
const reportDetailCount = computed(() => Array.from(reportDetail.value.trim()).length)

/** 打开举报向导的统一闸门：防滥用前端限频（60s 冷却窗内先提示，服务端 429 由信封文案兜底）。 */
function openReportTarget(target: { kind: 'CONTENT' | 'COMMENT'; id: string }): void {
  if (isReportInCooldown()) {
    feigeToast(t('mini.feed.reportCooldownHint'))
    return
  }
  reportTarget.value = target
  reportPickedReason.value = null
  reportDetail.value = ''
  reportSheetOpen.value = true
}

function openReportSheet(): void {
  if (!contentId.value) return
  openReportTarget({ kind: 'CONTENT', id: contentId.value })
}

/** 评论长按菜单入口：同一举报向导，目标切到该条评论。 */
function openCommentReport(comment: Comment): void {
  if (comment.state === 'DELETED') return
  openReportTarget({ kind: 'COMMENT', id: comment.id })
}

function pickReportReason(value: (typeof REPORT_REASONS)[number]['value']): void {
  reportPickedReason.value = value
}

function closeReportSheet(): void {
  reportSheetOpen.value = false
  reportPickedReason.value = null
  reportTarget.value = null
  reportDetail.value = ''
}

async function submitReport(): Promise<void> {
  const reason = reportPickedReason.value
  const target = reportTarget.value
  if (!target || !reason || reportSubmitting.value) return
  reportSubmitting.value = true
  try {
    const detail = reportDetail.value.trim()
    const body = { reason, ...(detail ? { detail } : {}) }
    const receipt = target.kind === 'COMMENT'
      ? await reportComment(target.id, body)
      : await reportContent(target.id, body)
    markReportSubmitted()
    feigeToast(receipt.status === 'RECEIVED' ? t('mini.contentDetail.reportAccepted') : t('mini.contentDetail.reportSubmitted'))
    closeReportSheet()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.contentDetail.reportFailed')))
  } finally {
    reportSubmitting.value = false
  }
}

// ---------- ⋯ 菜单（Threads 对齐：收藏/举报收进更多菜单，底栏只留四键） ----------
const moreSheetVisible = ref(false)
// ⋯ 菜单（2026-10-09 实测 threads.com 主帖菜单：复制链接/收藏/没兴趣/举报——嵌入代码等端上无意义项不搬）
const moreSheetActions = computed(() => [
  { key: 'copy', get label() { return t('mini.enums.data.copy-link') }, icon: 'feige-i-share-gray' },
  { key: 'favorite', label: favoritedItemId.value ? t('mini.tpl.remove-from-favorites') : t('mini.common.favorite'), icon: 'feige-i-star-gray' },
  { key: 'report', label: t('mini.common.report'), icon: 'feige-i-flag-red', danger: true },
])
function onMoreAction(key: string): void {
  if (key === 'copy') void copyContentLink()
  else if (key === 'favorite') void favoriteContent()
  else if (key === 'report') openReportSheet()
}

/** 复制内容链接（Threads 菜单首项）：H5 链接同分享口径。 */
async function copyContentLink(): Promise<void> {
  // P3-3：http 访问下 navigator.clipboard 不存在，复制必然失败且原因不可见——
  // 走统一出口，失败时给「长按选择」的可执行指引而不是一句"复制失败"。
  const link = buildShareLink(discussionSharePath())
  if (!link) {
    // weapp 未注入 TARO_APP_H5_ORIGIN：产不出有效链接就明说，不复制死链（X-16）。
    feigeToast(t('mini.common.shareUnavailable'))
    return
  }
  const outcome = await copyText(link)
  feigeToast(outcome.copied ? t('mini.common.linkCopied') : copyFailureHint(outcome.reason))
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

async function closeEditor(): Promise<void> {
  if (editSubmitting.value) return
  // 冲突态关闭是"丢掉唯一可对照的本地草稿"：先明确问一次，别让点蒙层误关
  if (editConflict.value) {
    const confirmed = await Taro.showModal({
      title: t('mini.tpl.edit-conflict-close-title'),
      content: t('mini.tpl.edit-conflict-close-content'),
    })
    if (!confirmed?.confirm) return
  }
  editorVisible.value = false
  editError.value = ''
  editConflict.value = false
}

async function saveEdit(): Promise<void> {
  if (!contentId.value || editSubmitting.value) return
  const title = editTitle.value.trim()
  const body = editBody.value.trim()
  if (!body) return
  // 码点预检：契约 ContentUpdateRequest.body maxLength=20000，超限直接拦截不发请求。
  if (codePointLength(body) > CONTENT_BODY_MAX_CODEPOINTS) {
    editError.value = t('mini.tpl.body-up-to-p1-characters-emoji-and-rare-chars-co', { p1: (CONTENT_BODY_MAX_CODEPOINTS) })
    return
  }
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
    feigeToast(t('mini.tpl.saved'), { icon: 'success' })
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      editError.value = t('mini.tpl.content-changed-refresh-and-retry')
      editConflict.value = true
    } else {
      editError.value = errorTextOf(cause, t('mini.common.saveFailed'))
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
  const confirmed = await Taro.showModal({ title: t('mini.tpl.delete-content'), content: t('mini.tpl.this-cannot-be-undone-delete-this-post') })
  if (!confirmed?.confirm) return
  try {
    await deleteContent(contentId.value)
    void Taro.vibrateLong?.() // 删除不可逆：中震动确认
    feigeToast(t('mini.common.deleted'))
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.deleteFailed')))
  }
}

// ---------- 评论 ----------
const commentDraft = ref('')
const commentSubmitting = ref(false)

/** Threads 式底部抽屉回复弹窗：统一承接"主评论"与"楼中楼回复"的输入。 */
const replySheetVisible = ref(false)
/** 弹窗内草稿：目标为主评论时提交走 submitComment，为楼中楼时走 submitReply。 */
const composerDraft = ref('')
/** 主动放弃或改换回复对象即换代，异步选图、上传与发送只能写回原编辑会话。 */
let composerGeneration = 0
/** 成功关闭后可完成该楼层的延迟定位；下一次输入或主动放弃即撤销。 */
let postedReplyScrollGeneration: number | null = null
const submittingLabel = computed(() => replySubmitting.value ? t('mini.tpl.replying') : commentSubmitting.value ? t('mini.tpl.posting') : (replyTarget.value ? t('mini.common.replyAction') : t('mini.tpl.publish')))

function openReplySheet(comment: { id: string; author?: { handle?: string } | null }): void {
  beginReply(comment as Comment)
  replySheetVisible.value = true
  restoreReplyDraft()
  void ensureMentionFollows()
}

/**
 * Threads 楼中楼"回复"（2026-10-07 实测：回复键在每条回复上，@ 的是被回复的那条）。
 * 契约评论树只有两层：提交目标仍是父楼层 commentId（replyToComment 只收楼层 ID），
 * 展示口径用 reply.replyToAuthor（被回复人快照，服务端下发）兜底回复作者。
 */
function openReplyToReply(floor: Comment, reply: Comment): void {
  // 两级结构：提交目标恒为父楼层（replyToComment 只收楼层 ID，回复楼内评论B时也是挂到楼层下）
  beginReply(floor)
  const name = displayOf(reply.author).name
  replyTarget.value = { commentId: floor.id, replyToId: reply.id, handle: name,
    placeholder: t('mini.tpl.reply-to-p1-2', { p1: name }) }
  void ensureMentionFollows()
  replySheetVisible.value = true
  restoreReplyDraft()
}

/** 已保存回复的前缀仅使用目标评论的公开作者投影。 */
function replyMentionOf(reply: Comment): string {
  const target = reply.replyTarget
  return target?.author ? displayOf(target.author).name : ''
}

function focusComposer(): void {
  if (!replySheetVisible.value) restoreReplyDraft()
  postedReplyScrollGeneration = null
  replySheetVisible.value = true
  void ensureMentionFollows()
}

function clearReplyTarget(): void {
  cancelReply()
  if (replySheetVisible.value) restoreReplyDraft()
}

function closeReplySheet(): void {
  replySheetVisible.value = false
  cancelReply()
}

function cancelReply(): void {
  forgetReplyDraft()
  composerGeneration += 1
  postedReplyScrollGeneration = null
  replyTarget.value = null
  selectedMentions.value = []
  composerDraft.value = ''
  commentDraft.value = ''
  replyDraft.value = ''
  composerMedia.value = []
  commentError.value = ''
  replyError.value = ''
  composerRemedy.value = ''
  commentSubmitting.value = false
  replySubmitting.value = false
  commentIdempotencyKey = ''
  commentPayloadSnapshot = ''
  replyIdempotencyKey = ''
  replyPayloadSnapshot = ''
}

function insertEmoji(face: string): void {
  composerDraft.value += face
}

// ---------- @ 提及联想（与发布页同一本地已关注版：零后端，@+字符过滤已关注用户） ----------
const MENTION_SUGGEST_LIMIT = 6
const selectedMentions = ref<Array<{ userId: string; start: number; end: number; token: string }>>([])
watch(composerDraft, draft => {
  selectedMentions.value = selectedMentions.value.filter(m => draft.slice(m.start, m.end) === m.token)
}, { flush: 'sync' })
function mentionPayload(draft: string) {
  const shift = draft.length - draft.trimStart().length
  const mentions = selectedMentions.value
    .filter(m => draft.slice(m.start, m.end) === m.token)
    .map(m => ({ userId: m.userId, start: m.start - shift, end: m.end - shift }))
  return mentions.length ? { mentions } : {}
}
const mentionFollows = ref<Array<{ userId: string; handle: string }>>([])
const mentionFollowsLoaded = ref(false)
// 纯 computed，不挂外部缓存：此前用普通对象做 memo（computed 内写缓存）既踩
// vue/no-side-effects-in-computed-properties，缓存键又只含 follows 长度、不含内容——
// 列表刷新后长度不变就会读到旧结果。已关注列表上限 50，过滤本身就是廉价计算。
const mentionSuggest = computed<Array<{ userId: string; handle: string }>>(() => {
  const query = mentionQueryOf(composerDraft.value)
  if (query === null) return []
  const lower = query.toLowerCase()
  return mentionFollows.value
    .filter((user) => user.handle.toLowerCase().includes(lower))
    .slice(0, MENTION_SUGGEST_LIMIT)
})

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
    const scope = anchorScope()
    const page = await listFollows({ relation: 'FOLLOWING', limit: 50 })
    if (scope !== anchorScope()) return
    mentionFollows.value = (page.items ?? []).map((item) => ({ userId: item.userId, handle: item.handle }))
  } catch {
    mentionFollowsLoaded.value = false // 失败允许下次触发重试
  }
}

function pickMentionSuggestion(user: { userId: string; handle: string }): void {
  const body = composerDraft.value
  const atAt = body.lastIndexOf('@')
  if (atAt < 0) return
  const token = '@' + user.handle
  const previous = selectedMentions.value.filter(m => m.end <= atAt && body.slice(m.start, m.end) === m.token)
  if (previous.length >= 10) return
  composerDraft.value = body.slice(0, atAt) + token + ' '
  selectedMentions.value = [...previous, { userId: user.userId, start: atAt, end: atAt + token.length, token }]
  void ensureMentionFollows()
}

// ---------- 长评论折叠：超过阈值默认 3 行截断，点击展开/收起 ----------
const COMMENT_CLAMP_THRESHOLD = 100
const expandedCommentBodies = shallowRef<Record<string, boolean>>({})
function isCommentLong(comment: Comment): boolean {
  return (comment.body ?? '').length > COMMENT_CLAMP_THRESHOLD
}
function isCommentCollapsed(comment: Comment): boolean {
  return isCommentLong(comment) && !expandedCommentBodies.value[comment.id]
}
function toggleCommentCollapse(comment: Comment): void {
  if (!isCommentLong(comment)) return
  expandedCommentBodies.value = {
    ...expandedCommentBodies.value,
    [comment.id]: !expandedCommentBodies.value[comment.id],
  }
}

/** 抽屉提交：目标为主评论 → 主评论流；为楼中楼 → 楼中楼流。草稿同步回各自的会话内引用。 */
async function submitComposer(): Promise<void> {
  if (commentSubmitting.value || replySubmitting.value) return
  const generation = composerGeneration
  const text = composerDraft.value.trim()
  if (!text) return
  // 配图口径同发布页：上传中/失败的附件不允许混进评论（"以为图发了其实没发"只在纠纷里暴露）
  if (composerProblem.value) {
    replyError.value = ''
    composerRemedy.value = ''
    commentError.value = composerProblem.value
    return
  }
  if (replyTarget.value) {
    replyDraft.value = text
    const succeeded = await submitReply()
    if (succeeded && generation === composerGeneration) {
      closeReplySheet()
      postedReplyScrollGeneration = generation
    }
    return
  }
  commentDraft.value = text
  const succeeded = await submitComment()
  if (succeeded && generation === composerGeneration) closeReplySheet()
}

// ---------- 评论配图（契约 V64）：选图 → 三步直传拿 mediaId → 随评论/回复提交 ----------
type ComposerMediaItem = {
  key: string
  filePath: string
  file?: File
  status: ForumImageState
  remoteUrl?: string
  request?: number
  mediaId?: string
  errorText?: string
  remedy?: ReturnType<typeof schoolActionRemedy>
}
const COMPOSER_MEDIA_MAX = 9
let composerMediaSeq = 0
const composerMedia = ref<ComposerMediaItem[]>([])
const deniedComposerUpload = computed(() => composerMedia.value.find(item => item.status === 'failed' && item.remedy))
function goUploadRemedy(): void {
  if (deniedComposerUpload.value?.remedy) void Taro.navigateTo({ url: deniedComposerUpload.value.remedy.url })
}
const composerProblem = computed(() => {
  const pending = composerMedia.value.find(item => item.status !== 'done')
  if (!pending) return ''
  if (pending.status === 'failed') return t('mini.tpl.some-images-failed-to-upload-retry-or-remove-the')
  if (pending.status === 'uploading') return t('mini.tpl.uploading-images-wait-a-moment')
  return t(imageStateLabels[pending.status])
})
watch(composerProblem, (current, previous) => {
  if (previous && commentError.value === previous) commentError.value = current
})
const composerUploading = computed(() => composerMedia.value.some((item) => item.status === 'uploading'))
const composerMediaReady = computed(() =>
  composerMedia.value.length > 0 && composerMedia.value.every((item) => item.status === 'done'))
/** 已上传的 mediaIds（顺序即展示顺序）：非全 done 时不产出载荷。 */
const composerMediaIds = computed(() =>
  composerMediaReady.value ? composerMedia.value.map((item) => item.mediaId!) : undefined)

function chooseComposerMedia(): void {
  if (!replySheetVisible.value || composerUploading.value) return
  const generation = composerGeneration
  const session = forumDraftScope().session
  const remaining = COMPOSER_MEDIA_MAX - composerMedia.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      if (generation !== composerGeneration || !replySheetVisible.value || session !== forumDraftScope().session) return
      void uploadComposerImages(result.tempFiles.map(selectedForumImage), generation)
    },
    fail: () => {
      // 用户取消选图：不是失败，不打断输入
    },
  })
}

async function uploadComposerImages(files: ForumImageSource[], generation = composerGeneration): Promise<void> {
  const session = forumDraftScope().session
  const current = () => generation === composerGeneration && replySheetVisible.value && session === forumDraftScope().session
  for (const source of files) {
    if (!current()) return
    if (composerMedia.value.length >= COMPOSER_MEDIA_MAX) return
    const key = `cm-${Date.now()}-${composerMediaSeq += 1}`
    composerMedia.value = [...composerMedia.value, { key, filePath: source.filePath, file: source.file, status: 'uploading' }]
    updateComposerMedia(key, { status: 'uploading', errorText: undefined })
    try {
      const media = await uploadMediaFile(forumUploadInput(source),
        forumWriteOptions(() => current() && composerMedia.value.some(item => item.key === key)))
      if (!current()) return
      updateComposerMedia(key, { status: forumImageState(media), mediaId: media.id, errorText: undefined })
    } catch (cause) {
      if (!current()) return
      updateComposerMedia(key, { status: 'failed', errorText: errorTextOf(cause, t('mini.common.imageUploadFailed')), remedy: schoolActionRemedy(cause) })
    }
  }
}

function updateComposerMedia(key: string, patch: Partial<ComposerMediaItem>): void {
  composerMedia.value = composerMedia.value.map((item) => (item.key === key ? { ...item, ...patch } : item))
}

function retryComposerMedia(key: string): void {
  const item = composerMedia.value.find((entry) => entry.key === key)
  if (!item || item.status === 'uploading') return
  if (item.mediaId) { void refreshComposerImage(item); return }
  if (item.status !== 'failed') return
  // 重试 = 换一个队列位重走直传（uploadComposerImages 按队列位记账），失败位就地移除
  composerMedia.value = composerMedia.value.filter((entry) => entry.key !== key)
  void uploadComposerImages([item])
}

async function refreshComposerImage(item: ComposerMediaItem): Promise<void> {
  if (!item.mediaId) return
  const generation = composerGeneration
  const scope = anchorScope()
  const session = forumDraftScope().session
  const request = ++composerMediaSeq
  const id = item.mediaId
  updateComposerMedia(item.key, { status: 'checking', request })
  const current = () => replySheetVisible.value && generation === composerGeneration && scope === anchorScope()
    && session === forumDraftScope().session && composerMedia.value.some(entry => entry.key === item.key && entry.request === request)
  const status = await readForumImageState(id)
  if (!current()) return
  updateComposerMedia(item.key, { status, remoteUrl: status === 'done' ? item.remoteUrl : undefined })
  if (status !== 'done' || item.filePath || item.remoteUrl) return
  try {
    const preview = await getMediaDownloadUrl(id)
    if (current()) updateComposerMedia(item.key, { remoteUrl: preview.url })
  } catch { /* Status stays valid if the thumbnail is unavailable. */ }
}

let activeReplyKey = ''
let replySaveTimer: ReturnType<typeof setTimeout> | undefined
function saveReplyDraft(): void {
  clearTimeout(replySaveTimer)
  if (!activeReplyKey) return
  const mediaIds = composerMedia.value.flatMap(item => item.mediaId ? [item.mediaId] : [])
  try {
    if (!composerDraft.value && !mediaIds.length) Taro.removeStorageSync(activeReplyKey)
    else Taro.setStorageSync(activeReplyKey, JSON.stringify({ body: composerDraft.value, mediaIds,
      mentions: selectedMentions.value }))
  } catch { /* Best effort on storage quota errors. */ }
}
function forgetReplyDraft(): void {
  clearTimeout(replySaveTimer)
  if (activeReplyKey) {
    try { Taro.removeStorageSync(activeReplyKey) } catch { /* Best effort. */ }
  }
  activeReplyKey = ''
}
function restoreReplyDraft(): void {
  const owner = forumDraftOwner()
  if (!owner || !contentId.value) return
  const target = replyTarget.value?.replyToId ?? replyTarget.value?.commentId ?? ''
  activeReplyKey = `v2_forum_reply:${owner}:${contentId.value}:${target}`
  try {
    const raw = Taro.getStorageSync(activeReplyKey)
    if (!raw) return
    const saved = JSON.parse(raw)
    if (typeof saved.body !== 'string' || !Array.isArray(saved.mediaIds)) return
    composerDraft.value = saved.body
    selectedMentions.value = Array.isArray(saved.mentions) ? saved.mentions.filter((m: typeof selectedMentions.value[number]) =>
      m && typeof m.userId === 'string' && typeof m.token === 'string' && Number.isInteger(m.start) && Number.isInteger(m.end)
      && saved.body.slice(m.start, m.end) === m.token) : []
    composerMedia.value = saved.mediaIds.filter((id: unknown) => typeof id === 'string' && id).slice(0, COMPOSER_MEDIA_MAX)
      .map((mediaId: string) => ({ key: `restore-${++composerMediaSeq}`, mediaId, filePath: '', status: 'checking' }))
    void nextTick(() => { if (replySheetVisible.value) refreshComposerImages() })
  } catch { /* Malformed drafts cannot enter a submission. */ }
}
watch([composerDraft, selectedMentions, composerMedia], () => {
  clearTimeout(replySaveTimer)
  if (activeReplyKey) replySaveTimer = setTimeout(saveReplyDraft, 400)
}, { deep: true })
function refreshComposerImages(): void {
  for (const item of composerMedia.value) if (item.mediaId) void refreshComposerImage(item)
}

// A retained hidden Taro page must only release its own body marker.
const chromeOwner = Math.random().toString(36).slice(2)
let detailShown = true
function syncComposerChrome(): void {
  if (process.env.TARO_ENV !== 'h5' || typeof document === 'undefined') return
  if (detailShown && replySheetVisible.value) document.body.setAttribute('data-forum-composer', chromeOwner)
  else if (document.body.getAttribute('data-forum-composer') === chromeOwner) document.body.removeAttribute('data-forum-composer')
}
watch(replySheetVisible, syncComposerChrome, { flush: 'sync' })
useDidHide(() => { detailShown = false; syncComposerChrome(); saveReplyDraft() })
useDidShow(() => {
  detailShown = true
  syncComposerChrome()
  if (replySheetVisible.value) refreshComposerImages()
})

function removeComposerMedia(key: string): void {
  composerMedia.value = composerMedia.value.filter((item) => item.key !== key)
}

// ---------- 评论配图读侧：mediaId → 短时效下载链接（同 feed 封面模式），失败格渲染占位 ----------
const commentMediaUrls = shallowRef<Record<string, string>>({})
/** 取链失败的 mediaId：模板据此渲染"加载失败"而非永远卡在"加载中…"。 */
const commentMediaFailed = shallowRef<Record<string, true>>({})
let commentMediaGeneration = 0

async function resolveCommentMedia(items: Comment[]): Promise<void> {
  const page = pageGeneration
  const generation = ++commentMediaGeneration
  const session = forumDraftScope().session
  const current = () => pageIsCurrent(page) && generation === commentMediaGeneration && forumDraftScope().session === session
  const ids = [...new Set(items.flatMap((item) => item.mediaIds ?? []))]
  if (ids.length === 0) return
  // P2-7：评论配图同样批量取链；去重后一次请求覆盖本批全部评论图。
  try {
    const batch = await getMediaDownloadUrls(ids, { onImage(id, url) {
      if (current()) commentMediaUrls.value = { ...commentMediaUrls.value, [id]: url }
    } })
    if (!current()) return
    const next = { ...commentMediaUrls.value }
    const failed = { ...commentMediaFailed.value }
    for (const [mediaId, entry] of Object.entries(batch.urls ?? {})) {
      next[mediaId] = entry.url
      delete failed[mediaId]
    }
    for (const rejected of batch.rejected ?? []) {
      failed[rejected.mediaId] = true
    }
    commentMediaUrls.value = next
    commentMediaFailed.value = failed
  } catch {
    if (!current()) return
    // 批量端点不可用 → 退化逐条，失败格渲染占位，不打断评论区
    await Promise.all(ids.map(async (mediaId) => {
      if (commentMediaUrls.value[mediaId]) return
      try {
        const download = await getMediaDownloadUrl(mediaId)
        if (current()) {
          commentMediaUrls.value = { ...commentMediaUrls.value, [mediaId]: download.url }
          const failed = { ...commentMediaFailed.value }
          delete failed[mediaId]
          commentMediaFailed.value = failed
        }
      } catch {
        if (current()) {
          commentMediaFailed.value = { ...commentMediaFailed.value, [mediaId]: true }
        }
      }
    }))
  }
}
const commentDeleting = ref(false)
const commentError = ref('')
const replyTarget = ref<{ commentId: string; placeholder: string; handle: string;
  /** 被@回复的 ID（P0-3）：提交时作 replyToCommentId，服务端据此把 REPLY 通知发给被@者 */
  replyToId?: string } | null>(null)
const replyDraft = ref('')
const replySubmitting = ref(false)
const replyError = ref('')

/**
 * 错误条上的「下一步」动作标签（F3 §5.1 第 3 条）。与错误文案**同源同清**：任何写入
 * commentError/replyError 的地方都必须同时写它，否则会出现"评论最多 1000 字 + 学生认证引导动作"
 * 这种把上一轮的失败原因错配到本轮校验错误上的引导。
 */
const composerRemedy = ref('')
const composerRemedyUrl = ref('')

function goComposerRemedy(): void {
  if (!composerRemedy.value) return
  if (composerRemedyUrl.value) void Taro.navigateTo?.({ url: composerRemedyUrl.value })
}

async function load(): Promise<void> {
  if (!pageMounted) return
  const generation = pageGeneration
  if (!contentId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  restricted.value = false
  readRemedy.value = null
  discussionRemedy.value = null
  try {
    const loaded = await getContent(contentId.value, { skipCache: true })
    if (!pageIsCurrent(generation)) return
    content.value = loaded
    syncPollFromContent()
    syncPartyFromContent()
    // 契约：命中访问策略时服务端不下发正文，只下发 excerpt 占位
    if (loaded.accessGranted === false || (!loaded.body && loaded.excerpt)) {
      restricted.value = true
      restrictedText.value = studentVerifyGuideText()
      state.value = 'success'
      return
    }
    void loadThreadChain(loaded)
    state.value = 'success'
    if (focusParam.value === 'actors' && !actorsFocusHandled) {
      actorsFocusHandled = true
      openReactionActors()
    }
    try {
      await Promise.all([loadComments(), loadMedia(loaded)])
      // 通知点进来时把自己定位到被评论的那一楼（评论未命中也不会让整页失败）
      if (pageIsCurrent(generation)) void focusAnchorComment()
    } catch (cause) {
      if (!pageIsCurrent(generation)) return
      // 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：整页错误页会把正文/媒体一起带走
      if (clearDeniedDiscussion(cause)) return
      commentLoadError.value = errorTextOf(cause, t('mini.common.commentLoadFailed'))
    }
  } catch (cause) {
    if (!pageIsCurrent(generation)) return
    // 404/410 是永久终态（RESOURCE_NOT_FOUND / CONTENT_DELETED）：走"内容不存在或已删除"，
    // 不给重试键——对一条已删除的内容，重试按多少次都还是同一个答案。
    // 通知、转发、收藏的入口都落到这个详情页，这一分支决定了"点进已删内容"各面的呈现是否一致。
    if (isResourceGone(cause)) {
      state.value = 'empty'
      return
    }
    const info = describePageError(cause, t('mini.contentDetail.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

// ---------- 评论排序（Threads "↑↓ 热门 ∨" 同款切换，服务端 HOTTEST/NEWEST 排序） ----------
const commentSort = ref<'HOTTEST' | 'NEWEST'>('HOTTEST')

function switchCommentSort(): void {
  leaveAnchor()
  commentSort.value = commentSort.value === 'HOTTEST' ? 'NEWEST' : 'HOTTEST'
  void retryComments()
}

/** 代际守卫（fullaudit-20261006 D-FA-052）：排序切换/重载使在途的旧序页作废——
 *  旧序 items 混入新序列表、nextCursor 被旧序游标覆写都会让评论区错序。 */
let commentGeneration = 0

async function loadComments(): Promise<void> {
  const generation = ++commentGeneration
  const page = await listComments(contentId.value, { limit: 20, sort: commentSort.value })
  if (generation !== commentGeneration) return // 已被更新的排序切换作废
  comments.value = page.items
  pinnedComment.value = page.pinnedComment ?? null
  pinSource.value = page.pinSource ?? null
  commentRenderLimit.value = COMMENT_CHUNK
  nextCursor.value = page.nextCursor ?? null
  hasMoreComments.value = page.hasMore && page.nextCursor !== null && page.nextCursor !== undefined
  void resolveCommentMedia(page.items)
}

// 评论加载失败只降级评论区（论坛审查 2026-10-01 P1-N6）：此前整篇帖子被打成错误页
const commentLoadError = ref('')
/** 评论列表 404：透服务端「内容不存在或已删除」会让用户以为是正文没了（正文就在上面）。
 *  这一档只说"评论加载失败"，并且不给重试键——真删了的话重试还是同一个答案。 */
const commentsGone = ref(false)

async function retryComments(): Promise<void> {
  const generation = pageGeneration
  if (!pageMounted) return
  commentLoadError.value = ''
  try {
    commentsGone.value = false
    await loadComments()
    if (pageIsCurrent(generation)) void focusAnchorComment()
  } catch (cause) {
    if (!pageIsCurrent(generation)) return
    if (clearDeniedDiscussion(cause)) return
    commentsGone.value = isResourceGone(cause)
    commentLoadError.value = commentsGone.value
      ? t('mini.common.commentLoadFailed')
      : errorTextOf(cause, t('mini.common.commentLoadFailed'))
  }
}

/** 手写缓动滚动：Chrome 里对 `.taro_page` 调 scrollTo({behavior:'smooth'}) 实测直接无动作
   （1.2s 后 scrollTop 仍为 0）；而 rAF 在浏览器标签不在前台时会被完全暂停（实测 frames=0）。
   这里用 16ms 定时器逐帧改 scrollTop：前台是 60fps 的滑动，后台也能在 1s 内落到目标。 */
function animateScrollTop(scroller: HTMLElement, target: number): void {
  const start = scroller.scrollTop
  const delta = target - start
  if (Math.abs(delta) < 1) return
  const duration = 460
  const t0 = performance.now()
  const timer = setInterval(() => {
    const k = Math.min(1, (performance.now() - t0) / duration)
    // easeOutCubic：起步快、接近目标时收住，和"闪一下"的 ease-out 节奏一致
    scroller.scrollTop = start + delta * (1 - Math.pow(1 - k, 3))
    if (k >= 1) {
      clearInterval(timer)
      const at = scrollAnimIntervals.indexOf(timer)
      if (at >= 0) scrollAnimIntervals.splice(at, 1)
    }
  }, 16)
  scrollAnimIntervals.push(timer)
}

function scrollToSelector(selector: string): boolean {
  // H5 的 Taro.pageScrollTo 把节点的 offsetTop 当页面 scrollTop 用：楼中楼回复的 offsetTop
  // 是相对楼层容器的（实测 cm-10 offsetTop=214，真实页面位置 1994），只会滚到评论区开头。
  // 有真实 DOM 节点时自己找滚动祖先（滚动容器是 `.taro_page`，不是 window）并算目标 scrollTop：
  // 2026-11-23 实测 scrollIntoView({smooth}) 在固定宽度外壳里偶发不生效（节点已挂 anchored 类、
  // scrollTop 仍为 0），所以显式 scrollTo 到"节点垂直居中"的位置，行为可测、可兜底。
  if (typeof document !== 'undefined') {
    const node = document.querySelector(selector)
    if (node) {
      let scroller: HTMLElement | null = node.parentElement
      while (scroller && scroller !== document.body) {
        const style = window.getComputedStyle(scroller)
        if (scroller.scrollHeight - scroller.clientHeight > 1 && /(auto|scroll|overlay)/.test(style.overflowY)) break
        scroller = scroller.parentElement
      }
      if (scroller && scroller !== document.body) {
        const box = scroller.getBoundingClientRect()
        const nodeBox = node.getBoundingClientRect()
        const top = nodeBox.top - box.top + scroller.scrollTop - (scroller.clientHeight - nodeBox.height) / 2
        animateScrollTop(scroller, Math.max(0, top))
        return true
      }
    }
  }
  const result = Taro.pageScrollTo?.({ selector, duration: 320 })
  result?.catch?.(() => undefined)
  return false
}

function scrollToAnchorNode(domId: string): boolean {
  return scrollToSelector(`#${domId}`)
}

/** 给定位到的节点加"闪一下"：先滚到它，再把高亮态挂上，2.1s 后自动褪掉（用户要"多停 0.5 秒"）。 */
function flashAnchorNode(domId: string): void {
  if (!pageMounted) return
  const generation = pageGeneration
  anchorFocusedDomId.value = domId
  // 楼中楼要先展开、评论也要等接口回来才上屏：实测节点在 0.4s 左右才出现，
  // 只在 nextTick+160/360ms 重试会全部落空（高亮挂了、scrollTop 还是 0）。
  // 改成"找到即停"的梯度重试，最长等到 1.6s；页面没渲染完就一直等它出现。
  let settled = false
  const attempt = (): void => {
    if (!pageIsCurrent(generation) || settled || anchorFocusedDomId.value !== domId) return
    if (scrollToAnchorNode(domId)) settled = true
  }
  Taro.nextTick?.(attempt)
  for (const delay of [120, 280, 520, 800, 1200, 1600]) {
    anchorScrollTimers.push(setTimeout(attempt, delay))
  }
  if (anchorFlashTimer) clearTimeout(anchorFlashTimer)
  anchorFlashTimer = setTimeout(() => {
    anchorFocusedDomId.value = ''
    anchorFlashTimer = null
  }, 2100)
}

/** 首屏已有的根楼可直接定位；其他位置从服务端读取独立窗口。 */
async function focusAnchorComment(): Promise<void> {
  const target = targetCommentId.value
  if (!pageMounted || !target || anchorHandled) return
  anchorHandled = true
  const index = comments.value.findIndex(c => c.id === target)
  if (index >= 0) {
    commentRenderLimit.value = Math.max(commentRenderLimit.value, index + 1)
    anchorDeleted.value = comments.value[index]?.state === 'DELETED'
    flashAnchorNode(`c-${target}`)
    return
  }
  await loadAnchorContext()
}

/** 置顶卡不复制评论：点击后改走同一条上下文游标，让原楼层仍是唯一正文来源。 */
function jumpToPinnedComment(): void {
  const target = pinnedComment.value
  if (!pageMounted || !target) return
  leaveAnchor()
  pinnedTargetOverride.value = target.id
  anchorHandled = false
  anchorMissing.value = false
  anchorDeleted.value = false
  void focusAnchorComment()
}

async function loadAnchorContext(side?: 'older' | 'newer'): Promise<void> {
  if (!pageMounted || anchorBusy.value) return
  const previous = anchorContext.value
  const cursor = side && (side === 'older' ? previous?.olderCursor : previous?.newerCursor)
  const seq = ++anchorRequest
  const scope = anchorScope()
  const current = () => seq === anchorRequest && anchorScope() === scope
  anchorBusy.value = true
  anchorError.value = ''
  anchorRetrySide = side
  try {
    const page = await getCommentContext(targetCommentId.value, cursor ? { cursor } : {})
    if (!current()) return
    if (page.contentId !== contentId.value || page.targetCommentId !== targetCommentId.value) {
      discardAnchorFloor(previous?.rootCommentId)
      leaveAnchor()
      anchorMissing.value = true
      return
    }
    anchorMissing.value = false
    anchorDeleted.value = page.targetState === 'DELETED'
    const changedVisibility = previous &&
      (previous.targetState !== page.targetState || previous.root.state !== page.root.state)
    if (changedVisibility || (!previous && (page.targetState !== 'PUBLISHED' || page.root.state === 'FOLDED'))) {
      discardAnchorFloor(page.rootCommentId, page.root)
    }
    if (side && changedVisibility) {
      // 续页仅含一侧，可能没有目标。先撤掉过期投影，再重取目标和两个游标。
      anchorContext.value = page
      anchorBusy.value = false
      await loadAnchorContext()
      return
    }
    if (side && previous) {
      const rows = side === 'older' ? [...previous.items, ...page.items] : [...page.items, ...previous.items]
      const items = [...new Map(rows.map(row => [row.id, row])).values()]
      anchorContext.value = side === 'older'
        ? { ...previous, root: page.root, items, olderCursor: page.olderCursor, hasOlder: page.hasOlder }
        : { ...previous, root: page.root, items, newerCursor: page.newerCursor, hasNewer: page.hasNewer }
    } else {
      anchorContext.value = page
      if (!side) flashAnchorNode(`${page.rootCommentId === page.targetCommentId ? 'c' : 'r'}-${page.targetCommentId}`)
    }
    void resolveCommentMedia([page.root, ...page.items])
  } catch (cause) {
    if (!current()) return
    if (clearDeniedDiscussion(cause)) return
    if (cause instanceof V2ApiError && (cause.httpStatus === 403 || cause.httpStatus === 401)) {
      resetPageProjection()
      restricted.value = true
      restrictedText.value = errorTextOf(cause, studentVerifyGuideText())
      state.value = 'success'
    } else if (cause instanceof V2ApiError && cause.code === 'CONTENT_DELETED') {
      resetPageProjection()
      state.value = 'empty'
    } else if (isResourceGone(cause)) {
      const params = Taro.getCurrentInstance?.().router?.params
      discardAnchorFloor(previous?.rootCommentId ?? params?.rootCommentId ?? targetCommentId.value)
      leaveAnchor()
      anchorMissing.value = true
    } else anchorError.value = errorTextOf(cause, t('mini.common.commentLoadFailed'))
  } finally {
    if (seq === anchorRequest) anchorBusy.value = false
  }
}

/** 评论错误条整块可点重试；gone 档不给这个出口（点了也不会变） */
function onCommentsErrorTap(): void {
  if (discussionRemedy.value) {
    void Taro.navigateTo({ url: discussionRemedy.value.url })
    return
  }
  if (commentsGone.value) return
  void retryComments()
}

/** 服务端按码点限长（1000 码点，emoji 按字符计）；maxlength=2000 只挡 UTF-16 传输上限，CJK 长文必须码点预检。 */
function codePointLength(value: string): number {
  return Array.from(value).length
}

/** 退格按码点删：末尾是代理对（emoji）时一次删掉完整码点，slice(0,-1) 只会删半个留孤代理。 */
function deleteLastCodePoint(value: string): string {
  if (!value) return value
  const codePoints = Array.from(value)
  codePoints.pop()
  return codePoints.join('')
}

/** 正文编辑上限：契约 ContentUpdateRequest.body maxLength=20000（与发布页同一契约上限）。 */
const CONTENT_BODY_MAX_CODEPOINTS = 20000
const COMMENT_MAX_CODEPOINTS = 1000

async function loadMoreComments(): Promise<void> {
  if (!pageMounted || anchorContext.value || anchorBusy.value || !nextCursor.value || state.value === 'submitting') return
  const page = pageGeneration
  const generation = commentGeneration
  state.value = 'submitting'
  try {
    // 翻页必须携带同一排序口径（论坛 P1-1）：漏传 sort 会回落契约默认 NEWEST，
    // 与热度序首屏游标不同域 → 第二页与第一页混序。
    const page = await listComments(contentId.value, { limit: 20, sort: commentSort.value, cursor: nextCursor.value })
    if (generation !== commentGeneration) return // 排序已切换：旧序页不得混入新序列表（D-FA-052）
    // 热度序翻页可能因回复数变化轻微重排（服务端游标仍是末位 id）：按 id 去重合并（楼中楼同口径）
    const merged = new Map(comments.value.map((item) => [item.id, item]))
    for (const item of page.items) merged.set(item.id, item)
    comments.value = [...merged.values()]
    // 新翻到的一页要直接上屏：否则"点了加载更多却没反应"（渲染窗口还停在上一批）
    commentRenderLimit.value = Math.max(commentRenderLimit.value, comments.value.length)
    nextCursor.value = page.nextCursor ?? null
    hasMoreComments.value = page.hasMore && page.nextCursor !== null && page.nextCursor !== undefined
  } catch (cause) {
    // 游标失败必须可见（此前只写 errorText 而它只在 error 分支渲染 = 静默吞掉）；
    // toast 提示 + 保留 hasMore，用户可再点"加载更多"重试
    if (generation === commentGeneration) {
      if (clearDeniedDiscussion(cause)) return
      feigeToast(errorTextOf(cause, t('mini.common.commentLoadFailed')))
    }
  } finally {
    if (pageIsCurrent(page) && state.value === 'submitting') state.value = 'success'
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

async function submitComment(): Promise<boolean> {
  const page = pageGeneration
  const body = commentDraft.value.trim()
  const targetContentId = contentId.value
  if (!body || !targetContentId || commentSubmitting.value) return false
  const generation = composerGeneration
  const writeOptions = forumWriteOptions(() => pageIsCurrent(page) && generation === composerGeneration)
  const payload = { body, ...mentionPayload(commentDraft.value), ...(composerMediaIds.value ? { mediaIds: composerMediaIds.value } : {}) }
  commentSubmitting.value = true
  try {
    // 写守卫也可能等待弹窗：放行时须确认用户仍在提交原会话。
    if (!(await assertWriteAllowed()) || generation !== composerGeneration) return false
    if (codePointLength(body) > COMMENT_MAX_CODEPOINTS) {
      composerRemedy.value = ''
      commentError.value = t('mini.tpl.comment-up-to-p1-characters-emoji-and-rare-chars', { p1: (COMMENT_MAX_CODEPOINTS) })
      return false
    }
    commentError.value = ''
    composerRemedy.value = ''
    const snapshot = JSON.stringify(payload)
    commentIdempotencyKey = idempotencyKeyFor(commentIdempotencyKey, snapshot, commentPayloadSnapshot)
    commentPayloadSnapshot = snapshot
    const created = await createComment(targetContentId, payload, { idempotencyKey: commentIdempotencyKey, ...writeOptions })
    if (!pageIsCurrent(page)) return false
    if (generation === composerGeneration) {
      commentDraft.value = ''
      composerMedia.value = []
      commentIdempotencyKey = ''
      commentPayloadSnapshot = ''
    }
    patchStats({ commentCount: (content.value?.stats?.commentCount ?? 0) + 1 })
    // 新评论的本地落点随当前排序口径：最新(NEWEST)=时间倒序，插顶正确（论坛审查 P2-19）；
    // 热门(HOTTEST)=服务端热度序，本地把零热度新评论顶上去会打乱排序，故只 +1 计数并提示，不插入列表。
    if (commentSort.value === 'NEWEST') {
      comments.value = [created, ...comments.value]
      void resolveCommentMedia([created])
    } else {
      feigeToast(t('mini.tpl.comment-posted'))
    }
    commentLoadError.value = ''
    // 评论/回复成功后静默请求"评论回复提醒"订阅授权（拒绝/失败不阻塞）
    void requestSubscribe(['SOCIAL_COMMENT'])
    return true
  } catch (cause) {
    if (generation === composerGeneration) {
      commentError.value = errorTextOf(cause, t('mini.tpl.failed-to-post-comment-2'))
      composerRemedy.value = remedyLabelOf(cause) ?? ''
      composerRemedyUrl.value = remedyUrlOf(cause) ?? ''
    }
    return false
  } finally {
    if (generation === composerGeneration) commentSubmitting.value = false
  }
}

function beginReply(comment: Comment): void {
  cancelReply()
  // P2 修复（2026-11-07）：回复目标条走 displayOf 统一口径（persona 优先），匿名楼层
    // 不再可能漏出原始 handle（与 anonymous-display.ts「绝不回落真实 handle」约定一致）。
    const replyDisplayName = displayOf(comment.author).name
    replyTarget.value = {
      commentId: comment.id,
      placeholder: t('mini.tpl.reply-to-p1-2', { p1: replyDisplayName }),
      handle: replyDisplayName,
    }
  replyDraft.value = ''
  replyError.value = ''
  composerRemedy.value = ''
}

async function submitReply(): Promise<boolean> {
  const page = pageGeneration
  const target = replyTarget.value
  const body = replyDraft.value.trim()
  if (!target || !body || replySubmitting.value) return false
  const generation = composerGeneration
  replySubmitting.value = true
  // P0-3（2026-11-06）：replyToCommentId = 被@回复的 ID（直接回复楼层时回退楼层 ID，
  // 服务端两者都接受并区分：楼层 ID=直接回复、回复 ID=被@那位是通知收件人）。
  const writeOptions = forumWriteOptions(() => pageIsCurrent(page) && generation === composerGeneration)
  const payload = { body, ...mentionPayload(replyDraft.value), replyToCommentId: target.replyToId ?? target.commentId,
    ...(composerMediaIds.value ? { mediaIds: composerMediaIds.value } : {}) }
  try {
    if (!(await assertWriteAllowed()) || generation !== composerGeneration) return false
    if (codePointLength(body) > COMMENT_MAX_CODEPOINTS) {
      composerRemedy.value = ''
      replyError.value = t('mini.tpl.reply-up-to-p1-characters-emoji-and-rare-chars-c', { p1: (COMMENT_MAX_CODEPOINTS) })
      return false
    }
    replyError.value = ''
    composerRemedy.value = ''
    const snapshot = JSON.stringify({ ...payload, parent: target.commentId })
    replyIdempotencyKey = idempotencyKeyFor(replyIdempotencyKey, snapshot, replyPayloadSnapshot)
    replyPayloadSnapshot = snapshot
    const floorRevision = floorRevisions.get(target.commentId)
    const inContext = anchorContext.value?.rootCommentId === target.commentId
    const createdReply = await replyToComment(target.commentId, payload, { idempotencyKey: replyIdempotencyKey, ...writeOptions })
    if (!pageIsCurrent(page) || floorRevision !== floorRevisions.get(target.commentId)) return false
    if (generation === composerGeneration) {
      replyTarget.value = null
      replyDraft.value = ''
      composerMedia.value = []
      replyIdempotencyKey = ''
      replyPayloadSnapshot = ''
    }
    const context = anchorContext.value
    if (context?.rootCommentId === target.commentId) {
      anchorContext.value = {
        ...context, root: { ...context.root, replyCount: (context.root.replyCount ?? 0) + 1 },
        items: [createdReply, ...context.items.filter(item => item.id !== createdReply.id)],
      }
    }
    const floor = comments.value.find((item) => item.id === target.commentId)
    if (floor) patchComment(target.commentId, { replyCount: (floor.replyCount ?? 0) + 1 })
    const loadedReplies = repliesByComment.value[target.commentId]
    if (loadedReplies || !inContext) {
      repliesByComment.value = {
        ...repliesByComment.value,
        [target.commentId]: [createdReply, ...(loadedReplies ?? []).filter(item => item.id !== createdReply.id)],
      }
      if (!inContext) expandedReplies.value = { ...expandedReplies.value, [target.commentId]: true }
      repliesError.value = { ...repliesError.value, [target.commentId]: '' }
      if (!loadedReplies) await fetchReplies(target.commentId, null)
    }
    if (!pageIsCurrent(page)) return false
    void resolveCommentMedia([createdReply])
    // 滚动定位到被回复的楼层，让"刚发的回复"落在视线里
    // 分批渲染下必须先放行到这一层：目标楼层没上屏时 `#c-<id>` 选择器找不到节点，
    // pageScrollTo 会静默失败（还停在原地，看起来像"定位没生效"）。
    const floorIndex = comments.value.findIndex((comment) => comment.id === target.commentId)
    if (floorIndex >= 0 && floorIndex + 1 > commentRenderLimit.value) {
      commentRenderLimit.value = floorIndex + 1
    }
    Taro.nextTick?.(() => {
      if (!pageIsCurrent(page) || (generation !== composerGeneration && generation !== postedReplyScrollGeneration)) return
      const result = Taro.pageScrollTo?.({ selector: `#c-${target.commentId}`, duration: 300 })
      result?.catch?.(() => undefined)
    })
    // 回复成功后同样静默请求"评论回复提醒"订阅授权
    void requestSubscribe(['SOCIAL_COMMENT'])
    return true
  } catch (cause) {
    if (generation === composerGeneration) {
      replyError.value = errorTextOf(cause, t('mini.tpl.reply-failed'))
      composerRemedy.value = remedyLabelOf(cause) ?? ''
      composerRemedyUrl.value = remedyUrlOf(cause) ?? ''
    }
    return false
  } finally {
    if (generation === composerGeneration) replySubmitting.value = false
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
  if (!pageMounted || repliesLoading.value[commentId]) return
  const generation = pageGeneration
  const revision = floorRevisions.get(commentId)
  const current = () => pageIsCurrent(generation) && revision === floorRevisions.get(commentId)
  // 加载态按楼层隔离：此前全局单飞，快速展开第二层会被静默丢弃并误显"暂无回复"（论坛审查 P2-2）
  repliesLoading.value = { ...repliesLoading.value, [commentId]: true }
  repliesError.value = { ...repliesError.value, [commentId]: '' }
  try {
    const page = cursor
      ? await listCommentReplies(commentId, { limit: 20, cursor })
      : await listCommentReplies(commentId, { limit: 20 })
    if (!current()) return
    // 按 id 去重合并：游标翻页期间有新回复插入时服务端边界会漂移
    const merged = new Map((cursor ? repliesByComment.value[commentId] ?? [] : []).map((r) => [r.id, r]))
    for (const reply of page.items) merged.set(reply.id, reply)
    repliesByComment.value = { ...repliesByComment.value, [commentId]: [...merged.values()] }
    repliesCursor.value = { ...repliesCursor.value, [commentId]: page.nextCursor }
    repliesHasMore.value = { ...repliesHasMore.value, [commentId]: page.hasMore && page.nextCursor !== null }
    void resolveCommentMedia(page.items)
  } catch (cause) {
    if (!current()) return
    if (clearDeniedDiscussion(cause)) return
    repliesError.value = { ...repliesError.value, [commentId]: errorTextOf(cause, t('mini.tpl.failed-to-load-replies')) }
  } finally {
    if (current()) repliesLoading.value = { ...repliesLoading.value, [commentId]: false }
  }
}

function goVerify(): void {
  void Taro.navigateTo?.({ url: readRemedy.value?.url ?? '/v2/pages/auth/index' })
}

// 微信分享卡片（论坛审查 Phase 2）：落地页就是本页详情路由；标题优先取标题，正文兜底取首行
function discussionSharePath(): string {
  const target = targetCommentId.value
  const root = anchorContext.value?.rootCommentId ?? comments.value.find(row => row.id === target)?.id
  if (root && target && !anchorMissing.value && !anchorDeleted.value) {
    return `${contentDetailPath(contentId.value)}&rootCommentId=${encodeURIComponent(root)}&commentId=${encodeURIComponent(target)}`
  }
  return contentDetailPath(contentId.value)
}

useShareAppMessage?.(() => ({
  title: content.value?.title || (content.value?.body ?? '').split('\n')[0]?.slice(0, 40) || t('mini.common.campusCircle'),
  path: discussionSharePath(),
}))

/**
 * 触底两段式（评论区分批渲染）：渲染窗口还没放完就先放一批——用户滑到底看到的是"下面还有"，
 * 而不是直接跳去请求下一页；渲染窗口放完之后才走服务端翻页。
 * 好处是"加载更多"按钮与触底两条路都收敛到同一处判断，不会出现一边加数据一边又请求。
 *
 * 走运行时空值判断（不具名 import）：单测的 Taro mock 没有这个钩子，具名 import 会在
 * setup 阶段直接抛 "No 'useReachBottom' export"，整页用例连带全红；真机上有钩子才注册。
 */
const reachBottomHook = (Taro as unknown as { useReachBottom?: (cb: () => void) => void }).useReachBottom
if (typeof reachBottomHook === 'function') {
  reachBottomHook(() => {
    if (!pageMounted || anchorContext.value || anchorBusy.value || (targetCommentId.value && !anchorHandled)) return
    if (commentRenderLimit.value < comments.value.length) {
      commentRenderLimit.value += COMMENT_CHUNK
      return
    }
    if (hasMoreComments.value) void loadMoreComments()
  })
}

/**
 * 本人评论判定：已删评论不再提供删除入口。2026-11-01 匿名改版解除 2026-10-15 的已知
 * 限制——契约 Comment 已下发 {@code ownedByViewer}（匿名评论对本人仍可识别），在场优先
 * 采信，本人匿名评论从此出「删除」入口；旧服务端不下发时保持旧口径回退（authorId 相等
 * 且非脱敏，匿名别名永不相等）。
 */
function isSelfComment(comment: Comment): boolean {
  if (comment.state === 'DELETED') return false
  if (comment.ownedByViewer !== undefined) return comment.ownedByViewer === true
  return Boolean(selfUserId.value && comment.author && !comment.author.masked
    && comment.author.authorId === selfUserId.value)
}

/** 评论者可跳主页（Threads：点头像/昵称进对方主页）；匿名/脱敏作者是别名不可跳——共享 helper 同口径。 */
function commentAuthorInteractable(comment: Comment): boolean {
  return canInteractWithAuthor(commentAuthorSnapshot(comment))
}

function openCommenter(comment: Comment): void {
  if (!commentAuthorInteractable(comment)) return
  void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${comment.author!.authorId}` })
}

/**
 * 折叠态迷你头像堆叠数据源（契约 B1.5 起 thread 随行下发 replyAuthors 预览）：
 * 服务端预览优先（展开前即可见），本地已展开缓存兜底，两者都无则空。
 * 匿名回复者（§3.4）出对应卡通头像缩略（src 在场时模板渲染 image），无图回落"匿"。
 */
function miniStackOf(comment: Comment): Array<{ key: string; initial: string; src: string | null }> {
  const entryOf = (author: AuthorSnapshotPublic | null | undefined, key: string) => {
    const display = displayOf(author)
    return { key, initial: display.avatarSrc ? '' : display.initial, src: display.avatarSrc }
  }
  const fromPreview = (comment.replyAuthors ?? []).map((author) => entryOf(author, `p-${author.authorId}`))
  if (fromPreview.length > 0) return fromPreview.slice(0, 3)
  // 本地缓存兜底走 commentAuthorSnapshot：reply 也是 Comment，匿名标记同样只在顶层
  return (repliesByComment.value[comment.id] ?? [])
    .slice(0, 3)
    .map((reply) => entryOf(commentAuthorSnapshot(reply), `c-${reply.id}`))
}

// ---------- 处置理由（进 operation_audit） ----------
/** 每条动作一句能读懂的人话；不再统一写"小程序处置"把审计压成一句话（审查 P0-3）。文案见 shared/admin-reasons.ts。 */

// ---------- 评论长按菜单（Threads 口径：举报收在这里，行内只留点赞/回复/本人删除） ----------
const commentMenuVisible = ref(false)
const commentMenuTarget = ref<Comment | null>(null)
/** 匿名评论追溯进行中的评论 id：防连点，同一条只发一次请求。 */
const revealingCommentId = ref('')

function openCommentMenu(comment: Comment): void {
  if (comment.state === 'DELETED') return
  void Taro.vibrateShort?.() // 长按评论弹操作菜单：轻震动
  commentMenuTarget.value = comment
  commentMenuVisible.value = true
}

const authorPinBusy = ref(false)

function canManageAuthorPin(comment: Comment): boolean {
  return content.value?.ownedByViewer === true && isSelfComment(comment)
    && comment.state === 'PUBLISHED' && pinSource.value !== 'ADMIN'
}

function isAuthorPinned(comment: Comment): boolean {
  return pinSource.value === 'AUTHOR' && pinnedComment.value?.id === comment.id
}

const commentMenuActions = computed(() => {
  const target = commentMenuTarget.value
  if (!target) return []
  const actions: Array<{ key: string; label: string; icon: string; danger?: boolean }> = [
    { key: 'reply', label: t('mini.common.replyAction'), icon: 'feige-i-comment-gray' },
    { key: 'copy', label: t('mini.tpl.copy-content'), icon: 'feige-i-share-gray' },
  ]
  if (canManageAuthorPin(target)) {
    actions.push(isAuthorPinned(target)
      ? { key: 'author-unpin', label: t('mini.contentDetail.authorUnpinComment'), icon: 'feige-i-pin-gray' }
      : { key: 'author-pin', label: t('mini.contentDetail.authorPinComment'), icon: 'feige-i-pin-gray' })
  }
  if (isSelfComment(target)) {
    actions.push({ key: 'delete', label: t('mini.common.delete'), icon: 'feige-i-trash-red', danger: true })
  } else {
    actions.push({ key: 'report', label: t('mini.common.report'), icon: 'feige-i-flag-red', danger: true })
  }
  // 管理动作：**删评论与用户级处置分开判**（审查 P0-4）。
  // 删评论只需 commentId，匿名作者同样可删；禁言/拉黑需要真实 authorId，匿名时 authorId 是
  // 别名、不承载真实用户，做了只会打到无关账号，故整组不渲染。
  if (can('forum.contents') && !isSelfComment(target) && target.state !== 'DELETED') {
    actions.push(
      { key: 'admin-delete-comment', get label() { return t('mini.enums.data.delete-comment') }, icon: 'feige-i-trash-red', danger: true },
    )
  }
  if (can('users.act') && !isSelfComment(target) && !isAnonymousAuthor(target.author)) {
    actions.push(
      { key: 'admin-mute-comment', label: t('mini.common.muteUser'), icon: 'feige-i-clock-orange' },
      { key: 'admin-ban-comment', label: t('mini.common.blacklistUser'), icon: 'feige-i-warn-red', danger: true },
    )
  }
  // 账号档案（含解禁/解除禁言）：只读 users.read，与写权限 users.act 分开判——
  // 能看档案不等于能处置，能不能点按钮由抽屉内 users.act 再判一次。
  if (can('users.read') && !isAnonymousAuthor(target.author) && target.author?.authorId) {
    actions.push({ key: 'admin-user-card', label: t('mini.tpl.user-record'), icon: 'feige-i-user-gray' })
  }
  // 匿名评论的作者追溯（P2-5）：公开面只给稳定别名，真实账号 ID 只有治理视角有
  // （`GET /api/v2/admin/content/{id}/comments` 回真实 authorId + 匿名标志）。
  // 这里刻意不把"追溯"做成处置前置，而是单独一项：先看是谁，再决定要不要处置。
  if (can('users.read') && isAnonymousAuthor(target.author) && !isSelfComment(target)) {
    actions.push({ key: 'admin-reveal-comment-author', label: t('mini.tpl.trace-comment-author'), icon: 'feige-i-user-gray' })
  }
  return actions
})

function onCommentMenuPick(key: string): void {
  const target = commentMenuTarget.value
  commentMenuVisible.value = false
  if (!target) return
  if (key === 'report') openCommentReport(target)
  else if (key === 'delete') void removeComment(target)
  else if (key === 'author-pin') void setAuthorCommentPin(target, true)
  else if (key === 'author-unpin') void setAuthorCommentPin(target, false)
  else if (key === 'reply') openReplySheet(target)
  else if (key === 'copy') void copyCommentText(target)
  else if (key === 'admin-delete-comment') void runAdminAction(adminDeleteComment(target.id, adminReason(t, 'comment')), t('mini.tpl.comment-deleted'))
  else if (key === 'admin-mute-comment') { muteSheetTargetAuthorId.value = target.author?.authorId ?? ''; muteSheetTargetLabel.value = displayNameOf(target.author); muteSheetVisible.value = true }
  else if (key === 'admin-ban-comment') void confirmBanAuthor(target.author?.authorId, displayNameOf(target.author))
  else if (key === 'admin-user-card') void openUserCard(target.author?.authorId, displayNameOf(target.author))
  else if (key === 'admin-reveal-comment-author') void revealCommentAuthor(target)
}

async function setAuthorCommentPin(target: Comment, pin: boolean): Promise<void> {
  if (authorPinBusy.value || !canManageAuthorPin(target) || !contentId.value) return
  authorPinBusy.value = true
  try {
    const receipt = pin
      ? await pinCommentByAuthor(contentId.value, target.id)
      : await unpinCommentByAuthor(contentId.value, target.id)
    if (receipt.contentId !== contentId.value || receipt.commentId !== target.id) {
      throw new Error(t('mini.contentDetail.pinReceiptMismatch'))
    }
    if (receipt.source === 'AUTHOR') {
      pinnedComment.value = target
      pinSource.value = 'AUTHOR'
    } else if (receipt.source === 'NONE') {
      pinnedComment.value = null
      pinSource.value = null
    }
    feigeToast(t('mini.contentDetail.pinCommentSuccess'), { icon: 'success' })
  } catch (cause) {
    showActionError(cause, t('mini.contentDetail.pinCommentFailed'))
  } finally {
    authorPinBusy.value = false
  }
}

/**
 * 匿名评论作者追溯（P2-5）：治理视角评论列表回真实 authorId，但它是**按内容分页**的，
 * 没有"按评论 ID 取单条"的端点。这里从第一页顺序找：命中就打开账号档案抽屉，
 * 找不到就如实说"这一页里没有"——绝不拿昵称或别名去猜一个人。
 *
 * 只扫第一页（最多 50 条）是权衡：评论长贴里翻到很深的楼层时追溯会失败，
 * 但把整条评论流全部拉下来只为查一个人，对手机流量与等待时间都不划算。
 */
async function revealCommentAuthor(target: Comment): Promise<void> {
  if (revealingCommentId.value) return
  revealingCommentId.value = target.id
  try {
    const page = await adminListContentComments(contentId.value, { limit: 50 })
    const hit = (page.items || []).find((row) => row.commentId === target.id)
    if (!hit) {
      feigeToast(t('mini.tpl.trace-comment-not-found'))
      return
    }
    await openUserCard(hit.authorId, displayNameOf(target.author))
  } catch (cause) {
    feigeToast((cause as Error)?.message || t('mini.tpl.trace-comment-failed'))
  } finally {
    revealingCommentId.value = ''
  }
}

// ---------- 管理面板：主帖管理菜单（长按直出，能力驱动，动作可反向） ----------
const adminPostSheetVisible = ref(false)
const muteSheetVisible = ref(false)

/** 详情页内的处置乐观标记：列表/详情契约不一定下发 pin/feature 状态，操作后就地翻出反向动作。 */
const postPatches = reactive<{ pinned?: boolean; featured?: boolean }>({})
/** 防连点：同一动作只允许一次在途请求。 */
let adminPostInflight = ''

/** 禁言/拉黑的目标作者：主帖菜单与评论菜单共用同一份子菜单，各自记录目标。 */
const muteSheetTargetAuthorId = ref('')
const muteSheetTargetLabel = ref(t('mini.tpl.this-user'))
const muteSheetActions = computed<Array<{ key: string; label: string; icon: string }>>(() =>
  (Object.keys(MUTE_DURATION_LABEL_KEYS) as MuteDuration[]).map((duration) => ({
    key: `mute-${duration}`,
    label: muteDurationLabel(t, duration),
    icon: 'feige-i-clock-orange',
  })),
)

/** 管理动作统一出口：成功 toast、失败把服务端原因原样上屏；返回值供调用方决定是否翻状态。 */
// ---------- 撤销条（折叠/置顶/加精等可逆处置的 6s 一键回滚） ----------
const undoState = ref<{ text: string; run: () => Promise<unknown> } | null>(null)
let undoTimer: ReturnType<typeof setTimeout> | null = null

function showUndo(text: string, run: () => Promise<unknown>): void {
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

function clearAnchorScroll(): void {
  if (anchorFlashTimer) clearTimeout(anchorFlashTimer)
  anchorFlashTimer = null
  for (const timer of anchorScrollTimers) clearTimeout(timer)
  anchorScrollTimers.length = 0
  for (const interval of scrollAnimIntervals) clearInterval(interval)
  scrollAnimIntervals.length = 0
}

const floorRevisions = new Map<string, number>()

function withoutFloor<T>(entries: Record<string, T>, id: string): Record<string, T> {
  const next = { ...entries }
  delete next[id]
  return next
}

function discardAnchorFloor(rootId?: string, replacement?: Comment): void {
  if (!rootId) return
  floorRevisions.set(rootId, (floorRevisions.get(rootId) ?? 0) + 1)
  commentGeneration++
  commentMediaGeneration++
  const oldRows = [anchorContext.value?.root, ...(anchorContext.value?.items ?? []),
    comments.value.find(row => row.id === rootId), ...(repliesByComment.value[rootId] ?? [])]
  const urls = { ...commentMediaUrls.value }
  const failed = { ...commentMediaFailed.value }
  for (const row of oldRows) {
    for (const id of row?.mediaIds ?? []) {
      delete urls[id]
      delete failed[id]
    }
  }
  commentMediaUrls.value = urls
  commentMediaFailed.value = failed
  comments.value = replacement ? comments.value.map(row => row.id === rootId ? replacement : row)
    : comments.value.filter(row => row.id !== rootId)
  repliesByComment.value = withoutFloor(repliesByComment.value, rootId)
  repliesCursor.value = withoutFloor(repliesCursor.value, rootId)
  repliesHasMore.value = withoutFloor(repliesHasMore.value, rootId)
  expandedReplies.value = withoutFloor(expandedReplies.value, rootId)
  repliesError.value = withoutFloor(repliesError.value, rootId)
  repliesLoading.value = withoutFloor(repliesLoading.value, rootId)
  if (replyTarget.value?.commentId === rootId) closeReplySheet()
  commentMenuVisible.value = false
  commentMenuTarget.value = null
  clearAnchorScroll()
  anchorFocusedDomId.value = ''
}

function resetPageProjection(): void {
  actionFailure.value = null
  pageGeneration++
  commentGeneration++
  commentMediaGeneration++
  floorRevisions.clear()
  leaveAnchor()
  anchorHandled = false
  actorsFocusHandled = false
  content.value = null
  poll.value = null
  party.value = null
  comments.value = []
  pinnedComment.value = null
  pinSource.value = null
  nextCursor.value = null
  hasMoreComments.value = false
  commentRenderLimit.value = COMMENT_CHUNK
  commentsGone.value = false
  commentLoadError.value = ''
  repliesByComment.value = {}
  repliesCursor.value = {}
  repliesHasMore.value = {}
  expandedReplies.value = {}
  repliesError.value = {}
  repliesLoading.value = {}
  mediaViews.value = []
  commentMediaUrls.value = {}
  commentMediaFailed.value = {}
  threadItems.value = []
  threadLoading.value = false
  mentionFollowsLoaded.value = false
  mentionFollows.value = []
  saveReplyDraft()
  activeReplyKey = ''
  closeReplySheet()
  commentMenuVisible.value = false
  commentMenuTarget.value = null
  favoriteSheetOpen.value = false
  reactionPanelVisible.value = false
  reactionByKind.value = {}
  Object.assign(actorsSheet, { visible: false, loading: false, error: '', items: [], cursor: null, hasMore: false })
  repostSheetOpen.value = false
  reportSheetOpen.value = false
  moreSheetVisible.value = false
  editorVisible.value = false
  editTitle.value = ''
  editBody.value = ''
  adminPostSheetVisible.value = false
  muteSheetVisible.value = false
  userCardVisible.value = false
  userCardDetail.value = null
  following.value = false
  favoritedItemId.value = ''
  selfUserId.value = ''
  selfNickname.value = ''
  if (undoTimer) clearTimeout(undoTimer)
  undoTimer = null
  undoState.value = null
}

function clearDeniedDiscussion(cause: unknown): boolean {
  if (!(cause instanceof V2ApiError) || cause.code !== 'SCHOOL_ACTION_DENIED') return false
  const action = cause.details.action
  if (action === 'forum.detail') {
    resetPageProjection()
    readRemedy.value = schoolActionRemedy(cause)
    restricted.value = true
    restrictedText.value = errorTextOf(cause)
    state.value = 'success'
    return true
  }
  if (action !== 'forum.comments.read' && action !== 'forum.replies.read') return false
  discussionRemedy.value = schoolActionRemedy(cause)
  commentLoadError.value = errorTextOf(cause)
  commentGeneration++
  commentMediaGeneration++
  for (const id of new Set([...Object.keys(repliesLoading.value), ...comments.value.map(row => row.id)])) {
    floorRevisions.set(id, (floorRevisions.get(id) ?? 0) + 1)
  }
  leaveAnchor()
  repliesByComment.value = {}
  repliesCursor.value = {}
  repliesHasMore.value = {}
  expandedReplies.value = {}
  repliesLoading.value = {}
  repliesError.value = {}
  commentMediaUrls.value = {}
  commentMediaFailed.value = {}
  saveReplyDraft()
  closeReplySheet()
  commentMenuVisible.value = false
  commentMenuTarget.value = null
  if (action === 'forum.comments.read') {
    comments.value = []
    nextCursor.value = null
    hasMoreComments.value = false
  } else {
    comments.value = comments.value.map(row => ({ ...row, replyCount: 0, replyAuthors: [] }))
    void resolveCommentMedia(comments.value)
  }
  return true
}

watch(anchorScope, () => {
  resetPageProjection()
  if (pageMounted) {
    void load()
    void loadSelf()
  }
}, { flush: 'sync' })

onBeforeUnmount(() => {
  pageMounted = false
  resetPageProjection()
})

async function runAdminAction(action: Promise<unknown>, successText: string, undo?: () => Promise<unknown>): Promise<boolean> {
  try {
    await action
    feigeToast(successText)
    if (undo) showUndo(successText, undo)
    return true
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
    return false
  }
}

/** 有管理能力时长按主帖才弹管理菜单；普通用户长按仍是阅读手势，不拦截。 */
function onPostLongPress(): void {
  if (!can('forum.contents') && !can('users.act')) return
  if (!content.value) return
  void Taro.vibrateShort?.()
  adminPostSheetVisible.value = true
}

const adminPostSheetActions = computed(() => {
  const item = content.value
  if (!item) return []
  const actions: Array<{ key: string; label: string; icon: string; danger?: boolean }> = []
  if (can('forum.contents')) {
    // 已下架 → 只能恢复；否则给"折叠（或取消折叠）+ 删除"。
    if (item.state === 'REMOVED') {
      actions.push({ key: 'admin-restore', label: t('mini.tpl.restore-post'), icon: 'feige-i-lock-gray' })
    } else {
      actions.push(item.state === 'FOLDED'
        ? { key: 'admin-unfold', get label() { return t('mini.tpl.unfold-post') }, icon: 'feige-i-lock-gray' }
        : { key: 'admin-hide', get label() { return t('mini.enums.data.hide-post') }, icon: 'feige-i-lock-gray' })
      actions.push({ key: 'admin-delete', get label() { return t('mini.enums.data.delete-post') }, icon: 'feige-i-trash-red', danger: true })
      actions.push(postPatches.pinned
        ? { key: 'admin-unpin', get label() { return t('mini.tpl.unpin-post') }, icon: 'feige-i-trend-green' }
        : { key: 'admin-pin', get label() { return t('mini.enums.data.pin-post') }, icon: 'feige-i-trend-green' })
      actions.push(postPatches.featured
        ? { key: 'admin-unfeature', get label() { return t('mini.tpl.unfeature-post') }, icon: 'feige-i-star-gold' }
        : { key: 'admin-feature', get label() { return t('mini.enums.data.feature-post') }, icon: 'feige-i-star-gold' })
    }
  }
  if (can('users.act') && authorInteractable.value) {
    actions.push(
      { key: 'admin-mute', label: t('mini.common.muteUser'), icon: 'feige-i-clock-orange' },
      { key: 'admin-ban', label: t('mini.common.blacklistUser'), icon: 'feige-i-warn-red', danger: true },
      { key: 'admin-view-user', get label() { return t('mini.enums.data.view-profile') }, icon: 'feige-i-user-gray' },
    )
  }
  if (can('users.read') && authorInteractable.value && item.author?.authorId) {
    actions.push({ key: 'admin-user-card', get label() { return t('mini.tpl.user-record') }, icon: 'feige-i-user-gray' })
  }
  return actions
})

/** 拉黑确认弹窗（主帖/评论菜单共用）；确认框可顺手写理由，留空用默认那句。 */
async function confirmBanAuthor(authorId: string | undefined, label: string): Promise<void> {
  if (!authorId) return
  const confirmed = await showReasonModal(
    t('mini.common.blacklistUser'),
    t('mini.tpl.block-p1-the-other-side-will-be-restricted', { p1: (label) }),
    t('mini.tpl.admin-reason-editable-hint'),
  )
  if (!confirmed.confirm) return
  const reason = confirmed.text || adminReason(t, 'ban')
  await runAdminAction(adminBanUser(authorId, true, reason), t('mini.tpl.user-blocked'))
}

function onMuteDurationPick(key: string): void {
  muteSheetVisible.value = false
  const authorId = muteSheetTargetAuthorId.value
  muteSheetTargetAuthorId.value = ''
  const duration = key.replace('mute-', '') as MuteDuration
  if (!authorId || !MUTE_DURATION_LABEL_KEYS[duration]) return
  void runAdminAction(adminMuteUser(authorId, duration, adminReason(t, 'mute')), t('mini.tpl.muted-p1', { p1: muteDurationLabel(t, duration) }))
}

async function onAdminPostPick(key: string): Promise<void> {
  adminPostSheetVisible.value = false
  const item = content.value
  if (!item) return
  if (adminPostInflight) return
  adminPostInflight = key
  try {
    if (key === 'admin-hide') {
      await runAdminAction(adminHideContent(item.id, adminReason(t, 'fold')), t('mini.tpl.post-hidden'), () => adminUnfoldContent(item.id, adminReason(t, 'unfold')))
      return
    }
    if (key === 'admin-unfold') {
      await runAdminAction(adminUnfoldContent(item.id, adminReason(t, 'unfold')), t('mini.tpl.unfolded'), () => adminHideContent(item.id, adminReason(t, 'fold')))
      return
    }
    if (key === 'admin-restore') {
      await runAdminAction(adminRestoreContent(item.id, adminReason(t, 'restore')), t('mini.tpl.restored'), () => adminDeleteContent(item.id, adminReason(t, 'delete')))
      return
    }
    if (key === 'admin-delete') {
      // 确认与理由合一：可编辑确认框里写一句（留空用默认理由），不额外多一层弹窗
      const confirmed = await showReasonModal(
        t('mini.tpl.deleted-by-admin'),
        t('mini.tpl.this-cannot-be-undone-delete-this-post'),
        t('mini.tpl.admin-reason-editable-hint'),
      )
      if (!confirmed.confirm) return
      const reason = confirmed.text || adminReason(t, 'delete')
      try {
        await adminDeleteContent(item.id, reason)
        void Taro.vibrateLong?.()
        feigeToast(t('mini.common.deleted'))
        Taro.navigateBack()
      } catch (cause) {
        feigeToast(errorTextOf(cause, t('mini.common.deleteFailed')))
      }
      return
    }
    if (key === 'admin-pin') {
      if (await runAdminAction(adminPinContent(item.id, true, adminReason(t, 'pin')), t('mini.common.pinned'), async () => {
        await adminPinContent(item.id, false, adminReason(t, 'unpin'))
        postPatches.pinned = false
      })) postPatches.pinned = true
      return
    }
    if (key === 'admin-unpin') {
      if (await runAdminAction(adminPinContent(item.id, false, adminReason(t, 'unpin')), t('mini.tpl.unpinned'), async () => {
        await adminPinContent(item.id, true, adminReason(t, 'pin'))
        postPatches.pinned = true
      })) postPatches.pinned = false
      return
    }
    if (key === 'admin-feature') {
      if (await runAdminAction(adminFeatureContent(item.id, true, adminReason(t, 'feature')), t('mini.tpl.featured'), async () => {
        await adminFeatureContent(item.id, false, adminReason(t, 'unfeature'))
        postPatches.featured = false
      })) postPatches.featured = true
      return
    }
    if (key === 'admin-unfeature') {
      if (await runAdminAction(adminFeatureContent(item.id, false, adminReason(t, 'unfeature')), t('mini.tpl.unfeatured'), async () => {
        await adminFeatureContent(item.id, true, adminReason(t, 'feature'))
        postPatches.featured = true
      })) postPatches.featured = false
      return
    }
    if (key === 'admin-mute') {
      muteSheetTargetAuthorId.value = item.author?.authorId ?? ''
      muteSheetTargetLabel.value = mainAuthorDisplay.value.name
      muteSheetVisible.value = true
      return
    }
    if (key === 'admin-ban') { await confirmBanAuthor(item.author?.authorId, mainAuthorDisplay.value.name); return }
    if (key === 'admin-user-card') { await openUserCard(item.author?.authorId, mainAuthorDisplay.value.name); return }
    if (key === 'admin-view-user') { openAuthorProfile() }
  } finally {
    adminPostInflight = ''
  }
}

// ---------- 账号档案抽屉（P1 用户处置卡）：档案事实 + 解禁/解除禁言 ----------
//
// 事实源 GET /api/v2/admin/users/{id}（banned/mutedNow/mutedUntil 都由服务端给，不在客户端猜）；
// 解禁/解除禁言各一条反向出口——审查发现此前全库只有 adminBanUser(id,true)，没有解除路径。
const userCardVisible = ref(false)
const userCardLoading = ref(false)
const userCardError = ref('')
const userCardTargetId = ref('')
const userCardLabel = ref('')
const userCardDetail = ref<AdminUserDetail | null>(null)
const userCardBusy = ref<'UNBAN' | 'UNMUTE' | ''>('')

const userCardFacts = computed(() => {
  const detail = userCardDetail.value
  if (!detail) return []
  const lines = [
    userCardLabel.value ? `${userCardLabel.value} · ${shortAccountId(detail.userId)}` : shortAccountId(detail.userId),
    detail.banned ? t('mini.tpl.user-banned-yes') : t('mini.tpl.user-banned-no'),
  ]
  if (detail.banned && detail.banReason) lines.push(`${t('mini.tpl.user-ban-reason')} ${detail.banReason}`)
  if (detail.mutedNow && detail.mutedUntil) lines.push(`${t('mini.tpl.user-muted-until')} ${formatDateTime(detail.mutedUntil)}`)
  else lines.push(t('mini.tpl.user-not-muted'))
  if (detail.lastActiveAt) lines.push(`${t('mini.tpl.user-last-active')} ${formatDateTime(detail.lastActiveAt)}`)
  return lines
})

/** 处置动作按事实出：已封禁 → 解除封禁；禁言生效中 → 解除禁言；都没有就不给按钮。 */
const userCardActions = computed<Array<{ key: 'UNBAN' | 'UNMUTE'; label: string }>>(() => {
  const detail = userCardDetail.value
  if (!detail || !can('users.act')) return []
  const actions: Array<{ key: 'UNBAN' | 'UNMUTE'; label: string }> = []
  if (detail.banned) actions.push({ key: 'UNBAN', label: t('mini.tpl.user-unban') })
  if (detail.mutedNow) actions.push({ key: 'UNMUTE', label: t('mini.tpl.user-unmute') })
  return actions
})

function shortAccountId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

async function openUserCard(authorId: string | undefined, label: string): Promise<void> {
  if (!authorId) return
  userCardTargetId.value = authorId
  userCardLabel.value = label
  userCardVisible.value = true
  await loadUserCard()
}

async function loadUserCard(): Promise<void> {
  if (!userCardTargetId.value) return
  userCardLoading.value = true
  userCardError.value = ''
  userCardDetail.value = null
  try {
    userCardDetail.value = await adminGetUserDetail(userCardTargetId.value)
  } catch (cause) {
    userCardError.value = errorTextOf(cause, t('mini.tpl.user-card-failed'))
  } finally {
    userCardLoading.value = false
  }
}

async function runUserCardAction(key: 'UNBAN' | 'UNMUTE'): Promise<void> {
  const detail = userCardDetail.value
  if (!detail || userCardBusy.value !== '') return
  userCardBusy.value = key
  try {
    if (key === 'UNBAN') {
      await adminBanUser(detail.userId, false, adminReason(t, 'unban'))
    } else {
      await adminUnmuteUser(detail.userId, adminReason(t, 'unban'))
    }
    feigeToast(t(key === 'UNBAN' ? 'mini.tpl.user-unbanned' : 'mini.tpl.user-unmuted'))
    // 事实已变：重新拉档案（不就地改 detail，免得把"解除成功"说成"从未封禁"）
    await loadUserCard()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    userCardBusy.value = ''
  }
}

/** 复制评论文本（Threads 长按菜单口径）：纯文本进剪贴板，失败给可执行指引。 */
async function copyCommentText(comment: Comment): Promise<void> {
  const text = comment.body ?? ''
  if (!text) return
  const outcome = await copyText(text)
  feigeToast(outcome.copied ? t('mini.common.copied') : copyFailureHint(outcome.reason))
}

/**
 * Threads 式"· 作者"徽章判定（2026-10-07 实测 threads.com 回复串：楼主回复在昵称后
 * 带灰色作者标）：评论作者与帖子作者同 ID 才标。匿名/脱敏作者的 authorId 是别名，
 * 与真实作者 ID 永不相等，不会误标。
 */
function isOpComment(comment: Comment): boolean {
  const author = content.value?.author
  if (!author || author.anonymous || author.masked || !author.authorId) return false
  const commentAuthor = comment.author
  return Boolean(commentAuthor && !commentAuthor.anonymous && !commentAuthor.masked
    && commentAuthor.authorId === author.authorId)
}

/** 删除自己的评论：软删事实。与服务端同口径就地收敛（正文换占位、回复线保留），计数 -1。 */
async function removeComment(comment: Comment): Promise<void> {
  if (commentDeleting.value) return
  const confirmed = await Taro.showModal({ title: t('mini.tpl.delete-comment'), content: t('mini.tpl.others-will-no-longer-see-this-comment') })
  if (!confirmed.confirm) return
  commentDeleting.value = true
  try {
    await deleteComment(comment.id)
    void Taro.vibrateLong?.() // 删除评论：中震动确认
    patchComment(comment.id, { body: t('mini.tpl.comment-deleted-2'), state: 'DELETED' })
    patchStats({ commentCount: Math.max(0, (content.value?.stats?.commentCount ?? 1) - 1) })
    // 楼层一致性（楼中楼逻辑）：删的是子回复时，父楼层 replyCount 同步 -1；
    // 清零后自动收起展开态（避免"回复 0 条还挂着展开列表"）
    if (comment.parentId) {
      const floor = comments.value.find((item) => item.id === comment.parentId)
      if (floor) {
        const nextReplyCount = Math.max(0, (floor.replyCount ?? 1) - 1)
        patchComment(floor.id, { replyCount: nextReplyCount })
        if (nextReplyCount === 0) expandedReplies.value = { ...expandedReplies.value, [floor.id]: false }
      }
    }
    // 正在回复的目标就是被删楼层：回复目标如实清空（服务端对 DELETED 楼层的回复会拒）
    if (replyTarget.value?.commentId === comment.id) cancelReply()
    feigeToast(t('mini.common.deleted'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.deleteFailed')))
  } finally {
    commentDeleting.value = false
  }
}

defineExpose({
  state,
  errorText,
  content,
  pinnedComment,
  pinSource,
  jumpToPinnedComment,
  restricted,
  restrictedText,
  comments,
  targetCommentId,
  anchorMissing,
  anchorDeleted,
  anchorFocusedDomId,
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
  composerRemedy,
  goComposerRemedy,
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
  onMediaTap,
  doubleTapLike,
  openReactionPanel,
  closeReactionPanel,
  pickReaction,
  reactionPanelVisible,
  reactionByKind,
  favoriteContent,
  openRepostSheet,
  confirmRepost,
  openReportSheet,
  pickReportReason,
  submitReport,
  closeReportSheet,
  reportSheetOpen,
  reportPickedReason,
  scrollToComments,
  openEditor,
  closeEditor,
  saveEdit,
  refreshAfterConflict,
  confirmDelete,
  submitComment,
  beginReply,
  submitReply,
  // P1-4 回归面：顶栏取消路径与抽屉草稿（用例断言"关闭即清回复目标"）
  composerDraft,
  closeReplySheet,
  submitComposer,
  isSelfComment,
  isOpComment,
  openReplyToReply,
  openCommenter,
  commentAuthorInteractable,
  replyBarPlaceholder,
  miniStackOf,
  openCommentMenu,
  commentMenuActions,
  onCommentMenuPick,
  canManageAuthorPin,
  authorPinBusy,
  chooseComposerMedia,
  retryComposerMedia,
  removeComposerMedia,
  commentMediaUrls,
  commentMediaFailed,
  resolveCommentMedia,
  composerMedia,
  composerMediaIds,
  removeComment,
  commentDeleting,
  favoritedItemId,
  favoriteSheetOpen,
  onFavoriteFolderSelected,
  onMediaError,
  CONTENT_PATHS,
})

onMounted(() => {
  pageMounted = true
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
  min-height: 100dvh;
  background: var(--feige-bg);
  /* 底部留白 ≥ 固定回复胶囊栏实际高度（88rpx + 上下 padding + 刘海安全区） */
  padding: 0 0 calc(260rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

/* 撤销条：吸附在回复栏上方，点一次反向调用（6s 自动消失） */
.v2-detail__user-card { display: flex; flex-direction: column; gap: 16rpx; padding-bottom: 12rpx; }
.v2-detail__user-card-loading { display: flex; justify-content: center; padding: 24rpx 0; }
.v2-detail__user-card-fact { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
.v2-detail__user-card-actions { display: flex; flex-direction: column; gap: 14rpx; }
.v2-detail__user-card-action { height: 84rpx; line-height: 84rpx; text-align: center; border-radius: var(--feige-radius-full); background: var(--feige-cta); color: var(--feige-on-cta); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-detail__user-card-action--busy { opacity: 0.6; }
.v2-detail__user-card-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }

.v2-detail__undo {
  position: fixed; left: 28rpx; right: 28rpx;
  bottom: calc(env(safe-area-inset-bottom) + 148rpx);
  z-index: 900;
  display: flex; align-items: center; justify-content: space-between; gap: 24rpx;
  padding: 22rpx 28rpx; border-radius: 18rpx;
  background: var(--feige-text); color: var(--feige-bg);
  box-shadow: 0 12rpx 32rpx rgba(0, 0, 0, 0.18);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
}
.v2-detail__undo-text { flex: 1; opacity: 0.86; }
.v2-detail__undo-action { font-weight: 700; color: var(--feige-primary); }

/* 主帖（无卡片，纯流式） */
.v2-detail__panel { display: flex; flex-direction: column; }
/* 管理模式黄条：详情页顶部流内提示（与信息流/个人中心同色口径） */
.v2-detail__admin-banner {
  display: flex; align-items: center; justify-content: center; gap: 12rpx;
  margin: 0 0 16rpx; padding: 12rpx 0; border-radius: 14rpx;
  background: var(--feige-warning-bg); color: var(--feige-warning);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
}
.v2-detail__admin-banner-icon { width: 30rpx; height: 30rpx; }
.v2-detail__main { padding: 28rpx 32rpx 20rpx; display: flex; flex-direction: column; gap: 20rpx; }
.v2-detail__restricted-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
.v2-detail__restricted { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; }
.v2-detail__excerpt { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__retry { margin: 8rpx auto 0; width: 280rpx; }

.v2-detail__author-row { display: flex; align-items: center; gap: 16rpx; }
.v2-detail__author { display: flex; align-items: center; gap: 18rpx; flex: 1; min-width: 0; }
.v2-detail__author-id { display: flex; align-items: center; gap: 8rpx; }
.v2-detail__author-verified { width: 26rpx; height: 26rpx; }
.v2-detail__author-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
.v2-detail__author-handle { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; white-space: nowrap; }
.v2-detail__author-sub { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); white-space: nowrap; }
/* 匿名角标（§3.4）：灰色 pill，与 feed 的 v2-feed__anon-tag、状态标签同形同色 */
.v2-detail__anon-tag {
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  white-space: nowrap; flex-shrink: 0;
}
/* 本人匿名帖辅助行「对外展示为：{persona}」：比时间次一档的灰字，只在作者自己面前出现 */
.v2-detail__anon-displayed {
  font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}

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
  background: var(--feige-btn-bg); color: var(--feige-btn-text);
  border: var(--feige-btn-border-width) solid var(--feige-btn-border-color); border-radius: var(--feige-btn-radius);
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
.v2-detail__state-banner {
  align-self: flex-start; margin: 4rpx 0 8rpx; padding: 8rpx 20rpx;
  border-radius: var(--feige-radius-full); background: var(--feige-surface-muted);
}
.v2-detail__state-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
/* 正文是多段纯文本（用户会空行分段、贴公告、贴长链接）：不写 pre-wrap 时 6 段会被折叠成一整块。
   white-space: pre-wrap 保留 \n、同时仍按容器宽度折行；word-break 继续兜长 URL。
   2026-11-20 H5 实测：同一段 331 字、7 个换行的正文，normal 下高度被压成一段。 */
.v2-detail__body { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; word-break: break-word; white-space: pre-wrap; }
.v2-detail__topics { display: flex; flex-wrap: wrap; gap: 14rpx; margin-top: 16rpx; }
.v2-detail__topic-chip {
  padding: 8rpx 22rpx;
  background: var(--feige-primary-soft);
  border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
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
.v2-detail__poll-label { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-detail__poll-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-variant-numeric: tabular-nums; }
.v2-detail__poll-total { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

/* ── 组局卡（组局 v1 发布闭环）：与投票卡同口径的浅底信息块 + 报名按钮 ── */
.v2-detail__party {
  display: flex; flex-direction: column; gap: 12rpx;
  margin: 16rpx 0 0; padding: 20rpx 24rpx;
  background: var(--feige-surface-muted); border-radius: var(--feige-radius-lg);
}
.v2-detail__party-head { display: flex; align-items: center; gap: 14rpx; }
.v2-detail__party-tag {
  font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
  color: var(--feige-primary); background: var(--feige-primary-soft);
  padding: 2rpx 14rpx; border-radius: var(--feige-radius-md);
}
.v2-detail__party-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-variant-numeric: tabular-nums; }
.v2-detail__party-full { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); font-weight: 600; }
.v2-detail__party-actions { display: flex; gap: 16rpx; margin-top: 12rpx; }
.v2-detail__party-btn--close { color: var(--feige-danger-text); }
.v2-detail__roster-mask { position: fixed; top: 0; right: 0; bottom: 0; left: 0; background: rgba(0, 0, 0, 0.45); z-index: var(--feige-z-sheet-mask); display: flex; align-items: flex-end; }
.v2-detail__roster { width: 100%; max-height: 60vh; background: var(--feige-bg); border-radius: var(--feige-radius-lg) var(--feige-radius-lg) 0 0; padding: 32rpx 32rpx calc(32rpx + env(safe-area-inset-bottom)); box-sizing: border-box; }
/* scroll-view 竖向滚动必须给「固定高度」才响应触摸（只给 max-height 会被裁掉而划不动），
   故只在名册超过 9 行（约 60vh）时切成定高；短名册保持内容自适应，不出现大片空白。 */
.v2-detail__roster--long { height: 60vh; }
.v2-detail__roster-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; display: block; margin-bottom: 16rpx; }
.v2-detail__roster-row { display: flex; align-items: center; gap: 16rpx; padding: 16rpx 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); }
.v2-detail__roster-no { color: var(--feige-text-tertiary); width: 48rpx; }
.v2-detail__roster-name { flex: 1; }
.v2-detail__roster-time { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.v2-detail__roster-error { color: var(--feige-danger-text); }
.v2-detail__party-row { display: inline-flex; align-items: center; gap: 8rpx; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5; }
.v2-detail__party-icon { width: 26rpx; height: 26rpx; }
.v2-detail__party-btn {
  margin-top: 8rpx; height: 72rpx; line-height: 72rpx;
  background: var(--feige-btn-bg); color: var(--feige-btn-text);
  border: var(--feige-btn-border-width) solid var(--feige-btn-border-color); border-radius: var(--feige-btn-radius);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
  &::after { border: 0; }
  &:active { transform: scale(0.98); }
  &[disabled] { opacity: 0.45; }
  &--joined { background: var(--feige-surface); color: var(--feige-text); border: 2rpx solid var(--feige-border-strong); }
}
.v2-detail__thread { display: flex; flex-direction: column; gap: 12rpx; margin-top: 24rpx; }
.v2-detail__thread-title { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
/* 串文项：Threads 式串联行（无卡片底）——头像列下挂竖线连到下一环，正文行右侧展开 */
.v2-detail__thread-item { display: flex; align-items: stretch; gap: 16rpx; }
.v2-detail__thread-avatar-col { display: flex; flex-direction: column; align-items: center; flex-shrink: 0; }
.v2-detail__thread-avatar { width: 56rpx; height: 56rpx; font-size: 24rpx; } /* a11y:fixed: 头像首字母随容器固定 */
.v2-detail__thread-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; padding: 4rpx 0 12rpx; }
.v2-detail__thread-author { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
.v2-detail__thread-body {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.5;
  word-break: break-word;
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 3; overflow: hidden;
}
.v2-detail__stats { display: flex; gap: 20rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-detail__stats-actors { text-decoration: underline; text-underline-offset: 6rpx; text-decoration-color: var(--feige-border-strong); }

/* 互动明细（作者可见）：底部弹层，头像首字 + 展示名 + 档位 emoji */
.v2-actors__mask { position: fixed; top: 0; right: 0; bottom: 0; left: 0; background: rgba(0, 0, 0, 0.45); z-index: var(--feige-z-sheet-mask); }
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
.v2-actors__title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-actors__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-actors__list { max-height: 50vh; padding: 8rpx 32rpx 24rpx; box-sizing: border-box; }
.v2-actors__row { display: flex; align-items: center; gap: 20rpx; padding: 18rpx 0; border-bottom: 2rpx solid var(--feige-border); }
.v2-actors__row:last-child { border-bottom: none; }
.v2-actors__name { flex: 1; min-width: 0; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-actors__emoji { font-size: calc(32rpx * var(--feige-font-scale, 1)); flex-shrink: 0; }
.v2-actors__hint { padding: 24rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  &--error { color: var(--feige-danger-text); }
}
.v2-detail__pill-with-icon { display: inline-flex; align-items: center; gap: 8rpx; }
.v2-detail__pill-icon { width: 26rpx; height: 26rpx; }
.v2-detail__owner-actions { display: flex; gap: 16rpx; justify-content: flex-end; padding-top: 6rpx; }

/* 媒体：右缩进（与头像列对齐）圆角卡，Threads 口径 16px 圆角 */
.v2-detail__media { display: flex; flex-direction: column; gap: 12rpx; margin-left: 90rpx; }
/* 多图轮播（threads.com 实测：overflow-x 横滚，单张 ~56% 宽 3:4、下一张露边、首图 1/N 计数胶囊） */
.v2-detail__media--multi { display: block; }
/* H5 的 Taro ScrollView 内核不自带横轴 overflow：只写 nowrap 时多图会撑出页面，
   页面 overflow:hidden 直接裁掉右侧（实测 3 图时 page scrollWidth 709/宽 375）。
   显式给横滚，隐藏滚动条。 */
.v2-detail__media-scroll {
  /* Taro H5 的 scroll-view 内核是 display:inline，width:100% 不生效，
     会按内容宽 648px 铺开并被页面裁掉；必须先回到 block。 */
  display: block;
  width: 100%;
  white-space: nowrap;
  overflow-x: auto;
  overflow-y: hidden;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
}
.v2-detail__media-cell {
  position: relative;
  display: inline-block;
  width: 420rpx; height: 560rpx;
  margin-right: 12rpx;
  vertical-align: top;
}
.v2-detail__media--multi .v2-detail__media-image,
.v2-detail__media--multi .v2-detail__media-placeholder { width: 100%; height: 100%; border-radius: 12rpx; }
.v2-detail__media-counter {
  position: absolute; right: 12rpx; bottom: 12rpx;
  padding: 4rpx 16rpx;
  border-radius: var(--feige-radius-full);
  background: rgba(0, 0, 0, 0.55);
  text { color: var(--feige-on-media); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-variant-numeric: tabular-nums; }
}
.v2-detail__media-glyph { width: 44rpx; height: 44rpx; margin-bottom: 12rpx; }
.v2-detail__media-image { width: 100%; height: 440rpx; border-radius: 32rpx; background: var(--feige-surface-muted); }
/* 单图：widthFix 按原图比例撑高，不再裁剪成固定 440rpx 方块 */
.v2-detail__media-image--single { height: auto; }
.v2-detail__media-placeholder {
  width: 100%; height: 440rpx; border-radius: 32rpx; background: var(--feige-surface-muted);
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}

/* 评论区：Threads 式流式（无卡片框） */
.v2-detail__comments {
  padding: 12rpx 32rpx 24rpx; display: flex; flex-direction: column; gap: 8rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-detail__comments-head { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.v2-detail__sort { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); padding: 8rpx 0; }
.v2-detail__pinned-comment {
  display: flex; flex-direction: column; gap: 6rpx; padding: 14rpx 16rpx;
  border-left: 4rpx solid var(--feige-brand); border-radius: 8rpx;
  background: var(--feige-surface-muted); margin: 4rpx 0 8rpx;
}
.v2-detail__pinned-comment-head { display: flex; align-items: center; gap: 10rpx; }
.v2-detail__pinned-comment-label { color: var(--feige-brand); font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-detail__pinned-comment-author { color: var(--feige-text-secondary); font-size: calc(22rpx * var(--feige-font-scale, 1)); }
.v2-detail__pinned-comment-body { color: var(--feige-text); font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.4; max-height: 2.8em; overflow: hidden; }
.v2-detail__pinned-comment-link { color: var(--feige-text-tertiary); font-size: calc(21rpx * var(--feige-font-scale, 1)); }
.v2-detail__sort-caret { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__section { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); padding: 12rpx 0 8rpx; }
.v2-detail__comment { padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-detail__comment:last-of-type { border-bottom: 0; }
.v2-detail__comment-row { display: flex; align-items: flex-start; gap: 16rpx; }
.v2-detail__comment-avatar-col { padding-top: 2rpx; }
.v2-detail__comment-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
.v2-detail__comment-head { display: flex; align-items: center; gap: 10rpx; }
/* Threads 字阶（2026-10-07 实测 15px 体系）：评论昵称常规字重（非粗体），时间/徽章同阶灰色 */
.v2-detail__comment-author { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 400; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 头部顺序（实测）：昵称 → 时间 → "· 作者"标（灰色无底色） */
.v2-detail__comment-op { flex-shrink: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__comment-time { flex-shrink: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__comment-body { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.45; word-break: break-word; white-space: pre-wrap; }
/* 评论配图（V64）：右缩进与媒体/串文同轴，圆角网格；占位格与图同尺寸 */
.v2-detail__comment-media { display: flex; flex-wrap: wrap; gap: 8rpx; }
.v2-detail__comment-media-img { width: 280rpx; height: 280rpx; border-radius: 16rpx; background: var(--feige-surface-muted); }
.v2-detail__comment-media-ph {
  width: 280rpx; height: 280rpx; border-radius: 16rpx; background: var(--feige-surface-muted);
  display: flex; align-items: center; justify-content: center;
  color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.v2-detail__comment-foot { display: flex; align-items: center; gap: 44rpx; padding-top: 4rpx; }
/* 评论操作行：Threads 同款线性图标 + 计数（0 时隐藏），点赞红、回复灰 */
/* 热区扩展（同 feed 操作行口径）：padding 撑命中、负 margin 等值抵消，视觉不变 */
.v2-detail__comment-act { display: inline-flex; align-items: center; gap: 10rpx; color: var(--feige-text-tertiary); padding: 12rpx 16rpx; margin: -12rpx -16rpx; }
.v2-detail__comment-act-icon { width: 34rpx; height: 34rpx; }
/* 点赞弹跳（点按按钮 scale 1→1.3→1，200ms，紧凑回弹） */
.v2-detail__comment-act-icon--pop { animation: v2-detail-heart-pop 0.2s ease; }
.v2-detail__comment-act-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-detail__comment-act--on { color: var(--feige-danger-text); }
.v2-detail__comment-act--on .v2-detail__comment-act-count { color: var(--feige-danger-text); }
.v2-detail__comment-delete { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__empty { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-align: center; padding: 36rpx 0; }

/* ── 楼中楼（2026-10-09 实测 threads.com 串页）：回复列表无竖向连接线，嵌套层级靠缩进表达，
   行与行之间用发丝线分隔（与 feed 同一 --feige-hairline 口径）；旧"脊柱线"已按实测移除 ── */
.v2-detail__comment--expanded { position: relative; }
.v2-detail__replies-block {
  margin-top: 8rpx;
  display: flex; flex-direction: column;
  /* 楼中楼展开（Threads/IG 口径）：回复块自上滑入淡现 */
  animation: feige-replies-open 0.24s cubic-bezier(0.22, 1, 0.36, 1);
}
@keyframes feige-replies-open {
  from { transform: translateY(-10rpx); opacity: 0; }
  to { transform: translateY(0); opacity: 1; }
}
/* Threads "显示回复"：主文字色（非灰），无破折号装饰；展开过一次后带迷你头像堆叠（本地缓存渐进增强） */
.v2-detail__replies-toggle { display: inline-flex; align-items: center; gap: 12rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 400; }
.v2-detail__replies-mini { width: 44rpx; height: 44rpx; font-size: 24rpx; box-shadow: 0 0 0 3rpx var(--feige-bg); } /* a11y:fixed: 迷你头像首字母随容器固定 */
.v2-detail__replies-mini + .v2-detail__replies-mini { margin-left: -12rpx; }
/* 回复行（threads.com 实测 36px 头像 + 行间发丝线） */
.v2-detail__reply { display: flex; align-items: flex-start; gap: 14rpx; padding: 20rpx 0; }
.v2-detail__reply + .v2-detail__reply { border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-detail__reply-col { display: flex; flex-direction: column; align-items: center; flex-shrink: 0; }
.v2-detail__reply-avatar { width: 72rpx; height: 72rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.v2-detail__reply-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
.v2-detail__reply-head { display: flex; align-items: center; gap: 10rpx; }
.v2-detail__reply-author { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 400; }
.v2-detail__reply-body { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.45; word-break: break-word; white-space: pre-wrap; }
/* 楼中楼"回复 @x："前缀：Threads 口径灰色弱化，正文保持主文字色 */
.v2-detail__reply-mention { color: var(--feige-text-tertiary); }
.v2-detail__reply-body--muted { color: var(--feige-text-tertiary); }

.v2-detail__comments-error { display: flex; gap: 12rpx; align-items: center; padding: 12rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
.v2-detail__comments-retry { color: var(--feige-text-secondary); font-weight: 600; }
/* 通知落点提示：目标评论不在列表里（已删/不可见）时只说明事实，不伪造一条"评论" */
.v2-detail__anchor-notice {
  margin: 12rpx 0 4rpx; padding: 16rpx 20rpx; border-radius: 14rpx;
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.5;
}
/* 通知定位到的楼层/回复：浅黄高亮闪一次再褪去（2.1s），让"他评论的是这一行"看得见；
   中性灰底在浅色/深色下都几乎看不出来，锚点提示必须用"注意力色"而不是分隔色。
   时长从 1.6s 调到 2.1s：用户实测"闪得太快，还没看清就没了"，加 0.5s 读完一行摘要。 */
.v2-detail__comment--anchored,
.v2-detail__reply--anchored { border-radius: 14rpx; animation: v2-detail-anchor-flash 2.1s ease-out; }
@keyframes v2-detail-anchor-flash {
  0% { background-color: var(--feige-warning-bg); box-shadow: inset 0 0 0 3rpx var(--feige-warning); }
  58% { background-color: var(--feige-warning-bg); box-shadow: inset 0 0 0 3rpx var(--feige-warning); }
  100% { background-color: transparent; box-shadow: inset 0 0 0 0 transparent; }
}
.v2-detail__more {
  background: transparent; color: var(--feige-text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
  border: 0; margin: 0; padding: 12rpx 0; line-height: 1.5;
  &::after { border: 0; }
  &[disabled] { opacity: 0.5; }
}

/* ── 底部固定栏：胶囊回复条 + emoji + 图标操作行 ── */
.v2-detail__bottombar {
  position: fixed;
  left: 50%;
  right: auto;
  transform: translateX(-50%);
  width: 100%;
  max-width: var(--h5-app-w);
  box-sizing: border-box;
  bottom: 0;
  z-index: 20;
  background: var(--feige-bg);
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
  padding: 16rpx 32rpx 14rpx;
  padding-bottom: calc(14rpx + env(safe-area-inset-bottom));
  display: flex; flex-direction: column; gap: 12rpx;
  /* H5 全局底栏（约 61PX 高）避让：整条抬到其上方；weapp 无全局底栏不启用 */
  &--h5nav { bottom: var(--h5-bottomnav-h, 61PX); padding-bottom: calc(14rpx + env(safe-area-inset-bottom)); }
}
/* 桌面三栏已下线：底栏宽度交给上面的 max-width 收口，不再按视口公式挪位。 */
.v2-detail__replybar {
  height: 88rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted);
  display: flex; align-items: center; gap: 16rpx; padding: 0 24rpx;
}
.v2-detail__replybar-avatar { width: 52rpx; height: 52rpx; font-size: 24rpx; flex-shrink: 0; } /* a11y:fixed: 输入栏头像首字母随容器固定 */
/* 占位文字压在 #efefef 胶囊底上：tertiary #767676 只有 3.98:1，改用占位档 #6b6b6b=4.67 */
.v2-detail__replybar-hint { color: var(--feige-text-placeholder); font-size: calc(26rpx * var(--feige-font-scale, 1)); flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 胶囊尾部配图快捷钮（threads.com 回复胶囊右侧图片钮同位）：点按开回复弹层 */
.v2-detail__replybar-quick { width: 36rpx; height: 36rpx; flex-shrink: 0; }
.v2-detail__replytarget {
  display: flex; align-items: center; justify-content: space-between;
  font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
  background: var(--feige-surface-muted);
  border-radius: var(--feige-radius-md);
  padding: 8rpx 20rpx;
}
.v2-detail__replytarget-cancel { color: var(--feige-text-secondary); font-weight: 700; padding: 4rpx 8rpx; }
.v2-detail__emoji-panel { display: flex; flex-wrap: wrap; gap: 16rpx; padding: 8rpx 4rpx; }
.v2-detail__emoji { font-size: calc(42rpx * var(--feige-font-scale, 1)); line-height: 1.25; }
/* ── 主帖内联动作行（2026-10-09 实测 threads.com：正文下图标+计数，长按点赞弹表态面板）── */
.v2-detail__actrow { display: flex; align-items: center; gap: 44rpx; margin-top: 4rpx; }
.v2-detail__act {
  display: inline-flex; align-items: center; justify-content: center; gap: 10rpx;
  margin: 0; padding: 14rpx 16rpx;
  background: transparent; border: 0;
  color: var(--feige-text-tertiary);
  line-height: 1;
  /* 热区扩展：负 margin 与 padding 等值抵消，命中区更大而视觉位不变 */
  margin: -14rpx -16rpx;
  &::after { border: 0; }
  &[disabled] { opacity: 0.5; }
  &--on { color: var(--feige-danger-text); }
}
.v2-detail__act-icon { width: 36rpx; height: 36rpx; }
/* 点赞弹跳（点按按钮 scale 1→1.3→1，200ms，紧凑回弹） */
.v2-detail__act-icon--pop { animation: v2-detail-heart-pop 0.2s ease; }
@keyframes v2-detail-heart-pop {
  0% { transform: scale(1); }
  50% { transform: scale(1.3); }
  100% { transform: scale(1); }
}
.v2-detail__act-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
.v2-detail__act-count--on { color: var(--feige-danger-text); }
/* 作者行 ⋯（官方三点图标）：更多菜单入口（复制链接/收藏/举报） */
.v2-detail__author-more { width: 88rpx; height: 88rpx; flex-shrink: 0; display: flex; align-items: center; justify-content: center; margin-left: auto; border-radius: 50%; }
.v2-detail__author-more-icon { width: 34rpx; height: 34rpx; }
.v2-detail__repost-submit { margin-top: 20rpx; }
.v2-detail__report-confirm-text {
  display: block;
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6;
  padding: 8rpx 4rpx 20rpx;
}
/* 举报补充说明（契约 detail，可空；500 码点上限与服务端判定同口径） */
.v2-detail__report-detail {
  display: block;
  width: 100%;
  box-sizing: border-box;
  margin: 0 0 8rpx;
  padding: 20rpx;
  min-height: 160rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
  color: var(--feige-text);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.v2-detail__report-detail-count {
  display: block;
  text-align: right;
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
.v2-detail__report-submit {
  margin: 8rpx 0 0; width: 100%; height: 84rpx;
  /* 实心危险底走 -solid：--feige-danger 压白字 3.69:1，而这是整颗按钮的标题字 */
  background: var(--feige-danger-solid); color: var(--feige-on-danger);
  border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { opacity: 0.5; }
}
.v2-detail__composer-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); align-self: flex-end; }
.v2-detail__composer-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
/* 错误条外壳（F3 §5.1 第 3 条）：原因占满剩余宽度，「下一步」贴右不换行 */
.v2-detail__composer-errorbar { display: flex; align-items: center; gap: 16rpx; }
.v2-detail__composer-errorbar .v2-detail__composer-error { flex: 1; min-width: 0; }
.v2-detail__composer-remedy {
  flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1));
  font-weight: 700; color: var(--feige-primary);
}

/* ── 回复弹层配图选择器（V64）：缩略图 + 上传态蒙层 + 计数添加位 ── */
.v2-detail__sheet-media { display: flex; flex-wrap: wrap; gap: 12rpx; }
.v2-detail__sheet-media-item { position: relative; width: 152rpx; height: 152rpx; }
.v2-detail__sheet-media-img { width: 100%; height: 100%; border-radius: 16rpx; background: var(--feige-surface-muted); }
.v2-detail__sheet-media-mask {
  position: absolute; top: 0; right: 0; bottom: 0; left: 0; border-radius: 16rpx;
  background: rgba(0, 0, 0, 0.5);
  display: flex; align-items: center; justify-content: center;
  color: var(--feige-on-media); font-size: calc(24rpx * var(--feige-font-scale, 1)); text-align: center;
}
.v2-detail__sheet-media-remove {
  position: absolute; top: -10rpx; right: -10rpx;
  width: 40rpx; height: 40rpx; border-radius: 50%;
  background: var(--feige-text); color: var(--feige-bg);
  display: flex; align-items: center; justify-content: center;
  line-height: 1; font-size: 28rpx; font-weight: 700; /* a11y:fixed: 发送按钮图标固定 */
}
.v2-detail__sheet-media-add {
  width: 152rpx; height: 152rpx; border-radius: 16rpx;
  border: 2rpx dashed var(--feige-border-strong);
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8rpx;
  color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.v2-detail__sheet-media-status { top: auto; padding: 4rpx; }
.v2-detail__sheet-media-add-icon { width: 32rpx; height: 32rpx; }

/* ── 回复弹窗（Threads 式全屏 modal：顶栏"取消|回复|发布" + 作者行 + 大输入区 + emoji 面板）── */
/* The H5 chrome is mounted on body, outside the active Taro page's stacking context. */
body.h5-chrome-on[data-forum-composer] #h5-page-chrome {
  /* app.ts sets display and the back button's visibility inline. Remove the whole hit-test subtree. */
  display: none !important;
}
.v2-detail__sheet-mask {
  position: fixed; top: 0; right: 0; bottom: 0; left: 0;
  background: var(--feige-bg);
  /* 高于 H5 全局底栏（1200）：全屏 modal 打开时底栏不残留其上 */
  z-index: var(--feige-z-sheet-mask);
  display: flex; flex-direction: column;
  animation: feige-fade-in 0.18s ease-out;
}
@keyframes feige-fade-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
.v2-detail__sheet {
  width: 100%;
  /* 必须 border-box：本仓没有全局 `*{box-sizing}` 重置，width:100% 再叠 32rpx 左右内边距
     会让整块 panel 宽 750+64rpx，右缘 64rpx（含顶栏"发布"键）被推出屏幕外。 */
  box-sizing: border-box;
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
  font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
}
.v2-detail__sheet-input {
  width: 100%; flex: 1; min-height: 200rpx;
  font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55;
  background: transparent;
  /* H5：穿透内层原生 textarea（同发布页根因） */
  .taro-textarea {
    background: transparent; border: 0; outline: none; resize: none;
    width: 100%; font: inherit; color: var(--feige-text); line-height: inherit;
  }
}
/* 全屏 modal 顶栏：取消 | 回复 | 发布（Threads composer 三段式） */
.v2-detail__sheet-topbar {
  display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: center; column-gap: 12rpx;
  padding: 24rpx 32rpx 12rpx;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  flex-shrink: 0;
}
.v2-detail__sheet-cancel {
  justify-self: start; white-space: nowrap;
  font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
  padding: 8rpx 0;
}
.v2-detail__sheet-title {
  justify-self: center; white-space: nowrap;
  font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text);
}
.v2-detail__sheet-author {
  display: flex; align-items: center; gap: 18rpx; flex-shrink: 0;
}
.v2-detail__sheet-author-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2rpx; }
.v2-detail__sheet-author-name { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-detail__sheet-author-sub { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

/* 匿名评论开关（与发帖页高级选项同一 checkbox 口径，仅影响展示） */
.v2-detail__anon-row {
  display: flex; align-items: center; gap: 20rpx;
  padding: 20rpx 0; flex-shrink: 0;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-detail__anon-main { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
.v2-detail__anon-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-detail__anon-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-detail__checkbox {
  width: 40rpx; height: 40rpx; border-radius: 12rpx; box-sizing: border-box;
  border: 2rpx solid var(--feige-border-strong); background: var(--feige-surface);
  display: flex; align-items: center; justify-content: center;
}
.v2-detail__checkbox--on { background: var(--feige-text); border-color: transparent; }
.v2-detail__checkbox-check {
  width: 20rpx; height: 12rpx;
  border-left: 4rpx solid var(--feige-bg);
  border-bottom: 4rpx solid var(--feige-bg);
  transform: rotate(-45deg); margin-top: -4rpx;
}

/* 头像图片（匿名预设头像）：裁圆填满；无图时 feige-avatar 仍渲染首字母 */
.v2-detail__avatar--img { overflow: hidden; padding: 0; }
.v2-detail__avatar-img { width: 100%; height: 100%; border-radius: 50%; }
.v2-detail__sheet-post {
  justify-self: end; width: auto; max-width: 100%; margin: 0; white-space: nowrap;
  margin: 0; padding: 0 44rpx; height: 68rpx; line-height: 68rpx;
  /* Threads composer 口径：主行动键 CTA 蓝；禁用态灰底灰字（与发帖页发布键同一口径） */
  background: var(--feige-cta); color: var(--feige-on-cta);
  border: 0; border-radius: var(--feige-radius-full);
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
  &::after { border: 0; }
  &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
}

/* 编辑弹层（保留） */
.v2-detail__editor-mask {
  position: fixed; top: 0; right: 0; bottom: 0; left: 0; background: rgba(0, 0, 0, 0.45);
  display: flex; align-items: center; justify-content: center; z-index: var(--feige-z-sheet-mask); padding: 48rpx;
}
.v2-detail__editor {
  width: 100%; background: var(--feige-bg); border-radius: var(--feige-radius-xl); padding: 36rpx;
  /* 同 __sheet：遮罩只给 48rpx 外框，panel 若用 content-box 会超出可视区 72rpx */
  box-sizing: border-box;
  display: flex; flex-direction: column; gap: 20rpx;
}
.v2-detail__editor-input {
  height: 84rpx; padding: 0 28rpx;
  background: var(--feige-field-bg);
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

/* ── 骨架屏加载（替代 spinner）：浅灰块占位，不渲染真实内容 ── */
.v2-detail__skeleton { padding: 28rpx 32rpx; }
.v2-detail__skeleton-card { display: flex; flex-direction: column; gap: 20rpx; }
.v2-detail__skeleton-author { display: flex; align-items: center; gap: 18rpx; }
.v2-detail__skeleton-avatar {
  width: 80rpx; height: 80rpx; border-radius: 50%;
  background: var(--feige-surface-muted); flex-shrink: 0;
}
.v2-detail__skeleton-lines { display: flex; flex-direction: column; gap: 10rpx; flex: 1; }
.v2-detail__skeleton-line {
  height: 28rpx; border-radius: 8rpx; background: var(--feige-surface-muted);
}
.v2-detail__skeleton-line--sm { width: 40%; height: 24rpx; }
.v2-detail__skeleton-line--xs { width: 24%; height: 20rpx; }
.v2-detail__skeleton-line--title { width: 70%; height: 40rpx; }
.v2-detail__skeleton-line--short { width: 35%; }
.v2-detail__skeleton-media {
  width: 100%; height: 440rpx; border-radius: 32rpx;
  background: var(--feige-surface-muted); margin-left: 90rpx;
}

/* ── @ 联想列表（与发布页同口径）：输入框上方浮层，头像+handle ── */
.v2-detail__mention-suggest {
  display: flex; flex-direction: column; gap: 4rpx;
  background: var(--feige-surface);
  border: 1rpx solid var(--feige-border);
  border-radius: var(--feige-radius-md);
  padding: 8rpx 0;
}
.v2-detail__mention-suggest-row {
  display: flex; align-items: center; gap: 16rpx;
  padding: 12rpx 20rpx;
}
.v2-detail__mention-suggest-name {
  font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 600;
}

/* ── 长评论折叠：3 行截断 + 展开/收起开关 ── */
.v2-detail__comment-body--clamped,
.v2-detail__reply-body--clamped {
  word-break: break-word;
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 3; overflow: hidden;
}
.v2-detail__comment-expand {
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary); font-weight: 600;
  align-self: flex-start;
}

/* ── 数字弹跳动画（计数变化时 :key 重挂载触发一次） ── */
.v2-detail__act-count--bump { animation: feige-count-bump 0.3s ease; display: inline-block; }
@keyframes feige-count-bump {
  0% { transform: scale(1); }
  40% { transform: scale(1.3); }
  100% { transform: scale(1); }
}
</style>
