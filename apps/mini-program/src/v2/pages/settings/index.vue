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

      <button class="v2-settings__save" :disabled="state === 'submitting'" @tap="save">
        {{ state === 'submitting' ? '保存中…' : '保存设置' }}
      </button>
      <text v-if="saveError" class="v2-settings__save-error">{{ saveError }}</text>
      <text v-else-if="savedAt" class="v2-settings__saved">已保存 · {{ formatDateTime(savedAt) }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：隐私设置（/api/v2/profile-privacy）。
 * 契约事实：directMessagePolicy 的执行点在私信 open/send，NONE 对"已存在会话"同样生效——
 * 页面如实写进选项提示，不做"仅对新会话生效"的弱化描述。
 * 保存是全量 upsert（读-合并-写由服务端保证，客户端提交完整表单而不是单字段补丁）。
 */
import { onMounted, reactive, ref } from 'vue'
import { getProfilePrivacy, updateProfilePrivacy } from '../../services/api/identity'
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

const TOGGLES = [
  { key: 'showFollowingList', label: '公开我的关注列表' },
  { key: 'showFavoritesList', label: '公开我的收藏' },
  { key: 'showWalletEntry', label: '公开钱包入口' },
  { key: 'allowSearchIndexing', label: '允许被搜索到' },
  { key: 'showCampusBadge', label: '展示校园徽章' },
] as const

const state = ref<PagePhase>('loading')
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
  background: #f5f6fa;

  &__phase { padding: 160rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__body { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
  &__card {
    background: #fff;
    border-radius: 16rpx;
    padding: 24rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
  }
  &__card-title { font-size: 28rpx; font-weight: 600; color: #1d2129; margin-bottom: 8rpx; }
  &__option {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 16rpx;
    border-radius: 12rpx;
    border: 2rpx solid transparent;
    &--active {
      border-color: #4f46e5;
      background: #f5f4ff;
    }
  }
  &__option-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__option-label { font-size: 28rpx; color: #1d2129; }
  &__option-hint { font-size: 22rpx; color: #86909c; }
  &__check { color: #4f46e5; font-size: 28rpx; font-weight: 600; }
  &__switch-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 16rpx 0;
    border-bottom: 2rpx solid #f2f3f5;
    &:last-child { border-bottom: none; }
  }
  &__switch {
    background: #e5e6eb;
    color: #86909c;
    font-size: 22rpx;
    border-radius: 20rpx;
    padding: 4rpx 20rpx;
    flex-shrink: 0;
    &--on {
      background: #eef0ff;
      color: #4f46e5;
      font-weight: 600;
    }
  }
  &__save {
    height: 88rpx;
    line-height: 88rpx;
    background: #4f46e5;
    color: #fff;
    border-radius: 16rpx;
    font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__save-error { text-align: center; font-size: 24rpx; color: #d03050; }
  &__saved { text-align: center; font-size: 24rpx; color: #86909c; }
  &__retry { margin: 16rpx 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
