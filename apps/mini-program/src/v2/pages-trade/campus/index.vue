<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════════════════════════════════════════════════════════════════
       页面三层结构（壳低代码 + 芯硬编码）· 校园公告页 = 整页低代码渲染试点：
         低代码分支：pageKey=campus 的 Schema 已发布且通过校验时，
                     顶部壳（PageHeader/NoticeBar）+ 业务芯 + 底部壳（OperationSlot/Footer）
                     整页由低代码渲染器（LowcodeNode）驱动。
         硬编码 fallback：未发布 / 拉取失败 / 校验未过（regions 为空）时整页回退下方既有布局，
                     现有三 Tab 功能与样式零变化，绝不白屏。
         暗色模式一律走 --feige-* CSS 变量。
       ══════════════════════════════════════════════════════════════════ -->
  <!-- 低代码壳分支：regions 非空 = 已接管 -->
  <view v-if="lowcodeActive" class="v2-campus v2-campus--lowcode">
    <!-- fallback-stale：展示最近一次有效版本时如实提示（新版本校验未过） -->
    <view v-if="lowcodeStatus === 'fallback-stale'" class="v2-campus__lowcode-stale">
      {{ t('mini.campus.staleNotice') }}
    </view>
    <view
      v-for="region in lowcodeRegions"
      :key="region.id"
      class="v2-campus__lowcode-region"
      :style="regionStyle(region.layout)"
    >
      <lowcode-node
        v-for="bound in region.nodes"
        :key="bound.node.id"
        :node="bound.node"
        :theme="lowcodeTheme"
        :resolve-asset="resolveAsset"
        @action="onLowcodeAction"
        @render-issue="onLowcodeRenderIssue"
        @form-field="onLowcodeFormField"
        @navigate="onLowcodeNavigate"
      />
    </view>
  </view>

  <!-- 业务芯（硬编码 fallback）：低代码未接管时的既有布局，公告/活动/板块三 Tab 原样保留 -->
  <view v-else class="v2-campus">
    <view class="v2-campus__tabs">
      <view
        v-for="tab in TABS"
        :key="tab.key"
        class="v2-campus__tab feige-press"
        :class="{ 'v2-campus__tab--active': activeTab === tab.key }"
        @tap="switchTab(tab.key)"
      >
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-campus__body">
      <FeigeEmpty
        v-if="state === 'empty'"
        icon="feige-i-bell-indigo"
        :title="EMPTY_TEXT[activeTab]"
        :copy="EMPTY_COPY[activeTab]"
      />

      <!-- 公告：标题 + 正文 + 发布时间；publishedAt 缺失时如实回退创建时间并标注（契约事实见脚本注释） -->
      <view v-else-if="activeTab === 'announcements'" class="v2-campus__list">
        <view v-for="item in announcements" :key="item.id" class="v2-campus__card">
          <text class="v2-campus__card-title">{{ item.title }}</text>
          <text v-if="item.body" class="v2-campus__card-text">{{ item.body }}</text>
          <text class="v2-campus__card-meta">{{ announcementTimeOf(item) }}</text>
        </view>
      </view>

      <!-- 活动：字段按 schema UserActivity 有什么渲染什么（location 自 V155 起、coverMediaId 自 V161 起是真实列） -->
      <view v-else-if="activeTab === 'activities'" class="v2-campus__list">
        <view
          v-for="item in activities"
          :id="'activity-' + item.id"
          :key="item.id"
          class="v2-campus__card"
          :class="{ 'v2-campus__card--highlight': item.id === deepLinkActivityId }"
        >
          <FeigeImage v-if="item.coverMediaId && activityCoverUrls[item.coverMediaId]"
                      class="v2-campus__cover" mode="aspectFill"
                      :src="activityCoverUrls[item.coverMediaId]" />
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.title }}</text>
            <text class="v2-campus__badge">{{ activityStateLabel(item.state) }}</text>
          </view>
          <text v-if="item.description" class="v2-campus__card-text">{{ item.description }}</text>
          <text class="v2-campus__card-meta">{{ t('mini.tpl.event-time') }}{{ activityTimeOf(item) }}</text>
          <text v-if="item.location" class="v2-campus__card-meta">{{ t('mini.tpl.event-location') }}{{ item.location }}</text>
          <view class="v2-campus__card-foot">
            <text v-if="activityPriceOf(item)" class="v2-campus__price">{{ activityPriceOf(item) }}</text>
            <text v-if="item.capacity !== undefined" class="v2-campus__quota">
              {{ item.capacity > 0 ? `${item.signedUpCount ?? 0}/${item.capacity}` : t('mini.campus.unlimitedSlots') }}
            </text>
          </view>
          <!-- V94 报名：满员转候补同样是成功；已签到不可取消（服务端 409 兜底）。
               V132 付费活动：报名即锁座并调起收银台，支付成功后才显示已报名。 -->
          <view class="v2-campus__signup">
            <text v-if="signupStateOf(item.id)" class="v2-campus__badge">{{ signupLabelOf(item.id) }}</text>
            <button v-if="canSignUp(item) || canContinuePayment(item)" class="feige-pill" :disabled="signupBusyId !== ''" @tap.stop="signUp(item)">
              {{ signupBusyId === item.id ? t('mini.common.processing') : signupCtaOf(item) }}
            </button>
            <button v-if="canCancel(item)" class="feige-pill" :disabled="signupBusyId !== ''" @tap.stop="cancelSignup(item)">
              {{ signupBusyId === item.id ? t('mini.common.processing') : t('mini.campus.cancelSignup') }}
            </button>
          </view>
        </view>
      </view>

      <!-- 课程：教务导入产生的当前课程事实；点开看评分聚合与评课 -->
      <view v-else-if="activeTab === 'courses'" class="v2-campus__list">
        <view v-for="item in courses" :key="item.id" class="v2-campus__card" @tap="openCourse(item)">
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.name }}</text>
            <text v-if="item.creditBps !== undefined" class="v2-campus__badge">{{ courseCreditOf(item) }}</text>
          </view>
          <text class="v2-campus__card-meta">{{ item.code }}</text>
        </view>
      </view>

      <!-- 板块：description 自 V156 起是服务端真实列（可空），有值才渲染 -->
      <view v-else class="v2-campus__list">
        <view v-for="item in boards" :key="item.id" class="v2-campus__card feige-press" @tap="openBoard(item)">
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.name }}</text>
            <text v-if="item.requiresVerification" class="v2-campus__badge">{{ t('mini.campus.requiresVerification') }}</text>
          </view>
          <text v-if="item.slug" class="v2-campus__card-meta"># {{ item.slug }}</text>
          <text v-if="item.description" class="v2-campus__card-text">{{ item.description }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!exhausted && state === 'success'" class="feige-more" @tap="loadMore">{{ t('mini.tpl.load-more') }}</view>
      <view v-else-if="state === 'success'" class="feige-more feige-more--end">{{ t('mini.tpl.no-more') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：校园公告 · 活动（板块）三 Tab 只读页。
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET /api/v2/announcements 只出 PUBLISHED 且在有效期内的公告（schoolId 由服务端从登录态解析，
 *    不接受请求参数）；UserAnnouncement.publishedAt 是可选字段——缺失时如实回退展示 createdAt 并标注。
 *  - GET /api/v2/activities 只出可见状态集合（OPEN/FULL/CLOSED/SETTLED），DRAFT/CANCELLED 不出用户侧；
 *    UserActivity 带 location（V155 起的真实列，可空）与 signedUpCount，页面有值才渲染。
 *  - GET /api/v2/boards 只出 ACTIVE 板块；description 自 V156 起是 board 表真实列（可空），有值才渲染。
 * 三个 Tab 复用同一套五态加载状态机，切换即重建游标（旧响应按 generation 丢弃，不覆盖新列表）。
 */
import { onUnmounted, computed, nextTick, onMounted, provide, reactive, ref } from 'vue'
import Taro, { useReachBottom, useRouter } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import {
  activitiesPager,
  announcementsPager,
  boardsPager,
  cancelMyActivitySignup,
  coursesPager,
  getMyActivitySignup,
  listMyActivitySignups,
  signUpForActivity,
  type ActivitySignupItem,
  type Board,
  type CourseBrowseItem,
  type UserActivity,
  type UserAnnouncement,
} from '../../services/api/campus'
import { onTokensLifecycle, currentIdentityGeneration, V2ApiError } from '../../services/api/client'
import { signupPaymentScope, recoverLatestPayment, paymentOutcomeText, runPaymentFlow } from '../../payments/payment-flow'
import { getMediaDownloadUrls } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, formatDateTime, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
// ── 低代码壳（整页渲染试点）：运行时渲染器与 Taro 平台适配器 ──
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { LOWCODE_PENDING_ACTIONS_KEY } from '../../lowcode/render/pending-actions'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'
import { reportRenderError } from '../../shared/error-reporter'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.profile.campusFeed')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// ── 低代码壳：整页渲染试点（pageKey=campus，必须用已登记 key，否则发布被 PAGE_KEY 拒）。
// regions 非空（已发布且通过校验，或最近一次有效版本）时整页由低代码接管；
// 未发布 / 拉取失败 / 校验未过 → regions 为空，页面完全走硬编码 fallback，现有功能零变化、不白屏。
const lowcode = useLowcodePage('campus', {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform: taroActionPlatform(),
  onRenderIssue: (issue, context) => reportRenderError(context.pageKey, context.releaseId, issue),
})
// 整页接管时也直接渲染 LowcodeNode，不经过 LowcodeShell；进行中集合在这里 provide。
provide(LOWCODE_PENDING_ACTIONS_KEY, lowcode.pendingActionIds)
const { status: lowcodeStatus, regions: lowcodeRegions, theme: lowcodeTheme } = lowcode
const router = useRouter()
/**
 * 活动详情页「立即报名」的原生动作会带 activityId 落到这里。
 * 深链必须看见真实活动卡（低代码壳一旦接管整页就没有活动列表，故深链时强制走业务芯），
 * 落地后切到活动 Tab 并滚到该卡，用户在原生页完成真实报名。
 */
const deepLinkActivityId = typeof router.params.activityId === 'string' ? router.params.activityId : ''
/** 低代码是否接管整页：有区域即渲染；空区域 = 未配置/拉取失败，回退硬编码布局；深链时不接管 */
const lowcodeActive = computed(() => lowcodeRegions.value.length > 0 && deepLinkActivityId === '')

/** 对象存储 assetId → URL 解析：失败由组件按声明占位渲染，不打断页面 */
function resolveAsset(assetId: string): string | Promise<string> {
  return resolveLowcodeAsset(assetId)
}

function onLowcodeAction(payload: { actionId: string; item?: Record<string, unknown> }): void {
  if (payload.item === undefined) lowcode.runAction(payload.actionId)
  else lowcode.runAction(payload.actionId, payload.item)
}

function onLowcodeRenderIssue(issue: { kind: string; message: string }): void {
  lowcode.reportRenderIssue(issue)
}

function onLowcodeFormField(payload: { key: string; value: string }): void {
  lowcode.setFormField(payload.key, payload.value)
}
function onLowcodeNavigate(payload: { url: string }): void {
  void Taro.navigateTo({ url: payload.url })
}

const TABS = [
  { key: 'announcements', get label() { return t('mini.enums.data.announcement') } },
  { key: 'activities', get label() { return t('mini.enums.data.event') } },
  { key: 'courses', get label() { return t('mini.campus.coursesTab') } },
  { key: 'boards', get label() { return t('mini.enums.data.plate') } },
] as const
type TabKey = (typeof TABS)[number]['key']

const PAGE_SIZE = 20
const EMPTY_TEXT: Record<TabKey, string> = {
  get announcements() { return t('mini.enums.data.no-campus-announcements-yet') },
  get activities() { return t('mini.enums.data.no-events-yet') },
  get courses() { return t('mini.campus.emptyCourses') },
  get boards() { return t('mini.enums.data.no-boards-yet') },
}

const EMPTY_COPY: Record<TabKey, string> = {
  get announcements() { return t('mini.enums.data.new-announcements-will-be-pushed-to-you-first') },
  get activities() { return t('mini.enums.data.follow-campus-updates-new-events-appear-here') },
  get courses() { return t('mini.campus.emptyCoursesCopy') },
  get boards() { return t('mini.enums.data.boards-are-created-by-campus-operations-check-ba') },
}

// 枚举来源：schema AdminActivityState（activity.state 建表值域）。用户侧契约不出 DRAFT/CANCELLED，
// 万一出现也按原文标签如实渲染，不做隐藏或伪装。
const ACTIVITY_STATE_LABELS: Record<UserActivity['state'], string> = {
  get DRAFT() { return t('mini.enums.data.draft') },
  get OPEN() { return t('mini.enums.data.sign-up-open') },
  get FULL() { return t('mini.enums.data.full') },
  get CLOSED() { return t('mini.enums.data.sign-up-closed') },
  CANCELLED: t('mini.common.cancelled'),
  get SETTLED() { return t('mini.enums.data.ended') },
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const activeTab = ref<TabKey>(deepLinkActivityId === '' ? 'announcements' : 'activities')
const announcements = ref<UserAnnouncement[]>([])
const activities = ref<UserActivity[]>([])
const courses = ref<CourseBrowseItem[]>([])
const boards = ref<Board[]>([])
const activityCoverUrls = reactive<Record<string, string>>({})
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)

/**
 * 活动封面按 mediaId 现签：列表一次批量换链（services/api/content 的 download-urls），
 * 单条失败只留空、不因一张坏图让整批活动没有封面。签名 URL 只活在内存，不持久化。
 */
async function loadActivityCovers(items: UserActivity[]): Promise<void> {
  const ids = items
    .map((item) => item.coverMediaId)
    .filter((id): id is string => typeof id === 'string' && id !== '' && activityCoverUrls[id] === undefined)
  if (ids.length === 0) return
  try {
    const batch = await getMediaDownloadUrls(ids)
    for (const [mediaId, entry] of Object.entries(batch.urls)) {
      if (entry?.url) activityCoverUrls[mediaId] = entry.url
    }
  } catch {
    // 静默降级：封面是列表增强信息，取链失败不打断活动浏览/报名
  }
}

// V94 报名：activityId → 我的报名事实（含已取消行，用来区分“没报过”和“取消过”）
const mySignups = reactive<Record<string, ActivitySignupItem>>({})
const signupBusyId = ref('')

let pageGeneration = currentIdentityGeneration()
onUnmounted(onTokensLifecycle(() => {
  const current = currentIdentityGeneration()
  if (current !== pageGeneration) {
    pageGeneration = current
    for (const id of Object.keys(mySignups)) delete mySignups[id]
    signupBusyId.value = ''
  }
}))

async function loadMySignups(): Promise<void> {
  try {
    const generation = currentIdentityGeneration()
    const scope = await signupPaymentScope()
    const page = await listMyActivitySignups({ limit: 100 })
    if (generation !== currentIdentityGeneration()) return
    for (const row of page.items) {
      if (scope.bind(row.activityId, row.id, row.paymentOrderId) === false) continue
      mySignups[row.activityId] = row
    }
  } catch {
    // 静默：报名状态是列表增强信息，失败不打断活动浏览
  }
}

function signupStateOf(activityId: string): string {
  return mySignups[activityId]?.state ?? ''
}

function signupLabelOf(activityId: string): string {
  const state = signupStateOf(activityId)
  if (state === 'SIGNED_UP') return t('mini.campus.signupStateSignedUp')
  if (state === 'WAITLISTED') return t('mini.campus.signupStateWaitlisted')
  if (state === 'CHECKED_IN') return t('mini.campus.signupStateCheckedIn')
  if (state === 'CANCELLED') return t('mini.campus.signupStateCancelled')
  if (state === 'PENDING_PAYMENT') return t('mini.campus.signupStatePendingPayment')
  if (state === 'EXPIRED') return t('mini.campus.signupStateExpired')
  return ''
}

/** 付费活动（票价 > 0）：报名即锁座，服务端下发支付意图，客户端调起收银台。 */
function isPaidActivity(item: UserActivity): boolean {
  return typeof item.ticketAmountMinor === 'number' && item.ticketAmountMinor > 0
}

/** 可报名：仍在报名窗口（OPEN/FULL）且没报过/已取消/锁座已失效；免费满员由服务端转候补。 */
function canSignUp(item: UserActivity): boolean {
  const state = signupStateOf(item.id)
  return (item.state === 'OPEN' || item.state === 'FULL')
    && (state === '' || state === 'CANCELLED' || state === 'EXPIRED')
}

/** 可继续支付：付费活动的锁座单还在有效期，重新调起同一张支付意图。 */
function canContinuePayment(item: UserActivity): boolean {
  return isPaidActivity(item) && signupStateOf(item.id) === 'PENDING_PAYMENT'
    && (item.state === 'OPEN' || item.state === 'FULL')
}

function signupCtaOf(item: UserActivity): string {
  return canContinuePayment(item) ? t('mini.campus.continuePayment') : t('mini.campus.signup')
}

/** 可取消：占座/候补/待支付；已签到不可取消（服务端 409）。 */
function canCancel(item: UserActivity): boolean {
  const state = signupStateOf(item.id)
  return state === 'SIGNED_UP' || state === 'WAITLISTED' || state === 'PENDING_PAYMENT'
}

function replaceActivity(next: UserActivity): void {
  const index = activities.value.findIndex((item) => item.id === next.id)
  if (index >= 0) activities.value[index] = next
}

async function recoverPayment(): Promise<void> {
  const generation = currentIdentityGeneration()
  try {
    const attempt = await recoverLatestPayment('activity')
    if (!attempt || generation !== currentIdentityGeneration()) return
    const message = paymentOutcomeText(attempt.outcome, t)
    feigeToast(message)

  } catch {
    if (generation !== currentIdentityGeneration()) return
    feigeToast(t('mini.payments.status.paying'))
  }
}

async function signUp(item: UserActivity): Promise<void> {
  if (signupBusyId.value !== '') return
  const generation = currentIdentityGeneration()
  signupBusyId.value = item.id
  try {
    let existing: ActivitySignupItem | undefined = mySignups[item.id]
    const scope = isPaidActivity(item) ? await signupPaymentScope() : undefined
    if (generation !== currentIdentityGeneration()) return
    if (scope) {
      existing = undefined
      const remembered = scope.read(item.id)
      if (generation !== currentIdentityGeneration()) return
      try {
        existing = await getMyActivitySignup(item.id, { skipCache: true })
      } catch (error) {
        if (generation !== currentIdentityGeneration()) return
        if (remembered?.paymentId && remembered.signupId) {
          const result = await runPaymentFlow({ bizKey: `activity:${remembered.signupId}:${remembered.paymentId}`,
            knownPaymentId: remembered.paymentId, h5: process.env.TARO_ENV === 'h5' })
          if (generation === currentIdentityGeneration()) feigeToast(paymentOutcomeText(result.outcome, t))
          return
        }
        if (!(error instanceof V2ApiError && error.httpStatus === 404)) throw error
      }
      if (generation !== currentIdentityGeneration()) return
      if (existing) {
        if (scope.bind(item.id, existing.id, existing.paymentOrderId) === false) {
          // A saved replacement may not have reached the server yet. The old
          // cancelled row permits an explicit retry of that saved key only.
          if (remembered?.signupId || !remembered
            || !['CANCELLED', 'EXPIRED'].includes(existing.state)
            || !remembered.supersededPaymentIds?.includes(existing.paymentOrderId)) return
        } else {
          mySignups[item.id] = existing
        }
      }
    }
    if (existing && ['SIGNED_UP', 'WAITLISTED', 'CHECKED_IN'].includes(existing.state)) {
      feigeToast(signupLabelOf(item.id))
      return
    }
    if (existing?.state === 'PENDING_PAYMENT') {
      const current = existing.paymentOrderId ? existing : await getMyActivitySignup(item.id, { skipCache: true })
      const paymentId = current.paymentOrderId
      if (generation !== currentIdentityGeneration()) return
      if (scope?.bind(item.id, current.id, paymentId) === false) return
      if (!paymentId) {
        feigeToast(t('mini.campus.paymentConfirming'))
        return
      }
      const result = await runPaymentFlow({
        bizKey: `activity:${current.id}:${paymentId}`,
        knownPaymentId: paymentId,
        h5: process.env.TARO_ENV === 'h5',
      })
      if (generation !== currentIdentityGeneration()) return
      await settlePayment(item, result.outcome)
      return
    }
    const attempt = scope?.prepare(item.id, existing?.state)
    if (generation !== currentIdentityGeneration()) return
    if (attempt?.confirmRetry) {
      const answer = await Taro.showModal({ title: t('mini.campus.signup'), content: t('mini.common.retry') })
      if (generation !== currentIdentityGeneration() || !answer.confirm) return
    }
    const receipt = attempt
      ? await signUpForActivity(attempt.activityId, { idempotencyKey: attempt.key, skipRetry: true })
      : await signUpForActivity(item.id)
    if (generation !== currentIdentityGeneration()) return
    if (attempt?.remember(receipt.signup.id, receipt.payment?.id ?? receipt.signup.paymentOrderId) === false) return
    if (generation !== currentIdentityGeneration()) return
    mySignups[item.id] = receipt.signup
    replaceActivity(receipt.activity)
    if (receipt.payment) {
      const intent = receipt.payment
      const result = await runPaymentFlow({
        bizKey: `activity:${receipt.signup.id}:${intent.id}`,
        knownPaymentId: intent.id,
        h5: process.env.TARO_ENV === 'h5',
      })
      if (generation !== currentIdentityGeneration()) return
      await settlePayment(item, result.outcome)
    } else {
      feigeToast(receipt.signup.state === 'WAITLISTED'
        ? t('mini.campus.waitlistSucceeded') : t('mini.campus.signupSucceeded'))
    }
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    feigeToast(errorTextOf(cause, t('mini.campus.signupFailed')))
  } finally {
    if (generation === currentIdentityGeneration()) signupBusyId.value = ''
  }
}

/**
 * 收银台返回后的状态收敛：支付成功不等于报名已确认（回调 → 事件 → 报名 CAS 是异步的），
 * 轮询「我的报名」直到离开 PENDING_PAYMENT；超时如实提示确认中，不把待确认说成已报名。
 */
async function settlePayment(item: UserActivity, outcome: string): Promise<void> {
  if (outcome === 'refunded' || outcome === 'partial-refunded' || outcome === 'closed') {
    feigeToast(outcome === 'refunded' ? t('mini.payments.status.refunded') : outcome === 'partial-refunded' ? t('mini.payments.status.partialRefunded') : t('mini.payments.status.closed'))
    return
  }
  if (outcome === 'cancelled') {
    feigeToast(t('mini.campus.paymentCancelled'))
    return
  }
  const generation = currentIdentityGeneration()
  const scope = await signupPaymentScope()
  if (generation !== currentIdentityGeneration()) return
  const settled = await waitForSignup(item.id, scope)
  if (generation !== currentIdentityGeneration()) return
  if (settled) {
    mySignups[item.id] = settled
    if (settled.state === 'SIGNED_UP') {
      feigeToast(t('mini.campus.ticketSignupSucceeded'))
      return
    }
  }
  feigeToast(outcome === 'paid' ? t('mini.campus.paymentConfirming') : t('mini.campus.paymentPending'))
}

async function waitForSignup(activityId: string, scope: Awaited<ReturnType<typeof signupPaymentScope>>): Promise<ActivitySignupItem | null> {
  for (let attempt = 0; attempt < 8; attempt += 1) {
    try {
      const row = await getMyActivitySignup(activityId)
      if (scope.bind(activityId, row.id, row.paymentOrderId) === false) return null
      if (row.state !== 'PENDING_PAYMENT') return row
    } catch {
      // 轮询失败不打断：支付结果页已经给出，下一次刷新仍可收敛
    }
    await new Promise<void>((resolve) => setTimeout(resolve, 1000))
  }
  try {
    const row = await getMyActivitySignup(activityId)
    if (scope.bind(activityId, row.id, row.paymentOrderId) === false) return null
    return row
  } catch {
    return null
  }
}

async function cancelSignup(item: UserActivity): Promise<void> {
  if (signupBusyId.value !== '') return
  const generation = currentIdentityGeneration()
  signupBusyId.value = item.id
  try {
    const scope = await signupPaymentScope()
    if (generation !== currentIdentityGeneration()) return
    const receipt = await cancelMyActivitySignup(item.id)
    if (generation !== currentIdentityGeneration()) return
    if (scope.bind(item.id, receipt.signup.id, receipt.signup.paymentOrderId) === false) return
    mySignups[item.id] = receipt.signup
    replaceActivity(receipt.activity)
    feigeToast(receipt.refund
      ? t('mini.campus.refundAccepted') : t('mini.campus.cancelSignupSucceeded'))
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    feigeToast(errorTextOf(cause, t('mini.campus.cancelSignupFailed')))
  } finally {
    if (generation === currentIdentityGeneration()) signupBusyId.value = ''
  }
}

let pager: CursorPager<UserAnnouncement> | CursorPager<UserActivity> | CursorPager<CourseBrowseItem>
  | CursorPager<Board> | null = null
let loadGeneration = 0

function createPager(tab: TabKey): CursorPager<UserAnnouncement> | CursorPager<UserActivity>
  | CursorPager<CourseBrowseItem> | CursorPager<Board> {
  if (tab === 'activities') return activitiesPager({ limit: PAGE_SIZE })
  if (tab === 'courses') return coursesPager({ limit: PAGE_SIZE })
  if (tab === 'boards') return boardsPager({ limit: PAGE_SIZE })
  return announcementsPager({ limit: PAGE_SIZE })
}

function applyPage(items: UserAnnouncement[] | UserActivity[] | CourseBrowseItem[] | Board[],
                   append: boolean): void {
  if (activeTab.value === 'activities') {
    activities.value = append ? [...activities.value, ...(items as UserActivity[])] : (items as UserActivity[])
    void loadActivityCovers(items as UserActivity[])
  } else if (activeTab.value === 'courses') {
    courses.value = append ? [...courses.value, ...(items as CourseBrowseItem[])] : (items as CourseBrowseItem[])
  } else if (activeTab.value === 'boards') {
    boards.value = append ? [...boards.value, ...(items as Board[])] : (items as Board[])
  } else {
    announcements.value = append ? [...announcements.value, ...(items as UserAnnouncement[])] : (items as UserAnnouncement[])
  }
}

// 公告时间：publishedAt 是可选字段（契约：没发布过时刻就没有这格），缺失时如实显示创建时间并标注
function announcementTimeOf(item: UserAnnouncement): string {
  return item.publishedAt
    ? t('mini.tpl.published-p1-2', { p1: (formatDateTime(item.publishedAt)) })
    : t('mini.tpl.created-p1-no-publish-time', { p1: (formatDateTime(item.createdAt)) })
}

function activityStateLabel(activityState: UserActivity['state']): string {
  return ACTIVITY_STATE_LABELS[activityState] ?? activityState
}

function activityTimeOf(item: UserActivity): string {
  return `${formatDateTime(item.startsAt)} ~ ${formatDateTime(item.endsAt)}`
}

/** 学分是 creditBps 整数（×100），展示成一位小数；缺省不渲染。 */
function courseCreditOf(item: CourseBrowseItem): string {
  if (item.creditBps === undefined) return ''
  return t('mini.campus.credit', { credit: (item.creditBps / 100).toFixed(1) })
}

function openCourse(item: CourseBrowseItem): void {
  void Taro.navigateTo({ url: `/v2/pages-trade/course/index?id=${item.id}` })
}

/** 板块卡片进板块内容流：列表接口只回名称/简介，内容流按 boardId 单独拉。 */
function openBoard(item: Board): void {
  const query = [`boardId=${item.id}`]
  if (item.name) query.push(`name=${encodeURIComponent(item.name)}`)
  if (item.description) query.push(`desc=${encodeURIComponent(item.description)}`)
  void Taro.navigateTo({ url: `/v2/pages-trade/board/index?${query.join('&')}` })
}

// 契约：ticketAmountMinor 缺省不渲染；0 表示免费；金额一律走整数分格式化
function activityPriceOf(item: UserActivity): string {
  if (item.ticketAmountMinor === undefined) return ''
  if (item.ticketAmountMinor === 0) return t('mini.tpl.free')
  return formatMoney(item.ticketAmountMinor, item.currency ?? 'CNY')
}

async function load(): Promise<void> {
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  exhausted.value = false
  pager = createPager(activeTab.value)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    applyPage(page?.items ?? [], false)
    exhausted.value = !page?.hasMore
    state.value = (page?.items.length ?? 0) > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    const info = describePageError(cause, t('mini.tpl.failed-to-load-campus-info'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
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
    applyPage(page.items, true)
    exhausted.value = !page.hasMore
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function switchTab(tab: TabKey): void {
  if (tab === activeTab.value) return
  activeTab.value = tab
  void load()
  if (tab === 'activities') void loadMySignups()
}

useReachBottom(() => void loadMore())

defineExpose({
  state,
  errorText,
  activeTab,
  announcements,
  activities,
  courses,
  boards,
  exhausted,
  loadingMore,
  moreError,
  load,
  loadMore,
  switchTab,
  announcementTimeOf,
  activityStateLabel,
  activityTimeOf,
  activityPriceOf,
  courseCreditOf,
  openCourse,
  mySignups,
  signupBusyId,
  signupStateOf,
  isPaidActivity,
  signupLabelOf,
  canSignUp,
  canContinuePayment,
  signupCtaOf,
  canCancel,
  signUp,
  settlePayment,
  cancelSignup,
  loadMySignups,
  activityCoverUrls,
})

/** 深链定位：首屏活动列表里找到目标卡就滚过去；找不到如实提示，不伪造已定位。 */
async function revealDeepLinkActivity(): Promise<void> {
  if (deepLinkActivityId === '') return
  await nextTick()
  if (!activities.value.some((item) => item.id === deepLinkActivityId)) {
    feigeToast(t('mini.campus.deepLinkMiss'))
    return
  }
  void Taro.pageScrollTo({ selector: `#activity-${deepLinkActivityId}`, duration: 250 }).catch(() => undefined)
}

Taro.useDidShow?.(() => { void recoverPayment() })
onMounted(() => {
  void recoverPayment()
  void load().then(revealDeepLinkActivity)
  void loadMySignups()
  // 低代码壳：启动即拉取页面配置；失败/未发布静默回退硬编码布局，不打断业务加载
  void lowcode.refresh()
})
</script>

<style lang="scss">
.v2-campus {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(28rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* ── 低代码壳分支：区域容器 + 新版本校验失败提示条（色值全部走 --feige-* 变量，暗色自适应）── */
  &__lowcode-region { width: 100%; }
  &__lowcode-stale {
    padding: 14rpx 22rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-warning-bg);
    color: var(--feige-warning);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    margin-bottom: 16rpx;
  }

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__tabs { display: flex; gap: 34rpx; margin-bottom: 26rpx; }
  &__tab {
    padding-bottom: 14rpx;
    color: var(--feige-text-tertiary);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    border-bottom: 4rpx solid transparent;
    transition: color 120ms ease, border-color 120ms ease;
    /* Threads 口径：选中指示用主文字色下划线（与 feed tab 一致，2026-10-07 实测） */
    &--active { color: var(--feige-text); border-bottom-color: var(--feige-text); }
  }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; gap: 18rpx; }
  /* 列表：Threads 式通栏 + 发丝线分隔（同 dm-list 口径），公告/活动/板块共用 */
  &__list { display: flex; flex-direction: column; }
  &__card {
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    border-radius: 0;
    padding: 26rpx 4rpx;
    display: flex; flex-direction: column; gap: 12rpx;
    &:last-child { border-bottom: 0; }
    &--highlight { background: var(--feige-primary-soft); border-radius: var(--feige-radius-md); padding-left: 16rpx; padding-right: 16rpx; }
  }
  &__cover {
    width: 100%;
    height: 320rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    margin-bottom: 4rpx;
  }
  &__card-head { display: flex; align-items: center; gap: 12rpx; }
  &__card-title { flex: 1; min-width: 0; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__badge {
    flex-shrink: 0;
    padding: 4rpx 16rpx;
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-primary);
    background: var(--feige-primary-soft);
  }
  &__card-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__card-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__card-foot { display: flex; align-items: center; gap: 20rpx; margin-top: 4rpx; }
  &__price { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); font-weight: 700; font-variant-numeric: tabular-nums; }
  &__quota { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__signup { display: flex; align-items: center; gap: 16rpx; margin-top: 12rpx; }
}
</style>
