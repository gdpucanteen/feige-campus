<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════════════════════════════════════════════════════════════════
       页面三层结构（壳低代码 + 芯硬编码）· 校园公告页 = 整页低代码渲染试点：
         低代码分支：pageKey=campus-index 的 Schema 已发布且通过校验时，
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

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.tpl.loading-2') }}</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-campus__body">
      <view v-if="state === 'empty'" class="feige-phase">
        <view class="feige-empty__icon"><view class="feige-i feige-i-bell-indigo v2-campus__empty-glyph" /></view>
        <text class="feige-empty__title">{{ EMPTY_TEXT[activeTab] }}</text>
        <text class="feige-empty__copy">{{ EMPTY_COPY[activeTab] }}</text>
      </view>

      <!-- 公告：标题 + 正文 + 发布时间；publishedAt 缺失时如实回退创建时间并标注（契约事实见脚本注释） -->
      <view v-else-if="activeTab === 'announcements'" class="v2-campus__list">
        <view v-for="item in announcements" :key="item.id" class="v2-campus__card">
          <text class="v2-campus__card-title">{{ item.title }}</text>
          <text v-if="item.body" class="v2-campus__card-text">{{ item.body }}</text>
          <text class="v2-campus__card-meta">{{ announcementTimeOf(item) }}</text>
        </view>
      </view>

      <!-- 活动：字段按 schema UserActivity 有什么渲染什么（无 location/signedUpCount，那是管理端形状） -->
      <view v-else-if="activeTab === 'activities'" class="v2-campus__list">
        <view v-for="item in activities" :key="item.id" class="v2-campus__card">
          <view class="v2-campus__card-head">
            <text class="v2-campus__card-title">{{ item.title }}</text>
            <text class="v2-campus__badge">{{ activityStateLabel(item.state) }}</text>
          </view>
          <text v-if="item.description" class="v2-campus__card-text">{{ item.description }}</text>
          <text class="v2-campus__card-meta">{{ t('mini.tpl.event-time') }}{{ activityTimeOf(item) }}</text>
          <view class="v2-campus__card-foot">
            <text v-if="activityPriceOf(item)" class="v2-campus__price">{{ activityPriceOf(item) }}</text>
            <text v-if="item.capacity !== undefined" class="v2-campus__quota">
              {{ item.capacity > 0 ? `${item.signedUpCount ?? 0}/${item.capacity}` : t('mini.campus.unlimitedSlots') }}
            </text>
          </view>
          <!-- V94 报名：满员转候补同样是成功；已签到不可取消（服务端 409 兜底） -->
          <view class="v2-campus__signup">
            <text v-if="signupStateOf(item.id)" class="v2-campus__badge">{{ signupLabelOf(item.id) }}</text>
            <button v-if="canSignUp(item)" class="feige-pill" :disabled="signupBusyId !== ''" @tap.stop="signUp(item)">
              {{ signupBusyId === item.id ? t('mini.common.processing') : t('mini.campus.signup') }}
            </button>
            <button v-else-if="canCancel(item)" class="feige-pill" :disabled="signupBusyId !== ''" @tap.stop="cancelSignup(item)">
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

      <!-- 板块：契约注明 description 在 board 表没有列、响应当前不携带；字段 optional，渲染不到就空着 -->
      <view v-else class="v2-campus__list">
        <view v-for="item in boards" :key="item.id" class="v2-campus__card">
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
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：校园公告 · 活动（板块）三 Tab 只读页。
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET /api/v2/announcements 只出 PUBLISHED 且在有效期内的公告（schoolId 由服务端从登录态解析，
 *    不接受请求参数）；UserAnnouncement.publishedAt 是可选字段——缺失时如实回退展示 createdAt 并标注。
 *  - GET /api/v2/activities 只出可见状态集合（OPEN/FULL/CLOSED/SETTLED），DRAFT/CANCELLED 不出用户侧；
 *    UserActivity 不带 location/signedUpCount（那是管理端 Activity 的形状），页面不渲染不存在的字段。
 *  - GET /api/v2/boards 只出 ACTIVE 板块；契约注明 description 在 board 表没有列、响应当前不携带。
 * 三个 Tab 复用同一套五态加载状态机，切换即重建游标（旧响应按 generation 丢弃，不覆盖新列表）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import {
  activitiesPager,
  announcementsPager,
  boardsPager,
  cancelMyActivitySignup,
  coursesPager,
  listMyActivitySignups,
  signUpForActivity,
  type ActivitySignupItem,
  type Board,
  type CourseBrowseItem,
  type UserActivity,
  type UserAnnouncement,
} from '../../services/api/campus'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, formatDateTime, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
// ── 低代码壳（整页渲染试点）：运行时渲染器与 Taro 平台适配器 ──
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// ── 低代码壳：整页渲染试点（pageKey=campus-index）。
// regions 非空（已发布且通过校验，或最近一次有效版本）时整页由低代码接管；
// 未发布 / 拉取失败 / 校验未过 → regions 为空，页面完全走硬编码 fallback，现有功能零变化、不白屏。
const lowcode = useLowcodePage('campus-index', {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform: taroActionPlatform(),
})
const { status: lowcodeStatus, regions: lowcodeRegions, theme: lowcodeTheme } = lowcode
/** 低代码是否接管整页：有区域即渲染；空区域 = 未配置/拉取失败，回退硬编码布局 */
const lowcodeActive = computed(() => lowcodeRegions.value.length > 0)

/** 对象存储 assetId → URL 解析：失败由组件按声明占位渲染，不打断页面 */
function resolveAsset(assetId: string): string | Promise<string> {
  return resolveLowcodeAsset(assetId)
}

function onLowcodeAction(payload: { actionId: string }): void {
  lowcode.runAction(payload.actionId)
}

function onLowcodeRenderIssue(issue: { kind: string; message: string }): void {
  lowcode.reportRenderIssue(issue)
}

function onLowcodeFormField(payload: { key: string; value: string }): void {
  lowcode.setFormField(payload.key, payload.value)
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
const activeTab = ref<TabKey>('announcements')
const announcements = ref<UserAnnouncement[]>([])
const activities = ref<UserActivity[]>([])
const courses = ref<CourseBrowseItem[]>([])
const boards = ref<Board[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(false)

// V94 报名：activityId → 我的报名事实（含已取消行，用来区分“没报过”和“取消过”）
const mySignups = reactive<Record<string, ActivitySignupItem>>({})
const signupBusyId = ref('')

async function loadMySignups(): Promise<void> {
  try {
    const page = await listMyActivitySignups({ limit: 100 })
    for (const row of page.items) mySignups[row.activityId] = row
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
  return ''
}

/** 可报名：活动仍在报名窗口（OPEN/FULL）且我没报或已取消；FULL 时服务端自动转候补。 */
function canSignUp(item: UserActivity): boolean {
  const state = signupStateOf(item.id)
  return (item.state === 'OPEN' || item.state === 'FULL') && (state === '' || state === 'CANCELLED')
}

/** 可取消：占座或候补；已签到不可取消（服务端 409）。 */
function canCancel(item: UserActivity): boolean {
  const state = signupStateOf(item.id)
  return state === 'SIGNED_UP' || state === 'WAITLISTED'
}

function replaceActivity(next: UserActivity): void {
  const index = activities.value.findIndex((item) => item.id === next.id)
  if (index >= 0) activities.value[index] = next
}

async function signUp(item: UserActivity): Promise<void> {
  if (signupBusyId.value !== '') return
  signupBusyId.value = item.id
  try {
    const receipt = await signUpForActivity(item.id)
    mySignups[item.id] = receipt.signup
    replaceActivity(receipt.activity)
    Taro.showToast({
      title: receipt.signup.state === 'WAITLISTED'
        ? t('mini.campus.waitlistSucceeded') : t('mini.campus.signupSucceeded'),
      icon: 'none',
    })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.campus.signupFailed')), icon: 'none' })
  } finally {
    signupBusyId.value = ''
  }
}

async function cancelSignup(item: UserActivity): Promise<void> {
  if (signupBusyId.value !== '') return
  signupBusyId.value = item.id
  try {
    const receipt = await cancelMyActivitySignup(item.id)
    mySignups[item.id] = receipt.signup
    replaceActivity(receipt.activity)
    Taro.showToast({ title: t('mini.campus.cancelSignupSucceeded'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.campus.cancelSignupFailed')), icon: 'none' })
  } finally {
    signupBusyId.value = ''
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
  signupLabelOf,
  canSignUp,
  canCancel,
  signUp,
  cancelSignup,
  loadMySignups,
})

onMounted(() => {
  void load()
  void loadMySignups()
  // 低代码壳：启动即拉取页面配置；失败/未发布静默回退硬编码布局，不打断业务加载
  void lowcode.refresh()
})
</script>

<style lang="scss">
.v2-campus {
  min-height: 100vh;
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
    border-bottom: 1rpx solid var(--feige-hairline);
    border-radius: 0;
    padding: 26rpx 4rpx;
    display: flex; flex-direction: column; gap: 12rpx;
    &:last-child { border-bottom: 0; }
  }
  &__card-head { display: flex; align-items: center; gap: 12rpx; }
  &__card-title { flex: 1; min-width: 0; font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__badge {
    flex-shrink: 0;
    padding: 4rpx 16rpx;
    border-radius: var(--feige-radius-full);
    font-size: calc(20rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-primary);
    background: var(--feige-primary-soft);
  }
  &__card-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__card-meta { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__card-foot { display: flex; align-items: center; gap: 20rpx; margin-top: 4rpx; }
  &__price { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); font-weight: 700; font-variant-numeric: tabular-nums; }
  &__quota { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__signup { display: flex; align-items: center; gap: 16rpx; margin-top: 12rpx; }
}
</style>
