<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-dm-new">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- Threads 新消息页头（2026-10-08 实测）：返回在原生导航，页内 = 收件人搜索 + 推荐列表 -->
    <view class="v2-dm-new__search">
      <text class="v2-dm-new__label">{{ t('mini.dmNew.recipient') }}</text>
      <input v-model="keyword" placeholder-class="feige-ph"
        cursor-spacing="20"
        class="v2-dm-new__input"
        :placeholder="t('mini.dmList.searchPlaceholder')"
        confirm-type="search"
        @input="onKeywordInput"
      />
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="state === 'loading'" :text="t('mini.dmNew.searching')" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="search" />

    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-user-gray"
      :title="keyword.trim() ? t('mini.tpl.no-matching-classmates') : t('mini.tpl.enter-a-name-to-start-chatting')"
      :copy="keyword.trim() ? t('mini.tpl.try-another-name') : t('mini.tpl.search-campus-nicknames-and-select-to-start-a-dm')"
    />

    <view v-else class="v2-dm-new__list">
      <view
        v-for="user in results"
        :key="user.userId"
        class="v2-dm-new__item feige-press"
        @tap="openWith(user)"
      >
        <view class="feige-avatar feige-avatar--lg"><text>{{ initialOf(user) }}</text></view>
        <view class="v2-dm-new__main">
          <text class="v2-dm-new__handle">{{ user.handle }}</text>
        </view>
        <view class="feige-pill v2-dm-new__action v2-dm-new__action--cta"><text>{{ t('mini.dmNew.sendMessage') }}</text></view>
      </view>
      <view v-if="hasMore" class="feige-more" @tap="search">{{ t('mini.common.loadMore') }}</view>
    </view>

    <text v-if="openError" class="v2-dm-new__error">{{ openError }}</text>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
/**
 * V2 新消息发起页（Threads /messages/new 同型，2026-10-08 实测）：
 * 收件人前缀搜索（GET /users?query=，本校 ACTIVE、排除本人）→ 选中即打开会话
 * （POST /dm/conversations 复用既有会话；source=SEARCH）。会话能否真的互发由服务端
 * 准入（私信策略 + 陌生请求）强制，本页不预判。
 */
import { onMounted, onUnmounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { createDmConversation, searchUsers, type UserSummary } from '../../services/api/content'
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.dmList.newMessage')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('empty')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const keyword = ref('')
const results = ref<UserSummary[]>([])
const hasMore = ref(false)
const nextCursor = ref<string | null>(null)
const opening = ref(false)
const openError = ref('')

function initialOf(user: UserSummary): string {
  return [...(user.handle || '?')][0]?.toUpperCase() ?? '?'
}

let searchTimer: ReturnType<typeof setTimeout> | null = null
/** 当前结果集对应的查询词：换词即新查询，必须丢弃旧词的游标与结果。 */
const loadedQuery = ref<string | null>(null)

/** 输入防抖 300ms：前缀搜索是按键路径，不节流会打满限流。 */
function onKeywordInput(): void {
  if (searchTimer !== null) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => {
    if (keyword.value.trim()) void search()
    else {
      loadedQuery.value = null
      results.value = []
      hasMore.value = false
      nextCursor.value = null
      state.value = 'empty'
    }
  }, 300)
}

async function search(): Promise<void> {
  const prefix = keyword.value.trim()
  if (!prefix) return
  // 换词 = 新查询：先清空旧结果与游标，否则新关键词的首页会被当作"旧词的续页"追加到旧结果上
  // （旧词还有下一页时 nextCursor 非空，append 分支就命中）。
  if (loadedQuery.value !== prefix) {
    loadedQuery.value = prefix
    results.value = []
    nextCursor.value = null
    hasMore.value = false
  }
  state.value = 'loading'
  errorText.value = ''
  try {
    const page = await searchUsers({ query: prefix, cursor: nextCursor.value ?? undefined, limit: 20 })
    // 响应可能晚于输入的再次变化：只在仍是同一查询时采纳，避免迟到结果覆盖/污染新查询。
    if (loadedQuery.value !== prefix) return
    results.value = nextCursor.value ? [...results.value, ...page.items] : page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = results.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (loadedQuery.value !== prefix) return
    const info = describePageError(cause, t('mini.tpl.search-failed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

/** 选中即开会话（复用既有会话），成功后替换当前页进会话详情。 */
async function openWith(user: UserSummary): Promise<void> {
  if (opening.value) return
  opening.value = true
  openError.value = ''
  try {
    const conversation = await createDmConversation({ peerUserId: user.userId, source: 'SEARCH' })
    void Taro.redirectTo?.({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    openError.value = errorTextOf(cause, t('mini.tpl.cannot-start-a-dm'))
  } finally {
    opening.value = false
  }
}

onMounted(() => {
  state.value = 'empty'
})

onUnmounted(() => {
  if (searchTimer !== null) { clearTimeout(searchTimer); searchTimer = null }
})

defineExpose({
  state,
  errorText,
  keyword,
  results,
  hasMore,
  openError,
  search,
  openWith,
  onKeywordInput,
})
</script>

<style lang="scss">
.v2-dm-new {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));

  /* 收件人搜索行（Threads：收件人： + 圆角搜索框 + 取消） */
  &__search {
    display: flex; align-items: center; gap: 16rpx;
    padding: 8rpx 0 24rpx;
  }
  &__label { flex-shrink: 0; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__input {
    flex: 1; height: 84rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
    box-sizing: border-box;
  }
  &__list { display: flex; flex-direction: column; }
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__item {
    display: flex; align-items: center; gap: 20rpx;
    padding: 24rpx 4rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__main { flex: 1; min-width: 0; }
  &__handle {
    display: block;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    color: var(--feige-text);
  }
  /* 行内主行动「发消息」= CTA 蓝胶囊 */
  &__action { flex-shrink: 0; }
  &__action--cta.feige-pill {
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    text { color: var(--feige-on-cta); }
  }
  &__error {
    display: block;
    padding: 16rpx 8rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text);
  }
}
</style>
