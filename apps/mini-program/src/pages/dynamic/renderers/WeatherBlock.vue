<template>
  <view :style="getWeatherStyle(props)">
    <!-- 横条形 -->
    <view v-if="props.variant === 'horizontal'" style="display: flex; align-items: center; justify-content: space-between">
      <view style="display: flex; align-items: center">
        <text :style="{ fontSize: (props.iconSize || 28) * 2 + 'rpx', marginRight: '16rpx' }">{{ props.weatherIcon || '☀️' }}</text>
        <view>
          <text :style="{ fontSize: (props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: props.tempColor, lineHeight: 1 }">{{ props.temp }}°</text>
          <text style="font-size: 26rpx; color: #666; display: block; margin-top: 4rpx">{{ props.city }} · {{ props.weatherDesc }}</text>
        </view>
      </view>
      <view v-if="props.showHumidity || props.showWind" style="display: flex">
        <text v-if="props.showHumidity" style="font-size: 24rpx; color: #999; margin-left: 16rpx">💧 {{ props.humidity }}</text>
        <text v-if="props.showWind" style="font-size: 24rpx; color: #999; margin-left: 16rpx">🌬️ {{ props.windSpeed }}</text>
      </view>
    </view>
    <!-- 方形 -->
    <view v-else-if="props.variant === 'square'" style="display: flex; flex-direction: column; alignItems: center; text-align: center">
      <text :style="{ fontSize: (props.iconSize || 28) * 2 + 'rpx' }">{{ props.weatherIcon || '☀️' }}</text>
      <text :style="{ fontSize: (props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: props.tempColor, lineHeight: 1.2 }">{{ props.temp }}°</text>
      <text style="font-size: 26rpx; color: #666; margin-top: 8rpx">{{ props.city }}</text>
      <text style="font-size: 24rpx; color: #999; margin-top: 4rpx">{{ props.weatherDesc }}</text>
      <view v-if="props.showHumidity || props.showWind" style="display: flex; margin-top: 12rpx">
        <text v-if="props.showHumidity" style="font-size: 22rpx; color: #999; margin-right: 16rpx">💧 {{ props.humidity }}</text>
        <text v-if="props.showWind" style="font-size: 22rpx; color: #999">🌬️ {{ props.windSpeed }}</text>
      </view>
    </view>
    <!-- 紧凑型 -->
    <view v-else-if="props.variant === 'compact'" style="display: flex; align-items: center">
      <text :style="{ fontSize: (props.iconSize || 28) * 2 + 'rpx', marginRight: '8rpx' }">{{ props.weatherIcon || '☀️' }}</text>
      <text :style="{ fontSize: (props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: props.tempColor, marginRight: '12rpx' }">{{ props.temp }}°</text>
      <text style="font-size: 26rpx; color: #999">{{ props.city }} {{ props.weatherDesc }}</text>
    </view>
    <!-- 玻璃拟态 / 详细型 -->
    <view v-else-if="props.variant === 'glass' || props.variant === 'detailed'" :style="{ position: 'relative', borderRadius: '24rpx', overflow: 'hidden', padding: '40rpx' }">
      <view :style="{ position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, background: 'linear-gradient(135deg, ' + (props.gradientFrom || '#667eea') + ', ' + (props.gradientTo || '#764ba2') + ')' }" />
      <view style="position: relative">
        <view style="display: flex; align-items: flex-start; justify-content: space-between">
          <view>
            <text style="font-size: 28rpx; color: rgba(255,255,255,0.9)">{{ props.city }}</text>
            <text :style="{ fontSize: (props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: '#fff', lineHeight: 1.2, display: 'block' }">{{ props.temp }}°</text>
            <text style="font-size: 26rpx; color: rgba(255,255,255,0.8)">{{ props.weatherDesc }}</text>
          </view>
          <text :style="{ fontSize: (props.iconSize || 28) * 2 + 'rpx' }">{{ props.weatherIcon || '☀️' }}</text>
        </view>
        <view v-if="props.variant === 'detailed' && (props.showHumidity || props.showWind)" style="display: flex; margin-top: 32rpx; padding-top: 24rpx; border-top: 1rpx solid rgba(255,255,255,0.15)">
          <view v-if="props.showHumidity" style="display: flex; flex-direction: column; alignItems: center; flex: 1">
            <text style="font-size: 40rpx">💧</text>
            <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">湿度</text>
            <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ props.humidity }}</text>
          </view>
          <view v-if="props.showWind" style="display: flex; flex-direction: column; alignItems: center; flex: 1">
            <text style="font-size: 40rpx">🌬️</text>
            <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">风力</text>
            <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ props.windSpeed }}</text>
          </view>
        </view>
        <view v-else-if="props.showHumidity || props.showWind" style="display: flex; margin-top: 16rpx">
          <text v-if="props.showHumidity" style="font-size: 24rpx; color: rgba(255,255,255,0.8); margin-right: 24rpx">💧 {{ props.humidity }}</text>
          <text v-if="props.showWind" style="font-size: 24rpx; color: rgba(255,255,255,0.8)">🌬️ {{ props.windSpeed }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWeatherStyle } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
