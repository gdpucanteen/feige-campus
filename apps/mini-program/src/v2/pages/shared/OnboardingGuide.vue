<template>
  <view v-if="onboardingVisible" class="obg">
    <view class="obg__card">
      <view class="obg__head">
        <view class="obg__head-text">
          <text class="obg__title">{{ t('mini.onboarding.title') }}</text>
          <text class="obg__subtitle">{{ t('mini.onboarding.subtitle') }}</text>
        </view>
        <view class="obg__skip feige-press" @tap="onSkip">
          <text>{{ t('mini.onboarding.skip') }}</text>
        </view>
      </view>

      <!-- 当前步：图标 + 标题 + 一句文案 -->
      <view class="obg__step">
        <view class="obg__step-icon" :class="currentStep.icon" />
        <text class="obg__step-title">{{ currentStep.title }}</text>
        <text class="obg__step-desc">{{ currentStep.desc }}</text>
      </view>

      <!-- 进度点 -->
      <view class="obg__dots">
        <view
          v-for="(step, i) in STEPS"
          :key="i"
          class="obg__dot"
          :class="{ 'obg__dot--active': i === stepIndex, 'obg__dot--done': i < stepIndex }"
        />
      </view>

      <view class="obg__actions">
        <view class="obg__primary feige-press" @tap="onPrimary">
          <text>{{ isLast ? t('mini.onboarding.done') : t('mini.onboarding.next') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 新手三步引导卡片（纯前端，无后端依赖）。
 *
 * <p>本地标记 {@link module:shared/onboarding~onboardingVisible} 控制展示：
 * 看完（最后一步"开始使用"）或点"跳过"都会写 storage，下次进入不再出现。
 * 样式全部走 --feige-* 变量，暗色自动适配；入场为淡入 + 下滑，避免生硬。
 */
import { computed, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import { dismissOnboarding, onboardingVisible } from '../../shared/onboarding'

const { t } = useMiniI18n()

interface OnboardingStep {
  icon: string
  titleKey: 'step1Title' | 'step2Title' | 'step3Title'
  descKey: 'step1Desc' | 'step2Desc' | 'step3Desc'
}

/** 三步：逛逛论坛 / 发布闲置 / 呼叫跑腿（图标复用现有 linear icon 集）。 */
const STEPS: OnboardingStep[] = [
  { icon: 'feige-i-comment-indigo', titleKey: 'step1Title', descKey: 'step1Desc' },
  { icon: 'feige-i-tag-indigo', titleKey: 'step2Title', descKey: 'step2Desc' },
  { icon: 'feige-i-bolt-indigo', titleKey: 'step3Title', descKey: 'step3Desc' },
]

const stepIndex = ref(0)

const currentStep = computed(() => {
  const step = STEPS[stepIndex.value]
  return {
    icon: step.icon,
    title: t(`mini.onboarding.${step.titleKey}`),
    desc: t(`mini.onboarding.${step.descKey}`),
  }
})

const isLast = computed(() => stepIndex.value === STEPS.length - 1)

function onSkip(): void {
  dismissOnboarding()
}

function onPrimary(): void {
  if (isLast.value) {
    dismissOnboarding()
  } else {
    stepIndex.value += 1
  }
}
</script>

<style lang="scss">
.obg {
  padding: 16rpx 24rpx 8rpx;
  animation: obg-slide-down 280ms cubic-bezier(0.22, 1, 0.36, 1);
}

.obg__card {
  background: var(--feige-surface);
  border: 1rpx solid var(--feige-border);
  border-radius: var(--feige-radius-lg);
  padding: 28rpx 28rpx 24rpx;
  box-shadow: var(--feige-shadow-soft);
}

.obg__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16rpx;
}
.obg__head-text {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
  min-width: 0;
}
.obg__title {
  font-size: calc(30rpx * var(--feige-font-scale, 1));
  font-weight: 800;
  color: var(--feige-text);
}
.obg__subtitle {
  font-size: calc(23rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
.obg__skip {
  flex-shrink: 0;
  padding: 8rpx 20rpx;
  border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted);
  text {
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
}

.obg__step {
  margin-top: 24rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  padding: 12rpx 0 8rpx;
  text-align: center;
}
.obg__step-icon {
  width: 88rpx;
  height: 88rpx;
  border-radius: 50%;
  background: var(--feige-primary-soft);
  display: flex;
  align-items: center;
  justify-content: center;
  .feige-i {
    width: 44rpx;
    height: 44rpx;
  }
}
.obg__step-title {
  font-size: calc(30rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
}
.obg__step-desc {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
  line-height: 1.6;
  max-width: 520rpx;
}

.obg__dots {
  display: flex;
  justify-content: center;
  gap: 12rpx;
  margin: 20rpx 0 8rpx;
}
.obg__dot {
  width: 12rpx;
  height: 12rpx;
  border-radius: 50%;
  background: var(--feige-border-strong);
  transition: width 200ms ease, background-color 200ms ease;
}
.obg__dot--active {
  width: 28rpx;
  border-radius: 6rpx;
  background: var(--feige-primary);
}
.obg__dot--done {
  background: var(--feige-primary-lighter);
}

.obg__actions {
  margin-top: 16rpx;
  display: flex;
  justify-content: stretch;
}
.obg__primary {
  flex: 1;
  height: 80rpx;
  line-height: 80rpx;
  text-align: center;
  border-radius: var(--feige-radius-full);
  background: var(--feige-text);
  color: var(--feige-bg);
  font-size: calc(27rpx * var(--feige-font-scale, 1));
  font-weight: 600;
}

@keyframes obg-slide-down {
  from { opacity: 0; transform: translateY(-16rpx); }
  to { opacity: 1; transform: translateY(0); }
}
</style>
