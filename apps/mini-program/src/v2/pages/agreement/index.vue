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

    <!-- 正文 404 或目录无已发布文档时的空态 -->
    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-receipt-gray"
      :title="t(docKey ? 'mini.agreement.notPublished' : 'mini.agreement.emptyDirectory')"
    />

    <view v-else-if="state === 'withdrawn'" class="v2-agreement__withdrawn">
      <FeigeEmpty icon="feige-i-receipt-gray" :title="t('mini.agreement.withdrawn')" />
      <button v-if="replacement" data-testid="agreement-replacement"
        @tap="openDocument(replacement.docKey)">{{ replacement.title }}</button>
      <button data-testid="agreement-directory" @tap="openDirectory">{{ t('mini.agreement.backToDirectory') }}</button>
    </view>

    <view v-else-if="!docKey" class="v2-agreement__directory">
      <text v-if="category" class="v2-agreement__meta-item">{{ category }}</text>
      <text class="v2-agreement__title">{{ t('mini.agreement.directoryTitle') }}</text>
      <view
        v-for="item in directory"
        :key="item.docKey"
        class="v2-agreement__directory-item"
        data-testid="agreement-list-item"
        role="button"
        @tap="openDocument(item.docKey)"
      >
        <view class="v2-agreement__meta">
          <text class="v2-agreement__directory-name">{{ item.title }}</text>
          <text v-if="item.directory?.pinned" class="v2-agreement__meta-item">{{ t('mini.agreement.directoryPinned') }}</text>
        </view>
        <text v-if="item.directory?.summary" class="v2-agreement__directory-summary">{{ item.directory.summary }}</text>
        <view class="v2-agreement__meta">
          <text v-if="item.directory?.category" class="v2-agreement__meta-item">{{ item.directory.category }}</text>
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.versionLabel') }}{{ item.version }}</text>
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.effectiveAtLabel') }}{{ formatDateTime(item.updatedAt) }}</text>
        </view>
      </view>
      <text v-if="directoryError" class="v2-agreement__load-error">{{ directoryError }}</text>
      <view
        v-if="directoryHasMore"
        class="v2-agreement__load-more"
        role="button"
        :aria-disabled="directoryLoadingMore"
        data-testid="agreement-load-more"
        @tap="loadMoreDirectory"
      >{{ directoryLoadingMore ? t('mini.agreement.loading') : t(directoryError ? 'mini.agreement.retry' : 'mini.agreement.loadMore') }}</view>
    </view>

    <!-- 正文 -->
    <view v-else-if="doc" class="v2-agreement__body">
      <view class="v2-agreement__head">
        <text class="v2-agreement__title">{{ doc.title }}</text>
        <view class="v2-agreement__meta">
          <text v-if="doc.directory?.category" class="v2-agreement__meta-item">{{ doc.directory.category }}</text>
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.versionLabel') }}{{ doc.version }}</text>
          <text class="v2-agreement__meta-item">{{ t('mini.agreement.updatedAtLabel') }}{{ formatDateTime(doc.updatedAt) }}</text>
        </view>
      </view>
      <!-- 微信 rich-text 自动过滤脚本与事件属性，防 XSS；协议内容只由管理员编辑 -->
      <rich-text class="v2-agreement__content" :nodes="agreementImageSources(doc.content)" />
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
/**
 * V109 协议/政策文档展示页（小程序端）。
 *
 * 无 docKey 展示已发布协议与规则目录；带 docKey 读取对应正文。
 * 走公开读接口 GET /api/v2/agreements/{docKey}（免登录，只回 PUBLISHED）：
 *  - 200 → rich-text 渲染 HTML（微信 rich-text 组件自动过滤 script/事件属性，防 XSS）；
 *  - 404 → 未发布/未登记，展示"暂未发布"空态（不向匿名调用者泄漏草稿存在）；
 *  - 其他错误 → 错误态 + 重试。
 *
 * 该页同时被 settings 页"用户协议/隐私政策"入口与骑手入驻协议弹层降级路径复用。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useRouter } from '@tarojs/taro'
import { getPublicAgreement, listPublicAgreements, type PublicAgreement, type PublicAgreementList } from '../../services/api/campus'
import { V2ApiError } from '../../services/api/client'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { agreementImageSources } from '../../shared/agreement-image'
import { formatDateTime, describePageError, type PageErrorKind } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'

const { t } = useMiniI18n()
usePageTitle('mini.page.agreement')
const router = useRouter()

const docKey = computed(() => String(router.params.docKey ?? ''))
const category = computed(() => String(router.params.category ?? '').trim())

type PageState = 'loading' | 'error' | 'empty' | 'ready' | 'withdrawn'
const state = ref<PageState>('loading')
const doc = ref<PublicAgreement | null>(null)
const directory = ref<PublicAgreementList['items']>([])
const directoryCursor = ref<string | null>(null)
const directoryHasMore = ref(false)
const directoryLoadingMore = ref(false)
const directoryError = ref('')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const replacement = ref<{ docKey: string; title: string } | null>(null)

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  replacement.value = null
  try {
    if (!docKey.value) {
      const result = await listPublicAgreements(undefined, category.value || undefined)
      directory.value = result.items
      directoryCursor.value = result.nextCursor ?? null
      directoryHasMore.value = result.hasMore ?? false
      state.value = result.items.length ? 'ready' : 'empty'
      return
    }
    const result = await getPublicAgreement(docKey.value, { skipCache: true })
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
      if (docKey.value && cause.details.agreementWithdrawn === true) {
        const { replacementDocKey, replacementTitle } = cause.details
        if (typeof replacementDocKey === 'string' && /^[A-Z][A-Z0-9_-]{0,63}$/.test(replacementDocKey)
          && replacementDocKey !== docKey.value && typeof replacementTitle === 'string') {
          replacement.value = { docKey: replacementDocKey, title: replacementTitle }
        }
        state.value = 'withdrawn'
      } else {
        state.value = 'empty'
      }
      return
    }
    const info = describePageError(cause, t('mini.agreement.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMoreDirectory(): Promise<void> {
  const cursor = directoryCursor.value
  if (!cursor || !directoryHasMore.value || directoryLoadingMore.value) return
  directoryLoadingMore.value = true
  directoryError.value = ''
  try {
    const result = await listPublicAgreements(cursor, category.value || undefined)
    directory.value = [...directory.value, ...result.items]
    directoryCursor.value = result.nextCursor ?? null
    directoryHasMore.value = result.hasMore
  } catch (cause) {
    directoryError.value = describePageError(cause, t('mini.agreement.loadMoreFailed')).text
  } finally {
    directoryLoadingMore.value = false
  }
}

function openDocument(key: string): void {
  void Taro.navigateTo({ url: `/v2/pages/agreement/index?docKey=${key}` }).catch(() => undefined)
}

function openDirectory(): void {
  void Taro.navigateTo({ url: '/v2/pages/agreement/index' }).catch(() => undefined)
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
  min-height: 100dvh;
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
  &__directory { display: flex; flex-direction: column; gap: 20rpx; }
  &__withdrawn { display: flex; flex-direction: column; gap: 16rpx; }
  &__directory-item { display: flex; flex-direction: column; gap: 12rpx; padding: 28rpx 24rpx; border-radius: 20rpx; background: var(--feige-surface); }
  &__directory-name { font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__directory-summary { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); word-break: break-word; }
  &__load-more { padding: 20rpx; text-align: center; color: var(--feige-primary); }
  &__load-error { color: var(--feige-danger); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
}
</style>
