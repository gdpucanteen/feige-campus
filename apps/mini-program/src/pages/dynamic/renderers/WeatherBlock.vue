<template>
  <view :style="getWeatherStyle(p)">
    <!-- 横条形 -->
    <view v-if="p.variant === 'horizontal'" style="display: flex; align-items: center; justify-content: space-between">
      <view style="display: flex; align-items: center">
        <text :style="{ fontSize: (toNumber(p.iconSize, 28)) * 2 + 'rpx', marginRight: '16rpx' }">{{ p.weatherIcon || '☀️' }}</text>
        <view>
          <text :style="{ fontSize: (toNumber(p.tempFontSize, 32)) * 2 + 'rpx', fontWeight: '700', color: p.tempColor, lineHeight: 1 }">{{ p.temp }}°</text>
          <text style="font-size: 26rpx; color: #666; display: block; margin-top: 4rpx">{{ p.city }} · {{ p.weatherDesc }}</text>
        </view>
      </view>
      <view v-if="p.showHumidity || p.showWind" style="display: flex">
        <text v-if="p.showHumidity" style="font-size: 24rpx; color: #999; margin-left: 16rpx">💧 {{ p.humidity }}</text>
        <text v-if="p.showWind" style="font-size: 24rpx; color: #999; margin-left: 16rpx">🌬️ {{ p.windSpeed }}</text>
      </view>
    </view>
    <!-- 方形 -->
    <view v-else-if="p.variant === 'square'" style="display: flex; flex-direction: column; alignItems: center; text-align: center">
      <text :style="{ fontSize: (toNumber(p.iconSize, 28)) * 2 + 'rpx' }">{{ p.weatherIcon || '☀️' }}</text>
      <text :style="{ fontSize: (toNumber(p.tempFontSize, 32)) * 2 + 'rpx', fontWeight: '700', color: p.tempColor, lineHeight: 1.2 }">{{ p.temp }}°</text>
      <text style="font-size: 26rpx; color: #666; margin-top: 8rpx">{{ p.city }}</text>
      <text style="font-size: 24rpx; color: #999; margin-top: 4rpx">{{ p.weatherDesc }}</text>
      <view v-if="p.showHumidity || p.showWind" style="display: flex; margin-top: 12rpx">
        <text v-if="p.showHumidity" style="font-size: 22rpx; color: #999; margin-right: 16rpx">💧 {{ p.humidity }}</text>
        <text v-if="p.showWind" style="font-size: 22rpx; color: #999">🌬️ {{ p.windSpeed }}</text>
      </view>
    </view>
    <!-- 紧凑型 -->
    <view v-else-if="p.variant === 'compact'" style="display: flex; align-items: center">
      <text :style="{ fontSize: (toNumber(p.iconSize, 28)) * 2 + 'rpx', marginRight: '8rpx' }">{{ p.weatherIcon || '☀️' }}</text>
      <text :style="{ fontSize: (toNumber(p.tempFontSize, 32)) * 2 + 'rpx', fontWeight: '700', color: p.tempColor, marginRight: '12rpx' }">{{ p.temp }}°</text>
      <text style="font-size: 26rpx; color: #999">{{ p.city }} {{ p.weatherDesc }}</text>
    </view>
    <!-- 玻璃拟态 / 详细型 -->
    <view v-else-if="p.variant === 'glass' || p.variant === 'detailed'" :style="{ position: 'relative', borderRadius: '24rpx', overflow: 'hidden', padding: '40rpx' }">
      <view :style="{ position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, background: 'linear-gradient(135deg, ' + (p.gradientFrom || '#667eea') + ', ' + (p.gradientTo || '#764ba2') + ')' }" />
      <view style="position: relative">
        <view style="display: flex; align-items: flex-start; justify-content: space-between">
          <view>
            <text style="font-size: 28rpx; color: rgba(255,255,255,0.9)">{{ p.city }}</text>
            <text :style="{ fontSize: (toNumber(p.tempFontSize, 32)) * 2 + 'rpx', fontWeight: '700', color: '#fff', lineHeight: 1.2, display: 'block' }">{{ p.temp }}°</text>
            <text style="font-size: 26rpx; color: rgba(255,255,255,0.8)">{{ p.weatherDesc }}</text>
          </view>
          <text :style="{ fontSize: (toNumber(p.iconSize, 28)) * 2 + 'rpx' }">{{ p.weatherIcon || '☀️' }}</text>
        </view>
        <view v-if="p.variant === 'detailed' && (p.showHumidity || p.showWind)" style="display: flex; margin-top: 32rpx; padding-top: 24rpx; border-top: 1rpx solid rgba(255,255,255,0.15)">
          <view v-if="p.showHumidity" style="display: flex; flex-direction: column; alignItems: center; flex: 1">
            <text style="font-size: 40rpx">💧</text>
            <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">湿度</text>
            <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ p.humidity }}</text>
          </view>
          <view v-if="p.showWind" style="display: flex; flex-direction: column; alignItems: center; flex: 1">
            <text style="font-size: 40rpx">🌬️</text>
            <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">风力</text>
            <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ p.windSpeed }}</text>
          </view>
        </view>
        <view v-else-if="p.showHumidity || p.showWind" style="display: flex; margin-top: 16rpx">
          <text v-if="p.showHumidity" style="font-size: 24rpx; color: rgba(255,255,255,0.8); margin-right: 24rpx">💧 {{ p.humidity }}</text>
          <text v-if="p.showWind" style="font-size: 24rpx; color: rgba(255,255,255,0.8)">🌬️ {{ p.windSpeed }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWeatherStyle , toNumber } from './composables'
import { computed } from 'vue'

interface WeatherBlockData {
  variant?: string
  city?: string
  temp?: string | number
  tempFontSize?: number
  tempColor?: string
  weatherDesc?: string
  weatherIcon?: string
  iconSize?: number
  showHumidity?: boolean
  showWind?: boolean
  humidity?: string | number
  windSpeed?: string | number
  gradientFrom?: string
  gradientTo?: string
}

interface BlockData {
  type?: string
  props?: WeatherBlockData
}

const props = defineProps<{ block: BlockData; props: WeatherBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
