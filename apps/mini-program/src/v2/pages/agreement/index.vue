<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-agreement">
    <!-- 加载态 -->
    <view v-if="state === 'loading'" class="v2-agreement__phase">
      <view class="feige-spinner" />
      <text class="v2-agreement__phase-text">{{ t('mini.agreement.loading') }}</text>
    </view>

    <!-- 错误态（网络/非 404）：与全站统一的错误相位（图标 + 标题 + 说明 + 软底重试） -->
    <FeigeErrorPhase
      v-else-if="state === 'error'"
      :text="errorText"
      :retry-label="t('mini.agreement.retry')"
      @retry="load"
    />

    <!-- 空态（404 = 未发布）：与全站空态同一套（圆底图标 + 标题 + 说明） -->
    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-receipt-gray"
      :title="t('mini.agreement.notPublished')"
    />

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
import { useFontScale } from '../../shared/theme'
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
import { usePageTitle } from '../../shared/use-page-title'
import { formatDateTime, describePageError, type PageErrorKind } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'

const { t } = useMiniI18n()
usePageTitle('mini.page.agreement')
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
    // 标题回写导航栏：weapp 走 setNavigationBarTitle；H5 该 API 是空实现，
    // 必须同时写 document.title——H5 全局返回栏与浏览器标题都取自它（config 里留了兜底标题）。
    void Taro.setNavigationBarTitle({ title: result.title }).catch(() => undefined)
    if (process.env.TARO_ENV === 'h5' && typeof document !== 'undefined') {
      document.title = result.title
    }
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
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style lang="scss">
.v2-agreement {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));

  /* 只剩加载态用这一段（错误/空态已交给全站统一的 feige-phase / feige-empty） */
  &__phase { padding: 160rpx 0; text-align: center; display: flex; flex-direction: column; align-items: center; gap: 24rpx; }
  &__phase-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }

  &__head { padding: 16rpx 0 24rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); margin-bottom: 24rpx; }
  &__title { display: block; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-bottom: 12rpx; }
  &__meta { display: flex; gap: 24rpx; flex-wrap: wrap; }
  &__meta-item { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__content { display: block; font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.75; color: var(--feige-text); word-break: break-word; }
}
</style>
