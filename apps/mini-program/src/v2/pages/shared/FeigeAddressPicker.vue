<template>
  <FeigeBottomSheet :visible="visible" :title="mode === 'form' ? (editingId ? t('mini.addressBook.editTitle') : t('mini.addressBook.addTitle')) : t('mini.common.addressBook')" @close="close">
    <view class="v2-addr">
      <!-- 列表态：搜索 + 左滑置顶/删除 + 点选回填（对标美团跑腿"地址簿"面板） -->
      <template v-if="mode === 'list'">
        <view class="v2-addr__search">
          <view class="feige-i feige-i-search-gray v2-addr__search-icon" />
          <input v-model="search"
            cursor-spacing="20"
            class="v2-addr__search-input"
            :placeholder="t('mini.addressBook.searchPlaceholder')"
            placeholder-class="v2-addr__ph"
          />
        </view>

        <scroll-view scroll-y class="v2-addr__scroll">
          <view v-if="loadError && entries.length === 0" class="v2-addr__phase">
            <text class="v2-addr__phase-text">{{ loadError }}</text>
            <button class="v2-addr__phase-retry" @tap="load">{{ t('mini.common.retry') }}</button>
          </view>
          <view v-else-if="loading && entries.length === 0" class="v2-addr__phase">
            <text class="v2-addr__phase-text">{{ t('mini.tpl.loading-addresses') }}</text>
          </view>
          <view v-else-if="filtered.length === 0" class="v2-addr__phase">
            <text class="v2-addr__phase-text">{{ search ? t('mini.tpl.no-matching-address') : t('mini.tpl.no-saved-addresses-add-one') }}</text>
          </view>

          <template v-else>
            <text class="v2-addr__tip">{{ t('mini.addressBook.leftSwipeTip') }}</text>
            <view v-for="entry in filtered" :key="entry.id" class="v2-addr__item">
              <view class="v2-addr__actions">
                <text v-if="!entry.isDefault" class="v2-addr__action v2-addr__action--pin feige-press" @tap.stop="pin(entry)">{{ t('mini.common.pin') }}</text>
                <text class="v2-addr__action v2-addr__action--del feige-press" @tap.stop="remove(entry)">{{ t('mini.common.delete') }}</text>
              </view>
              <view
                class="v2-addr__row"
                :class="{ 'v2-addr__row--open': swipedId === entry.id }"
                @touchstart="touchStart"
                @touchmove="touchMove"
                @touchend="touchEnd(entry)"
                @tap="tapRow(entry)"
              >
                <view class="v2-addr__avatar">{{ avatarChar(entry) }}</view>
                <view class="v2-addr__body">
                  <view class="v2-addr__point-line">
                    <text class="v2-addr__point">{{ entry.pointName }}</text>
                    <text v-if="entry.isDefault" class="v2-addr__default">{{ t('mini.common.default') }}</text>
                  </view>
                  <text class="v2-addr__sub">{{ subOf(entry) }}</text>
                </view>
                <text class="v2-addr__edit feige-press" @tap.stop="openEdit(entry)">{{ t('mini.common.edit') }}</text>
              </view>
            </view>
          </template>
        </scroll-view>

        <button class="v2-addr__add" :disabled="working" @tap="openCreate">{{ t('mini.tpl.new-address') }}</button>
        <button class="v2-addr__manage" :disabled="working" @tap="openManage">{{ t('mini.tpl.manage-addresses') }}</button>
      </template>

      <!-- 表单态：地点必填，其余选填；编辑时电话留空 = 保留原号（响应只有脱敏形态） -->
      <template v-else>
        <view class="v2-addr-form">
          <view class="v2-addr-form__field">
            <text class="v2-addr-form__label">{{ t('mini.tpl.address') }}<i class="v2-addr-form__req">*</i></text>
            <input v-model="form.pointName"
              cursor-spacing="20"
              class="v2-addr-form__input"
              :placeholder="t('mini.tpl.e-g-building-8-building-1-parcel-locker')"
              placeholder-class="v2-addr__ph"
              :maxlength="120"
            />
          </view>
          <view class="v2-addr-form__field">
            <text class="v2-addr-form__label">{{ t('mini.tpl.door-number') }}</text>
            <input v-model="form.doorDetail"
              cursor-spacing="20"
              class="v2-addr-form__input"
              :placeholder="t('mini.tpl.unit-floor-door-number-e-g-unit-2-room-1302')"
              placeholder-class="v2-addr__ph"
              :maxlength="120"
            />
          </view>
          <view class="v2-addr-form__field">
            <text class="v2-addr-form__label">{{ t('mini.tpl.contact') }}</text>
            <input v-model="form.contactName"
              cursor-spacing="20"
              class="v2-addr-form__input"
              :placeholder="t('mini.tpl.contact-name-optional')"
              placeholder-class="v2-addr__ph"
              :maxlength="32"
            />
          </view>
          <view class="v2-addr-form__field">
            <text class="v2-addr-form__label">{{ t('mini.tpl.phone') }}</text>
            <input v-model="form.phone"
              cursor-spacing="20"
              class="v2-addr-form__input"
              type="number"
              :placeholder="editingId ? t('mini.tpl.leave-blank-to-keep-the-current-number-enter-a-n') : t('mini.tpl.phone-optional')"
              placeholder-class="v2-addr__ph"
              :maxlength="20"
            />
          </view>
          <view class="v2-addr-form__default">
            <text class="v2-addr-form__default-label">{{ t('mini.tpl.set-as-default-address') }}</text>
            <text
              class="v2-addr-form__default-toggle"
              :class="{ 'v2-addr-form__default-toggle--on': form.isDefault }"
              @tap="form.isDefault = !form.isDefault"
            >{{ form.isDefault ? t('mini.tpl.pinned') : t('mini.tpl.not-pinned') }}</text>
          </view>
          <text v-if="formError" class="v2-addr-form__error">{{ formError }}</text>
          <button class="v2-addr-form__save" :disabled="working" @tap="save">
            {{ working ? t('mini.tpl.saving') : t('mini.tpl.save-and-use') }}
          </button>
          <button class="v2-addr-form__back" :disabled="working" @tap="backToList">{{ t('mini.tpl.back-to-addresses') }}</button>
        </view>
      </template>
    </view>
  </FeigeBottomSheet>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import {
  createAddress,
  deleteAddress,
  listAddresses,
  pinAddress,
  updateAddress,
  useAddress,
  type AddressBookEntry,
} from '../../services/api/trade'
import { errorTextOf } from '../../pages/shared/page-utils'
import { V2ApiError } from '../../services/api/client'
import FeigeBottomSheet from '../../pages/shared/FeigeBottomSheet.vue'
import { useMiniI18n } from '../../i18n'

/**
 * 地址簿选择器（V70，对标美团跑腿"地址簿"面板的交互骨架，配色/组件走本仓库设计令牌）：
 *  - 点选行 = 选中该地址（fire useAddress 触达 lastUsedAt，常用地址自然浮前）并 emit 给宿主回填；
 *  - 行内左滑露出 置顶/删除；置顶 = 设为默认地址；删除软删且幂等；
 *  - 内联表单承载新增/编辑（保存并使用），电话只显脱敏形态，编辑留空 = 保留原号码；
 *  - 服务端口径（默认位/上限 50/排序）不在前端复刻，列表按响应顺序原样渲染。
 */
const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ close: []; select: [entry: AddressBookEntry] }>()

const { t } = useMiniI18n()

const entries = ref<AddressBookEntry[]>([])
const loaded = ref(false)
const loading = ref(false)
const loadError = ref('')
const search = ref('')
const working = ref(false)

const mode = ref<'list' | 'form'>('list')
const editingId = ref<string | null>(null)
const form = ref({ pointName: '', doorDetail: '', contactName: '', phone: '', isDefault: false })
const formError = ref('')

/** 左滑态：同一时刻至多一行展开；重新打开弹层时收敛。 */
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

watch(() => props.visible, (nowVisible) => {
  if (!nowVisible) return
  swipedId.value = null
  backToList()
  void refresh()
})

function close(): void {
  emit('close')
}

async function refresh(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const page = await listAddresses()
    entries.value = page.items
    loaded.value = true
  } catch (cause) {
    loadError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-addresses-retry'))
  } finally {
    loading.value = false
  }
}

const load = (): void => {
  void refresh()
}

// ---------- 选择与行内动作 ----------

function tapRow(entry: AddressBookEntry): void {
  // 已展开的行第一击先收起，防止误触选中
  if (swipedId.value === entry.id) {
    swipedId.value = null
    return
  }
  select(entry)
}

function select(entry: AddressBookEntry): void {
  // 触达 lastUsedAt 是排序事实，失败不影响选择主流程
  void useAddress(entry.id).catch(() => undefined)
  swipedId.value = null
  emit('select', entry)
}

async function pin(entry: AddressBookEntry): Promise<void> {
  if (working.value) return
  working.value = true
  try {
    const pinned = await pinAddress(entry.id)
    entries.value = entries.value.map((item) => (item.id === pinned.id ? pinned
      : { ...item, isDefault: false }))
    swipedId.value = null
  } catch (cause) {
    formError.value = ''
    uniShowToast(errorTextOf(cause, t('mini.tpl.failed-to-pin-try-again-later')))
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
    uniShowToast(errorTextOf(cause, t('mini.tpl.failed-to-delete-try-again-later')))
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
  // 垂直滚动优先：纵向位移大于横向时不劫持手势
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

/**
 * 跳独立管理页（地址簿全量管理：搜索/批量置顶删除/编辑）。
 * 先收起弹层再跳：返回后用户重开弹层时 visible 翻转触发 refresh，拿到管理后的最新列表。
 */
function openManage(): void {
  swipedId.value = null
  emit('close')
  void Taro.navigateTo({ url: '/v2/pages-trade/address-book/index' })
}

function openEdit(entry: AddressBookEntry): void {
  editingId.value = entry.id
  // 电话不回填明文（响应只有脱敏形态）：留空 = 保留原号码，placeholder 说明这一点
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
    const saved = editingId.value
      ? await updateAddress(editingId.value, body)
      : await createAddress(body)
    await refresh()
    mode.value = 'list'
    // "保存并使用"：保存成功即按选中新地址处理（含 lastUsedAt 触达与回填）
    select(saved)
  } catch (cause) {
    formError.value = saveErrorTextOf(cause)
  } finally {
    working.value = false
  }
}

function saveErrorTextOf(cause: unknown): string {
  const code = cause instanceof V2ApiError ? cause.code : ''
  if (code === 'QUOTA_EXCEEDED') return t('mini.tpl.address-book-holds-at-most-50-entries-delete-unu')
  if (code === 'CONFLICT') return t('mini.tpl.address-changed-return-to-the-list-and-retry')
  return errorTextOf(cause, t('mini.tpl.save-failed-try-again-later'))
}

function uniShowToast(title: string): void {
  feigeToast(title)
}

// ---------- 展示 ----------

function avatarChar(entry: AddressBookEntry): string {
  return (entry.contactName ?? entry.pointName).trim().charAt(0).toUpperCase() || t('mini.tpl.address-fallback')
}

function subOf(entry: AddressBookEntry): string {
  const parts = [entry.contactName, entry.phoneMasked, entry.doorDetail].filter(Boolean)
  return parts.join('  ')
}
</script>

<style lang="scss">
.v2-addr {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
  min-height: 480rpx;

  &__search {
    display: flex;
    align-items: center;
    gap: 12rpx;
    height: 76rpx;
    padding: 0 26rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-full);
  }
  &__search-icon { width: 30rpx; height: 30rpx; flex-shrink: 0; }
  &__search-input {
    flex: 1;
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
  }
  &__ph { color: var(--feige-text-placeholder); }

  &__scroll { max-height: 56vh; }

  &__tip {
    display: block;
    padding: 8rpx 6rpx 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }

  &__item {
    position: relative;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    overflow: hidden;
  }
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
    /* 软色底口径与论坛动作钮一致（feige-button--danger / chip 同族），不用饱和填充 */
    &--pin { background: var(--feige-primary-soft); color: var(--feige-primary); }
    &--del { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
  }
  &__row {
    position: relative;
    display: flex;
    align-items: center;
    gap: 20rpx;
    padding: 22rpx 20rpx;
    background: var(--feige-surface);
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
    /* 论坛头像同款单色口径：中性灰底 + 次要文字色，无渐变无着色 */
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
  &__edit {
    flex-shrink: 0;
    padding: 8rpx 12rpx;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }

  &__phase {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 20rpx;
    padding: 70rpx 20rpx;
  }
  &__phase-text {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    text-align: center;
    line-height: 1.6;
  }
  &__phase-retry {
    margin: 0;
    padding: 0 48rpx;
    height: 72rpx;
    line-height: 72rpx;
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
  }

  &__add {
    height: 88rpx;
    line-height: 88rpx;
    /* 主行动：CTA 蓝胶囊（与表单"保存并使用"同口径） */
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); opacity: 0.92; }
    &[disabled] { opacity: 0.35; color: var(--feige-on-cta); }
  }
  &__manage {
    height: 72rpx;
    line-height: 72rpx;
    background: transparent;
    color: var(--feige-text-secondary);
    border: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
    &:active { opacity: 0.6; }
  }
}

.v2-addr-form {
  display: flex;
  flex-direction: column;
  gap: 22rpx;
  padding-top: 6rpx;

  &__field { display: flex; flex-direction: column; gap: 10rpx; }
  &__label {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text);
  }
  &__req {
    font-style: normal;
    color: var(--feige-danger-text);
    margin-left: 6rpx;
  }
  &__input {
    height: 84rpx;
    padding: 0 26rpx;
    background: var(--feige-field-bg);
    border: 2rpx solid transparent;
    border-radius: var(--feige-radius-md);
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
  &__default-label {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
  }
  &__default-toggle {
    padding: 10rpx 28rpx;
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    border: 2rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &--on {
      background: var(--feige-primary-soft);
      border-color: var(--feige-primary);
      color: var(--feige-primary);
    }
  }
  &__error {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text);
    line-height: 1.5;
  }
  &__save {
    height: 88rpx;
    line-height: 88rpx;
    /* 论坛 composer 发布键同口径：CTA 蓝、零光晕；禁用灰底灰字而不是压透明度 */
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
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
