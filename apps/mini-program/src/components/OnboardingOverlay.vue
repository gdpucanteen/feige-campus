<template>
  <view v-if="visible" class="onboarding" @tap.stop>
    <!-- 遮罩层 -->
    <view class="onboarding__mask" />

    <!-- 引导内容 -->
    <view class="onboarding__content">
      <!-- 步骤指示器 -->
      <view class="onboarding__steps">
        <view
          v-for="i in features.length"
          :key="i"
          :class="['onboarding__dot', { 'onboarding__dot--active': currentStep === i - 1 }]"
        />
      </view>

      <!-- 当前步骤内容 -->
      <view class="onboarding__feature">
        <text class="onboarding__icon">{{ features[currentStep].icon }}</text>
        <text class="onboarding__title">{{ t(features[currentStep].title) }}</text>
        <text class="onboarding__desc">{{ t(features[currentStep].desc) }}</text>
      </view>

      <!-- 底部按钮 -->
      <view class="onboarding__actions">
        <text class="onboarding__skip" @tap="handleSkip">{{ t('跳过') }}</text>
        <button
          v-if="currentStep < features.length - 1"
          class="onboarding__next"
          @tap="handleNext"
        >{{ t('下一步') }}</button>
        <button
          v-else
          class="onboarding__start"
          @tap="handleFinish"
        >{{ t('开始体验') }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const ONBOARDING_KEY = 'feige_onboarding_completed'

const props = withDefaults(defineProps<{
  forceShow?: boolean
}>(), {
  forceShow: false,
})

const emit = defineEmits(['finish', 'skip'])

const visible = ref(false)
const currentStep = ref(0)

const features = [
  {
    icon: '📋',
    title: '校园论坛',
    desc: '浏览校园帖子，点赞、评论、收藏，与同学互动交流',
  },
  {
    icon: '🔍',
    title: '搜索发现',
    desc: '搜索帖子、话题，发现热门内容，找到你感兴趣的一切',
  },
  {
    icon: '🔔',
    title: '消息通知',
    desc: '实时接收点赞、评论、关注通知，不错过任何互动',
  },
  {
    icon: '✏️',
    title: '发布内容',
    desc: '发帖、添加话题标签，自动保存草稿，内容审核保驾护航',
  },
  {
    icon: '🏆',
    title: '成长体系',
    desc: '积分解锁等级头衔，从新生到肥哥，记录你的校园成长之路',
  },
]

// 初始化：检查是否首次使用
const init = () => {
  if (props.forceShow) {
    visible.value = true
    return
  }
  try {
    const completed = Taro.getStorageSync(ONBOARDING_KEY)
    if (!completed) {
      visible.value = true
    }
  } catch {
    visible.value = true
  }
}

// 监听 forceShow 变化
watch(() => props.forceShow, (val) => {
  if (val) { visible.value = true; currentStep.value = 0 }
}, { immediate: true })

const markCompleted = () => {
  try { Taro.setStorageSync(ONBOARDING_KEY, Date.now()) } catch { /* ignore */ }
}

const handleNext = () => {
  if (currentStep.value < features.length - 1) {
    currentStep.value++
    Taro.vibrateShort({ type: 'light' })
  }
}

const handleSkip = () => {
  visible.value = false
  markCompleted()
  emit('skip')
}

const handleFinish = () => {
  visible.value = false
  markCompleted()
  Taro.vibrateShort({ type: 'medium' })
  emit('finish')
}

// 自动初始化
init()
</script>

<style lang="scss">
.onboarding {
  position: fixed; top: 0; left: 0; width: 100%; height: 100%;
  z-index: 9999; display: flex; align-items: center; justify-content: center;

  &__mask {
    position: absolute; top: 0; left: 0; width: 100%; height: 100%;
    background: rgba(0, 0, 0, 0.75);
  }

  &__content {
    position: relative; width: 600rpx; background: #fff;
    border-radius: 24rpx; padding: 48rpx 40rpx;
    display: flex; flex-direction: column; align-items: center;
    box-shadow: 0 16rpx 48rpx rgba(0, 0, 0, 0.2);
  }

  &__steps { display: flex; gap: 12rpx; margin-bottom: 40rpx; }

  &__dot {
    width: 12rpx; height: 12rpx; border-radius: 50%; background: var(--border-color);
    transition: all 0.3s;
  }
  &__dot--active { background: var(--accent); width: 32rpx; border-radius: 6rpx; }

  &__feature {
    display: flex; flex-direction: column; align-items: center;
    min-height: 300rpx; justify-content: center;
  }

  &__icon { font-size: 96rpx; margin-bottom: 24rpx; }
  &__title { font-size: 36rpx; font-weight: 700; color: var(--text-primary); margin-bottom: 16rpx; }
  &__desc { font-size: 26rpx; color: var(--text-secondary); line-height: 1.6; text-align: center; padding: 0 16rpx; }

  &__actions {
    display: flex; align-items: center; justify-content: space-between;
    width: 100%; margin-top: 48rpx; gap: 16rpx;
  }

  &__skip { font-size: 28rpx; color: var(--text-tertiary); padding: 16rpx 32rpx; }

  &__next, &__start {
    flex: 1; height: 80rpx; line-height: 80rpx;
    background: var(--accent); color: #fff; border-radius: 40rpx;
    font-size: 30rpx; border: none; font-weight: 600;
  }
  &__start { background: linear-gradient(135deg, var(--accent), var(--secondary)); }
}

@media (prefers-color-scheme: dark) {
  .onboarding__content { background: #1e1e1e; }
  .onboarding__title { color: #f5f5f5; }
  .onboarding__desc { color: #aaa; }
  .onboarding__dot { background: #444; }
}
</style>
