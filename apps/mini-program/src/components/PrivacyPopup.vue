<template>
  <view v-if="visible" class="privacy-overlay">
    <view class="privacy-modal">
      <text class="privacy-modal__title">{{ t('隐私政策') }}</text>
      <scroll-view scroll-y class="privacy-modal__body">
        <text class="privacy-modal__text">
          {{ t('欢迎使用肥哥校园！在使用本服务前，请您仔细阅读并同意以下隐私政策：') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('1. 我们将收集您的微信昵称、头像用于身份识别；') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('2. 我们将收集您的位置信息用于跑腿等位置相关功能；') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('3. 我们将收集您的手机号用于账号绑定和安全验证；') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('4. 您发布的内容（帖子、评论等）将公开展示在校园论坛；') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('5. 我们不会向第三方共享您的个人敏感信息。') }}
        </text>
        <text class="privacy-modal__text">
          {{ t('点击"同意"表示您已阅读并同意以上隐私政策。如拒绝，部分功能将无法使用。') }}
        </text>
      </scroll-view>
      <view class="privacy-modal__actions">
        <button class="privacy-modal__btn privacy-modal__btn--refuse" @tap="handleRefuse">{{ t('拒绝') }}</button>
        <button class="privacy-modal__btn privacy-modal__btn--agree" @tap="handleAgree">{{ t('同意') }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

defineProps<{
  visible: boolean
}>()

const emit = defineEmits<{
  agree: []
  refuse: []
}>()

const handleAgree = () => emit('agree')
const handleRefuse = () => emit('refuse')
</script>

<style lang="scss">
.privacy-overlay {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.5);
  z-index: 9999;
  display: flex;
  align-items: center;
  justify-content: center;
}

.privacy-modal {
  width: 600rpx;
  background: var(--bg-card);
  border-radius: 24rpx;
  padding: 40rpx;
  display: flex;
  flex-direction: column;
  max-height: 80vh;

  &__title {
    font-size: var(--fs-36);
    font-weight: 700;
    text-align: center;
    margin-bottom: 24rpx;
    color: var(--text-primary);
  }

  &__body {
    max-height: 400rpx;
    margin-bottom: 32rpx;
  }

  &__text {
    display: block;
    font-size: var(--fs-26);
    color: var(--text-secondary);
    line-height: 1.8;
    margin-bottom: 12rpx;
  }

  &__actions {
    display: flex;
    gap: 24rpx;
  }

  &__btn {
    flex: 1;
    height: 80rpx;
    border-radius: 40rpx;
    font-size: var(--fs-30);
    border: none;
    display: flex;
    align-items: center;
    justify-content: center;

    &--refuse {
      background: var(--bg-primary);
      color: var(--text-secondary);
    }

    &--agree {
      background: var(--accent);
      color: #fff;
      font-weight: 600;
    }
  }
}
</style>
