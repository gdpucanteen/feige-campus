<template>
  <view class="about-page">
    <CustomNavBar :title="t('关于我们')" show-back />
    <!-- LOGO 与名称 -->
    <view class="about-page__hero">
      <view class="about-page__logo">
        <view class="medal medal--accent"><view class="fi fi--xl fi-cap" /></view>
      </view>
      <text class="about-page__name">{{ t('肥哥校园') }}</text>
      <text class="about-page__version">v2.0.0</text>
      <text class="about-page__slogan">{{ t('让校园生活更美好') }}</text>
    </view>
    <!-- 功能介绍 -->
    <view class="about-page__section">
      <text class="about-page__section-title">{{ t('核心功能') }}</text>
      <view v-for="feat in features" :key="feat.icon" class="about-page__feature">
        <text class="about-page__feature-icon">{{ feat.icon }}</text>
        <view class="about-page__feature-info">
          <text class="about-page__feature-name">{{ feat.name }}</text>
          <text class="about-page__feature-desc">{{ feat.desc }}</text>
        </view>
      </view>
    </view>
    <!-- 技术栈 -->
    <view class="about-page__section">
      <text class="about-page__section-title">{{ t('技术栈') }}</text>
      <view class="about-page__tags">
        <text v-for="tech in techStack" :key="tech" class="about-page__tag">{{ tech }}</text>
      </view>
    </view>
    <!-- 联系方式 -->
    <view class="about-page__section">
      <text class="about-page__section-title">{{ t('联系我们') }}</text>
      <view class="about-page__contact t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="copyEmail">
        <text class="about-page__contact-label">{{ t('邮箱') }}</text>
        <text class="about-page__contact-value">support@feige-campus.com</text>
      </view>
      <view class="about-page__contact t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="copyQQ">
        <text class="about-page__contact-label">QQ群</text>
        <text class="about-page__contact-value">123456789</text>
      </view>
    </view>
    <!-- 免责声明 -->
    <view class="about-page__section">
      <text class="about-page__section-title">{{ t('免责声明') }}</text>
      <text class="about-page__disclaimer">{{ t('本平台仅提供信息服务，不对用户发布的内容负责。用户应遵守相关法律法规，文明使用平台。如有违规内容，请及时举报。') }}</text>
    </view>
    <!-- 版权 -->
    <view class="about-page__footer">
      <text class="about-page__copyright">© 2024-2026 肥哥校园</text>
      <text class="about-page__icp">{{ t('保留所有权利') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const features = [
  { icon: '📋', name: t('校园社区'), desc: t('发帖、评论、点赞、收藏，打造校园交流圈') },
  { icon: '🛵', name: t('跑腿服务'), desc: t('代取快递、代买物品，互帮互助') },
  { icon: '🛍️', name: t('二手交易'), desc: t('闲置物品买卖，安全可靠') },
  { icon: '🎉', name: t('组局活动'), desc: t('聚会、运动、学习，找到志同道合的小伙伴') },
  { icon: '📊', name: t('评分系统'), desc: t('课程、教师评分，选课参考') },
  { icon: '🤖', name: t('AI助手'), desc: t('智能问答，校园百科') },
]

const techStack = ['Taro 4.2', 'Vue 3', 'TypeScript', 'SpringBoot 3.5', 'Java 21', 'Pinia', 'SCSS']

const copyEmail = () => {
  Taro.setClipboardData({ data: 'support@feige-campus.com', success: () => Taro.showToast({ title: t('邮箱已复制'), icon: 'none', duration: 800 }) })
}
const copyQQ = () => {
  Taro.setClipboardData({ data: '123456789', success: () => Taro.showToast({ title: t('QQ已复制'), icon: 'none', duration: 800 }) })
}
</script>

<style lang="scss">
.about-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: env(safe-area-inset-bottom);
  &__hero { display: flex; flex-direction: column; align-items: center; padding: 60rpx 24rpx; background: linear-gradient(135deg, var(--accent), var(--secondary)); }
  &__logo { width: 140rpx; height: 140rpx; border-radius: 28rpx; background: rgba(255,255,255,0.2); display: flex; align-items: center; justify-content: center; }
  &__name { font-size: var(--fs-40); font-weight: 700; color: #fff; margin-top: 20rpx; }
  &__version { font-size: var(--fs-24); color: rgba(255,255,255,0.6); margin-top: 4rpx; }
  &__slogan { font-size: var(--fs-26); color: rgba(255,255,255,0.8); margin-top: 12rpx; }
  &__section { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__section-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__feature { display: flex; align-items: flex-start; padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__feature-icon { font-size: var(--fs-40); flex-shrink: 0; }
  &__feature-info { margin-left: 20rpx; flex: 1; }
  &__feature-name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; }
  &__feature-desc { font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 4rpx; display: block; }
  &__tags { display: flex; flex-wrap: wrap; gap: 12rpx; }
  &__tag { padding: 8rpx 20rpx; background: var(--accent-bg); color: var(--accent); border-radius: 20rpx; font-size: var(--fs-24); }
  &__contact { display: flex; justify-content: space-between; align-items: center; padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__contact-label { font-size: var(--fs-26); color: var(--text-secondary); }
  &__contact-value { font-size: var(--fs-26); color: var(--accent); }
  &__disclaimer { font-size: var(--fs-24); color: var(--text-tertiary); line-height: 1.6; }
  &__footer { display: flex; flex-direction: column; align-items: center; padding: 32rpx; }
  &__copyright { font-size: var(--fs-24); color: var(--text-disabled); }
  &__icp { font-size: var(--fs-22); color: var(--text-disabled); margin-top: 4rpx; }
}
</style>
