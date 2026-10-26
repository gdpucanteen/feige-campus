<template>
  <view class="v2-agreement">
    <!-- 加载态 -->
    <view v-if="state === 'loading'" class="v2-agreement__phase">
      <view class="feige-spinner" />
      <text class="v2-agreement__phase-text">{{ t('mini.agreement.loading') }}</text>
    </view>

    <!-- 错误态（网络/非 404） -->
    <view v-else-if="state === 'error'" class="v2-agreement__phase">
      <text class="v2-agreement__phase-text v2-agreement__phase-text--error">{{ errorText }}</text>
      <button class="v2-agreement__retry feige-press" @tap="load">{{ t('mini.agreement.retry') }}</button>
    </view>

    <!-- 空态（404 = 未发布） -->
    <view v-else-if="state === 'empty'" class="v2-agreement__phase">
      <text class="v2-agreement__phase-text">{{ t('mini.agreement.notPublished') }}</text>
    </view>

    <!-- 正文 -->
    <view v-else-if="doc" class="v2-agreement__body">
      <view class="v2-agreement__head">
        <text class="v2-agreement__title">{{ doc.title }}</text>
        <view class="v2-agreement__meta">
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.versionLabel') }}{{ doc.version }}</text>
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.updatedAtLabel') }}{{ formatDateTime(doc.updatedAt) }}</text>
        </view>
      </view>
      <!-- 微信 rich-text 自动过滤脚本与事件属性，防 XSS；协议内容只由管理员编辑 -->
      <rich-text class="v2-agreement__content" :nodes="doc.content" />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V109 协议/政策文档展示页（小程序端）。
 *
 * 路由参数 docKey：USER_AGREEMENT / PRIVACY_POLICY / RIDER_AGREEMENT / MEMBERSHIP_AGREEMENT。
 * 走公开读接口 GET /api/v2/agreements/{docKey}（免登录，只回 PUBLISHED）：
 *  - 200 → rich-text 渲染 HTML（微信 rich-text 组件自动过滤 script/事件属性，防 XSS）；
 *  - 404 → 未发布/未登记，展示"暂未发布"空态（不向匿名调用者泄漏草稿存在）；
 *  - 其他错误 → 错误态 + 重试。
 *
 * 该页同时被 settings 页"用户协议/隐私政策"入口与骑手入驻协议弹层降级路径复用。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useRouter } from '@tarojs/taro'
import { getPublicAgreement, type PublicAgreement } from '../../services/api/campus'
import { V2ApiError } from '../../services/api/client'
import { useMiniI18n } from '../../i18n'
import { formatDateTime, describePageError, type PageErrorKind } from '../shared/page-utils'

const { t } = useMiniI18n()
const router = useRouter()

const docKey = computed(() => String(router.params.docKey ?? ''))

type PageState = 'loading' | 'error' | 'empty' | 'ready'
const state = ref<PageState>('loading')
const doc = ref<PublicAgreement | null>(null)
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')

async function load(): Promise<void> {
  if (!docKey.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  try {
    const result = await getPublicAgreement(docKey.value)
    doc.value = result
    state.value = 'ready'
    // 标题回写导航栏
    void Taro.setNavigationBarTitle({ title: result.title }).catch(() => undefined)
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      state.value = 'empty'
      return
    }
    const info = describePageError(cause, t('mini.agreement.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-agreement {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 24rpx 32rpx calc(48rpx + env(safe-area-inset-bottom));

  &__phase { padding: 160rpx 0; text-align: center; display: flex; flex-direction: column; align-items: center; gap: 24rpx; }
  &__phase-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); &--error { color: var(--feige-danger); } }
  &__retry { width: 240rpx; height: 72rpx; line-height: 72rpx; background: var(--feige-cta); color: #fff; border: 0; border-radius: 999rpx; font-size: calc(26rpx * var(--feige-font-scale, 1)); &::after { border: 0; } }

  &__head { padding: 16rpx 0 24rpx; border-bottom: 1rpx solid var(--feige-hairline); margin-bottom: 24rpx; }
  &__title { display: block; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-bottom: 12rpx; }
  &__meta { display: flex; gap: 24rpx; flex-wrap: wrap; }
  &__meta-item { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__content { display: block; font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.75; color: var(--feige-text); word-break: break-word; }
}
</style>
