<template>
  <div :style="weatherStyle">
    <!-- 横条形 -->
    <div v-if="data.variant === 'horizontal'" style="display:flex;align-items:center;justify-content:space-between;gap:12px">
      <div style="display:flex;align-items:center;gap:12px">
        <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        <div>
          <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1 }">{{ data.temp }}°</div>
          <div style="font-size:13px;opacity:0.8;margin-top:2px">{{ data.city }} · {{ data.weatherDesc }}</div>
        </div>
      </div>
      <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:12px;opacity:0.7">
        <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
        <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
      </div>
    </div>
    <!-- 方形 -->
    <div v-else-if="data.variant === 'square'" style="display:flex;flex-direction:column;align-items:center;text-align:center;padding:8px">
      <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
      <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1.2 }">{{ data.temp }}°</div>
      <div style="font-size:13px;opacity:0.8;margin-top:4px">{{ data.city }}</div>
      <div style="font-size:12px;opacity:0.6;margin-top:2px">{{ data.weatherDesc }}</div>
      <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:11px;opacity:0.6;margin-top:6px">
        <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
        <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
      </div>
    </div>
    <!-- 紧凑型 -->
    <div v-else-if="data.variant === 'compact'" style="display:flex;align-items:center;gap:8px">
      <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
      <span :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor }">{{ data.temp }}°</span>
      <span style="font-size:13px;opacity:0.7">{{ data.city }} {{ data.weatherDesc }}</span>
    </div>
    <!-- 玻璃拟态 -->
    <div v-else-if="data.variant === 'glass'" style="position:relative;overflow:hidden;border-radius:12px;padding:20px">
      <div :style="{ position:'absolute',inset:'0',background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})` }" />
      <div style="position:relative;display:flex;align-items:center;justify-content:space-between;gap:12px">
        <div style="display:flex;align-items:center;gap:12px">
          <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
          <div>
            <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color:'#fff', lineHeight:1 }">{{ data.temp }}°</div>
            <div style="font-size:13px;color:rgba(255,255,255,0.9);margin-top:2px">{{ data.city }} · {{ data.weatherDesc }}</div>
          </div>
        </div>
        <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:12px;color:rgba(255,255,255,0.8)">
          <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
          <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
        </div>
      </div>
    </div>
    <!-- 详细型 -->
    <div v-else-if="data.variant === 'detailed'" style="position:relative;overflow:hidden;border-radius:12px;padding:20px">
      <div :style="{ position:'absolute',inset:'0',background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})` }" />
      <div style="position:relative">
        <div style="display:flex;align-items:flex-start;justify-content:space-between">
          <div>
            <div style="font-size:14px;color:rgba(255,255,255,0.9)">{{ data.city }}</div>
            <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color:'#fff', lineHeight:1.2 }">{{ data.temp }}°</div>
            <div style="font-size:13px;color:rgba(255,255,255,0.8)">{{ data.weatherDesc }}</div>
          </div>
          <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        </div>
        <div style="display:flex;gap:16px;margin-top:16px;padding-top:12px;border-top:1px solid rgba(255,255,255,0.15)">
          <div v-if="data.showHumidity" style="display:flex;flex-direction:column;align-items:center;flex:1">
            <span style="font-size:20px">💧</span>
            <span style="font-size:11px;color:rgba(255,255,255,0.7);margin-top:2px">{{ t('admin.pageBuilder.blocks.samples.humidity') }}</span>
            <span style="font-size:14px;color:#fff;font-weight:600">{{ data.humidity }}</span>
          </div>
          <div v-if="data.showWind" style="display:flex;flex-direction:column;align-items:center;flex:1">
            <span style="font-size:20px">🌬️</span>
            <span style="font-size:11px;color:rgba(255,255,255,0.7);margin-top:2px">{{ t('admin.pageBuilder.blocks.samples.windForce') }}</span>
            <span style="font-size:14px;color:#fff;font-weight:600">{{ data.windSpeed }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeWeatherStyle } from '@feige/page-renderer-schema'
import { toNumber } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const weatherStyle = computed(() => computeWeatherStyle(props.data, 'admin'))
</script>
