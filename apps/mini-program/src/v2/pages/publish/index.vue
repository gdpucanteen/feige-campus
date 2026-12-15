<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-publish feige-page">
    <view class="v2-publish__panel">
      <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
      <!-- 编辑侧发布 publish-shell 后顶栏由低代码渲染；未发布时渲染下面这段默认实现，零变化 -->
      <LowcodeShell page-key="publish-shell">
      <!-- Threads 顶栏（2026-10-07 实测 composer 三段式）：取消 | 标题 | 占位；发布键在底部栏 -->
      <view class="v2-publish__topbar">
        <text class="v2-publish__cancel" @tap="cancelCompose">{{ t('mini.common.cancel') }}</text>
        <text class="v2-publish__title">{{ t('mini.publish.composeTitle') }}</text>
        <view class="v2-publish__topbar-spacer" />
      </view>
      </LowcodeShell>
      <!-- ══════ 顶部壳 end ══════ -->

      <!-- ══════ 业务芯（硬编码） start ══════ -->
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
        <text class="v2-publish__who-name">{{ nickname || t('mini.common.campusClassmate') }}{{ form.anonymous ? t('mini.tpl.anonymous') : '' }}</text>
        <text
          v-if="topicOptions.length > 0"
          class="v2-publish__who-topic feige-press"
          @tap="scrollToTopics"
        >{{ t('mini.publish.topicPrefix') }}</text>
      </view>

      <!-- 回复引用条（Threads 式）：路由参数带 replyTo 时展示，浅灰引用条，UI 骨架只读 -->
      <view v-if="replyTo" class="v2-publish__reply-bar">
        <text class="v2-publish__reply-at">{{ t('mini.tpl.reply-to') }}{{ replyTo.handle }}</text>
        <text v-if="replyTo.excerpt" class="v2-publish__reply-excerpt">：{{ replyTo.excerpt }}</text>
      </view>

      <!-- 草稿冷启动恢复条（二轮）：顶部可关闭，附"清除草稿"一键重开 -->
      <view v-if="draftRestored" class="v2-publish__draft-banner">
        <text class="v2-publish__draft-banner-text">{{ t('mini.publish.draftRestored') }}</text>
        <text class="v2-publish__draft-banner-clear feige-press" @tap="clearRestoredDraft">{{ t('mini.publish.clearDraft') }}</text>
        <text class="v2-publish__draft-banner-close feige-press" @tap="draftRestored = false">×</text>
      </view>

      <!--
        图片附件（Threads/IG composer 缩略图网格口径）：契约 ContentCreateRequest.mediaIds
        已开放（maxItems 9，用途固定 purpose=CONTENT_IMAGE），POST 即可携带（ContentType#supportsMedia=true）。
        选图 → 逐张 /media 三步直传拿真实 mediaId，提交时随 createContent 请求体带上；
        失败可重试/移除，绝不伪造 mediaId。
      -->
      <!-- 多图整体上传进度（二轮）：细条 + "上传中 x/y"，全部完成自动消失 -->
      <view v-if="uploadProgress" class="v2-publish__upload-progress">
        <view class="v2-publish__upload-progress-track">
          <view class="v2-publish__upload-progress-fill" :style="{ width: uploadProgressPercent }" />
        </view>
        <text class="v2-publish__upload-progress-text">{{ t('mini.tpl.uploading-2') }} {{ uploadProgress.done }}/{{ uploadProgress.total }}</text>
      </view>
      <view v-if="canAttachMedia" class="v2-publish__media">
        <view v-for="item in mediaItems" :key="item.key" class="v2-publish__media-item">
          <FeigeImage
            v-if="item.filePath || item.remoteUrl"
            class="v2-publish__media-thumb"
            :src="item.filePath || item.remoteUrl"
            mode="aspectFill"
          />
          <!-- 草稿还原项：本地临时路径已失效，缩略图还没取回来时用t('mini.tpl.uploaded')占位，
               不让用户看到裂图，也不让格子从列表里消失 -->
          <view v-else class="v2-publish__media-thumb v2-publish__media-thumb--placeholder">
            <text>{{ t('mini.tpl.uploaded') }}</text>
          </view>
          <view v-if="item.status === 'uploading'" class="v2-publish__media-mask">
            <view class="feige-spinner v2-publish__media-spinner" />
          </view>
          <view v-else-if="item.status === 'failed'" class="v2-publish__media-mask" @tap="retryMediaItem(item.key)">
            <text>{{ t('mini.publish.failedRetry') }}</text>
          </view>
          <view v-else class="v2-publish__media-state" @tap="retryMediaItem(item.key)">
            <text>{{ t(imageStateLabels[item.status]) }}</text>
          </view>
          <view class="v2-publish__media-remove feige-press" @tap="removeMediaItem(item.key)"><text>×</text></view>
        </view>
      </view>

      <input v-if="form.kind !== 'POST'" v-model="form.title"
        placeholder-class="feige-ph"
        cursor-spacing="20"
        :maxlength="120"
        class="v2-publish__input"
        :placeholder="t('mini.publish.titlePlaceholder')"
      />
      <view v-if="h5Runtime" class="v2-publish__editor">
        <textarea v-model="form.body" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-publish__textarea"
          :placeholder="t('mini.publish.bodyPlaceholder')"
          :maxlength="-1"
          :focus="false"
          @input="onBodyInput"
        />
        <!-- H5 兜底占位：Taro 的 H5 textarea 在未聚焦时不实例化内层 <textarea>，
             原生 placeholder 因此完全不渲染（实测 taro-textarea-core 只有 class/modelvalue，
             屏幕上是一整块空白，"点加号发帖看到的白块"就是这个）。这里用文本兜底，
             命中正文后立刻消失；pointer-events:none 让点击穿透到输入框。 -->
        <text
          v-if="form.body.length === 0"
          class="v2-publish__editor-hint"
        >{{ t('mini.publish.bodyPlaceholder') }}</text>
      </view>
      <textarea v-else v-model="form.body"
        placeholder-class="feige-ph"
        cursor-spacing="20"
        class="v2-publish__textarea"
        :placeholder="t('mini.publish.bodyPlaceholder')"
        :maxlength="-1"
        :focus="false"
        @input="onBodyInput"
      />
      <!-- 可见字数计数（threads composer 口径补充）：textarea 下方右侧小字，近上限变红 -->
      <view
        class="v2-publish__count"
        :class="{
          'v2-publish__count--warn': ringToneClass === 'v2-publish__ring--warn',
          'v2-publish__count--danger': ringToneClass === 'v2-publish__ring--danger',
        }"
      >{{ t('mini.tpl.entered-count', { p1: bodyLength, p2: BODY_MAX_LENGTH }) }}</view>

      <view v-if="topicSuggest.length > 0" class="v2-publish__topic-suggest">
        <view
          v-for="topic in topicSuggest"
          :key="topic.id"
          class="v2-publish__topic-suggest-row feige-press"
          @tap="pickTopicSuggestion(topic)"
        >
          <view class="feige-i feige-i-trend-green v2-publish__topic-suggest-icon" />
          <text class="v2-publish__topic-suggest-name"># {{ topic.name }}</text>
          <text class="v2-publish__topic-suggest-count">{{ topic.contentCount }} {{ t('mini.tpl.items') }}</text>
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

      <!-- ══════ 业务芯 end ══════ -->

      <!-- ══════ 底部壳（低代码可配区） start ══════ -->
      <!-- Threads 式底部固定创作栏（2026-10-07 实测 composer）：左侧工具常驻，右侧字数环 + 发布胶囊（无正文置灰）。
           emoji 面板停靠在工具行上方（IG composer 键盘同位），不再混入页面滚动流 -->
      <view class="v2-publish__bottombar" :class="{ 'v2-publish__bottombar--h5nav': h5Runtime }">
        <feige-emoji-picker
          v-if="emojiOpen"
          class="v2-publish__emoji-dock"
          @insert="(face) => (form.body += face)"
          @backspace="deleteBodyLastCodePoint"
        />
        <!-- 发布失败错误条（F2 任务 6）：保留编辑器不跳全屏错误页，红条 + 两个并列动作——
             「继续编辑」只收起提示（先把内容改完再发），「重试发布」同一份载荷再发一次
             （幂等键复用，服务端按首次结果重放，不会产生第二条内容）。草稿两种走法都不丢。 -->
        <view v-if="deniedUpload?.remedy" class="v2-publish__error-bar">
          <text class="v2-publish__error-msg">{{ deniedUpload.errorText }}</text>
          <text class="v2-publish__error-action feige-press" @tap="openUploadRemedy">{{ deniedUpload.remedy.label }}</text>
        </view>
        <view v-else-if="errorText" class="v2-publish__error-bar">
          <text class="v2-publish__error-msg">{{ errorText }}</text>
          <text class="v2-publish__error-action feige-press" @tap="resumeEditing">{{ t('mini.publish.continueEditing') }}</text>
          <text v-if="publishRemedy" class="v2-publish__error-action feige-press" @tap="openPublishRemedy">{{ publishRemedy.label }}</text>
          <text v-else class="v2-publish__error-retry feige-press" @tap="retryPublish">{{ t('mini.publish.retryPublish') }}</text>
        </view>
        <view class="v2-publish__bottombar-row">
          <view class="v2-publish__toolbar">
            <!-- 草稿已保存提示：极淡小字，落盘后闪现 2s 即隐 -->
            <text v-if="draftSavedHint" class="v2-publish__draft-saved">{{ t('mini.publish.draftSaved') }}</text>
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
            <!-- 位置标签已撤下：原底栏📍入口与选地点抽屉是纯 UI 骨架——选择从不进提交载荷、
                 抽屉搜索框连 v-model 都没有，用户设了也永不生效。待真实定位/地点接口落地后再恢复。 -->
            <!-- 高级选项入口（F2 任务 1）：底栏只留"内容类"工具（图片/emoji），
                 匿名与定时是修饰项，挤在底栏会让人一进页面就被一堆开关劝退。
                 有任一项被开启时标签高亮，避免"设置过但看不见、以为没生效"。 -->
            <view class="v2-publish__tool feige-press" @tap="advancedOpen = true">
              <view class="feige-i feige-i-gear-gray v2-publish__tool-icon" />
              <text
                class="v2-publish__tool-label"
                :class="{ 'v2-publish__tool-label--on': advancedActive }"
              >{{ t('mini.publish.advanced') }}</text>
            </view>
          </view>
          <!-- 字数进度环（Threads composer 口径）：随剩余字数消耗；近上限变金色/红色并显示余量数字 -->
          <view v-if="bodyLength > 0" class="v2-publish__ring" :class="ringToneClass" :style="{ background: ringBackground }">
            <view class="v2-publish__ring-mask" />
            <text v-if="bodyRemaining <= RING_NUM_THRESHOLD" class="v2-publish__ring-num">{{ bodyRemaining }}</text>
          </view>
          <button
            class="v2-publish__post-btn"
            :disabled="state === 'submitting' || isSubmitting || !form.body.trim()"
            @tap="handlePublish"
          >{{ state === 'submitting' || isSubmitting ? t('mini.common.publishing') : t('mini.tpl.publish') }}</button>
        </view>
      </view>
      <!-- ══════ 底部壳 end ══════ -->

      <!-- ══════ 业务芯（硬编码） start ══════ -->
      <!-- 串文续写提示（串文 v1）：路由参数带入串根时展示 -->
      <view v-if="threadRootId" class="v2-publish__thread-banner">
        <text>{{ t('mini.publish.threadAppendHint') }}</text>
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
          :class="{
            'v2-publish__visibility-chip--on': form.visibility === option.value,
            'v2-publish__visibility-chip--disabled': visibilityDisabled(option),
          }"
          @tap="pickVisibility(option)"
        >
          <text>{{ option.label }}</text>
        </view>
        <text class="v2-publish__visibility-hint">{{ currentVisibilityHint }}</text>
      </view>

      <!-- 投票选项编辑器（投票机制 2026-10-06）：仅 POLL 类型出现；2~4 项，发布后不可变 -->
      <view v-if="form.kind === 'POLL'" class="v2-publish__poll">
        <view v-for="(option, index) in pollOptionInputs" :key="index" class="v2-publish__poll-row">
          <input v-model="pollOptionInputs[index]" placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-publish__poll-input"
            :placeholder="t('mini.tpl.option-placeholder', { index: index + 1 })"
            maxlength="64"
          />
          <text
            v-if="pollOptionInputs.length > MIN_POLL_OPTIONS"
            class="v2-publish__poll-remove feige-press"
            @tap="removePollOption(index)"
          >{{ t('mini.publish.removeOption') }}</text>
        </view>
        <text
          v-if="pollOptionInputs.length < MAX_POLL_OPTIONS"
          class="v2-publish__poll-add feige-press"
          @tap="addPollOption"
        >{{ t('mini.tpl.add-option-count', { p1: pollOptionInputs.length, p2: MAX_POLL_OPTIONS }) }}</text>
      </view>

      <view v-if="form.kind === 'LOST_AND_FOUND'" class="v2-publish__party">
        <view class="v2-publish__party-row">
          <picker mode="selector" :range="lostLabels" :value="lost.orientation === 'FOUND' ? 1 : 0"
            @change="onLostOrientation">
            <view class="v2-publish__party-field">{{ lostLabels[lost.orientation === 'FOUND' ? 1 : 0] }}</view>
          </picker>
          <input v-model="lost.itemCategory" class="v2-publish__party-input" :maxlength="80"
            placeholder-class="feige-ph" cursor-spacing="20" :placeholder="t('mini.publish.lostCategory')" />
        </view>
        <view class="v2-publish__party-pickers">
          <picker mode="date" :value="lost.date" :end="todayIso" @change="onLostDate">
            <view class="v2-publish__party-field">{{ lost.date || t('mini.tpl.pick-date') }}</view>
          </picker>
          <picker mode="time" :value="lost.time" @change="onLostTime">
            <view class="v2-publish__party-field">{{ lost.time || t('mini.tpl.pick-time') }}</view>
          </picker>
        </view>
      </view>

      <!-- 组局专属字段（组局 v1 发布闭环 2026-10-24）：仅 PARTY 类型出现；
           时间/地点/人数上限随发布固化，发布后不可变（改组局请删帖重发，与契约注释一致）。 -->
      <view v-if="form.kind === 'PARTY'" class="v2-publish__party">
        <view class="v2-publish__party-row">
          <text class="v2-publish__party-label">{{ t('mini.tpl.party-time') }}</text>
          <view class="v2-publish__party-pickers">
            <picker class="v2-publish__party-pick" mode="date" :value="partyDate" :start="todayIso" @change="onPartyDate">
              <view class="v2-publish__party-field">{{ partyDate || t('mini.tpl.pick-date') }}</view>
            </picker>
            <picker class="v2-publish__party-pick" mode="time" :value="partyTime || '12:00'" @change="onPartyTime">
              <view class="v2-publish__party-field">{{ partyTime || t('mini.tpl.pick-time') }}</view>
            </picker>
          </view>
        </view>
        <view class="v2-publish__party-row">
          <text class="v2-publish__party-label">{{ t('mini.tpl.party-location') }}</text>
          <input v-model="partyLocation" placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-publish__party-input"
            :placeholder="t('mini.tpl.party-location-placeholder')"
            :maxlength="PARTY_MAX_LOCATION"
          />
        </view>
        <view class="v2-publish__party-row">
          <text class="v2-publish__party-label">{{ t('mini.tpl.party-capacity') }}</text>
          <input v-model.number="partyCapacity" placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-publish__party-input v2-publish__party-input--num"
            type="number"
            :placeholder="t('mini.tpl.party-capacity-placeholder')"
          />
        </view>
      </view>

      <!-- 高级选项（F2 任务 1）：匿名、定时这类"修饰项"收在这里。
           投票选项不搬进来——它是 POLL 类型的**内容本体**（必填 2~4 项），藏进抽屉只会让
           必填项变成"找不到"；"回复权限"契约尚无字段，宁可不摆，也不能画一个收不下的开关。 -->
      <FeigeBottomSheet :visible="advancedOpen" raised :title="t('mini.publish.advancedTitle')" @close="advancedOpen = false">
        <view class="v2-publish__adv-row feige-press" :class="{ 'v2-publish__adv-row--disabled': !anonymousAllowed }" @tap="toggleAnonymous">
          <view class="v2-publish__adv-main">
            <text class="v2-publish__adv-label">{{ t('mini.publish.anonymousLabel') }}</text>
            <!-- hint 两条（§3.4）：①persona 规则（随机昵称头像、本帖内稳定）②责任边界（治理路径可实名追溯） -->
            <text class="v2-publish__adv-hint">{{ t('mini.anon.publish-hint') }}</text>
            <text class="v2-publish__adv-hint">{{ t('mini.anon.publish-hint-2') }}</text>
            <text v-if="!anonymousAllowed" class="v2-publish__adv-hint">{{ t('mini.anon.party-poll-unavailable') }}</text>
          </view>
          <view class="v2-publish__checkbox" :class="{ 'v2-publish__checkbox--on': form.anonymous }">
            <view v-if="form.anonymous" class="v2-publish__checkbox-check" />
          </view>
        </view>
        <view class="v2-publish__adv-row feige-press" @tap="openScheduleFromAdvanced">
          <view class="v2-publish__adv-main">
            <text class="v2-publish__adv-label">{{ t('mini.publish.scheduleLabel') }}</text>
            <text class="v2-publish__adv-hint">{{ t('mini.publish.scheduleHint') }}</text>
          </view>
          <text class="v2-publish__adv-value" :class="{ 'v2-publish__adv-value--on': scheduledAt !== null }">
            {{ scheduledAt === null ? t('mini.common.notSet') : scheduledAtText }}
          </text>
        </view>
        <view v-if="threadRootId" class="v2-publish__adv-row v2-publish__adv-row--static">
          <view class="v2-publish__adv-main">
            <text class="v2-publish__adv-label">{{ t('mini.publish.threadLabel') }}</text>
            <text class="v2-publish__adv-hint">{{ t('mini.publish.threadHint') }}</text>
          </view>
          <text class="v2-publish__adv-value v2-publish__adv-value--on">{{ t('mini.tpl.continuing-thread') }}</text>
        </view>
      </FeigeBottomSheet>

      <!-- 定时发布抽屉（Threads 式）：到点前内容保持不可见，审核通过后由平台调度扫描自动发布 -->
      <FeigeBottomSheet :visible="scheduleOpen" raised :title="t('mini.publish.scheduleLabel')" @close="scheduleOpen = false">
        <text class="v2-publish__schedule-note">{{ t('mini.publish.scheduleHint') }}</text>
        <view class="v2-publish__schedule-pickers">
          <picker class="v2-publish__schedule-pick" mode="date" :value="scheduleDate" :start="todayIso" @change="onScheduleDate">
            <view class="v2-publish__schedule-field"><text>{{ scheduleDate || t('mini.tpl.pick-date') }}</text></view>
          </picker>
          <picker class="v2-publish__schedule-pick" mode="time" :value="scheduleTime || '12:00'" @change="onScheduleTime">
            <view class="v2-publish__schedule-field"><text>{{ scheduleTime || t('mini.tpl.pick-time') }}</text></view>
          </picker>
        </view>
        <view class="v2-publish__schedule-quick">
          <text class="v2-publish__schedule-chip" @tap="quickSchedule(20, 0)">{{ t('mini.tpl.tonight-20-00') }}</text>
          <text class="v2-publish__schedule-chip" @tap="quickScheduleTomorrow(8, 0)">{{ t('mini.tpl.tomorrow-08-00') }}</text>
          <text v-if="scheduledAt !== null" class="v2-publish__schedule-chip v2-publish__schedule-chip--clear" @tap="clearSchedule">{{ t('mini.tpl.clear') }}</text>
        </view>
        <button class="v2-publish__schedule-save" :disabled="scheduledAt === null" @tap="scheduleOpen = false">
          {{ scheduledAt === null ? t('mini.tpl.pick-a-time-first') : t('mini.tpl.confirm') }}
        </button>
      </FeigeBottomSheet>

      <!-- 离开编辑器的三选一（F2 任务 4）：保留草稿 / 放弃草稿 / 继续编辑。
           三种意图后果相反，不能用"一个按钮 + 一句会丢还是不会丢的文案"含糊带过。 -->
      <FeigeActionSheet
        :key="leaveActionVersion"
        :visible="leaveSheetVisible"
        :actions="leaveActions"
        @select="onLeaveAction"
        @close="leaveSheetVisible = false"
      />

      <text v-if="validationText" class="v2-publish__error">{{ validationText }}</text>
      <!-- ══════ 业务芯 end ══════ -->
    </view>
  </view>
  <PrivacyAuthorizationSheet />
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import PrivacyAuthorizationSheet from '../shared/PrivacyAuthorizationSheet.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { requestSubscribe } from '../../shared/subscribe'

/**
 * V2 平行实现：发帖。
 * 草稿策略：表单每次变更即落 Taro storage（key 固定），发布成功才清除；
 * 发布失败（含组件重建/切后台被杀）重新进入时恢复草稿，正文不丢。
 * "图片"类型：契约 ContentCreateRequest.mediaIds（maxItems 9；论坛内容由服务端 requireForumImages 校验，上传用途为 FORUM_IMAGE）
 * 承接媒体——选图后逐张走 /media 三步直传（uploadMediaFile），成功收集 mediaId，
 * 提交时放进 createContent 请求体；上传失败/仍在上传的图片不允许混进发布结果，
 * 必须重试或移除，避免"以为图发了其实没发"。图片附件里**已上传成功的那批**随草稿落
 * mediaId（服务端事实，跨进程存活），提交失败重进即还原、不必重传（论坛 P2-6）；
 * 只有本地临时路径、还没传完的那批仍从空列表开始（小程序临时路径不保证跨进程存活）。
 */
import { computed, nextTick, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import Taro, { getCurrentPages, useDidShow, useUnload } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { createContent, getMyMediaStatus, getMediaDownloadUrl, listFollows, topicsPager, type TopicSummary } from '../../services/api/content'
import { generateIdempotencyKey, onTokensLifecycle } from '../../services/api/client'
import type { Content } from '../../services/api/content'
import { forumImageState, readForumImageState, imageStateLabels, type ForumImageState, type ForumImageSource, selectedForumImage, forumUploadInput } from '../shared/forum-image-state'
import { forumDraftScope, forumWriteOptions } from '../../stores/forum-draft-owner'
import { uploadMediaFile } from '../../services/api/media'
import type { components } from '@api-schema'
import { errorTextOf, schoolActionRemedy, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromProfile } from '../shared/account-restriction'
import { assertWriteAllowed, alertAccountRestrictionOnEnter } from '../shared/account-restriction'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
// R-15 第二刀：发布草稿统一经 draft store 读写（沿用既有两个 draft key，不新增 key 体系）。
import { useDraftStore, PUBLISH_DRAFT_KEY } from '../../stores/draft'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import FeigeActionSheet, { type SheetAction } from '../shared/FeigeActionSheet.vue'
import FeigeImage from '../shared/FeigeImage.vue'
import { me, myVerification } from '../../services/api/identity'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.tpl.publish')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const nickname = ref('')
const authorInitial = computed(() => (nickname.value || t('mini.tpl.avatar-fallback')).slice(0, 1).toUpperCase())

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
    feigeToast(t('mini.tpl.select-up-to-p1-topics', { p1: (MAX_TOPIC_COUNT) }))
    return
  }
  selectedTopicIds.value = [...current, id]
}

async function loadTopicOptions(): Promise<void> {
  const epoch = mediaEpoch
  try {
    const first = await topicsPager({ limit: 20 }).next()
    if (!currentMediaEpoch(epoch)) return
    topicOptions.value = first?.items ?? []
  } catch {
    // 话题未配置/接口异常：选择行不渲染，发布流程不受影响
  }
}

// ---------- # 内联话题联想（Threads 对齐）：正文出现“#前缀”时出联想，选中改写文本并挂 topicIds ----------
const TOPIC_SUGGEST_LIMIT = 6
/**
 * 联想结果直接走 computed：Vue 自带按依赖缓存；这里依赖虽含 form.body（每键重跑），
 * 但候选集是本地小数组，逐键过滤的成本可忽略，不值得为它引入手动 memo 的正确性风险。
 */
const topicSuggest = computed<TopicSummary[]>(() => {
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
/** 同 topicSuggest：直接走 computed 自带缓存，不做手动 memo。 */
const mentionSuggest = computed<Array<{ userId: string; handle: string }>>(() => {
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
  const epoch = mediaEpoch
  try {
    const page = await listFollows({ relation: 'FOLLOWING', limit: 50 })
    if (!currentMediaEpoch(epoch)) return
    mentionFollows.value = (page.items ?? []).map((item) => ({ userId: item.userId, handle: item.handle }))
  } catch {
    if (currentMediaEpoch(epoch)) mentionFollowsLoaded.value = false // 失败允许下次触发重试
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

// 回复引用条（UI 骨架）：路由参数带 replyTo 时展示，只读不接接口
const replyTo = ref<{ handle: string; excerpt: string } | null>(null)

onMounted(() => {
  // 被拉黑用户进任意页面都弹窗（每会话一次，模块内去重）
  alertAccountRestrictionOnEnter()
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  threadRootId.value = String(params?.threadRootId ?? '')
  if (params?.replyTo) {
    replyTo.value = {
      handle: String(params.replyToHandle ?? t('mini.tpl.classmate')),
      excerpt: String(params.replyToExcerpt ?? ''),
    }
  }
  // 组局发布入口（feed "发布组局"）：路由参数 kind=PARTY 预选组局类型。
  // 草稿恢复在其后——若草稿本身是 PARTY，草稿优先（用户上次写了一半的组局不丢）。
  if (params?.kind === 'PARTY') {
    form.value.kind = 'PARTY'
  }
  restoreDraft()
  // 显式「发帖」入口（底栏加号选“发帖”）带 kind=POST：草稿里的类型不应把这次意图改回组局，
  // 否则用户点“发帖”却看到组局的活动时间/地点字段（2026-11 实测反馈）。草稿正文仍照常恢复。
  if (params?.kind === 'POST') {
    form.value.kind = 'POST'
  }
  // 五态映射：草稿为空 → empty（待填写）；有草稿 → loading（就绪待发布）
  state.value = form.value.body.trim().length > 0 ? 'loading' : 'empty'
  // 挂载恢复草稿触发的首轮防抖落盘不闪提示，稳定后再允许后续真实编辑触发的落盘闪提示
  setTimeout(() => { draftSaveFlashArmed = true }, 900)
  // 上传心跳：每 2s 扫一次卡死的 uploading 项（切后台/断网导致 Promise 不返回的兜底）
  uploadHeartbeatTimer = setInterval(sweepStaleUploads, 2000)
  loadPublishProjections()
})

function loadPublishProjections(): void {
  const epoch = mediaEpoch
  void loadTopicOptions()
  void (async () => {
    try {
      const user = await me()
      if (!currentMediaEpoch(epoch)) return
      nickname.value = user.nickname
      applyRestrictionFromProfile(user)
    } catch {
      if (currentMediaEpoch(epoch)) nickname.value = ''
    }
  })()
  void (async () => {
    try {
      const verification = await myVerification()
      if (!currentMediaEpoch(epoch)) return
      isAuthorVerified.value = verification.status === 'VERIFIED'
    } catch {
      if (currentMediaEpoch(epoch)) isAuthorVerified.value = false
    }
  })()
}

onUnmounted(() => {
  deactivatePublishPage()
  if (uploadHeartbeatTimer) clearInterval(uploadHeartbeatTimer)
  uploadHeartbeatTimer = null
})

type ContentKind = components['schemas']['ContentKind']
type ContentCreateInput = components['schemas']['ContentCreateRequest']

// R-15 第二刀：草稿 key/序列化/损坏清理由 draft store 独占（沿用既有 v2_publish_draft_v2 /
// v2_publish_draft_media_v2；附件只落“已上传成功”的 mediaId 服务端事实，本地临时路径不落盘）。
const draftStore = useDraftStore()
// 用例通过 defineExpose 断言落盘 key；值与 store 内单一来源一致（不新增第二套 key）。
const DRAFT_KEY = PUBLISH_DRAFT_KEY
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
  file?: File
  status: ForumImageState
  request?: number
  mediaId?: string
  /** 草稿还原项的缩略图：`filePath` 只在本次会话内有效，还原后按 mediaId 现取短时效下载地址。 */
  remoteUrl?: string
  errorText?: string
  remedy?: ReturnType<typeof schoolActionRemedy>
  /** 上传心跳：本次 uploading 阶段的起始时间戳，超过 10s 无进展判超时。 */
  startedAt?: number
}

const KIND_OPTIONS: { value: ContentKind; label: string }[] = [
  { value: 'POST', get label() { return t('mini.enums.data.post') } },
  { value: 'QUESTION', label: t('mini.tpl.question') },
  { value: 'LOST_AND_FOUND', get label() { return t('mini.myPosts.kindLostFound') } },
  { value: 'VENT', get label() { return t('mini.myPosts.kindVent') } },
  { value: 'PHOTO', get label() { return t('mini.enums.data.image') } },
  // 投票（2026-10-06 投票机制重建）：2~4 个固化选项，发布后不可变；选项口径同契约 pollOptions
  { value: 'POLL', get label() { return t('mini.enums.data.poll') } },
  // 组局（2026-10-24 组局发布闭环）：时间/地点/人数上限随发布固化，服务端 PartyFacts 同口径兜底
  { value: 'PARTY', get label() { return t('mini.tpl.party') } },
  // 论坛 P1-17 拍板落地：QUESTION/PHOTO 已在 ContentType 扩列（同 POST 的审核/媒体口径）。
]

/** 投票选项契约口径：minItems 2 / maxItems 4 / 单项 ≤64 码点（服务端同口径二次校验）。 */
const MIN_POLL_OPTIONS = 2
const MAX_POLL_OPTIONS = 4
const pollOptionInputs = ref<string[]>(['', ''])

// ---------- 组局表单（组局 v1 发布闭环）：契约 PartyFactsInput ----------
// 与领域 PartyFacts 同口径：partyAt 必须未来；location 1~128 码点；capacity 2~500。
// 前端先拦一道（与 POLL 选项一致的"本地先校、服务端终审"分层），减少无效请求。
const PARTY_MIN_CAPACITY = 2
const PARTY_MAX_CAPACITY = 500
const PARTY_MAX_LOCATION = 128
/** 退格按码点删（P2 修复 2026-11-07）：slice(0,-1) 会把 emoji 切成半个代理对。 */
function deleteBodyLastCodePoint(): void {
  const codePoints = Array.from(form.value.body)
  codePoints.pop()
  form.value.body = codePoints.join('')
}

type LostDraft = { orientation: 'LOST' | 'FOUND'; itemCategory: string; date: string; time: string }
function emptyLostDraft(): LostDraft { return { orientation: 'LOST', itemCategory: '', date: '', time: '' } }
const lost = ref<LostDraft>(emptyLostDraft())
const lostLabels = computed(() => [t('mini.publish.lostItem'), t('mini.publish.foundItem')])
function onLostOrientation(event: { detail: { value: number | string } }) {
  lost.value.orientation = Number(event.detail.value) === 1 ? 'FOUND' : 'LOST'
}
function onLostDate(event: { detail: { value: string } }) { lost.value.date = event.detail.value }
function onLostTime(event: { detail: { value: string } }) { lost.value.time = event.detail.value }
const occurredAt = computed(() => {
  if (!lost.value.date || !lost.value.time) return null
  const at = new Date(lost.value.date + 'T' + lost.value.time + ':00')
  return Number.isFinite(at.getTime()) ? at : null
})

const partyDate = ref('')
const partyTime = ref('')
const partyLocation = ref('')
const partyCapacity = ref<number>(10)
const partyAt = computed<Date | null>(() => {
  if (!partyDate.value || !partyTime.value) return null
  const [y, m, d] = partyDate.value.split('-').map(Number)
  const [hh, mm] = partyTime.value.split(':').map(Number)
  const at = new Date(y, m - 1, d, hh, mm)
  return Number.isNaN(at.getTime()) ? null : at
})

function onPartyDate(e: { detail: { value: string } }): void { partyDate.value = e.detail.value }
function onPartyTime(e: { detail: { value: string } }): void { partyTime.value = e.detail.value }

function addPollOption(): void {
  if (pollOptionInputs.value.length >= MAX_POLL_OPTIONS) return
  pollOptionInputs.value = [...pollOptionInputs.value, '']
}

function removePollOption(index: number): void {
  if (pollOptionInputs.value.length <= MIN_POLL_OPTIONS) return
  pollOptionInputs.value = pollOptionInputs.value.filter((_, at) => at !== index)
}

const state = ref<PagePhase>('loading')
/**
 * 提交锁（2026-10-13 二轮防重加强）：除 state==='submitting' 外再加一层独立布尔锁，
 * 即使 state 被意外重置（异常分支/热更新），也不会重复发出 createContent 请求。
 */
const isSubmitting = ref(false)
const errorText = ref('')
const publishRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)
function openPublishRemedy(): void {
  if (publishRemedy.value) void Taro.navigateTo({ url: publishRemedy.value.url })
}
const validationText = ref('')
/** 作者认证态：仅 VERIFIED 可选用"仅认证用户可见"（与后端 requireVerifiedVisibility 同口径）；拉取失败/未认证按 false 兜底，服务端终审不变。 */
const isAuthorVerified = ref(false)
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
const VISIBILITY_OPTIONS: Array<{ value: ContentVisibility; label: string; hint: string; requiresAuth: boolean }> = [
  { value: 'PUBLIC', label: t('mini.tpl.visible-to-everyone'), hint: t('mini.tpl.public-content-visitors-from-other-campuses-may-'), requiresAuth: false },
  { value: 'SCHOOL_ONLY', label: t('mini.tpl.visible-within-campus-only'), hint: t('mini.tpl.only-people-from-this-campus-can-see-this-post'), requiresAuth: false },
  { value: 'VERIFIED_ONLY', label: t('mini.tpl.visible-to-verified-users-only'), hint: t('mini.tpl.visible-only-to-verified-students-after-posting-'), requiresAuth: true },
]
/** 某可见范围档当前是否不可选：需认证而作者未认证时禁用（服务端仍终审）。 */
function visibilityDisabled(option: { requiresAuth: boolean }): boolean {
  return option.requiresAuth && !isAuthorVerified.value
}

function pickVisibility(option: { value: ContentVisibility; requiresAuth: boolean }): void {
  if (visibilityDisabled(option)) {
    feigeToast(t('mini.tpl.verified-visibility-requires-verification'))
    return
  }
  form.value.visibility = option.value
}
const mediaItems = ref<PublishMediaItem[]>([])
const deniedUpload = computed(() => mediaItems.value.find(item => item.status === 'failed' && item.remedy))
function openUploadRemedy(): void {
  if (deniedUpload.value?.remedy) void Taro.navigateTo({ url: deniedUpload.value.remedy.url })
}
let mediaKeySeq = 0
let mediaEpoch = 0
let { owner: draftOwner, session: draftSession } = forumDraftScope()
let activePage = true
function currentMediaEpoch(epoch: number): boolean {
  return activePage && epoch === mediaEpoch && draftSession === forumDraftScope().session
}

const currentVisibilityHint = computed(() =>
  VISIBILITY_OPTIONS.find((option) => option.value === form.value.visibility)?.hint ?? '')

// @ 联想触发（本地已关注版）：正文出现“@前缀”时按需拉取已关注列表
watch(() => form.value.body, (body) => {
  if (mentionQueryOf(body) !== null) void ensureMentionFollows()
})

function canAttachMediaForKind(kind: ContentKind): boolean {
  return kind === 'POST' || kind === 'QUESTION' || kind === 'VENT' || kind === 'LOST_AND_FOUND' || kind === 'PHOTO'
}
const canAttachMedia = computed(() => canAttachMediaForKind(form.value.kind))

// P1-2 匿名互斥：组局（线下见面，组织者匿名=信任缺口）与投票（公示口径）不支持匿名发布。
// 后端 ContentCommands.Publish 构造期同样 400；开关行在模板里按此呈禁用态。
const anonymousAllowed = computed(() => form.value.kind !== 'PARTY' && form.value.kind !== 'POLL')

// kind 变更为组局/投票时（无论来自类型切换、深链 ?kind=PARTY 还是草稿恢复）一律自动关闭
// 匿名，使 UI 态、草稿态与载荷态同源收敛——toggle 与恢复路径不必各自补闸。
watch(() => form.value.kind, (kind) => {
  if ((kind === 'PARTY' || kind === 'POLL') && form.value.anonymous) form.value.anonymous = false
})

function toggleAnonymous(): void {
  if (!anonymousAllowed.value) {
    feigeToast(t('mini.anon.party-poll-unavailable'))
    return
  }
  form.value.anonymous = !form.value.anonymous
}
const mediaUploading = computed(() => mediaItems.value.some((item) => item.status === 'uploading'))

// ---------- 多图整体进度（2026-10-13 二轮）：单图转圈之外再给一条细进度条 "上传中 x/y" ----------
const uploadProgress = computed<{ done: number; total: number } | null>(() => {
  if (!mediaUploading.value || mediaItems.value.length === 0) return null
  const total = mediaItems.value.length
  const done = mediaItems.value.filter((item) => item.status === 'done').length
  return { done, total }
})
const uploadProgressPercent = computed(() => {
  const p = uploadProgress.value
  if (!p || p.total === 0) return '0%'
  return `${Math.min(100, Math.round((p.done / p.total) * 100))}%`
})

// ---------- 上传心跳（UI 层断点续传）：上传开始记时间戳，定时扫；
// 切后台/断网导致 Promise 永远不 resolve 时，回前台后 uploading 超 10s 自动判 failed，可重试 ----------
const UPLOAD_TIMEOUT_MS = 10_000
let uploadHeartbeatTimer: ReturnType<typeof setInterval> | null = null

function sweepStaleUploads(): void {
  const now = Date.now()
  for (const item of mediaItems.value) {
    if (item.status !== 'uploading') continue
    if (item.startedAt && now - item.startedAt > UPLOAD_TIMEOUT_MS) {
      updateItem(item.key, { status: 'failed', errorText: t('mini.tpl.upload-timed-out-tap-to-retry') })
    }
  }
}

// ---------- 字数进度环（Threads composer 口径，2026-10-07 实测）----------
// 计数单位统一为**码点**（2026-12-15 修复）：契约 ContentCreateRequest.body maxLength=20000
// 与领域校验都按码点算，页面产品上限 5000 码点（比契约更严，UI 先拦）。
// 之前用 JS .length（UTF-16 码元）计数并让 textarea 自带 maxlength=5000，一个 emoji 记 2，
// 用户实际只能输入 2500 个表情，与同文件按码点删除的 deleteBodyLastCodePoint 口径不一致。
// 环消耗 = 已用/上限，用量 >80% 转金色、>95% 转红色（Threads 近上限口径），余量 ≤500 时环内显示数字。
const BODY_MAX_LENGTH = 5000
const RING_WARN_RATIO = 0.8
const RING_DANGER_RATIO = 0.95
const RING_NUM_THRESHOLD = 500
const codePointLength = (text: string): number => Array.from(text).length
const truncateToCodePoints = (text: string, max: number): string => {
  const points = Array.from(text)
  return points.length > max ? points.slice(0, max).join('') : text
}
const bodyLength = computed(() => codePointLength(form.value.body))
// textarea 的 maxlength 按 UTF-16 码元截断，必须放开后自己按码点收口（否则 emoji 又被砍半）
function onBodyInput(event: unknown): void {
  const detail = (event as { detail?: { value?: unknown } } | null)?.detail
  const next = typeof detail?.value === 'string' ? detail.value : form.value.body
  form.value.body = truncateToCodePoints(next, BODY_MAX_LENGTH)
}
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

// ---------- 草稿防抖落盘（2026-10-13 性能修复）----------
// 此前 watch(form, deep) 每次按键都同步 setStorageSync，weapp 主线程 storage 是同步 IO，
// 直接卡输入。改为 500ms 防抖：连续输入只在停顿 500ms 后落最后一次状态；附件 watch 同口径。
const DRAFT_SAVE_DELAY = 500
let formDraftTimer: ReturnType<typeof setTimeout> | null = null
let mediaDraftTimer: ReturnType<typeof setTimeout> | null = null
// “草稿已保存”淡提示：落盘成功闪现 2s 即隐；挂载恢复草稿后的首次落盘不闪（避免一进页面就闪）
const draftSavedHint = ref(false)
let draftSavedTimer: ReturnType<typeof setTimeout> | null = null
let draftSaveFlashArmed = false

function flashDraftSaved(): void {
  if (!draftSaveFlashArmed) return
  draftSavedHint.value = true
  if (draftSavedTimer) clearTimeout(draftSavedTimer)
  draftSavedTimer = setTimeout(() => {
    draftSavedHint.value = false
  }, 2000)
}

/** 取消尚未触发的防抖落盘：发布成功/清空表单时调用，避免旧定时器在 removeStorage 后又把旧草稿写回。 */
function clearPendingDraftTimers(): void {
  if (formDraftTimer) { clearTimeout(formDraftTimer); formDraftTimer = null }
  if (mediaDraftTimer) { clearTimeout(mediaDraftTimer); mediaDraftTimer = null }
}

/**
 * 草稿信封（F2 任务 3）：草稿要还原的是"整份发布意图"，而不只是正文。
 * 只存 form 的话，用户重进页面会发现话题没了、投票选项空了、定时被清了——
 * 草稿看着恢复了，其实一半编辑意图凭空消失。
 *
 * 兼容：上线前落盘的旧草稿是扁平结构（只有 kind/title/body/anonymous），
 * 恢复时按有无 form 字段分流；旧草稿就按"只有正文"处理，不臆造其它字段。
 */
interface PublishDraftEnvelope {
  form: { kind: ContentKind; title: string; body: string; anonymous: boolean;
    visibility: ContentVisibility }
  topicIds: string[]
  pollOptions: string[]
  /** ISO 串：Date 过 JSON 会退化成字符串，恢复时必须显式 new Date() 还原 */
  scheduledAt: string | null
  threadRootId: string | null
  /** 组局四件套快照（P0-1 修复，2026-11-06）：此前不存不还原，组局草稿恢复后时间/地点/人数全丢 */
  lostAndFound?: LostDraft
  party?: { partyDate: string; partyTime: string; partyLocation: string; partyCapacity: number } | null
}

/** 正文草稿落盘。防抖回调与「返回并保留草稿」的立即落盘**共用这一段**——
 *  两处各写一份，迟早会漂成"防抖存 A 字段、立即存 B 字段"的静默不一致。 */
function writeFormDraft(): void {
  const envelope: PublishDraftEnvelope = {
    form: { ...form.value },
    topicIds: [...selectedTopicIds.value],
    pollOptions: [...pollOptionInputs.value],
    // 定时只存"尚未到点"的时刻：一个已经过去的定时恢复出来只会换来一句
    // "定时时刻已过去"的报错，不如落盘时就如实不存。
    scheduledAt: scheduledAt.value !== null && scheduledAt.value.getTime() > Date.now()
      ? scheduledAt.value.toISOString()
      : null,
    threadRootId: threadRootId.value,
    // 每个字段独立保存，尚未选完时间也能保留地点与人数。过期时刻在恢复时清理。
    ...(form.value.kind === 'LOST_AND_FOUND' ? { lostAndFound: { ...lost.value } } : {}),
    party: form.value.kind === 'PARTY'
      ? { partyDate: partyDate.value, partyTime: partyTime.value,
          partyLocation: partyLocation.value, partyCapacity: partyCapacity.value }
      : null,
  }
  if (draftStore.writeFormDraft(envelope, draftOwner)) flashDraftSaved()
}

/** 审核中的引用也落盘；临时路径仅在当前会话用于预览或重传。 */
function writeMediaDraft(): void {
  const uploaded = mediaItems.value
    .filter((item) => item.mediaId)
    .map((item) => ({ key: item.key, mediaId: item.mediaId as string }))
  if (draftStore.writeMediaDraft(uploaded, draftOwner)) flashDraftSaved()
}

/**
 * 立即冲刷防抖落盘（F2 任务 4「返回并保留草稿」用）。
 * 草稿是**防抖**写入的：不冲就离开，用户在延迟窗口内的最后一次编辑会随页面一起消失——
 * 那样"保留草稿"就是句空话。冲刷后必须再清一次定时器，否则旧定时器稍后把旧值写回来。
 */
function flushDraftNow(): void {
  clearPendingDraftTimers()
  writeFormDraft()
  writeMediaDraft()
}

// 离开编辑器兜底冲刷：草稿是 500ms 防抖写的，用户在停顿窗口内直接离开（weapp 手势返回、
// H5 路由切走、关页签/刷新）时，onLeaveAction 的「保留草稿」抽屉根本不会弹，最后一次编辑会丢。
// useUnload 覆盖页面卸载（weapp navigateBack、H5 路由切走）；H5 额外挂 beforeunload 兜住关页签/刷新。
// 发布成功后 state==='success' 且草稿已删——绝不补写，否则刚发出去的内容会被又存成草稿。
function flushDraftIfEditing(): void {
  if (activePage && state.value !== 'success' && hasComposeContent()) flushDraftNow()
}
useUnload(() => {
  deactivatePublishPage()
  if (process.env.TARO_ENV === 'h5' && typeof window !== 'undefined') {
    window.removeEventListener('beforeunload', flushDraftIfEditing)
  }
})
if (process.env.TARO_ENV === 'h5' && typeof window !== 'undefined') {
  window.addEventListener('beforeunload', flushDraftIfEditing)
}

/** 防抖保存取得真实 mediaId 的附件。 */
watch(mediaItems, () => {
  if (state.value === 'success') return
  if (mediaDraftTimer) clearTimeout(mediaDraftTimer)
  mediaDraftTimer = setTimeout(writeMediaDraft, DRAFT_SAVE_DELAY)
}, { deep: true })

/** 恢复时先显示核对中，最新本人状态决定能否提交。 */
function restoreDraftMedia(): PublishMediaItem[] {
  return draftStore.readMediaDraft(MAX_MEDIA_COUNT).map((entry) => ({
    key: entry.key,
    filePath: '',
    status: 'checking' as const,
    mediaId: entry.mediaId,
  }))
}

async function refreshImage(key: string): Promise<void> {
  const item = mediaItems.value.find(entry => entry.key === key)
  if (!item?.mediaId) return
  const id = item.mediaId
  const epoch = mediaEpoch
  const request = ++mediaKeySeq
  updateItem(key, { status: 'checking', request })
  const current = () => currentMediaEpoch(epoch) && mediaItems.value.some(entry => entry.key === key && entry.request === request)
  const status = await readForumImageState(id)
  if (!current()) return
  updateItem(key, { status, remoteUrl: status === 'done' ? item.remoteUrl : undefined })
  if (status !== 'done' || item.filePath || item.remoteUrl) return
  try {
    const download = await getMediaDownloadUrl(id)
    if (current()) updateItem(key, { remoteUrl: download.url })
  } catch { /* Signed preview is optional; owner status determines attachment eligibility. */ }
}

async function recoverLegacyImages(): Promise<void> {
  const epoch = mediaEpoch
  if (!draftOwner) return
  const candidates = draftStore.readLegacyMedia(MAX_MEDIA_COUNT)
  if (!candidates.length) return
  const verified = await Promise.all(candidates.map(async ({ mediaId }) => {
    try {
      const receipt = await getMyMediaStatus(mediaId)
      if (receipt.id === mediaId) return { key: `legacy-${++mediaKeySeq}`, filePath: '', mediaId, status: forumImageState(receipt) }
    } catch { /* Unproven legacy references stay in their original storage. */ }
    return null
  }))
  if (!currentMediaEpoch(epoch) || mediaItems.value.length) return
  const owned = verified.filter(item => item !== null)
  if (!owned.length) return
  mediaItems.value = owned
  if (draftStore.writeMediaDraft(owned.map(({ key, mediaId }) => ({ key, mediaId })), draftOwner)) {
    draftStore.removeLegacyMedia(owned.map(item => item.mediaId))
  }
  draftRestored.value = true
}

function refreshImages(): void {
  for (const item of mediaItems.value) {
    if (item.mediaId) void refreshImage(item.key)
  }
}

function applySelectKind(kind: ContentKind): void {
  form.value.kind = kind
  // 校验结论是针对"上一种类型"的（如"投票需要 2~4 个选项"）：换类型后必须作废，
  // 否则组局编辑器底部会挂着一条关于投票的报错，用户照着改也改不掉。
  validationText.value = ''
  // 串文续写仅对 POST 成立（服务端闸：只有 POST 可入串）：切走即退出续写模式，
  // 否则载荷里的 threadRootId 会换来一句迷惑的 400
  if (kind !== 'POST') threadRootId.value = ''
}

function selectKind(kind: ContentKind): void {
  if (form.value.kind === kind) return
  // 媒体仅随支持媒体的类型提交：切到不支持媒体的类型（如投票）且已有图时，先确认再清图，
  // 不再静默清空用户已上传的附件（2026-10-13 逻辑修复）。
  if (!canAttachMediaForKind(kind) && mediaItems.value.length > 0) {
    const epoch = mediaEpoch
    void Taro.showModal({
      get title() { return t('mini.enums.data.switch-type') },
      get content() { return t('mini.enums.data.selected-images-will-be-removed-after-switching-') },
      get confirmText() { return t('mini.enums.data.switch') },
      confirmColor: '#ed4956',
      cancelText: t('mini.common.cancel'),
    }).then((res) => {
      if (!res.confirm || !currentMediaEpoch(epoch)) return
      mediaItems.value = []
      applySelectKind(kind)
    }).catch(() => undefined)
    return
  }
  applySelectKind(kind)
}

/** 恢复表单主体。旧草稿无 visibility 字段（上线前的落盘），这里补服务端同口径缺省。 */
function applyDraftForm(draft: Partial<PublishDraftEnvelope['form']>): void {
  form.value = {
    kind: draft.kind ?? 'POST',
    title: draft.title ?? '',
    body: draft.body ?? '',
    anonymous: draft.anonymous ?? false,
    visibility: draft.visibility ?? 'SCHOOL_ONLY',
  }
  draftRestored.value = form.value.body.trim().length > 0
}

/** 恢复草稿信封（新格式）：表单主体 + 话题 + 投票 + 定时 + 串文根。 */
function applyDraftEnvelope(envelope: Record<string, unknown>): void {
  const savedLost = envelope.lostAndFound as Partial<LostDraft> | undefined
  lost.value = { orientation: savedLost?.orientation === 'FOUND' ? 'FOUND' : 'LOST',
    itemCategory: String(savedLost?.itemCategory ?? ''), date: String(savedLost?.date ?? ''), time: String(savedLost?.time ?? '') }
  const rawForm = envelope.form
  if (rawForm === null || typeof rawForm !== 'object') return
  applyDraftForm(rawForm as Partial<PublishDraftEnvelope['form']>)

  // 话题：草稿是本地可改的，不能信——只收非空字符串并按契约上限截断
  const rawTopics = envelope.topicIds
  if (Array.isArray(rawTopics)) {
    selectedTopicIds.value = rawTopics
      .filter((id): id is string => typeof id === 'string' && id.length > 0)
      .slice(0, MAX_TOPIC_COUNT)
  }

  // 投票选项：沿用 2~4 项的契约口径，不足则退回两个空输入，不把残缺选项塞给编辑器
  const rawPoll = envelope.pollOptions
  if (Array.isArray(rawPoll)) {
    const options = rawPoll.filter((option): option is string => typeof option === 'string')
    pollOptionInputs.value = options.length >= MIN_POLL_OPTIONS
      ? options.slice(0, MAX_POLL_OPTIONS)
      : ['', '']
  }

  // 定时：草稿可能放了很久。过期的定时恢复出来只会换来一句"定时时刻已过去"的报错，
  // 不如恢复时就如实丢弃（落盘侧同样只存未到点的时刻，两处口径一致）。
  const rawAt = envelope.scheduledAt
  if (typeof rawAt === 'string') {
    const at = new Date(rawAt)
    if (!Number.isNaN(at.getTime()) && at.getTime() > Date.now()) scheduledAt.value = at
  }

  const rawRoot = envelope.threadRootId
  if (typeof rawRoot === 'string' && rawRoot.length > 0) threadRootId.value = rawRoot

  // 独立还原组局字段，过期时只清日期时间，保留已填写的地点与人数。
  const rawParty = envelope.party as Partial<NonNullable<PublishDraftEnvelope['party']>> | null | undefined
  if (form.value.kind === 'PARTY' && rawParty && typeof rawParty === 'object') {
    if (typeof rawParty.partyDate === 'string') partyDate.value = rawParty.partyDate
    if (typeof rawParty.partyTime === 'string') partyTime.value = rawParty.partyTime
    if (typeof rawParty.partyLocation === 'string') partyLocation.value = rawParty.partyLocation
    if (typeof rawParty.partyCapacity === 'number' && Number.isInteger(rawParty.partyCapacity)) {
      partyCapacity.value = rawParty.partyCapacity
    }
    if (partyAt.value !== null && partyAt.value.getTime() <= Date.now()) {
      partyDate.value = ''
      partyTime.value = ''
    }
  }
}

function restoreDraft(): void {
  // 读取 + JSON 损坏清理统一在 draft store；旧扁平草稿的字段解释仍在页面（只有正文四件套）。
  const draft = draftStore.readFormDraft()
  if (draft !== null) {
    if ('form' in draft) {
      applyDraftEnvelope(draft)
    } else if ('kind' in draft && 'title' in draft && 'body' in draft && 'anonymous' in draft) {
      // 旧草稿（扁平结构，上线前落盘）：只有正文四件套，其余一概不臆造
      applyDraftForm(draft as unknown as PublishDraftEnvelope['form'])
    }
  }
  // 有服务端引用的草稿图片恢复为核对中；
  // 只有本地 path、还没传完的那批无法跨进程还原，仍从空列表开始（论坛 P2-6）。
  mediaItems.value = restoreDraftMedia()
  refreshImages()
  if (!mediaItems.value.length) void recoverLegacyImages()
  // 附件也算草稿内容：正文为空但图还在时同样要提示，否则用户以为什么都没恢复
  draftRestored.value = draftRestored.value || hasComposeContent()
}

// ---------- 图片上传（FORUM_IMAGE → mediaIds） ----------

function choosePublishImages(): void {
  const epoch = mediaEpoch
  if (mediaUploading.value) return
  const remaining = MAX_MEDIA_COUNT - mediaItems.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      if (!currentMediaEpoch(epoch)) return
      void uploadImages(result.tempFiles.map(selectedForumImage))
    },
    fail: () => {
      // 用户取消选图：不是失败，不打断表单
    },
  })
}

/** 图片并发上传上限（2026-10-13 性能修复）：此前 for...of 串行 await，9 张图排队等满；
 *  改为固定 2 路 worker 的小并发池——既不让 9 张同时打满上行带宽/接口，又比串行快近一倍。 */
const MAX_CONCURRENT_UPLOADS = 2

async function uploadImages(files: ForumImageSource[]): Promise<void> {
  const remaining = MAX_MEDIA_COUNT - mediaItems.value.length
  const epoch = mediaEpoch
  const chosen = files.slice(0, Math.max(0, remaining))
  if (chosen.length === 0) return
  const entries = chosen.map((source) => {
    const key = `m-${Date.now()}-${mediaKeySeq += 1}`
    mediaItems.value = [...mediaItems.value, { key, ...source, status: 'uploading' }]
    return { key, source }
  })
  let cursor = 0
  const workers = Array.from(
    { length: Math.min(MAX_CONCURRENT_UPLOADS, entries.length) },
    async () => {
      while (currentMediaEpoch(epoch) && cursor < entries.length) {
        const entry = entries[cursor]
        cursor += 1
        await uploadOne(entry.key, entry.source)
      }
    },
  )
  await Promise.all(workers)
}

async function uploadOne(key: string, source: ForumImageSource): Promise<void> {
  const epoch = mediaEpoch
  const request = ++mediaKeySeq
  if (!mediaItems.value.some(item => item.key === key)) return
  const current = () => currentMediaEpoch(epoch) && mediaItems.value.some(item => item.key === key && item.request === request)
  updateItem(key, { request, status: 'uploading', startedAt: Date.now(), errorText: undefined, remedy: null })
  try {
    const media = await uploadMediaFile(forumUploadInput(source), forumWriteOptions(current))
    if (!current()) return
    updateItem(key, { status: forumImageState(media), startedAt: undefined, mediaId: media.id, errorText: undefined })
  } catch (cause) {
    if (!current()) return
    updateItem(key, { status: 'failed', errorText: errorTextOf(cause, t('mini.common.imageUploadFailed')), remedy: schoolActionRemedy(cause) })
  }
}

function updateItem(key: string, patch: Partial<PublishMediaItem>): void {
  mediaItems.value = mediaItems.value.map((item) => (item.key === key ? { ...item, ...patch } : item))
}

function retryMediaItem(key: string): void {
  const item = mediaItems.value.find((entry) => entry.key === key)
  if (!item || item.status === 'uploading') return
  if (item.mediaId) { void refreshImage(key); return }
  if (item.status === 'failed') void uploadOne(item.key, item)
}

function syncDraftOwner(): boolean {
  const next = forumDraftScope()
  if (next.session === draftSession || !activePage) return false
  if (hasComposeContent() && state.value !== 'success') flushDraftNow()
  resetForAnother(false)
  leaveSheetVisible.value = false
  leaveActionVersion.value += 1
  advancedOpen.value = false
  scheduleOpen.value = false
  emojiOpen.value = false
  mentionFollows.value = []
  mentionFollowsLoaded.value = false
  nickname.value = ''
  isAuthorVerified.value = false
  topicOptions.value = []
  applyRestrictionFromProfile(null)
  validationText.value = ''
  draftOwner = next.owner
  draftSession = next.session
  restoreDraft()
  loadPublishProjections()
  return true
}
const stopOwnerWatch = onTokensLifecycle(syncDraftOwner)
useDidShow(() => {
  if (!syncDraftOwner()) refreshImages()
})
function deactivatePublishPage(): void {
  if (!activePage) return
  flushDraftIfEditing()
  activePage = false
  mediaEpoch += 1
  stopOwnerWatch()
  clearPendingDraftTimers()
}

function removeMediaItem(key: string): void {
  mediaItems.value = mediaItems.value.filter((item) => item.key !== key)
}

// ---------- 发布 ----------

const mediaProblem = computed(() => {
  if (mediaUploading.value) return t('mini.tpl.uploading-images-wait-before-posting')
  if (mediaItems.value.some(item => item.status === 'failed')) return t('mini.tpl.some-images-failed-to-upload-retry-or-remove-the-2')
  const unresolved = mediaItems.value.find(item => item.status !== 'done')
  return unresolved ? t(imageStateLabels[unresolved.status]) : ''
})
watch(mediaProblem, (current, previous) => {
  if (previous && validationText.value === previous) validationText.value = current
})

function validate(): string {
  if (!form.value.body.trim()) return t('mini.tpl.the-body-cannot-be-empty')
  // VERIFIED_ONLY 仅已认证作者可选（后端 requireVerifiedVisibility 同口径）；未认证前置拦住，避免必败提交。
  if (form.value.visibility === 'VERIFIED_ONLY' && !isAuthorVerified.value) {
    return t('mini.tpl.verified-visibility-requires-verification')
  }
  if (canAttachMedia.value && mediaProblem.value) return mediaProblem.value
  // 投票选项本地先按契约口径校验（2~4 项非空互异），与 handlePublish 构造载荷同口径（论坛审查
  // 2026-10-12 P2-5）：这段校验原先放在 state='submitting' 之后、失败即置 state='error'，而 error
  // 分支只渲染 errorText（此处为空串）→ 用户落进无原因、无返回编辑入口的空白错误页。改到校验链里，
  // 与"正文不能为空"同路径：validationText 就地显示，编辑器保持可见。
  if (form.value.kind === 'POLL') {
    const options = pollOptionInputs.value.map((option) => option.trim()).filter(Boolean)
    if (options.length < MIN_POLL_OPTIONS || options.length > MAX_POLL_OPTIONS) {
      return t('mini.tpl.poll-requires-p1-p2-options', { p1: (MIN_POLL_OPTIONS), p2: (MAX_POLL_OPTIONS) })
    }
    if (new Set(options).size !== options.length) return t('mini.tpl.poll-options-must-be-unique')
  }
  // 组局本地校验（2026-10-24 组局发布闭环）：与契约 PartyFactsInput 同口径——
  // 时间必须未来（服务端时钟终审）、地点非空、capacity 在 2~500。
  if (form.value.kind === 'LOST_AND_FOUND' && (!lost.value.itemCategory.trim() || !occurredAt.value || occurredAt.value.getTime() > Date.now())) return t('mini.publish.lostFieldsRequired')
  if (form.value.kind === 'PARTY') {
    if (!partyAt.value) return t('mini.tpl.party-time-required')
    if (partyAt.value.getTime() <= Date.now()) return t('mini.tpl.party-time-must-be-future')
    const location = partyLocation.value.trim()
    if (!location) return t('mini.tpl.party-location-required')
    if ([...location].length > PARTY_MAX_LOCATION) {
      return t('mini.tpl.party-location-too-long', { p1: PARTY_MAX_LOCATION })
    }
    const capacity = Number(partyCapacity.value)
    if (!Number.isInteger(capacity) || capacity < PARTY_MIN_CAPACITY || capacity > PARTY_MAX_CAPACITY) {
      // P1（2026-11-06）：人数上限必须是整数——此前只查 Finite，10.5 可通过校验落到服务端 400
      return t('mini.tpl.party-capacity-range', { p1: PARTY_MIN_CAPACITY, p2: PARTY_MAX_CAPACITY })
    }
  }
  return ''
}

// ---------- 定时发布（过审持有模型：契约 scheduledAt，到点由平台调度自动发布） ----------
const scheduleOpen = ref(false)
const scheduledAt = ref<Date | null>(null)
const scheduleDate = ref('')
const scheduleTime = ref('')
const emojiOpen = ref(false)

watch([form, lost, selectedTopicIds, pollOptionInputs, scheduledAt, threadRootId,
  partyDate, partyTime, partyLocation, partyCapacity], () => {
  if (state.value === 'success') return
  if (formDraftTimer) clearTimeout(formDraftTimer)
  formDraftTimer = setTimeout(writeFormDraft, DRAFT_SAVE_DELAY)
}, { deep: true })

const todayIso = computed(() => {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
})

const scheduledAtText = computed(() => (scheduledAt.value
  ? `${scheduledAt.value.getMonth() + 1}/${scheduledAt.value.getDate()} ${String(scheduledAt.value.getHours()).padStart(2, '0')}:${String(scheduledAt.value.getMinutes()).padStart(2, '0')}`
  : ''))

// ---------- 高级选项（F2 任务 1） ----------
const advancedOpen = ref(false)
/** 任一项被开启时底栏"高级"标签高亮：设置过却看不见，用户会以为没生效。 */
const advancedActive = computed(() => form.value.anonymous || scheduledAt.value !== null)

/** 从高级选项跳去定时：先关本抽屉再开，两个抽屉不叠着开（叠开会盖住彼此的关闭动画）。 */
function openScheduleFromAdvanced(): void {
  advancedOpen.value = false
  scheduleOpen.value = true
}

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
  const epoch = mediaEpoch
  const problem = validate()
  if (problem) {
    validationText.value = problem
    return
  }
  // 定时发布（过审持有模型）：到点前内容保持不可见，审核通过后由平台调度扫描自动发布。
  // 客户端只做本地时钟的粗校验（服务端以服务端时钟为准裁决未来/最远 30 天）。
  if (scheduledAt.value && scheduledAt.value.getTime() <= Date.now()) {
    validationText.value = t('mini.tpl.scheduled-time-has-passed-choose-again')
    return
  }
  if (state.value === 'submitting' || isSubmitting.value) return
  // 禁言/拉黑写守卫：被禁言弹剩余时间、被拉黑弹限制使用，均直接拦截不发请求
  if (!(await assertWriteAllowed()) || !currentMediaEpoch(epoch)) return
  validationText.value = ''
  errorText.value = ''
  state.value = 'submitting'
  isSubmitting.value = true
  try {
    const payload: ContentCreateInput = {
      kind: form.value.kind,
      body: form.value.body,
      anonymous: anonymousAllowed.value ? form.value.anonymous : false,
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
    // 组局事实（PARTY 专属）：validate() 已校验时间未来/地点非空/capacity 范围；
    // 只在 PARTY 时携带，非 PARTY 带 party 会被服务端 400。
    if (form.value.kind === 'LOST_AND_FOUND' && occurredAt.value) {
      payload.lostAndFound = { orientation: lost.value.orientation, itemCategory: lost.value.itemCategory.trim(), occurredAt: occurredAt.value.toISOString() }
    }
    if (form.value.kind === 'PARTY' && partyAt.value) {
      payload.party = {
        partyAt: partyAt.value.toISOString(),
        location: partyLocation.value.trim(),
        capacity: Number(partyCapacity.value),
      }
    }

    // 幂等键跨重试复用（论坛 P1-21）：弱网下请求超时但服务端已落库时，"重试发布"若换新键
    // 会被当成新命令，产生重复帖子。口径：同一份载荷重试必须带同一个键（服务端按首次结果
    // 幂等重放）；用户改动了载荷再提交 = 新命令，换新键。
    const snapshot = JSON.stringify(payload)
    if (!pendingIdempotencyKey || snapshot !== pendingPayloadSnapshot) {
      pendingIdempotencyKey = generateIdempotencyKey()
      pendingPayloadSnapshot = snapshot
    }

    const result = await createContent(payload, { skipRetry: true, idempotencyKey: pendingIdempotencyKey, ...forumWriteOptions(() => currentMediaEpoch(epoch)) })
    if (!currentMediaEpoch(epoch)) return
    published.value = result
    // 状态机必须先落 'success'：catch 分支退回的是 'loading'（回到可编辑态），
    // 缺这一步的话"发布成功"与"发布失败"在 state 上长得一模一样，成功页/完成键永不出场，
    // 而 watch(form) 的"成功后不再落盘"短路也跟着失效（成功后编辑会把草稿又写回来）。
    state.value = 'success'
    void Taro.vibrateShort?.() // 发布成功：轻震动确认；宿主缺震动 API 不得把已落库帖子吞成发布失败（AN-01）
    // 发布成功才算草稿使命完成；失败一律保留
    pendingIdempotencyKey = ''
    pendingPayloadSnapshot = ''
    clearPendingDraftTimers()
    draftStore.clearDraft()
    // 2026-10-13 二轮：Threads"发完即走"——不再停留成功页等点"完成"，直接回 feed + toast。
    // 2026-10-31：待审内容不能报"发布成功"——按服务端返回的真实状态说"已提交审核"，
    // 否则用户以为已公开、在广场找不到又不知道去哪看（作者中心「我的帖子」可见审核中）。
    if (scheduledAt.value) {
      feigeToast(t('mini.tpl.scheduled-for-p1-auto-publishes-after-approval', { p1: (scheduledAtText.value) }), { duration: 2000 })
    } else if (published.value?.state === 'PENDING_REVIEW') {
      feigeToast(t('mini.common.submittedForReview'), { duration: 2000 })
    } else {
      feigeToast(t('mini.common.published'), { icon: 'success', duration: 1500 })
      // 发布成功后静默请求"评论回复提醒"订阅授权（一次性，拒绝/失败不阻塞）
      void requestSubscribe(['SOCIAL_COMMENT'])
    }
    leaveComposer()
  } catch (cause) {
    if (!currentMediaEpoch(epoch)) return
    // 2026-10-13 逻辑修复：失败不再切全屏错误页（用户看不到自己写的内容）。
    // 退回编辑态，错误以底部红条 + 就地重试呈现，草稿已防抖落盘不丢。
    errorText.value = errorTextOf(cause, t('mini.common.publishFailedDraftKept'))
    publishRemedy.value = schoolActionRemedy(cause)
    state.value = 'loading'
  } finally {
    isSubmitting.value = false
  }
}

function retryPublish(): void {
  void handlePublish()
}

/**
 * 失败后「继续编辑」（F2 任务 6）：收起错误条，回到看不到红条的编辑态。
 *
 * 与「重试发布」的分界是**要不要重新提交**：重试 = 同一份载荷立刻再发一次；继续编辑 =
 * 什么都不发，让用户先把内容改完。两条路都不清草稿。
 *
 * 刻意**不动幂等键**：用户改完载荷后 {@link handlePublish} 会按快照差异自行换新键，
 * 而"没改就再发"仍应落在重放保护里——在这里提前清键，等于把"服务端可能已落库"
 * 这份保护丢掉，之后那一击就真能变成第二条帖子。
 */
function resumeEditing(): void {
  errorText.value = ''
}

function resetForAnother(clearStored = true): void {
  mediaEpoch += 1
  // 先掐定时器再动表单：清空表单本身也会触发防抖落盘，不掐的话定时器会把"空草稿"写回去
  clearPendingDraftTimers()
  form.value = { kind: 'POST', title: '', body: '', anonymous: false, visibility: 'SCHOOL_ONLY' }
  mediaItems.value = []
  replyTo.value = null
  errorText.value = ''
  // F2 任务 3：草稿能存的东西，放弃时就得一并清掉——只清正文会把话题、投票选项、
  // 定时时刻留在编辑器里，用户"放弃"后看到的是一份半成品。
  selectedTopicIds.value = []
  pollOptionInputs.value = ['', '']
  scheduledAt.value = null
  threadRootId.value = ''
  // 组局字段一并复位（与投票/定时同口径：放弃草稿 = 整份发布意图清空）
  lost.value = emptyLostDraft()
  partyDate.value = ''
  partyTime.value = ''
  partyLocation.value = ''
  partyCapacity.value = 10
  // 正文草稿同样要删：本函数是「取消/放弃」的唯一出口（空内容离开、放弃草稿），
  // 漏删 DRAFT_KEY 的话用户点了"放弃"，下次进页面草稿还在——按钮成了骗人的。
  if (clearStored) draftStore.clearDraft(draftOwner)
  draftRestored.value = false
  published.value = null
  pendingIdempotencyKey = ''
  pendingPayloadSnapshot = ''
  state.value = 'empty'
  // 末尾**不能**在这里同步再掐一次：清空 form/mediaItems 只是把防抖 watch 排进队列，
  // watch 回调要等本轮 flush 才跑，此刻定时器还没挂上，清了个寂寞。
  // 必须等下一个 tick（flush 完成之后）再掐，否则"清空表单"这件事自己会落一份空草稿回去。
  void nextTick(() => clearPendingDraftTimers())
}

/** 一键清除冷启动恢复的草稿（用户主动放弃恢复）：清 storage + 表单复位，从头开始。 */
function clearRestoredDraft(): void {
  mediaEpoch += 1
  clearPendingDraftTimers()
  draftStore.clearDraft()
  form.value = { kind: 'POST', title: '', body: '', anonymous: false, visibility: 'SCHOOL_ONLY' }
  mediaItems.value = []
  selectedTopicIds.value = []
  // 同上：清的是"整份草稿"，投票选项与定时时刻一并复位
  pollOptionInputs.value = ['', '']
  scheduledAt.value = null
  threadRootId.value = ''
  // 组局字段一并复位
  lost.value = emptyLostDraft()
  partyDate.value = ''
  partyTime.value = ''
  partyLocation.value = ''
  partyCapacity.value = 10
  draftRestored.value = false
  // 复位动作自身会触发防抖 watch（微任务），同步掐不到——等下一个 tick 再掐，
  // 否则刚清掉的草稿会被"清空表单"这件事自己写回去。
  void nextTick(() => clearPendingDraftTimers())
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

/** 是否已有未发布内容（正文/标题/图片/话题/组局/定时任一）：用于离开前二次确认。 */
function hasComposeContent(): boolean {
  return form.value.body.trim().length > 0
    || form.value.title.trim().length > 0
    || mediaItems.value.length > 0
    || selectedTopicIds.value.length > 0
    || scheduledAt.value !== null
    || (form.value.kind === 'LOST_AND_FOUND' && Boolean(lost.value.itemCategory || lost.value.date || lost.value.time || lost.value.orientation === 'FOUND'))
    || (form.value.kind === 'PARTY' && (partyDate.value !== '' || partyTime.value !== ''
      || partyLocation.value.trim() !== '' || partyCapacity.value !== 10))
}

// F2 任务 4：取消必须明确区分「返回并保留草稿」与「放弃草稿」——两种意图后果相反，
// 挤在一个按钮里，用户点下去并不知道自己选的是哪个。Taro.showModal 只有确认/取消两个按钮，
// 给不出三种语义，故改用底部动作抽屉（保留 / 放弃 / 继续编辑）。
const leaveSheetVisible = ref(false)
const leaveActionVersion = ref(0)
const onLeaveAction = shallowRef<(key: string) => void>(() => undefined)
const leaveActions: SheetAction[] = [
  { key: 'keep', label: t('mini.tpl.back-and-keep-draft') },
  { key: 'discard', label: t('mini.tpl.discard-draft'), danger: true },
  { key: 'stay', label: t('mini.publish.continueEditing') },
]

function cancelCompose(): void {
  // 空内容不打扰：既没东西可保留，也没东西可放弃
  if (!hasComposeContent()) {
    resetForAnother()
    leaveComposer()
    return
  }
  const epoch = mediaEpoch
  const version = ++leaveActionVersion.value
  onLeaveAction.value = key => {
    if (leaveSheetVisible.value && version === leaveActionVersion.value && currentMediaEpoch(epoch)) applyLeaveAction(key)
  }
  leaveSheetVisible.value = true
}

function applyLeaveAction(key: string): void {
  leaveActionVersion.value += 1
  leaveSheetVisible.value = false
  if (key === 'keep') {
    // 保留：先冲刷防抖落盘再离开——草稿是延迟写的，不冲就走等于丢掉最后几秒的编辑
    flushDraftNow()
    leaveComposer()
    return
  }
  if (key === 'discard') {
    // 放弃：先掐掉待落盘定时器再删草稿，否则旧定时器稍后会把刚删的内容写回来
    clearPendingDraftTimers()
    resetForAnother()
    leaveComposer()
    return
  }
  // 'stay'：抽屉已关，留在编辑器，什么都不做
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
  // F2 任务 1：高级选项（匿名/定时收拢处）与"有设置"高亮态
  advancedOpen,
  advancedActive,
  // P1-2 匿名互斥：开关可用性 + 守卫式切换（用例断言 PARTY/POLL 下自动关匿名）
  anonymousAllowed,
  toggleAnonymous,
  openScheduleFromAdvanced,
  choosePublishImages,
  retryMediaItem,
  removeMediaItem,
  isAuthorVerified,
  pickVisibility,
  handlePublish,
  // F2 任务 6：失败态两个动作语义相反，用例要分别断言"只收条"与"同载荷重发"
  retryPublish,
  resumeEditing,
  restoreDraft,
  selectKind,
  DRAFT_KEY,
  // F2 任务 3：草稿信封的分量（正文之外的话题/投票/定时/串文）要能被用例直接断言
  selectedTopicIds,
  pollOptionInputs,
  scheduledAt,
  threadRootId,
  MAX_TOPIC_COUNT,
  // 组局发布闭环（2026-10-24）：用例直接驱动组局字段与构造载荷
  lost,
  partyDate,
  partyTime,
  partyLocation,
  partyCapacity,
  partyAt,
  PARTY_MIN_CAPACITY,
  PARTY_MAX_CAPACITY,
  // F2 任务 4：离开三选一（用例要断言"保留"与"放弃"走的是不同分支）
  cancelCompose,
  leaveSheetVisible,
  leaveActions,
  onLeaveAction,
  flushDraftNow,
})
</script>

<style lang="scss">
.v2-publish {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 28rpx;
  /* 底部留白 ≥ 固定创作栏实际高度（工具行 + 可见范围选择行 + 刘海安全区），
     滚动到底时最后的内容行不被底栏遮挡。
     原来写死 320rpx（≈166px）是按"应用底栏常驻"估的；底栏现在只在 tab 页出现，
     这里改成 nav 实际高度（非 tab 页为 0）+ 创作栏自身高度 ≈120rpx，不再在页尾留一条大空白。 */
  padding-bottom: calc(var(--h5-bottomnav-h, 0PX) + 120rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__ok-glyph { width: 52rpx; height: 52rpx; }
  &__done { margin: 8rpx auto 0; width: 260rpx; }
  &__retry { margin: 6rpx auto 0; }
  /* composer 入场（Threads 弹层口径）：内容上滑淡现，底部创作栏从屏幕外升入 */
  &__panel {
    display: flex; flex-direction: column; gap: 24rpx;
    /* 不做入场动画：panel 内含 position:fixed 的底部创作栏，任何 transform 都会把它
       改成 relative to panel；而 opacity 动画在动画被冻结的环境里会让整块编辑区变淡。
       页面级转场已负责"进场"，这里保持常显。 */
  }
  /* ── Threads 顶栏三段式（2026-10-07 实测）：取消(17px 常规) | 标题(16px/700) | 占位 ── */
  &__topbar { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; margin-bottom: 20rpx; }
  &__cancel { flex-shrink: 0; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }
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
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    white-space: nowrap;
    transition: transform 120ms ease;
    &:active { transform: scale(0.97); }
    &::after { border: 0; }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); transform: none; }
  }
  /* 字数进度环（Threads composer 口径）：conic-gradient 随余量消耗，近上限换色并显示数字 */
  &__ring {
    position: relative;
    flex-shrink: 0;
    width: 52rpx; height: 52rpx; border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
  }
  &__ring-mask {
    position: absolute; top: 5rpx; right: 5rpx; bottom: 5rpx; left: 5rpx; border-radius: 50%;
    background: var(--feige-bg);
  }
  &__ring-num {
    position: relative;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    font-variant-numeric: tabular-nums;
  }
  &__ring--warn .v2-publish__ring-num { color: var(--feige-gold); }
  &__ring--danger .v2-publish__ring-num { color: var(--feige-danger-text); font-weight: 700; }
  &__who { display: flex; align-items: center; gap: 16rpx; margin-bottom: 8rpx; }
  &__who-name { flex: 1; min-width: 0; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  /* 作者行"话题"入口（Threads"添加话题"同位）：主文字色文字钮，无底色胶囊 */
  &__who-topic { flex-shrink: 0; font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 400; padding: 4rpx 8rpx; }
  &__editor {
    position: relative;
  }
  /* H5 兜底占位（原生 placeholder 在未聚焦的 Taro textarea 上不渲染） */
  &__editor-hint {
    position: absolute;
    top: 8rpx;
    left: 0;
    right: 0;
    color: var(--feige-text-placeholder);
    font-size: calc(32rpx * var(--feige-font-scale, 1));
    line-height: 1.55;
    pointer-events: none;
  }
  &__textarea {
    width: 100%; min-height: 420rpx; padding: 8rpx 0;
    background: transparent; border: 0;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55; box-sizing: border-box;
    /* H5：Taro 会把 textarea 标签选择器改写为外层 taro-textarea-core，
       内层真正的 <textarea class="taro-textarea"> 需要用类选择器穿透（UA 白底根因） */
    .taro-textarea {
      background: transparent; border: 0; outline: none; resize: none;
      width: 100%; min-height: inherit;
      font: inherit; color: var(--feige-text); line-height: inherit;
      /* 可见占位只由 __editor-hint 这一层画，原生 placeholder 透明，免得聚焦后叠字 */
      &::placeholder { color: transparent; }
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
  &__topic-suggest-name { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__topic-suggest-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  /* 标题（选填，仅非 POST 类型）：Threads 无框输入口径——透明底、无边框，与正文同排版 */
  &__input {
    width: 100%; padding: 8rpx 0;
    background: transparent; border: 0;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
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
    left: 50%; right: auto;
    transform: translateX(-50%);
    width: 100%;
    max-width: var(--h5-app-w);
    box-sizing: border-box;
    bottom: 0;
    z-index: 20;
    display: flex; flex-direction: column; gap: 8rpx;
    background: var(--feige-bg);
    border-top: var(--feige-divider-width) solid var(--feige-divider-color);
    padding: 12rpx 28rpx calc(12rpx + env(safe-area-inset-bottom));
    animation: feige-composer-bar-in 0.3s cubic-bezier(0.22, 1, 0.36, 1);
    /* H5 全局底栏（61PX）避让：整条抬到其上方；weapp 不启用 */
    &--h5nav { bottom: var(--h5-bottomnav-h, 61PX); }
  }
  /* 宽屏也按 375 手机屏宽收口（桌面三栏已下线）。 */
  /* 底部创作栏：只做透明度入场，**不做位移**。原来 from 里带 translateY(20%)，
     动画被冻结/被系统跳过时整条栏停在下方 11px 处（约合 23rpx），发布键下缘掉出视口，
     表现就是"最底下的按钮点了没反应"。透明度最坏情况只是偏淡，不会离开点击区域。 */
  @keyframes feige-composer-bar-in {
    from { opacity: 0.75; }
    to { opacity: 1; }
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
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-primary);
  }
  &__topic-chip {
    padding: 10rpx 24rpx;
    background: var(--feige-surface-muted);
    border: 1PX solid var(--feige-border);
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
    border: 1PX solid var(--feige-border);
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
  &__visibility-chip--disabled {
    opacity: 0.5;
    pointer-events: none;
  }
  &__visibility-hint {
    width: 100%;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__poll {
    display: flex; flex-direction: column; gap: 16rpx;
    padding: 20rpx 8rpx 0;
  }
  &__poll-row { display: flex; align-items: center; gap: 16rpx; }
  &__poll-input {
    flex: 1; height: 76rpx; padding: 0 24rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-lg);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
  }
  &__poll-remove { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__poll-add { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  /* ── 组局专属字段（组局 v1 发布闭环）：与投票块同口径的浅底行 ── */
  &__party {
    display: flex; flex-direction: column; gap: 20rpx;
    padding: 24rpx 8rpx 0;
  }
  &__party-row { display: flex; align-items: center; gap: 16rpx; }
  &__party-label {
    flex-shrink: 0; width: 140rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
  }
  &__party-pickers { display: flex; gap: 16rpx; flex: 1; }
  /* flex:1 必须挂在 picker 自己身上：picker 内层 view 的父级只有一层 div，
     在它上面写 flex 换不来宽度（390 实测两个选择器只有 79px，右侧留白 106px）。
     H5 的 picker 根节点是 taro-picker-core，weapp 是原生 picker，类名两边都收得到。 */
  &__party-pick { flex: 1; min-width: 0; display: block; }
  &__party-field {
    width: 100%; box-sizing: border-box;
    height: 76rpx; line-height: 76rpx; padding: 0 24rpx;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-lg);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    overflow: hidden; white-space: nowrap; text-overflow: ellipsis; text-align: center;
  }
  &__party-input {
    flex: 1; height: 76rpx; padding: 0 24rpx;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-lg);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
  }
  &__party-input--num { max-width: 200rpx; }
  /* 底栏三个工具都是图标型控件：视觉尺寸 40rpx，但热区撑到 84rpx（≈43.7px）。
     390 实测原来只有 21×21（emoji）与 45×20（高级），是整页最难点的三个点。
     底栏因此高约 7px，换来可点性（最小可点 44pt 口径）。 */
  &__tool { display: inline-flex; align-items: center; justify-content: center; gap: 12rpx; min-height: 84rpx; min-width: 84rpx; }
  &__tool--disabled { opacity: 0.45; }
  &__tool-icon { width: 40rpx; height: 40rpx; }
  &__tool-icon--on { filter: none; }
  &__tool-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; white-space: nowrap; }
  &__tool-label--on { color: var(--feige-gold); font-weight: 700; }
  &__emoji-toggle { width: 40rpx; height: 40rpx; }

  /* ── 回复引用条（Threads 式 UI 骨架）：浅灰引用条，作者行下方，只读 ── */
  &__reply-bar {
    display: flex; align-items: baseline; flex-wrap: wrap; gap: 6rpx;
    margin: -4rpx 0 8rpx; padding: 12rpx 20rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-md);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
  }
  &__reply-at { color: var(--feige-text-secondary); font-weight: 600; }
  &__reply-excerpt {
    flex: 1; min-width: 0; color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  /* textarea 下方可见字数计数：默认弱灰，近上限转金/红（与字数环同口径） */
  &__count {
    align-self: flex-end;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums;
  }
  &__count--warn { color: var(--feige-gold); }
  &__count--danger { color: var(--feige-danger-text); font-weight: 700; }
  /* ── 多图整体上传进度（二轮）：2rpx 细条 + "上传中 x/y"，全完成即消失 ── */
  &__upload-progress {
    display: flex; align-items: center; gap: 16rpx;
    padding: 4rpx 0;
  }
  &__upload-progress-track {
    flex: 1; height: 2rpx; border-radius: 2rpx;
    background: var(--feige-surface-muted);
    overflow: hidden;
  }
  &__upload-progress-fill {
    height: 100%; background: var(--feige-primary);
    transition: width 200ms ease;
  }
  &__upload-progress-text {
    flex-shrink: 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums;
  }
  /* ── 草稿冷启动恢复条（二轮）：顶部浅底，附"清除草稿"+ 关闭 ── */
  &__draft-banner {
    display: flex; align-items: center; gap: 16rpx;
    padding: 14rpx 20rpx;
    background: var(--feige-primary-soft);
    border-radius: var(--feige-radius-md);
  }
  &__draft-banner-text {
    flex: 1; min-width: 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-primary); font-weight: 600;
  }
  &__draft-banner-clear {
    flex-shrink: 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text); font-weight: 600;
  }
  &__draft-banner-close {
    flex-shrink: 0;
    width: 40rpx; height: 40rpx; line-height: 40rpx; text-align: center;
    font-size: 32rpx; color: var(--feige-text-tertiary); /* a11y:fixed: 清除按钮图标固定 */
  }
  /* 发布失败错误条（底栏上方）：保留编辑器，红条 + 就地重试。
     底色必须走 --feige-danger-solid：--feige-danger(#ed4956) 压白字只有 3.69:1，
     而这条恰恰是"解释为什么发不出去"的正文（24rpx）与两个动作键。 */
  &__error-bar {
    display: flex; align-items: center; gap: 20rpx;
    padding: 16rpx 24rpx;
    background: var(--feige-danger-solid);
    border-radius: var(--feige-radius-md);
  }
  &__error-msg { flex: 1; min-width: 0; color: var(--feige-on-danger); font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.4; }
  /* 失败条两个动作同型：都是白字下划线，靠文案区分（继续编辑 vs 重试发布） */
  &__error-retry,
  &__error-action {
    flex-shrink: 0; color: var(--feige-on-danger); font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 700; text-decoration: underline;
  }
  /* 草稿已保存淡提示：底栏左侧极淡小字，2s 自隐 */
  &__draft-saved {
    flex-shrink: 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    opacity: 0.55;
  }
  /* 位置标签已撤下：📍 toggle / 选地点抽屉样式随入口一并移除；"高级"齿轮按钮已改用线性 feige-i-gear-gray（tool-icon 尺寸）。 */

  /* ── 高级选项（F2 任务 1）：匿名/定时/串文状态收在这里 ── */
  &__adv-row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 24rpx 8rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:active { background: var(--feige-surface-muted); }
    /* 只读行（如串文续写状态）：不响应按压，避免看着像能点却没反应 */
    &--static { &:active { background: transparent; } }
    /* P1-2：匿名与组局/投票互斥时开关行呈禁用态（提示文案在行内） */
    &--disabled { opacity: 0.55; &:active { background: transparent; } }
    &:last-child { border-bottom: none; }
  }
  &__adv-main { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
  &__adv-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__adv-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__adv-value {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    &--on { color: var(--feige-primary); font-weight: 600; }
  }

  /* ── 定时发布抽屉（壳与动画走 FeigeBottomSheet，此处只留内容件） ── */
  &__schedule-note { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); margin-bottom: 18rpx; }
  &__schedule-pickers { display: flex; gap: 16rpx; margin-bottom: 18rpx; }
  /* 同 __party-pick：宽度写在内层 field 上不生效，必须挂到 picker 根节点 */
  &__schedule-pick { flex: 1; min-width: 0; display: block; }
  &__schedule-field {
    width: 100%; box-sizing: border-box;
    height: 84rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
    text { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-variant-numeric: tabular-nums; }
  }
  &__schedule-quick { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__schedule-chip {
    padding: 12rpx 26rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); font-weight: 600;
  }
  &__schedule-chip--clear { color: var(--feige-danger-text); }
  &__schedule-save {
    align-self: flex-end;
    margin: 0; padding: 0 44rpx; height: 68rpx; line-height: 68rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }

  &__kinds {
    flex: 0 0 auto;
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
  }
  &__kind {
    flex: 1; text-align: center; padding: 14rpx 22rpx; border-radius: var(--feige-radius-full);
    box-sizing: border-box; white-space: nowrap;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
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
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    background: var(--feige-surface-muted);
  }
  &__media-mask {
    position: absolute; top: 0; right: 0; bottom: 0; left: 0;
    background: rgba(0, 0, 0, 0.45);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-media); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  }
  &__media-state {
    position: absolute; bottom: 0; left: 0; right: 0; padding: 4rpx;
    background: rgba(0, 0, 0, 0.65); color: white; font-size: calc(22rpx * var(--feige-font-scale, 1));
  }
  &__media-spinner {
    width: 40rpx; height: 40rpx;
    border-width: 4rpx;
    border-color: rgba(255, 255, 255, 0.35);
    border-top-color: var(--feige-on-media);
  }
  &__media-remove {
    position: absolute; top: 4rpx; right: 4rpx;
    width: 40rpx; height: 40rpx; border-radius: 50%;
    background: rgba(0, 0, 0, 0.55);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-media); font-size: 32rpx; line-height: 1; margin-top: -4rpx; } /* a11y:fixed: 删除按钮图标固定 */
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
    width: 40rpx; height: 40rpx; border-radius: var(--feige-radius-sm);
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
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__primary {
    height: 92rpx; line-height: 92rpx; background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-lg); font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
}
</style>

