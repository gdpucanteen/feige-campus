<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-help feige-page">
    <view class="v2-help__head">
      <text class="v2-help__title">{{ t('mini.help.pageTitle') }}</text>
      <text class="v2-help__subtitle">{{ t('mini.help.subtitle') }}</text>
      <input
        v-model="keyword"
        class="v2-help__search"
        :placeholder="t('mini.help.searchPlaceholder')"
        confirm-type="search"
      />
    </view>

    <scroll-view class="v2-help__chips" scroll-x :show-scrollbar="false">
      <view class="v2-help__chip-row">
        <view
          v-for="chip in CATEGORY_CHIPS"
          :key="chip.value"
          class="v2-help__chip feige-press"
          :class="{ 'v2-help__chip--on': category === chip.value }"
          @tap="category = chip.value"
        >
          <text>{{ chip.label }}</text>
        </view>
      </view>
    </scroll-view>

    <view v-if="filtered.length === 0" class="v2-help__empty">
      <text class="v2-help__empty-title">{{ t('mini.help.empty') }}</text>
      <text class="v2-help__empty-body">{{ t('mini.help.contactBody') }}</text>
    </view>

    <view v-else class="v2-help__list">
      <view v-for="item in filtered" :key="item.key" class="v2-help__card">
        <view class="v2-help__question feige-press" @tap="toggle(item.key)">
          <text class="v2-help__q">{{ item.question }}</text>
          <text class="v2-help__chevron">{{ expanded[item.key] ? '−' : '+' }}</text>
        </view>
        <view v-if="expanded[item.key]" class="v2-help__answer">
          <text class="v2-help__a">{{ item.answer }}</text>
          <view class="v2-help__answer-actions">
            <text class="v2-help__ask feige-press" @tap="askAbout(item)">{{ t('mini.help.askThis') }}</text>
          </view>
        </view>
      </view>
    </view>

    <view class="v2-help__contact">
      <text class="v2-help__contact-title">{{ t('mini.help.contactTitle') }}</text>
      <text class="v2-help__contact-body">{{ t('mini.help.contactBody') }}</text>
      <!-- V137 微信客服：仅当 /api/v2/contact-support 返回了 serviceQrMediaId 才渲染（fail-closed 隐藏，
           见 setup 的 loadContactSupport——任何失败都维持隐藏，不渲染空入口）。 -->
      <button v-if="contactQrUrl" class="v2-help__primary feige-press" @tap="openContactSheet">
        {{ t('mini.help.wechatService') }}
      </button>
      <button class="v2-help__ghost feige-press" @tap="openFeedback('')">{{ t('mini.help.submitTicket') }}</button>
      <button class="v2-help__ghost feige-press" @tap="openFeedback('history')">{{ t('mini.help.viewTickets') }}</button>
      <button class="v2-help__ghost feige-press" @tap="openMyReports">{{ t('mini.help.viewReports') }}</button>
    </view>

    <!-- 微信客服二维码弹层：自绘底部弹层（FeigeBottomSheet 壳）而非 showModal——
         showModal 只能放纯文本，承载不了二维码与提示排版。 -->
    <FeigeBottomSheet :visible="contactVisible" :title="t('mini.help.serviceSheetTitle')" show-close
                      @close="contactVisible = false">
      <view class="v2-help__sheet">
        <image v-if="contactQrUrl" class="v2-help__sheet-qr" :src="contactQrUrl" mode="aspectFit"
               show-menu-by-longpress @tap="previewContactQr" />
        <text v-if="contactAnnouncement" class="v2-help__sheet-announcement">{{ contactAnnouncement }}</text>
        <text class="v2-help__sheet-hint">{{ t('mini.help.serviceQrHint') }}</text>
        <text class="v2-help__sheet-hint">{{ t('mini.help.serviceDescHint') }}</text>
        <!-- weapp：H5 长按 <img> 即可识别；weapp 用原生 previewImage 打开大图后长按识别 -->
        <button v-if="isWeapp && contactQrUrl" class="v2-help__sheet-action feige-press" @tap="previewContactQr">
          {{ t('mini.help.servicePreviewAction') }}
        </button>
        <button class="v2-help__ghost v2-help__sheet-close feige-press" @tap="contactVisible = false">
          {{ t('mini.help.serviceClose') }}
        </button>
      </view>
    </FeigeBottomSheet>
  </view>
</template>

<script setup lang="ts">
/**
 * 帮助与客服（M2-3）：FAQ 检索 + 一键工单入口。
 *
 * 产品口径：
 *  - 答案只写产品里真实存在的动作（找回密码、作者中心重提、订单页仲裁、催单/取消、注销）。
 *  - 账号封禁暂不支持自助解封（封禁态无法登录，也没有可核验的租户上下文），答案如实指向
 *    学校管理员/平台公示渠道，不编造客服电话或假 SLA。
 *  - "就这个问题提问"把问题带进反馈表单（query 预填），工单号与管理员回复在「我的反馈」可查。
 *  - 「微信客服」（V137）：读 /api/v2/contact-support 的 GLOBAL 单行配置——只有服务端
 *    返回了 serviceQrMediaId 才渲染入口（fail-closed 隐藏）；点击弹自绘底部弹层展示
 *    二维码（端上经 POST /api/v2/media/download-urls 换签短时效 URL），引导用户长按
 *    识别添加客服并描述问题。weapp 长按识别走 Taro.previewImage 原生查看器。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import FeigeBottomSheet from '../shared/FeigeBottomSheet.vue'
import { getContactSupport } from '../../services/api/support'
import { getMediaDownloadUrls } from '../../services/api/content'

type HelpCategory = 'ACCOUNT' | 'PAYMENT' | 'TRADE' | 'ERRAND' | 'CONTENT'
type ChipValue = '' | HelpCategory

interface HelpItem {
  key: string
  category: HelpCategory
  get question(): string
  get answer(): string
}

const { t } = useMiniI18n()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const keyword = ref('')
const category = ref<ChipValue>('')
const expanded = reactive<Record<string, boolean>>({})

const CATEGORY_CHIPS = computed<Array<{ value: ChipValue; label: string }>>(() => [
  { value: '', label: t('mini.help.all') },
  { value: 'ACCOUNT', label: t('mini.help.catAccount') },
  { value: 'PAYMENT', label: t('mini.help.catPayment') },
  { value: 'TRADE', label: t('mini.help.catTrade') },
  { value: 'ERRAND', label: t('mini.help.catErrand') },
  { value: 'CONTENT', label: t('mini.help.catContent') },
])

const FAQ_ITEMS: HelpItem[] = [
  {
    key: 'account-ban',
    category: 'ACCOUNT',
    get question() { return t('mini.help.q1') },
    get answer() { return t('mini.help.a1') },
  },
  {
    key: 'account-password',
    category: 'ACCOUNT',
    get question() { return t('mini.help.q2') },
    get answer() { return t('mini.help.a2') },
  },
  {
    key: 'payment-pending',
    category: 'PAYMENT',
    get question() { return t('mini.help.q3') },
    get answer() { return t('mini.help.a3') },
  },
  {
    key: 'payment-refund-time',
    category: 'PAYMENT',
    get question() { return t('mini.help.q4') },
    get answer() { return t('mini.help.a4') },
  },
  {
    key: 'trade-refund-rejected',
    category: 'TRADE',
    get question() { return t('mini.help.q5') },
    get answer() { return t('mini.help.a5') },
  },
  {
    key: 'payment-withdraw-failed',
    category: 'PAYMENT',
    get question() { return t('mini.help.q6') },
    get answer() { return t('mini.help.a6') },
  },
  {
    key: 'trade-locked',
    category: 'TRADE',
    get question() { return t('mini.help.q7') },
    get answer() { return t('mini.help.a7') },
  },
  {
    key: 'errand-receipt-code',
    category: 'ERRAND',
    get question() { return t('mini.help.q8') },
    get answer() { return t('mini.help.a8') },
  },
  {
    key: 'errand-rider-late',
    category: 'ERRAND',
    get question() { return t('mini.help.q9') },
    get answer() { return t('mini.help.a9') },
  },
  {
    key: 'content-review',
    category: 'CONTENT',
    get question() { return t('mini.help.q10') },
    get answer() { return t('mini.help.a10') },
  },
  {
    key: 'content-report',
    category: 'CONTENT',
    get question() { return t('mini.help.q11') },
    get answer() { return t('mini.help.a11') },
  },
  {
    key: 'account-delete',
    category: 'ACCOUNT',
    get question() { return t('mini.help.q12') },
    get answer() { return t('mini.help.a12') },
  },
]

const filtered = computed<HelpItem[]>(() => {
  const needle = keyword.value.trim().toLowerCase()
  return FAQ_ITEMS.filter((item) => {
    if (category.value && item.category !== category.value) return false
    if (!needle) return true
    return `${item.question} ${item.answer}`.toLowerCase().includes(needle)
  })
})

function toggle(key: string): void {
  expanded[key] = !expanded[key]
}

/** 反馈分类映射：帮助中心类目 → 契约 FeedbackCreateRequest.category。 */
function feedbackCategoryOf(item: HelpItem): string {
  return item.category === 'CONTENT' ? 'ABUSE' : item.category === 'PAYMENT' ? 'PAYMENT' : 'OTHER'
}

/** 带着问题进入工单：body 预填问题标题，用户在反馈页补充细节 / 订单号。 */
function askAbout(item: HelpItem): void {
  const prefix = t('mini.help.ticketBodyPrefix', { question: item.question })
  void Taro.navigateTo({
    url: `/v2/pages/feedback/index?category=${feedbackCategoryOf(item)}&body=${encodeURIComponent(prefix)}`,
  })
}

function openFeedback(mode: string): void {
  const query = mode === 'history' ? '?focus=history' : ''
  void Taro.navigateTo({ url: `/v2/pages/feedback/index${query}` })
}

/** 举报结果页（M2 残余）：状态与裁决理由直接可查，不必再发一条工单追问。 */
function openMyReports(): void {
  void Taro.navigateTo({ url: '/v2/pages/reports/index' })
}

// ---------------- 微信客服（V137） ----------------

const isWeapp = process.env.TARO_ENV === 'weapp'

/** 二维码签名 URL；空串 = 未配置/换签失败——入口与弹层都以此为准（fail-closed）。 */
const contactQrUrl = ref('')
const contactAnnouncement = ref('')
const contactVisible = ref(false)

/**
 * 拉取客服配置并换签二维码。三步任何一步失败（接口 4xx/5xx、媒体被清理、
 * 批量换签 rejected）都维持空串 = 入口隐藏：引导性能力绝不渲染半截内容，
 * 也不因它把帮助页主体打断（catch 内静默，与启动配置拉取同口径）。
 */
async function loadContactSupport(): Promise<void> {
  try {
    const config = await getContactSupport()
    contactAnnouncement.value = config.announcement ?? ''
    const mediaId = config.serviceQrMediaId
    if (!mediaId) return
    const batch = await getMediaDownloadUrls([mediaId])
    // 互斥且穷尽：不在 urls 里就在 rejected——缺勤即按换签失败处理，不猜 URL。
    const entry = batch.urls?.[mediaId]
    if (!entry?.url) return
    contactQrUrl.value = entry.url
  } catch {
    // 未配置/网络失败/媒体服务不可用：入口隐藏，帮助页其余功能不受影响。
  }
}

function openContactSheet(): void {
  contactVisible.value = true
}

/** weapp 专属：原生大图查看器里长按才能触发微信「识别二维码」。 */
function previewContactQr(): void {
  if (!contactQrUrl.value) return
  void Taro.previewImage({ urls: [contactQrUrl.value] })
}

onMounted(() => {
  void loadContactSupport()
})

defineExpose({
  keyword,
  category,
  expanded,
  filtered,
  CATEGORY_CHIPS,
  toggle,
  askAbout,
  openFeedback,
  openMyReports,
  feedbackCategoryOf,
  contactQrUrl,
  contactAnnouncement,
  contactVisible,
  openContactSheet,
  loadContactSupport,
})
</script>

<style lang="scss">
.v2-help {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__head { display: flex; flex-direction: column; gap: 10rpx; padding: 8rpx 0 18rpx; }
  &__title { font-size: calc(38rpx * var(--feige-font-scale, 1)); font-weight: 700; }
  &__subtitle { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__search {
    margin-top: 10rpx; height: 84rpx; padding: 0 26rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); font-size: calc(26rpx * var(--feige-font-scale, 1));
  }
  &__chips { width: 100%; white-space: nowrap; margin-bottom: 14rpx; }
  &__chip-row { display: inline-flex; gap: 14rpx; padding: 4rpx 2rpx 8rpx; }
  &__chip {
    display: flex; align-items: center; height: 60rpx; padding: 0 26rpx; border-radius: 34rpx;
    background: var(--feige-surface-muted);
    text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
    &--on { background: var(--feige-text); text { color: var(--feige-bg); font-weight: 600; } }
  }
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__card {
    background: var(--feige-surface); border-radius: var(--feige-radius-lg);
    padding: 4rpx 24rpx;
  }
  &__question { display: flex; align-items: center; gap: 16rpx; padding: 24rpx 0; }
  &__q { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; line-height: 1.5; }
  &__chevron { flex-shrink: 0; font-size: 36rpx; color: var(--feige-text-tertiary); } /* a11y:fixed: 折叠箭头图标固定 */
  &__answer { padding: 0 0 22rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__a { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.7; }
  &__answer-actions { display: flex; justify-content: flex-end; }
  &__ask { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__empty { padding: 60rpx 8rpx; display: flex; flex-direction: column; gap: 12rpx; }
  &__empty-title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__empty-body { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__contact {
    margin-top: 36rpx; padding: 28rpx 24rpx; border-radius: var(--feige-radius-lg);
    background: var(--feige-surface-muted); display: flex; flex-direction: column; gap: 14rpx;
  }
  &__contact-title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; }
  &__contact-body { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__primary {
    margin-top: 8rpx; height: 88rpx; line-height: 88rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-primary); color: var(--feige-accent-contrast);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
  }
  &__ghost {
    height: 80rpx; line-height: 80rpx; border-radius: var(--feige-radius-full);
    background: transparent; color: var(--feige-text-secondary);
    font-size: calc(25rpx * var(--feige-font-scale, 1));
    &::after { border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-full); }
  }
}

/* V137 微信客服弹层（FeigeBottomSheet 壳内的内容区） */
.v2-help__sheet {
  display: flex; flex-direction: column; align-items: center; gap: 14rpx;
  padding: 10rpx 0 6rpx;
}
.v2-help__sheet-qr {
  width: 380rpx; height: 380rpx; border-radius: var(--feige-radius-lg);
  background: var(--feige-surface-muted);
}
.v2-help__sheet-announcement {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
  color: var(--feige-text); text-align: center; line-height: 1.6;
}
.v2-help__sheet-hint {
  font-size: calc(23rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary); text-align: center; line-height: 1.6;
}
.v2-help__sheet-action {
  width: 100%; height: 84rpx; line-height: 84rpx; border-radius: var(--feige-radius-full);
  background: var(--feige-primary); color: var(--feige-accent-contrast);
  font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600;
  &::after { border: 0; }
}
.v2-help__sheet-close {
  width: 100%; margin-bottom: 4rpx;
}
</style>
