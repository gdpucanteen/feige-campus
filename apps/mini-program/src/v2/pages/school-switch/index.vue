<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-switch feige-page">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadCurrent" />

    <view v-else-if="state === 'empty'" class="feige-empty">
      <view class="feige-empty__icon"><view class="feige-i feige-i-building-gray" /></view>
      <text class="feige-empty__title">未登录</text>
      <text class="feige-empty__copy">当前未登录，无法查看学校上下文</text>
    </view>

    <view v-else class="v2-switch__panel">
      <view class="v2-switch__section">
        <text class="v2-switch__label">当前学校</text>
        <text class="v2-switch__value">{{ currentUser?.tenantName ?? '未命名学校' }}</text>
        <text class="v2-switch__meta">租户 ID：{{ currentUser?.tenantId }}</text>
      </view>

      <view class="v2-switch__section">
        <text class="v2-switch__label">切换到其他学校</text>
        <view class="v2-switch__field">
          <input v-model="targetTenantId" class="v2-switch__input" placeholder="输入目标学校租户 ID" />
        </view>
        <!-- 切校只提交 targetTenantId 意图；租户上下文由服务端重签的 token 决定 -->
        <button
          class="v2-switch__primary feige-press"
          :disabled="state === 'submitting' || !targetTenantId.trim()"
          @tap="handleSwitch"
        >{{ state === 'submitting' ? '切换中…' : '确认切换' }}</button>
        <text v-if="feedback" :class="switchOk ? 'v2-switch__ok' : 'v2-switch__error'">{{ feedback }}</text>
        <text class="v2-switch__hint">切换后需重新拉取数据；旧学校的本地缓存会被整体清除。</text>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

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
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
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
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function handleSwitch(): Promise<void> {
  const target = targetTenantId.value.trim()
  if (!target || state.value === 'submitting') return
  // M2：切校会整体清缓存并 reLaunch 重置页面栈，先二次确认避免误触
  const confirmed = await Taro.showModal({
    title: '切换学校',
    content: '切换后当前页面数据将刷新，确定切换到该校？',
  }).then((res) => res.confirm).catch(() => false)
  if (!confirmed) return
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
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__panel { display: flex; flex-direction: column; gap: 40rpx; }
  &__section {
    display: flex; flex-direction: column; gap: 14rpx;
    padding: 4rpx 0;
  }
  &__label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__value { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__field {
    border-bottom: 1rpx solid var(--feige-hairline);
    padding: 8rpx 0;
  }
  &__input {
    height: 80rpx; padding: 0; box-sizing: border-box;
    display: flex; align-items: center;
    background: transparent;
    border: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    input {
      flex: 1; min-width: 0; height: 100%; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: var(--feige-cta); color: #ffffff;
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 0.45; background: var(--feige-cta); color: #ffffff; }
  }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__ok { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
}
</style>
