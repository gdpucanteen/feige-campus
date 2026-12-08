<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-adl">
    <!-- 顶部：只在排序模式出现；平铺态没有任何管理痕迹（不昭示身份） -->
    <view v-if="sortMode" class="v2-adl__bar">
      <text class="v2-adl__hint">{{ t('mini.tpl.holding-to-drag') }}</text>
      <view class="v2-adl__bar-actions">
        <view class="v2-adl__bar-exit feige-press" @tap="exitSort">{{ t('mini.tpl.exit-sort') }}</view>
        <view
          class="v2-adl__bar-save feige-press"
          :class="{ 'v2-adl__bar-save--busy': saving }"
          @tap="saving ? undefined : saveSort()"
        >{{ saving ? t('mini.common.saving') : t('mini.tpl.save-sort') }}</view>
      </view>
    </view>

    <view v-if="state === 'loading'" class="v2-adl__tip">{{ t('mini.common.loading') }}</view>
    <view v-else-if="state === 'forbidden'" class="v2-adl__tip">{{ t('mini.tpl.no-permission') }}</view>
    <view v-else-if="state === 'error'" class="v2-adl__tip feige-press" @tap="load">{{ errorText }}</view>
    <view v-else-if="items.length === 0" class="v2-adl__tip">{{ t('mini.tpl.no-listing-to-sort') }}</view>

    <view v-else class="v2-adl__list">
      <view
        v-for="(item, index) in items"
        :key="item.id"
        class="v2-adl__row"
        :class="{
          'v2-adl__row--dragging': dragIndex === index,
          'v2-adl__row--locked': !item.curatable,
        }"
        :style="dragIndex === index ? 'transform: translate3d(0,' + dragOffset + 'px,0)' : ''"
        @longpress="sortMode ? undefined : enterSort()"
        @touchstart="onTouchStart(index, $event)"
        @touchmove.stop.prevent="onTouchMove($event)"
        @touchend="onTouchEnd"
      >
        <text class="v2-adl__index">{{ index + 1 }}</text>
        <view class="v2-adl__thumb">
          <!-- 失败回退由 FeigeImage 内部三态承接（原 failedThumbs 页面级状态已删） -->
          <FeigeImage v-if="thumbOf(item)" class="v2-adl__thumb-img" :src="thumbOf(item)" mode="aspectFill" />
        </view>
        <view class="v2-adl__main">
          <text class="v2-adl__title">{{ item.title }}</text>
          <text class="v2-adl__price">{{ priceOf(item) }}</text>
        </view>
        <text v-if="!item.curatable" class="v2-adl__tag">{{ t('mini.adminOrders.daily.noDailyAction') }}</text>
        <text v-else-if="sortMode" class="v2-adl__grip">≡</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
/**
 * 二手商品人工排序（P2-3）：管理员把在售商品拖成想要的先后顺序，保存后写 `rank`。
 *
 * 设计要点（都是为了"不昭示管理员身份"+"不卡顿"）：
 * 1. 平铺态与普通列表无异，长按才进入排序模式（长按 = 本项目统一的管理手势）。
 * 2. 排序模式把卡片压成**定高行**（缩略图+标题+价格）：一是拖拽位移计算不需要逐卡测量，
 *    二是行高固定后列表的布局成本与滚动帧率都可控。变高卡片做拖拽要每帧 measure，必然掉帧。
 * 3. 拖动只改本地数组（splice 一次），松手不发请求；保存是一次性整批提交——
 *    边拖边发请求会把"半成品顺序"写进库，别人正好在刷就会看到跳来跳去。
 * 4. 不可编排的行（已锁定/已售出）在拉取时就置灰：服务端只编排 ON_SALE，前端先如实标出来，
 *    免得保存后才发现 applied < requested。
 */
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import {
  adminReorderListings, listListings, type SecondhandListing,
} from '../../services/api/trade'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { can, refreshAbilities } from '../../pages/shared/abilities'
import { showReasonModal } from '../../pages/shared/editable-modal'
import { adminReason } from '../../pages/shared/admin-reasons'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import { formatYuanMinor } from '../../pages/shared/page-utils'

/** 行高（px）：与样式里的 132rpx 同一数值，拖拽位移按它切分下标。 */
const ROW_RPX = 132

interface Row {
  id: string
  title: string
  priceMinor: number
  currency: string
  coverMediaId?: string
  curatable: boolean
}

const { t } = useMiniI18n()
usePageTitle('mini.adminOrders.sortListings')
const state = ref<'loading' | 'ready' | 'error' | 'forbidden'>('loading')
const errorText = ref('')
const items = ref<Row[]>([])
const sortMode = ref(false)
const saving = ref(false)

// 拖拽运行态：只在这三个值之间流转，不参与渲染的额外状态一律不引入
const dragIndex = ref(-1)
const dragOffset = ref(0)
let startY = 0
let lastY = 0

const rowPx = () => {
  const width = 375
  try {
    const info = Taro.getSystemInfoSync()
    return ROW_RPX * ((info.windowWidth || 375) / 750)
  } catch {
    return ROW_RPX * (width / 750)
  }
}

const rowOf = (listing: SecondhandListing): Row => ({
  id: listing.id,
  title: listing.title || '',
  priceMinor: listing.priceAmountMinor ?? 0,
  currency: listing.currency || 'CNY',
  coverMediaId: (listing.mediaIds && listing.mediaIds[0]) || undefined,
  curatable: listing.state === 'ON_SALE',
})

const priceOf = (row: Row): string => {
  // P2 口径：分元换算走共享整数 helper，禁止浮点除法参与金额展示（LA-06）。
  const major = formatYuanMinor(row.priceMinor)
  return row.currency === 'CNY' ? `¥${major}` : `${row.currency} ${major}`
}

const thumbOf = (row: Row): string | null => (row.coverMediaId ? mediaUrlOf(row.coverMediaId) : null)

/** 媒体直链由媒体服务给；拿不到就留空底色（不阻塞列表）。 */
function mediaUrlOf(mediaId: string): string | null {
  try {
    const base = (Taro.getStorageSync('feige.mediaBase') as string) || ''
    return base ? `${base}/${mediaId}` : null
  } catch {
    return null
  }
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    // 拉一页足够：一次编排是手势操作，几十条已覆盖一屏操作量；更多靠"再次进入"续。
    const page = await listListings({ sort: 'CURATED', limit: 40 })
    items.value = (page.items || []).map(rowOf)
    state.value = 'ready'
  } catch (cause) {
    errorText.value = (cause as Error)?.message || t('mini.tpl.load-failed')
    state.value = 'error'
  }
}

function enterSort(): void {
  sortMode.value = true
  dragIndex.value = -1
  dragOffset.value = 0
  try {
    Taro.vibrateShort({ type: 'light' })
  } catch {
    // 震动不可用不影响功能
  }
}

function exitSort(): void {
  sortMode.value = false
  dragIndex.value = -1
  dragOffset.value = 0
  // 退出排序不保存：拖坏了的顺序不应该被记住，重进即回到服务端次序
  void load()
}

function onTouchStart(index: number, event: TouchEvent): void {
  if (!sortMode.value || saving.value) return
  if (!items.value[index]?.curatable) return
  dragIndex.value = index
  dragOffset.value = 0
  startY = event.touches[0]?.clientY ?? 0
  lastY = startY
}

function onTouchMove(event: TouchEvent): void {
  if (dragIndex.value < 0) return
  const y = event.touches[0]?.clientY ?? lastY
  const step = rowPx()
  // 以"跨过多少行"为步进：位移达到一行就换位并重置基准，避免累计误差把顺序拖歪
  while (Math.abs(y - startY) >= step) {
    const dir = y > startY ? 1 : -1
    const from = dragIndex.value
    const to = from + dir
    if (to < 0 || to >= items.value.length) break
    if (!items.value[to]?.curatable) break
    const moved = items.value.splice(from, 1)[0]
    if (!moved) break
    items.value.splice(to, 0, moved)
    dragIndex.value = to
    startY += dir * step
  }
  dragOffset.value = y - startY
  lastY = y
}

function onTouchEnd(): void {
  if (dragIndex.value < 0) return
  dragIndex.value = -1
  dragOffset.value = 0
}

async function saveSort(): Promise<void> {
  const ids = items.value.filter((row) => row.curatable).map((row) => row.id)
  if (ids.length === 0) {
    feigeToast(t('mini.tpl.no-listing-to-sort'))
    return
  }
  const confirmed = await showReasonModal(
    t('mini.tpl.save-sort-title'),
    t('mini.tpl.save-sort-body', { p1: ids.length }),
    t('mini.tpl.admin-reason-editable-hint'),
  )
  if (!confirmed.confirm) return
  saving.value = true
  try {
    const result = await adminReorderListings(ids, confirmed.text || adminReason(t, 'pin'))
    const applied = result?.applied ?? ids.length
    const requested = result?.requested ?? ids.length
    feigeToast(applied === requested
      ? t('mini.tpl.sort-saved', { p1: applied })
      : t('mini.tpl.sort-partial', { p1: applied, p2: requested - applied }))
    sortMode.value = false
    void load()
  } catch (cause) {
    feigeToast((cause as Error)?.message || t('mini.tpl.load-failed'))
    // 保存失败不保留本地脏预览：退出排序模式并重载回服务端次序，避免带着旧拖拽序再次提交
    exitSort()
  } finally {
    saving.value = false
  }
}

useDidShow(() => {
  void bootstrap()
})

/**
 * 进页面先对齐能力再决定能不能留在这里。能力拉取失败时沿用本地缓存（不因此把真正的管理员踢出去），
 * 只有"确定没有 secondhand.review"才退回上一页 —— 拒错人比放进一个空壳页面更难解释。
 */
async function bootstrap(): Promise<void> {
  try {
    await refreshAbilities()
  } catch {
    // 网络/IPC 失败：按本地缓存判断，不在此处改变缓存
  }
  if (!can('secondhand.review')) {
    // 落静态无权限态：H5 直进无历史栈时 navigateBack 退不出去，不能停在 loading 空屏（AI23-01）。
    state.value = 'forbidden'
    feigeToast(t('mini.tpl.no-permission'))
    void backOrHome()
    return
  }
  await load()
}

/** 无权限回退：先回上一页；页面栈为空（H5 直进/分享落地）时兜底切回 feed，不再滞留当前页。 */
async function backOrHome(): Promise<void> {
  await new Promise((resolve) => { setTimeout(resolve, 600) })
  try {
    await Taro.navigateBack()
  } catch {
    await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
  }
}

defineExpose({
  state, errorText, items, sortMode, saving,
  load, enterSort, exitSort, onTouchStart, onTouchMove, onTouchEnd, saveSort,
  rowOf, priceOf, t,
})
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style>
.v2-adl { min-height: 100vh; min-height: 100dvh; background: var(--feige-bg); }
.v2-adl__bar {
  position: sticky; top: 0; z-index: 10;
  display: flex; align-items: center; gap: 16rpx;
  padding: 18rpx 28rpx; background: var(--feige-surface); border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.v2-adl__hint { flex: 1; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-adl__bar-actions { display: flex; gap: 16rpx; }
.v2-adl__bar-exit { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); padding: 8rpx 12rpx; }
.v2-adl__bar-save {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary);
  padding: 8rpx 16rpx;
}
.v2-adl__bar-save--busy { opacity: 0.5; }
.v2-adl__tip { padding: 60rpx 28rpx; text-align: center; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-adl__list { padding: 8rpx 0; }
/* 定高行：拖拽按固定行高切分下标，因此这里的高度必须与脚本里的 ROW_RPX 一致 */
.v2-adl__row {
  display: flex; align-items: center; gap: 16rpx;
  height: 132rpx; padding: 0 28rpx;
  background: var(--feige-bg);
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  will-change: transform;
}
.v2-adl__row--dragging { background: var(--feige-surface-muted); box-shadow: 0 8rpx 24rpx rgba(0, 0, 0, 0.12); z-index: 5; }
.v2-adl__row--locked { opacity: 0.45; }
.v2-adl__index { width: 40rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-adl__thumb { width: 88rpx; height: 88rpx; border-radius: 12rpx; overflow: hidden; background: var(--feige-surface-muted); flex: none; }
.v2-adl__thumb-img { width: 100%; height: 100%; }
.v2-adl__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
.v2-adl__title { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-adl__price { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
.v2-adl__tag { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-adl__grip { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
</style>
