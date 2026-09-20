<template>
  <view v-if="visible" class="onboarding t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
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

      <!-- 当前步骤内容：:key 触发整块重挂载，切换时是浮入而不是硬切 -->
      <view :key="currentStep" class="onboarding__feature animate-rise">
        <view class="onboarding__tile">
          <view :class="['fi', 'fi--xl', features[currentStep].iconClass]" />
        </view>
        <text class="onboarding__title">{{ t(features[currentStep].title) }}</text>
        <text class="onboarding__desc">{{ t(features[currentStep].desc) }}</text>
      </view>

      <!-- 底部按钮 -->
      <view class="onboarding__actions">
        <text class="onboarding__skip t-press" hover-class="h-pill" :hover-stay-time="80" @tap="handleSkip">{{ t('跳过') }}</text>
        <button
          v-if="currentStep < features.length - 1"
          class="onboarding__next t-press"
          hover-class="h-solid" :hover-stay-time="80"
          @tap="handleNext"
        >{{ t('下一步') }}</button>
        <button
          v-else
          class="onboarding__start t-press accent-gradient"
          hover-class="h-solid" :hover-stay-time="80"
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
    iconClass: 'fi-comment',
    title: '校园论坛',
    desc: '浏览校园帖子，点赞、评论、收藏，与同学互动交流',
  },
  {
    iconClass: 'fi-search',
    title: '搜索发现',
    desc: '搜索帖子、话题，发现热门内容，找到你感兴趣的一切',
  },
  {
    iconClass: 'fi-bell',
    title: '消息通知',
    desc: '实时接收点赞、评论、关注通知，不错过任何互动',
  },
  {
    iconClass: 'fi-pen',
    title: '发布内容',
    desc: '发帖、添加话题标签，自动保存草稿，内容审核保驾护航',
  },
  {
    iconClass: 'fi-star-fill',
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
/* 只写一份: 暗色由 app.scss 令牌双通道切换。原来此处另有一块硬编码 #1e1e1e/#f5f5f5
   的 @media 覆盖，与令牌层的暗色值互不认账，手动暗色模式下整块失效。 */
.onboarding {
  position: fixed; top: 0; left: 0; width: 100%; height: 100%;
  z-index: 9999; display: flex; align-items: center; justify-content: center;

  &__mask {
    position: absolute; top: 0; left: 0; width: 100%; height: 100%;
    background: var(--bg-overlay);
    animation: fadeIn var(--dur-normal) var(--ease-default) both;

    @supports (backdrop-filter: blur(1px)) {
      backdrop-filter: var(--blur-soft);
      -webkit-backdrop-filter: var(--blur-soft);
    }
  }

  &__content {
    position: relative; width: 610rpx;
    background: var(--bg-elevated);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-sheet);
    padding: 44rpx 40rpx 40rpx;
    display: flex; flex-direction: column; align-items: center;
    box-shadow: var(--shadow-xl);
    animation: popIn var(--dur-sheet) var(--ease-out-quint) both;
  }

  &__steps { display: flex; gap: 10rpx; margin-bottom: 44rpx; }

  &__dot {
    width: 12rpx; height: 12rpx; border-radius: var(--radius-full);
    background: var(--border-color);
    transition: width var(--dur-normal) var(--ease-default),
                background-color var(--dur-normal) var(--ease-default);
  }
  &__dot--active { width: 36rpx; background: var(--accent); }

  &__feature {
    display: flex; flex-direction: column; align-items: center;
    min-height: 330rpx; justify-content: center;
  }

  &__tile {
    width: 148rpx; height: 148rpx; border-radius: 46rpx;
    display: flex; align-items: center; justify-content: center;
    margin-bottom: 32rpx;
    background: var(--bg-accent-soft);
    color: var(--accent);
    box-shadow: inset 0 0 0 1rpx var(--border-light);
  }
  &__title {
    font-size: var(--font-xl); font-weight: 700; color: var(--text-primary);
    letter-spacing: -0.8rpx; margin-bottom: 16rpx;
  }
  &__desc {
    font-size: var(--font-sm); color: var(--text-secondary);
    line-height: 1.65; text-align: center; padding: 0 12rpx;
  }

  &__actions {
    display: flex; align-items: center; justify-content: space-between;
    width: 100%; margin-top: 48rpx; gap: 16rpx;
  }

  &__skip {
    font-size: var(--font-md); color: var(--text-tertiary);
    padding: 16rpx 28rpx; border-radius: var(--radius-full);
  }

  &__next, &__start {
    flex: 1; height: 88rpx; line-height: 88rpx; padding: 0;
    background: var(--accent); color: var(--accent-contrast);
    border-radius: var(--radius-full);
    font-size: var(--font-md); border: none; font-weight: 600;
    letter-spacing: -0.2rpx;
    box-shadow: 0 6rpx 18rpx -6rpx var(--accent-glow);
    &::after { border: none; }
  }
  /* 组件样式晚于 .accent-gradient 加载，所以这里显式引用同一条渐变令牌 */
  &__start { background: var(--gradient-accent); }
}
</style>
