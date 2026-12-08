<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-my-posts feige-page">
    <!-- 公共页头（FeigeTopbar）：与其它页面同一套 88rpx 高 / 32rpx 标题 / 64rpx 返回热区口径，
         返回走外壳 routeStack（H5 hash 直跳进入也能回上一页，不再点了没反应）。 -->
    <FeigeTopbar :title="t('mini.myPosts.title')" />

    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="reload" />

    <FeigeEmpty
      v-else-if="items.length === 0"
      :title="t('mini.myPosts.emptyTitle')"
      :copy="t('mini.myPosts.emptyCopy')"
    />

    <view v-else class="v2-my-posts__list">
      <view v-for="item in items" :key="item.id" class="v2-my-posts__card">
        <view class="v2-my-posts__head">
          <view class="v2-my-posts__head-main">
            <text class="v2-my-posts__kind">{{ kindLabel(item.kind) }}</text>
            <!-- 匿名角标（§3.4）：作者中心条目让作者认得出"这条是对外匿名的"；数据源 MyContent.anonymous
                 （与 Content.anonymous 同源恒一致）；旧服务端不下发时（undefined）不渲染角标，如实缺省 -->
            <text v-if="item.anonymous" class="v2-my-posts__kind v2-my-posts__kind--anon">{{ t('mini.anon.badge') }}</text>
          </view>
          <text class="v2-my-posts__status" :class="`v2-my-posts__status--${item.status.toLowerCase()}`">
            {{ statusLabel(item) }}
          </text>
        </view>
        <text class="v2-my-posts__content-title">{{ item.title || t('mini.myPosts.untitled') }}</text>
        <text v-if="item.summary" class="v2-my-posts__summary">{{ item.summary }}</text>
        <text class="v2-my-posts__time">{{ formatDateTime(item.createdAt) }}</text>

        <view v-if="item.reviewDueAt || item.scheduledAt || item.publishAt" class="v2-my-posts__receipt">
          <text v-if="item.status === 'UNDER_REVIEW' && item.reviewApproved !== true && item.reviewDueAt">{{ t('mini.myPosts.reviewDeadline', { time: formatDateTime(item.reviewDueAt) }) }}</text>
          <text v-if="item.reviewApproved === true && item.publishAt">{{ t('mini.myPosts.expectedPublicAt', { time: formatDateTime(item.publishAt) }) }}</text>
          <text v-else-if="item.scheduledAt">{{ t('mini.myPosts.scheduledFor', { time: formatDateTime(item.scheduledAt) }) }}</text>
          <text v-if="item.status === 'UNDER_REVIEW' && item.reviewApproved !== true && item.reviewDueAt">{{ t('mini.myPosts.reviewHelp') }}</text>
        </view>

        <!-- 申诉状态 chip（W2-I-P1-002）：被治理条目带申诉进展；OPEN=待裁决 / UPHELD=申诉成立 / REJECTED=维持原判 -->
        <view v-if="appealChipOf(item)" class="v2-my-posts__appeal-chip" :class="`v2-my-posts__appeal-chip--${appealChipOf(item)!.status.toLowerCase()}`">
          <text>{{ appealChipText(appealChipOf(item)!) }}</text>
          <text v-if="appealChipOf(item)!.decisionReason" class="v2-my-posts__appeal-chip-reason">{{ appealChipOf(item)!.decisionReason }}</text>
        </view>

        <view v-if="item.rejectReason" class="v2-my-posts__reject">
          <text class="v2-my-posts__reject-label">{{ t('mini.myPosts.rejectReason') }}</text>
          <text class="v2-my-posts__reject-text">{{ item.rejectReason }}</text>
        </view>

        <view class="v2-my-posts__actions">
          <!-- P2 修复（2026-11-07）：DRAFT 没有公开详情可看（跳详情 404/403）——不给入口 -->
          <button v-if="item.status !== 'DRAFT'" class="v2-my-posts__btn feige-press" @tap="openDetail(item)">{{ t('mini.myPosts.view') }}</button>
          <button
            v-if="item.canResubmit"
            class="v2-my-posts__btn v2-my-posts__btn--primary feige-press"
            :disabled="submittingId === item.id"
            @tap="resubmit(item)"
          >
            {{ submittingId === item.id ? t('mini.myPosts.resubmitting') : t('mini.myPosts.resubmit') }}
          </button>
          <!-- 申诉入口（W2-I-P1-002 收口）：HIDDEN = 被治理下架，作者可申诉（OPEN 存在时按钮转为状态已随 chip 展示） -->
          <button
            v-if="item.status === 'HIDDEN' && appealOf(item.id) === undefined"
            class="v2-my-posts__btn v2-my-posts__btn--primary feige-press"
            @tap="openAppealSheet(item)"
          >{{ t('mini.myPosts.appeal') }}</button>
        </view>
      </view>

      <view v-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.myPosts.retry') }}</view>
      <view v-else-if="loadingMore" class="feige-more">{{ t('mini.common.loading') }}</view>
      <view v-else-if="hasMore" class="feige-more feige-press" @tap="loadMore">{{ t('mini.myPosts.loadMore') }}</view>
      <view v-else class="feige-more feige-more--end">{{ t('mini.myPosts.noMore') }}</view>
    </view>

    <FeigeBottomSheet :visible="editSheetVisible" raised :title="t('mini.myPosts.editTitle')" @close="closeEdit">
      <scroll-view v-if="editDraft" class="v2-my-posts__edit-scroll" :scroll-y="true">
      <view class="v2-my-posts__editor">
        <text v-if="editDraft.rejectReason" class="v2-my-posts__reject-text">{{ editDraft.rejectReason }}</text>
        <input v-model="editDraft.title" class="v2-my-posts__edit-title v2-my-posts__appeal-input"
          :placeholder="t('mini.myPosts.editTitlePlaceholder')" placeholder-class="feige-ph" cursor-spacing="20" :maxlength="-1" :disabled="editLocked" />
        <textarea v-model="editDraft.body" class="v2-my-posts__edit-body v2-my-posts__appeal-input"
          :placeholder="t('mini.myPosts.editBodyPlaceholder')" placeholder-class="feige-ph" :maxlength="-1" :disabled="editLocked" cursor-spacing="20" />
        <text class="v2-my-posts__appeal-hint">{{ t('mini.myPosts.editPreservesAttachments') }}</text>
        <text v-if="editDraft.error" class="v2-my-posts__edit-error">{{ editDraft.error }}</text>
        <view v-if="editDraft.latestBody !== undefined" class="v2-my-posts__latest">
          <text>{{ t('mini.myPosts.latestVersion') }}</text>
          <text>{{ editDraft.latestTitle }}</text>
          <text>{{ editDraft.latestBody }}</text>
        </view>
        <text v-if="editDraft.saved" class="v2-my-posts__appeal-hint">{{ t('mini.myPosts.editSaved') }}</text>
        <button v-if="editDraft.conflict" class="v2-my-posts__btn v2-my-posts__edit-refresh" :disabled="editBusy" @tap="refreshEditVersion">{{ t('mini.myPosts.editRefreshVersion') }}</button>
        <button class="v2-my-posts__btn v2-my-posts__btn--primary v2-my-posts__edit-submit" :disabled="editBusy || !editValid || editDraft.conflict" @tap="saveAndResubmit">
          {{ editBusy ? t('mini.myPosts.resubmitting') : editDraft.saved ? t('mini.myPosts.retrySubmit') : t('mini.myPosts.editSubmit') }}
        </button>
      </view>
      </scroll-view>
    </FeigeBottomSheet>

    <!-- 申诉抽屉（W2-I-P1-002）：理由 2~500 字；写操作 skipRetry + 幂等键（弱网重试同键返回首次结果） -->
    <FeigeBottomSheet :visible="appealSheetVisible" raised :title="t('mini.myPosts.appealSheetTitle')" @close="appealSheetVisible = false">
      <text class="v2-my-posts__appeal-hint">{{ t('mini.myPosts.appealHint') }}</text>
      <textarea v-model="appealReason" placeholder-class="feige-ph"
        cursor-spacing="20"
        class="v2-my-posts__appeal-input"
        :placeholder="t('mini.myPosts.appealPlaceholder')"
        :maxlength="1000"
      />
      <text class="v2-my-posts__appeal-count" :class="{ 'v2-my-posts__appeal-count--danger': appealReasonLength > APPEAL_REASON_MAX }">
        {{ appealReasonLength }}/{{ APPEAL_REASON_MAX }}
      </text>
      <button
        class="v2-my-posts__btn v2-my-posts__btn--primary v2-my-posts__appeal-submit feige-press"
        :disabled="appealSubmitting || appealReasonLength < 2 || appealReasonLength > APPEAL_REASON_MAX"
        @tap="submitAppeal"
      >
        {{ appealSubmitting ? t('mini.myPosts.appealSubmitting') : t('mini.myPosts.appealSubmit') }}
      </button>
    </FeigeBottomSheet>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import Taro, { useDidShow, useReachBottom } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { myContentsPager, getMyContent, updateContent, submitMyContent, createAppeal, listMyAppeals, type MyContent, type Appeal } from '../../services/api/content'
import { apiClient, base64UrlDecode, currentAccessToken, generateIdempotencyKey, onTokensLifecycle } from '../../services/api/client'
import { describePageError, formatDateTime, type PageErrorKind } from '../shared/page-utils'
import { contentDetailPath } from '../shared/content-status'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'
import FeigeTopbar from '../shared/FeigeTopbar.vue'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'

/**
 * 作者中心「我的帖子」（GET /api/v2/contents/mine）：
 * 草稿/审核中/未通过/已发布都要让作者看到；未通过时展示驳回原因，DRAFT 可重新提交。
 * 归属只取签名账号，页面不接受也不传 authorId。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.myPosts.title')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type Phase = 'loading' | 'success' | 'error'

const state = ref<Phase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<MyContent[]>([])
const pager = ref<ReturnType<typeof myContentsPager> | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const submittingId = ref('')
let pageAlive = true
let ownerEpoch = 0
let ownerScope = currentOwnerScope()

/** 只作本地归属隔离，不参与授权；tnl/sub/sid与服务端JWT签发声明一致。刷新同一会话不丢编辑。 */
function currentOwnerScope(): string {
  const token = currentAccessToken()
  if (!token) return 'anon'
  try {
    const claims = JSON.parse(base64UrlDecode(token.split('.')[1] ?? '')) as Record<string, unknown>
    const tenant = claims.tnl ?? claims.tenantId
    if (typeof claims.sub === 'string' && typeof claims.sid === 'string'
      && (typeof tenant === 'string' || typeof tenant === 'number')) {
      return JSON.stringify([claims.sub, claims.sid, tenant])
    }
  } catch { /* 非标准令牌按现有client的完整scope隔离，不能合并未知账号。 */ }
  return apiClient.cacheScope()
}

function syncOwnerScope(): boolean {
  const next = currentOwnerScope()
  if (next === ownerScope) return false
  ownerScope = next
  ownerEpoch += 1
  items.value = []
  pager.value = null
  hasMore.value = false
  loadingMore.value = false
  moreError.value = ''
  errorText.value = ''
  state.value = 'loading'
  submittingId.value = ''
  localEdits.clear()
  editDraft.value = null
  editSheetVisible.value = false
  editBusy.value = false
  appealsByTarget.value = {}
  appealSheetVisible.value = false
  appealTargetId.value = ''
  appealReason.value = ''
  appealSubmitting.value = false
  return true
}

function requestCurrent(epoch: number): boolean {
  return pageAlive && !syncOwnerScope() && epoch === ownerEpoch
}

const KIND_KEYS: Record<string, string> = {
  POST: 'mini.myPosts.kindPost',
  QUESTION: 'mini.myPosts.kindQuestion',
  VENT: 'mini.myPosts.kindVent',
  PHOTO: 'mini.myPosts.kindPhoto',
  LOST_AND_FOUND: 'mini.myPosts.kindLostFound',
  REPOST: 'mini.myPosts.kindRepost',
  POLL: 'mini.myPosts.kindPoll',
  PARTY: 'mini.myPosts.kindParty',
  ANNOUNCEMENT: 'mini.myPosts.kindAnnouncement',
  DRAFT: 'mini.myPosts.kindDraft',
}

const STATUS_KEYS: Record<string, string> = {
  DRAFT: 'mini.myPosts.statusDraft',
  UNDER_REVIEW: 'mini.myPosts.statusUnderReview',
  PUBLISHED: 'mini.myPosts.statusPublished',
  HIDDEN: 'mini.myPosts.statusHidden',
  ARCHIVED: 'mini.myPosts.statusArchived',
  DELETED: 'mini.myPosts.statusDeleted',
}

function kindLabel(kind: string): string {
  const key = KIND_KEYS[kind]
  return key ? t(key) : kind
}

function statusLabel(item: MyContent): string {
  if (item.status === 'UNDER_REVIEW' && item.reviewApproved === true && item.publishAt) return t('mini.myPosts.statusApprovedScheduled')
  const status = item.status
  const key = STATUS_KEYS[status]
  return key ? t(key) : status
}

async function reload(): Promise<void> {
  syncOwnerScope()
  const epoch = ownerEpoch
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  try {
    const next = myContentsPager({ limit: 20 })
    const page = await next.next()
    if (!requestCurrent(epoch)) return
    pager.value = next
    items.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = 'success'
  } catch (cause) {
    if (!requestCurrent(epoch)) return
    const info = describePageError(cause, t('mini.myPosts.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  const epoch = ownerEpoch
  if (!pager.value || loadingMore.value || !hasMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.value.next()
    if (!requestCurrent(epoch)) return
    if (page) {
      items.value = [...items.value, ...page.items]
      hasMore.value = page.hasMore
    }
  } catch (cause) {
    if (requestCurrent(epoch)) moreError.value = describePageError(cause, t('mini.myPosts.loadFailed')).text
  } finally {
    if (requestCurrent(epoch)) loadingMore.value = false
  }
}

type EditPayload = { title?: string; body: string; expectedVersion: number }
type AuthorEdit = {
  id: string; title: string; originalTitle: string; body: string; revision: number; rejectReason?: string
  error: string; conflict: boolean; saved: boolean
  pendingSave?: { key: string; payload: EditPayload }; submitKey?: string
  latestTitle?: string; latestBody?: string
}
const editSheetVisible = ref(false)
const editDraft = ref<AuthorEdit | null>(null)
const localEdits = new Map<string, AuthorEdit>()
const editBusy = ref(false)
const editLocked = computed(() => editBusy.value || !!editDraft.value?.pendingSave || !!editDraft.value?.saved)
const editValid = computed(() => !!editDraft.value?.body.trim()
  && Array.from(editDraft.value.body).length <= 20_000
  && (editDraft.value.title === editDraft.value.originalTitle || Array.from(editDraft.value.title).length <= 120))

async function resubmit(item: MyContent): Promise<void> {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  const epoch = ownerEpoch
  if (submittingId.value || editBusy.value) return
  const existing = localEdits.get(item.id)
  if (existing) {
    editDraft.value = existing
    editSheetVisible.value = true
    return
  }
  submittingId.value = item.id
  try {
    const detail = await getMyContent(item.id)
    if (!requestCurrent(epoch)) return
    if (detail.status !== 'DRAFT') {
      feigeToast(t('mini.myPosts.editNoLongerDraft'))
      await reload()
      return
    }
    editDraft.value = { id: detail.id, title: detail.title ?? '', originalTitle: detail.title ?? '', body: detail.body,
      revision: detail.revision, rejectReason: detail.rejectReason,
      error: '', conflict: false, saved: false }
    localEdits.set(detail.id, editDraft.value)
    editSheetVisible.value = true
  } catch (cause) {
    if (requestCurrent(epoch)) feigeToast(describePageError(cause, t('mini.myPosts.loadFailed')).text)
  } finally {
    if (requestCurrent(epoch)) submittingId.value = ''
  }
}

function closeEdit(): void {
  if (!editBusy.value) editSheetVisible.value = false
}

/** 明确读取最新版本只更新修订号，作者当前输入始终保留；由作者核对后再次保存。 */
async function refreshEditVersion(): Promise<void> {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  const epoch = ownerEpoch
  const draft = editDraft.value
  if (!draft || editBusy.value) return
  editBusy.value = true
  try {
    const latest = await getMyContent(draft.id)
    if (!requestCurrent(epoch)) return
    if (latest.status !== 'DRAFT') {
      draft.error = t('mini.myPosts.editNoLongerDraft')
      return
    }
    if (draft.title === draft.originalTitle) draft.title = latest.title ?? ''
    draft.originalTitle = latest.title ?? ''
    draft.latestTitle = latest.title
    draft.latestBody = latest.body
    draft.revision = latest.revision
    draft.rejectReason = latest.rejectReason
    draft.conflict = false
    draft.error = t('mini.myPosts.editVersionRefreshed')
  } catch (cause) {
    if (requestCurrent(epoch)) draft.error = describePageError(cause, t('mini.myPosts.loadFailed')).text
  } finally {
    if (requestCurrent(epoch)) editBusy.value = false
  }
}

async function saveAndResubmit(): Promise<void> {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  const epoch = ownerEpoch
  const draft = editDraft.value
  if (!draft || editBusy.value || !editValid.value || draft.conflict) return
  editBusy.value = true
  draft.error = ''
  try {
    if (!draft.saved) {
      draft.pendingSave ??= { key: generateIdempotencyKey(), payload: {
        body: draft.body, expectedVersion: draft.revision,
        ...(draft.title !== draft.originalTitle ? { title: draft.title } : {}),
      } }
      await updateContent(draft.id, draft.pendingSave.payload,
        { idempotencyKey: draft.pendingSave.key, skipRetry: true })
      if (!requestCurrent(epoch)) return
      draft.saved = true
      draft.pendingSave = undefined
    }
    draft.submitKey ??= generateIdempotencyKey()
    const receipt = await submitMyContent(draft.id, { idempotencyKey: draft.submitKey, skipRetry: true })
    if (!requestCurrent(epoch)) return
    localEdits.delete(draft.id)
    editSheetVisible.value = false
    const message = receipt.state === 'PUBLISHED' ? t('mini.myPosts.statusPublished')
      : receipt.state === 'UNDER_REVIEW' ? t('mini.myPosts.resubmitted') : t('mini.myPosts.submitProcessed')
    feigeToast(message, { icon: receipt.state === 'PUBLISHED' || receipt.state === 'UNDER_REVIEW' ? 'success' : 'none' })
    await reload()
  } catch (cause) {
    if (!requestCurrent(epoch)) return
    const status = typeof cause === 'object' && cause !== null && 'httpStatus' in cause ? Number(cause.httpStatus) : 0
    const code = typeof cause === 'object' && cause !== null && 'code' in cause ? String(cause.code) : ''
    if (!draft.saved && code === 'OPTIMISTIC_LOCK_CONFLICT') {
      draft.pendingSave = undefined
      draft.conflict = true
      draft.error = t('mini.myPosts.editConflict')
    } else if (!draft.saved && code === 'IDEMPOTENT_REPLAY') {
      // IN_FLIGHT=409：原请求尚未完成，必须保留同一键和载荷核实，不得开启另一笔写入。
      draft.error = t('mini.myPosts.editInProgress')
    } else {
      if (!draft.saved && status >= 400 && status < 500) draft.pendingSave = undefined
      draft.error = describePageError(cause, t('mini.myPosts.resubmitFailed')).text
      if (!draft.saved && draft.pendingSave) draft.error += ' ' + t('mini.myPosts.editUnknownResult')
    }
  } finally {
    if (requestCurrent(epoch)) editBusy.value = false
  }
}

function openDetail(item: MyContent): void {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  void Taro.navigateTo({ url: contentDetailPath(item.id) })
}

useReachBottom(() => { void loadMore() })

// ---------- 申诉（W2-I-P1-002 收口）：HIDDEN 帖子可申诉；进展以 chip 呈现 ----------

/** 契约 AppealCreateRequest.reason maxLength=500（码点），本地先拦同口径。 */
const APPEAL_REASON_MAX = 500
const appealsByTarget = ref<Record<string, Appeal>>({})
const appealSheetVisible = ref(false)
const appealTargetId = ref('')
const appealReason = ref('')
const appealSubmitting = ref(false)
const appealReasonLength = computed(() => Array.from(appealReason.value.trim()).length)

function appealOf(targetId: string): Appeal | undefined {
  return appealsByTarget.value[targetId]
}

/** chip 文案按申诉状态三档；服务端裁决理由随行展示（裁决人账号不下发）。 */
function appealChipText(appeal: Appeal): string {
  if (appeal.status === 'OPEN') return t('mini.myPosts.appealStatusOpen')
  if (appeal.status === 'UPHELD') return t('mini.myPosts.appealStatusUpheld')
  return t('mini.myPosts.appealStatusRejected')
}

function appealChipOf(item: MyContent): Appeal | undefined {
  if (item.status !== 'HIDDEN') return undefined
  return appealOf(item.id)
}

async function loadAppeals(): Promise<void> {
  syncOwnerScope()
  const epoch = ownerEpoch
  try {
    const page = await listMyAppeals({ limit: 50 })
    if (!requestCurrent(epoch)) return
    const next: Record<string, Appeal> = {}
    for (const appeal of page.items ?? []) {
      if (appeal.targetType === 'CONTENT' && !next[appeal.targetId]) next[appeal.targetId] = appeal
    }
    appealsByTarget.value = next
  } catch {
    // 申诉列表失败不打断帖子列表（chip 只是增强态，"申诉"按钮按无申诉态照常给）
  }
}

function openAppealSheet(item: MyContent): void {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  appealTargetId.value = item.id
  appealReason.value = ''
  appealSheetVisible.value = true
}

async function submitAppeal(): Promise<void> {
  if (syncOwnerScope()) { void reload(); void loadAppeals(); return }
  const epoch = ownerEpoch
  const targetId = appealTargetId.value
  const reason = appealReason.value.trim()
  if (!targetId || !reason || appealSubmitting.value) return
  appealSubmitting.value = true
  try {
    const appeal = await createAppeal(
      { targetType: 'CONTENT', targetId, reason },
      { idempotencyKey: generateIdempotencyKey() },
    )
    if (!requestCurrent(epoch)) return
    appealsByTarget.value = { ...appealsByTarget.value, [targetId]: appeal }
    appealSheetVisible.value = false
    feigeToast(t('mini.myPosts.appealSubmitted'), { icon: 'success' })
  } catch (cause) {
    if (requestCurrent(epoch)) feigeToast(describePageError(cause, t('mini.myPosts.appealFailed')).text)
  } finally {
    if (requestCurrent(epoch)) appealSubmitting.value = false
  }
}

const stopTokensLifecycle = onTokensLifecycle(() => {
  if (syncOwnerScope()) { void reload(); void loadAppeals() }
})
useDidShow(() => {
  if (syncOwnerScope()) { void reload(); void loadAppeals() }
})
onUnmounted(() => {
  pageAlive = false
  stopTokensLifecycle()
  localEdits.clear()
  editDraft.value = null
})
onMounted(() => { void reload(); void loadAppeals() })
</script>

<style lang="scss">
.v2-my-posts {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__list { display: flex; flex-direction: column; gap: 16rpx; padding-top: 12rpx; }
  &__card {
    padding: 24rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    display: flex; flex-direction: column; gap: 10rpx;
  }
  &__head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
  &__head-main { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__kind { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 匿名角标变体（§3.4「复用 __kind 标签样式新增 --anon 变体」）：灰 pill，同字号 */
  &__kind--anon {
    padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-weight: 600;
    white-space: nowrap;
  }
  &__status { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__status--draft { color: var(--feige-warning); }
  &__status--under_review { color: var(--feige-primary); }
  &__status--published { color: var(--feige-success-text); }
  &__status--hidden, &__status--archived { color: var(--feige-text-tertiary); }
  &__content-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__summary { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
  &__time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__reject {
    margin-top: 6rpx; padding: 16rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-warning-bg); display: flex; flex-direction: column; gap: 6rpx;
  }
  /* 申诉状态 chip（W2-I-P1-002）：三档着色——OPEN 待裁决 / UPHELD 成立 / REJECTED 维持 */
  &__appeal-chip {
    margin-top: 6rpx; padding: 12rpx 16rpx; border-radius: var(--feige-radius-md);
    display: flex; flex-direction: column; gap: 4rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
  }
  &__appeal-chip--open { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  &__appeal-chip--upheld { background: var(--feige-primary-soft); color: var(--feige-primary); }
  &__appeal-chip--rejected { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
  &__appeal-chip-reason { color: inherit; opacity: .75; word-break: break-word; }
  &__appeal-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__appeal-input {
    width: 100%; min-height: 160rpx; padding: 16rpx; margin-top: 12rpx;
    background: var(--feige-field-bg, var(--feige-surface-muted)); border-radius: var(--feige-radius-md);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); box-sizing: border-box;
  }
  &__edit-scroll { height: 65vh; max-height: 900rpx; }
  &__receipt, &__editor { display: flex; flex-direction: column; gap: 12rpx; }
  &__receipt { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__latest { display: flex; flex-direction: column; gap: 8rpx; padding: 16rpx; background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); white-space: pre-wrap; word-break: break-word; }
  &__edit-title { min-height: 72rpx; }
  &__edit-body { min-height: 360rpx; }
  &__edit-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); line-height: 1.6; }
  &__appeal-count {
    align-self: flex-end; margin-top: 6rpx;
    font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    &--danger { color: var(--feige-danger-text); font-weight: 700; }
  }
  &__appeal-submit { margin-top: 16rpx; }
  &__reject-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-warning); }
  &__reject-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; word-break: break-word; }
  &__actions { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__btn {
    margin: 0; padding: 0 28rpx; height: 64rpx; line-height: 64rpx;
    border-radius: var(--feige-radius-full); border: 0;
    background: var(--feige-surface-muted); color: var(--feige-text);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
    &--primary { background: var(--feige-cta); color: var(--feige-on-cta); font-weight: 600; }
    &[disabled] { opacity: .45; }
  }
  &__more { padding: 28rpx 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
}
</style>
