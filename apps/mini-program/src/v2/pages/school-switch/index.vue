<template>
  <view class="v2-switch">
    <view v-if="state === 'loading'" class="v2-switch__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-switch__phase v2-switch__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-switch__retry" @tap="loadCurrent">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-switch__phase">当前未登录，无法查看学校上下文</view>

    <view v-else class="v2-switch__panel">
      <view class="v2-switch__card">
        <text class="v2-switch__label">当前学校</text>
        <text class="v2-switch__value">{{ currentUser?.tenantName ?? '未命名学校' }}</text>
        <text class="v2-switch__meta">租户 ID：{{ currentUser?.tenantId }}</text>
      </view>

      <view class="v2-switch__card">
        <text class="v2-switch__label">切换到其他学校</text>
        <input v-model="targetTenantId" class="v2-switch__input" placeholder="输入目标学校租户 ID" />
        <!-- 切校只提交 targetTenantId 意图；租户上下文由服务端重签的 token 决定 -->
        <button
          class="v2-switch__primary"
          :disabled="state === 'submitting' || !targetTenantId.trim()"
          @tap="handleSwitch"
        >{{ state === 'submitting' ? '切换中…' : '确认切换' }}</button>
        <text v-if="feedback" :class="switchOk ? 'v2-switch__ok' : 'v2-switch__error'">{{ feedback }}</text>
        <text class="v2-switch__hint">切换后需重新拉取数据；旧学校的本地缓存会被整体清除。</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：学校切换。
 * 契约：POST /api/v2/auth/schools/switch 只提交 targetTenantId；
 * 成功后服务端重签 token（租户变化），api 模块负责整体清缓存，本页负责重拉 me() 展示新事实。
 */
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { me, switchSchool } from '../../services/api/identity'
import type { CurrentUser } from '../../services/api/identity'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('loading')
const errorText = ref('')
const currentUser = ref<CurrentUser | null>(null)
const targetTenantId = ref('')
const feedback = ref('')
const switchOk = ref(false)

async function loadCurrent(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    currentUser.value = await me()
    state.value = currentUser.value ? 'success' : 'empty'
  } catch (cause) {
    errorText.value = errorTextOf(cause)
    state.value = 'error'
  }
}

async function handleSwitch(): Promise<void> {
  const target = targetTenantId.value.trim()
  if (!target || state.value === 'submitting') return
  state.value = 'submitting'
  feedback.value = ''
  try {
    await switchSchool({ targetTenantId: target }, { skipRetry: true })
    switchOk.value = true
    feedback.value = '切换成功，正在刷新学校信息'
    currentUser.value = await me()
    state.value = 'success'
    Taro.showToast({ title: '已切换学校', icon: 'success' })
    // 常驻 tab 页（feed/dm-list/profile）的数据还停留在旧租户：reLaunch 重置页面栈，
    // 让三个 tab 重新挂载拉新校数据，避免返回后短暂展示跨租户内容。
    void Taro.reLaunch({ url: '/v2/pages/feed/index' }).catch(() => undefined)
  } catch (cause) {
    switchOk.value = false
    feedback.value = cause instanceof V2ApiError
      && (cause.code === 'TENANT_SWITCH_NOT_ALLOWED' || cause.code === 'ACCESS_DENIED')
      ? '当前账号不允许切换到该学校'
      : errorTextOf(cause, '切换失败，请稍后重试')
    state.value = 'success'
  }
}

defineExpose({
  state,
  errorText,
  currentUser,
  targetTenantId,
  feedback,
  switchOk,
  loadCurrent,
  handleSwitch,
})

onMounted(() => {
  void loadCurrent()
})
</script>

<style lang="scss">
.v2-switch {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__label { font-size: 28rpx; color: #646a73; }
  &__value { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { font-size: 24rpx; color: #8f959e; }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__ok { font-size: 26rpx; color: #18a058; }
  &__hint { font-size: 24rpx; color: #8f959e; }
  &__retry { margin-top: 16rpx; }
}
</style>
