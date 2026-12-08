<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-abk">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- 公共页头（FeigeTopbar）：全站二级页统一 88rpx 高 / 32rpx 居中标题 -->
    <FeigeTopbar :title="t('mini.common.addressBook')" />
    <view class="v2-abk__head">
      <text class="v2-abk__lead">{{ t('mini.addressBook.sub') }}</text>
    </view>

    <view class="v2-abk__search">
      <view class="feige-i feige-i-search-gray v2-abk__search-icon" />
      <input v-model="search" cursor-spacing="20" class="v2-abk__search-input" :placeholder="t('mini.addressBook.searchPlaceholder')" placeholder-class="v2-abk__ph" />
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <FeigeErrorPhase v-if="loadError && entries.length === 0" :text="loadError" @retry="load" />
    <FeigeSkeleton v-else-if="loading && entries.length === 0" />
    <FeigeEmpty
      v-else-if="filtered.length === 0"
      icon="feige-i-home-gray"
      :title="search ? t('mini.tpl.no-matching-address') : t('mini.tpl.no-saved-addresses-yet')"
      :copy="search ? t('mini.tpl.try-another-keyword') : t('mini.tpl.add-a-saved-address-to-fill-it-in-one-tap')"
    />

    <view v-else class="v2-abk__list">
      <view v-for="entry in filtered" :key="entry.id" class="v2-abk__item">
        <view class="v2-abk__actions">
          <text v-if="!entry.isDefault" class="v2-abk__action v2-abk__action--pin feige-press" @tap.stop="pin(entry)">{{ t('mini.common.pin') }}</text>
          <text class="v2-abk__action v2-abk__action--del feige-press" @tap.stop="remove(entry)">{{ t('mini.common.delete') }}</text>
        </view>
        <view
          class="v2-abk__row feige-press"
          :class="{ 'v2-abk__row--open': swipedId === entry.id }"
          @touchstart="touchStart"
          @touchmove="touchMove"
          @touchend="touchEnd(entry)"
          @tap="tapRow(entry)"
        >
          <view class="v2-abk__avatar">{{ avatarChar(entry) }}</view>
          <view class="v2-abk__body">
            <view class="v2-abk__point-line">
              <text class="v2-abk__point">{{ entry.pointName }}</text>
              <text v-if="entry.isDefault" class="v2-abk__default">{{ t('mini.common.default') }}</text>
            </view>
            <text class="v2-abk__sub">{{ subOf(entry) }}</text>
          </view>
          <view class="feige-i feige-i-chevron-grayLight v2-abk__chevron" />
        </view>
      </view>
    </view>

    <!-- 表单态：地点必填；编辑时电话留空 = 保留原号（响应只有脱敏形态） -->
    <view v-if="mode === 'form'" class="v2-abk-form">
      <view class="v2-abk-form__field">
        <text class="v2-abk-form__label">{{ t('mini.tpl.address') }}<i class="v2-abk-form__req">*</i></text>
        <input v-model="form.pointName" cursor-spacing="20" class="v2-abk-form__input" :placeholder="t('mini.tpl.e-g-building-8-building-1-parcel-locker')" placeholder-class="v2-abk__ph" :maxlength="120" />
      </view>
      <view class="v2-abk-form__field">
        <text class="v2-abk-form__label">{{ t('mini.tpl.door-number') }}</text>
        <input v-model="form.doorDetail" cursor-spacing="20" class="v2-abk-form__input" :placeholder="t('mini.tpl.unit-floor-door-number-e-g-unit-2-room-1302')" placeholder-class="v2-abk__ph" :maxlength="120" />
      </view>
      <view class="v2-abk-form__field">
        <text class="v2-abk-form__label">{{ t('mini.tpl.contact') }}</text>
        <input v-model="form.contactName" cursor-spacing="20" class="v2-abk-form__input" :placeholder="t('mini.tpl.contact-name-optional')" placeholder-class="v2-abk__ph" :maxlength="32" />
      </view>
      <view class="v2-abk-form__field">
        <text class="v2-abk-form__label">{{ t('mini.tpl.phone') }}</text>
        <input v-model="form.phone" cursor-spacing="20" class="v2-abk-form__input" type="number" :placeholder="editingId ? t('mini.tpl.leave-blank-to-keep-the-current-number-enter-a-n') : t('mini.tpl.phone-optional')" placeholder-class="v2-abk__ph" :maxlength="20" />
      </view>
      <view class="v2-abk-form__default">
        <text class="v2-abk-form__default-label">{{ t('mini.tpl.set-as-default-address') }}</text>
        <text class="v2-abk-form__default-toggle" :class="{ 'v2-abk-form__default-toggle--on': form.isDefault }" @tap="form.isDefault = !form.isDefault">{{ form.isDefault ? t('mini.tpl.pinned') : t('mini.tpl.not-pinned') }}</text>
      </view>
      <text v-if="formError" class="v2-abk-form__error">{{ formError }}</text>
      <button class="v2-abk-form__save feige-press" :disabled="working" @tap="save">{{ working ? t('mini.tpl.saving') : t('mini.tpl.save') }}</button>
      <button class="v2-abk-form__back feige-press" :disabled="working" @tap="backToList">{{ t('mini.tpl.back-to-addresses') }}</button>
    </view>
    <!-- ══════ 业务芯 end ══════ -->

    <!-- ══════ 底部壳（低代码可配区） start ══════ -->
    <button v-else class="v2-abk__add feige-press" :disabled="working" @tap="openCreate">{{ t('mini.tpl.new-address') }}</button>
    <!-- ══════ 底部壳 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast, withSubmitFeedback } from '../../shared/toast'
import {
  createAddress,
  deleteAddress,
  listAddresses,
  pinAddress,
  updateAddress,
  type AddressBookEntry,
} from '../../services/api/trade'
import { errorTextOf } from '../../pages/shared/page-utils'
import { V2ApiError } from '../../services/api/client'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * 地址簿管理页（V70，美团"我的地址"对应位）：与 FeigeAddressPicker 同一套服务端口径
 * （默认位/上限 50/软删/电话脱敏），区别只在——这是纯管理视图，点行进编辑而不是选中回填。
 * 保存不触发 useAddress：管理动作不产生"最近使用"排序事实。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.common.addressBook')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const entries = ref<AddressBookEntry[]>([])
const loading = ref(false)
const loadError = ref('')
const search = ref('')
const working = ref(false)

const mode = ref<'list' | 'form'>('list')
const editingId = ref<string | null>(null)
const form = ref({ pointName: '', doorDetail: '', contactName: '', phone: '', isDefault: false })
const formError = ref('')

const swipedId = ref<string | null>(null)
let touchStartX = 0
let touchStartY = 0
let touchDeltaX = 0

const filtered = computed(() => {
  const keyword = search.value.trim().toLowerCase()
  if (!keyword) return entries.value
  return entries.value.filter((entry) =>
    [entry.pointName, entry.doorDetail, entry.contactName, entry.phoneMasked]
      .some((field) => (field ?? '').toLowerCase().includes(keyword)))
})

load()

async function load(): Promise<void> {
  const isRefresh = entries.value.length > 0
  loading.value = true
  loadError.value = ''
  try {
    const page = await listAddresses()
    entries.value = page.items
  } catch (cause) {
    loadError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-addresses-retry'))
    // 二次刷新（已有列表）失败时 toast 提示，不静默吞错
    if (isRefresh) toast(t('mini.tpl.failed-to-refresh-list'))
  } finally {
    loading.value = false
  }
}

// ---------- 行内动作 ----------

function tapRow(entry: AddressBookEntry): void {
  if (swipedId.value === entry.id) {
    swipedId.value = null
    return
  }
  openEdit(entry)
}

async function pin(entry: AddressBookEntry): Promise<void> {
  if (working.value) return
  working.value = true
  try {
    await pinAddress(entry.id)
    swipedId.value = null
    // pin 改变服务端默认位排序，重新拉取保证列表顺序与服务端一致
    await load()
  } catch (cause) {
    toast(errorTextOf(cause, t('mini.tpl.failed-to-pin-try-again-later')))
  } finally {
    working.value = false
  }
}

async function remove(entry: AddressBookEntry): Promise<void> {
  if (working.value) return
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.delete-address') },
    content: t('mini.tpl.delete-p1-this-cannot-be-undone', { p1: (entry.pointName) }),
    confirmText: t('mini.common.delete'),
    get cancelText() { return t('mini.enums.data.not-now') },
    confirmColor: '#ed4956',
  })
  if (!confirmed.confirm) return
  working.value = true
  try {
    await deleteAddress(entry.id)
    entries.value = entries.value.filter((item) => item.id !== entry.id)
    swipedId.value = null
  } catch (cause) {
    toast(errorTextOf(cause, t('mini.tpl.failed-to-delete-try-again-later')))
  } finally {
    working.value = false
  }
}

// ---------- 左滑手势 ----------

type TouchPoint = { clientX?: number; clientY?: number }
type TouchLike = { touches?: ArrayLike<TouchPoint> }

function touchStart(event: TouchLike): void {
  const point = event.touches?.[0]
  touchStartX = point?.clientX ?? 0
  touchStartY = point?.clientY ?? 0
  touchDeltaX = 0
}

function touchMove(event: TouchLike): void {
  const point = event.touches?.[0]
  if (!point) return
  const deltaX = (point.clientX ?? 0) - touchStartX
  const deltaY = (point.clientY ?? 0) - touchStartY
  if (Math.abs(deltaY) > Math.abs(deltaX)) return
  touchDeltaX = deltaX
}

function touchEnd(entry: AddressBookEntry): void {
  if (touchDeltaX < -40) {
    swipedId.value = entry.id
  } else if (touchDeltaX > 30) {
    swipedId.value = null
  }
  touchDeltaX = 0
}

// ---------- 表单 ----------

function openCreate(): void {
  editingId.value = null
  form.value = { pointName: '', doorDetail: '', contactName: '', phone: '', isDefault: entries.value.length === 0 }
  formError.value = ''
  mode.value = 'form'
}

function openEdit(entry: AddressBookEntry): void {
  editingId.value = entry.id
  form.value = {
    pointName: entry.pointName,
    doorDetail: entry.doorDetail ?? '',
    contactName: entry.contactName ?? '',
    phone: '',
    isDefault: entry.isDefault,
  }
  formError.value = ''
  mode.value = 'form'
}

function backToList(): void {
  mode.value = 'list'
  formError.value = ''
}

async function save(): Promise<void> {
  if (working.value) return
  const pointName = form.value.pointName.trim()
  if (!pointName) {
    formError.value = t('mini.tpl.please-enter-a-place-name')
    return
  }
  const phone = form.value.phone.trim()
  if (phone && !/^[0-9]{5,20}$/.test(phone)) {
    formError.value = t('mini.tpl.phone-must-be-5-20-digits')
    return
  }
  working.value = true
  formError.value = ''
  const body = {
    pointName,
    ...(form.value.doorDetail.trim() ? { doorDetail: form.value.doorDetail.trim() } : {}),
    ...(form.value.contactName.trim() ? { contactName: form.value.contactName.trim() } : {}),
    ...(phone ? { phone } : {}),
    isDefault: form.value.isDefault,
  }
  try {
    // 提交反馈统一通道：showLoading(mask) 防双击，finally hideLoading 兜底（新建/编辑同路）
    await withSubmitFeedback(async () => {
      if (editingId.value) await updateAddress(editingId.value, body)
      else await createAddress(body)
    })
    await load()
    backToList()
  } catch (cause) {
    const code = cause instanceof V2ApiError ? cause.code : ''
    if (code === 'QUOTA_EXCEEDED') formError.value = t('mini.tpl.address-book-holds-at-most-50-entries-delete-unu')
    else if (code === 'CONFLICT') formError.value = t('mini.tpl.address-changed-return-to-the-list-and-retry')
    else formError.value = errorTextOf(cause, t('mini.tpl.save-failed-try-again-later'))
  } finally {
    working.value = false
  }
}

function toast(title: string): void {
  feigeToast(title)
}

// ---------- 展示 ----------

function avatarChar(entry: AddressBookEntry): string {
  return (entry.contactName ?? entry.pointName).trim().charAt(0).toUpperCase() || t('mini.tpl.address-fallback')
}

function subOf(entry: AddressBookEntry): string {
  return [entry.contactName, entry.phoneMasked, entry.doorDetail].filter(Boolean).join('  ')
}
</script>

<style lang="scss">
.v2-abk {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 0 28rpx calc(80rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 24rpx;

  &__head { display: flex; flex-direction: column; gap: 10rpx; }
  /* 页头说明段落：必须折行（文案 30+ 字，单行会被省略号截掉一半）。
     7.补.79：这里原本也叫 &__sub，与行内副文案 &__sub（24rpx + nowrap + ellipsis）
     撞成同一个选择器 .v2-abk__sub，后定义的那条胜出 → 页头被截成一行且字号被压到 24rpx
     （360 宽实测 scrollWidth 456 / clientWidth 332）。改名 __lead 隔离两种角色。 */
  &__lead { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }

  &__search {
    display: flex;
    align-items: center;
    gap: 12rpx;
    height: 84rpx;
    padding: 0 28rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-full);
    position: relative;
  }
  &__search-icon { width: 30rpx; height: 30rpx; flex-shrink: 0; }
  /* Taro 的 input 外壳在 flex 容器里没有固有高度，会塌成 0（点了才有光标的空条）；
     搜索框必须显式给高度，字号与全站搜索框统一 28rpx。 */
  &__search-input {
    flex: 1; min-width: 0; height: 84rpx;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
  }
  &__ph { color: var(--feige-text-placeholder); }

  &__list { display: flex; flex-direction: column; }
  &__item { position: relative; overflow: hidden; }
  &__actions {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    display: flex;
    align-items: stretch;
  }
  &__action {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 118rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &--pin { background: var(--feige-primary-soft); color: var(--feige-primary); }
    &--del { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
  }
  &__row {
    position: relative;
    display: flex;
    align-items: center;
    gap: 20rpx;
    padding: 24rpx 8rpx;
    background: var(--feige-surface);
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    transition: transform 0.18s ease;
    &--open { transform: translateX(-236rpx); }
  }
  &__avatar {
    width: 76rpx;
    height: 76rpx;
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 50%;
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    font-size: calc(32rpx * var(--feige-font-scale, 1));
    font-weight: 700;
  }
  &__body {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 6rpx;
  }
  &__point-line { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__point {
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  &__default {
    flex-shrink: 0;
    padding: 2rpx 14rpx;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
  }
  &__sub {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  &__chevron { width: 28rpx; height: 28rpx; flex-shrink: 0; }

  &__add {
    height: 84rpx;
    line-height: 84rpx;
    text-align: center;
    padding: 0 40rpx;
    box-sizing: border-box;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
}

.v2-abk-form {
  display: flex;
  flex-direction: column;
  gap: 22rpx;
  padding: 8rpx 0;
  background: transparent;

  &__field { display: flex; flex-direction: column; gap: 10rpx; }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__req { font-style: normal; color: var(--feige-danger-text); margin-left: 6rpx; }
  &__input {
    height: 80rpx;
    padding: 0;
    background: transparent;
    border: 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    border-radius: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    box-sizing: border-box;
    color: var(--feige-text);
  }
  &__default {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 4rpx 6rpx;
  }
  &__default-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__default-toggle {
    padding: 10rpx 28rpx;
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &--on {
      background: var(--feige-text);
      color: var(--feige-bg);
    }
  }
  &__error {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text);
    line-height: 1.5;
  }
  &__save {
    height: 84rpx;
    line-height: 84rpx;
    text-align: center;
    padding: 0 40rpx;
    box-sizing: border-box;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); transform: none; }
  }
  &__back {
    height: 80rpx;
    line-height: 80rpx;
    background: transparent;
    color: var(--feige-text-secondary);
    border: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
  }
}
</style>
