<template>
  <view class="v2-settings">
    <view v-if="state === 'loading'" class="v2-settings__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-settings__phase v2-settings__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-settings__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-settings__body">
      <!-- 私信策略：四档单选；拒绝统一 ACCESS_DENIED，不回带策略名，页面也不承诺"对方能探测到你的设置" -->
      <view class="v2-settings__card">
        <text class="v2-settings__card-title">谁可以私信我</text>
        <view
          v-for="option in DM_OPTIONS"
          :key="option.value"
          class="v2-settings__option"
          :class="{ 'v2-settings__option--active': form.directMessagePolicy === option.value }"
          @tap="() => (form.directMessagePolicy = option.value)"
        >
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ option.label }}</text>
            <text class="v2-settings__option-hint">{{ option.hint }}</text>
          </view>
          <view v-if="form.directMessagePolicy === option.value" class="v2-settings__check">✓</view>
        </view>
      </view>

      <view class="v2-settings__card v2-settings__theme-card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">主题</text>
            <text class="v2-settings__option-hint">选择你浏览校园内容时的显示方式</text>
          </view>
          <text class="v2-settings__theme-state">{{ activeThemeLabel }}</text>
        </view>
        <view class="v2-settings__theme-options">
          <view
            v-for="option in THEME_OPTIONS"
            :key="option.value"
            class="v2-settings__theme-option"
            :class="{ 'v2-settings__theme-option--active': mode === option.value }"
            @tap="chooseTheme(option.value)"
          >
            <view class="v2-settings__theme-preview" :class="`v2-settings__theme-preview--${option.value}`">
              <view class="v2-settings__preview-bar"></view>
              <view class="v2-settings__preview-line v2-settings__preview-line--long"></view>
              <view class="v2-settings__preview-line"></view>
            </view>
            <view class="v2-settings__theme-label-row">
              <text class="v2-settings__theme-label">{{ option.label }}</text>
              <view v-if="mode === option.value" class="v2-settings__check">✓</view>
            </view>
          </view>
        </view>
      </view>

      <!-- 展示类开关：每项一个事实一行；全量 upsert 由服务端读-合并-写保证 -->
      <view class="v2-settings__card">
        <view
          v-for="toggle in TOGGLES"
          :key="toggle.key"
          class="v2-settings__switch-row"
          @tap="() => (form[toggle.key] = !form[toggle.key])"
        >
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ toggle.label }}</text>
          </view>
          <view class="v2-settings__switch" :class="{ 'v2-settings__switch--on': form[toggle.key] }">
            <text>{{ form[toggle.key] ? '开' : '关' }}</text>
          </view>
        </view>
      </view>

      <button class="v2-settings__save" :disabled="phase === 'submitting'" @tap="save">
        {{ phase === 'submitting' ? '保存中…' : '保存设置' }}
      </button>
      <text v-if="saveError" class="v2-settings__save-error">{{ saveError }}</text>
      <text v-else-if="savedAt" class="v2-settings__saved">已保存 · {{ formatDateTime(savedAt) }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：隐私设置（/api/v2/profile-privacy）。
 * 契约事实：directMessagePolicy 的执行点在私信 open/send，NONE 对已存在会话同样生效——
 * 页面如实写进选项提示，不做"仅对新会话生效"的弱化描述。
 * 保存是全量 upsert（读-合并-写由服务端保证，客户端提交完整表单而不是单字段补丁）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { getProfilePrivacy, updateProfilePrivacy } from '../../services/api/identity'
import { useTheme, type ThemeMode } from '../../shared/theme'
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'

type PrivacyForm = {
  directMessagePolicy: 'EVERYONE' | 'VERIFIED_ONLY' | 'FOLLOWERS_ONLY' | 'NONE'
  showFollowingList: boolean
  showFavoritesList: boolean
  showWalletEntry: boolean
  allowSearchIndexing: boolean
  showCampusBadge: boolean
}

const DM_OPTIONS = [
  { value: 'EVERYONE', label: '所有人', hint: '校内任何同学都可以发起私信' },
  { value: 'VERIFIED_ONLY', label: '仅已认证', hint: '只有通过学生认证的同学可以私信我' },
  { value: 'FOLLOWERS_ONLY', label: '仅关注的人', hint: '只有我关注的同学可以私信我' },
  { value: 'NONE', label: '关闭私信', hint: '任何人不能发起会话；已存在的会话也会停止投递' },
] as const

const THEME_OPTIONS: ReadonlyArray<{ value: ThemeMode; label: string }> = [
  { value: 'system', label: '跟随系统' },
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' },
]

const TOGGLES = [
  { key: 'showFollowingList', label: '公开我的关注列表' },
  { key: 'showFavoritesList', label: '公开我的收藏' },
  { key: 'showWalletEntry', label: '公开钱包入口' },
  { key: 'allowSearchIndexing', label: '允许被搜索到' },
  { key: 'showCampusBadge', label: '展示校园徽章' },
] as const

const state = ref<PagePhase>('loading')
const phase = computed(() => state.value)
const errorText = ref('')
const saveError = ref('')
const savedAt = ref('')
const form = reactive<PrivacyForm>({
  directMessagePolicy: 'EVERYONE',
  showFollowingList: true,
  showFavoritesList: true,
  showWalletEntry: true,
  allowSearchIndexing: true,
  showCampusBadge: true,
})
const { mode, setTheme } = useTheme()
const activeThemeLabel = computed(() => THEME_OPTIONS.find((option) => option.value === mode.value)?.label ?? '跟随系统')

function chooseTheme(value: ThemeMode): void {
  setTheme(value)
}

function fillFromServer(value: Partial<PrivacyForm> & Record<string, unknown>): void {
  form.directMessagePolicy = value.directMessagePolicy ?? 'EVERYONE'
  form.showFollowingList = value.showFollowingList ?? true
  form.showFavoritesList = value.showFavoritesList ?? true
  form.showWalletEntry = value.showWalletEntry ?? true
  form.allowSearchIndexing = value.allowSearchIndexing ?? true
  form.showCampusBadge = value.showCampusBadge ?? true
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const current = await getProfilePrivacy()
    fillFromServer(current as unknown as Record<string, unknown>)
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '隐私设置加载失败')
    state.value = 'error'
  }
}

async function save(): Promise<void> {
  if (state.value === 'submitting') return
  state.value = 'submitting'
  saveError.value = ''
  try {
    const saved = await updateProfilePrivacy({ ...form })
    savedAt.value = saved.updatedAt ?? new Date().toISOString()
    state.value = 'success'
  } catch (cause) {
    saveError.value = errorTextOf(cause, '保存失败，设置未生效，可重试')
    state.value = 'success'
  }
}

defineExpose({
  state,
  errorText,
  saveError,
  savedAt,
  form,
  load,
  save,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-settings {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);

  &__phase { padding: 160rpx 0; text-align: center; color: var(--feige-text-secondary); &--error { color: var(--feige-danger); } }
  &__body { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
  &__card {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-md);
    box-shadow: var(--feige-shadow-soft);
    padding: 24rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
  }
  &__card-heading { display: flex; align-items: flex-start; gap: 16rpx; }
  &__card-title { font-size: 28rpx; font-weight: 600; color: var(--feige-text); margin-bottom: 8rpx; }
  &__theme-state { flex-shrink: 0; color: var(--feige-text-secondary); font-size: 22rpx; padding-top: 4rpx; }
  &__option {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 16rpx;
    border-radius: 12rpx;
    border: 2rpx solid transparent;
    &--active {
      border-color: var(--feige-accent);
      background: var(--feige-surface-muted);
    }
  }
  &__option-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__option-label { font-size: 28rpx; color: var(--feige-text); }
  &__option-hint { font-size: 22rpx; color: var(--feige-text-secondary); }
  &__check { color: var(--feige-accent); font-size: 28rpx; font-weight: 600; }
  &__theme-options { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__theme-option {
    flex: 1;
    min-width: 0;
    padding: 12rpx;
    border-radius: var(--feige-radius-sm);
    border: 2rpx solid transparent;
    background: var(--feige-surface-muted);
    &--active { border-color: var(--feige-accent); }
  }
  &__theme-preview {
    height: 96rpx;
    border-radius: 10rpx;
    padding: 14rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
    background: #f7f7f8;
    &--dark { background: #151518; }
    &--system { background: linear-gradient(135deg, #f7f7f8 0 50%, #151518 50% 100%); }
  }
  &__preview-bar { width: 42rpx; height: 10rpx; border-radius: 999rpx; background: #a4a4aa; }
  &__preview-line { width: 58%; height: 8rpx; border-radius: 999rpx; background: #a4a4aa; opacity: .65; &--long { width: 82%; opacity: .9; } }
  &__theme-label-row { display: flex; align-items: flex-start; gap: 6rpx; margin-top: 10rpx; }
  &__theme-label { flex: 1; min-width: 0; color: var(--feige-text); font-size: 24rpx; white-space: nowrap; }
  &__switch-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 16rpx 0;
    border-bottom: 2rpx solid var(--feige-border);
    &:last-child { border-bottom: none; }
  }
  &__switch {
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    font-size: 22rpx;
    border-radius: 20rpx;
    padding: 4rpx 20rpx;
    flex-shrink: 0;
    &--on { background: var(--feige-surface-muted); color: var(--feige-accent); font-weight: 600; }
  }
  &__save {
    height: 88rpx;
    line-height: 88rpx;
    background: var(--feige-accent);
    color: var(--feige-accent-contrast);
    border: 0;
    border-radius: 999rpx;
    font-size: 30rpx;
    font-weight: 600;
    &[disabled] { opacity: 0.5; }
  }
  &__save-error { text-align: center; font-size: 24rpx; color: var(--feige-danger); }
  &__saved { text-align: center; font-size: 24rpx; color: var(--feige-text-secondary); }
  &__retry { margin: 16rpx 48rpx; background: var(--feige-accent); color: var(--feige-accent-contrast); border: 0; border-radius: 999rpx; font-size: 28rpx; }
}
</style>
