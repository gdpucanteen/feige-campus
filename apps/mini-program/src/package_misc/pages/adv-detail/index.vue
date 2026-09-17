<template>
  <view class="adv-detail-page">
    <CustomNavBar :title="advInfo.title || t('广告详情')" show-back />

    <view v-if="loading" class="adv-detail-page__loading">{{ t('加载中...') }}</view>

    <!-- BUG-17修复: 对齐 Advertisement 实体（id/imageUrls/title/content），
         原 advId/advImg/advDesc/advContent 均不存在 → 页面永远渲染"广告内容不存在" -->
    <view v-else-if="advInfo.id" class="adv-detail-page__content">
      <!-- 广告图片（imageUrls 为 JSON/逗号串，取首图） -->
      <image v-if="firstImage" class="adv-detail-page__img" :src="firstImage" mode="widthFix" />

      <!-- 广告标题 -->
      <view class="adv-detail-page__title">{{ advInfo.title }}</view>

      <!-- 广告内容（富文本） -->
      <view v-if="advInfo.content" class="adv-detail-page__rich">
        <rich-text :nodes="advInfo.content" />
      </view>
    </view>

    <view v-else class="adv-detail-page__empty">{{ t('广告内容不存在或已下架') }}</view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { request } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)

/** 对齐后端 Advertisement 实体字段 */
type AdvInfo = {
  id?: string
  title?: string
  imageUrls?: string
  content?: string
  advState?: number
  isShow?: number
}

const advInfo = ref<AdvInfo>({})

const firstImage = computed(() => parseFirstImage(advInfo.value.imageUrls))

function parseFirstImage(raw?: string): string {
  if (!raw) return ''
  const text = String(raw).trim()
  if (!text) return ''
  try {
    const parsed = JSON.parse(text)
    if (Array.isArray(parsed) && typeof parsed[0] === 'string') return parsed[0]
  } catch { /* 非 JSON，按逗号分隔 */ }
  return text.split(',')[0]?.trim() || ''
}

useLoad(async (options) => {
  const advId = options?.id || ''
  if (!advId) { loading.value = false; return }

  try {
    // BUG-17修复: 使用现成的 /v1/operation/adv/{advId} 详情接口（原先拉全量列表前端 find）
    const res = await request<AdvInfo>({ url: `/v1/operation/adv/${advId}` })
    advInfo.value = res || {}
    if (advInfo.value.title) {
      Taro.setNavigationBarTitle({ title: advInfo.value.title })
    }
  } catch (e) {
    console.warn('加载广告详情失败', e)
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
})
</script>

<style lang="scss">
.adv-detail-page {
  min-height: 100vh; background: var(--bg-primary);

  &__loading, &__empty { text-align: center; padding: 120rpx; color: var(--text-tertiary); font-size: 28rpx; }

  &__content { background: #fff; margin: 16rpx; border-radius: 20rpx; overflow: hidden; }
  &__img { width: 100%; }
  &__title { font-size: 36rpx; font-weight: 700; padding: 24rpx; color: var(--text-primary); }
  &__desc { font-size: 28rpx; color: var(--text-secondary); padding: 0 24rpx 24rpx; line-height: 1.6; }
  &__rich { padding: 0 24rpx 24rpx; font-size: 28rpx; }

  &__form { padding: 24rpx; border-top: 1rpx solid var(--border-light); }
  &__form-title { font-size: 32rpx; font-weight: 700; margin-bottom: 12rpx; }
  &__form-warn { font-size: 22rpx; color: var(--danger); margin-bottom: 20rpx; line-height: 1.5; }
  &__form-item { display: flex; align-items: center; padding: 16rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__form-required { color: var(--danger); margin-right: 4rpx; }
  &__form-label { width: 160rpx; font-size: 28rpx; font-weight: 600; color: var(--text-primary); flex-shrink: 0; }
  &__form-input { flex: 1; font-size: 28rpx; }
  &__form-picker { flex: 1; font-size: 28rpx; color: var(--text-secondary); }
  &__form-submit { width: 100%; height: 80rpx; background: var(--accent); color: #fff; border-radius: 40rpx; font-size: 30rpx; border: none; margin-top: 24rpx; }

  &__contact { display: flex; padding: 24rpx; margin-top: 16rpx; background: #fff; border-radius: 16rpx; }
  &__contact-label { font-size: 28rpx; color: var(--text-tertiary); }
  &__contact-value { font-size: 28rpx; color: var(--accent); }
}
</style>
