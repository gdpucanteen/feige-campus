<template>
  <!-- 图片 -->
  <div v-if="type === 'image'">
    <img
      v-if="data.src"
      :src="String(data.src)"
      :style="imgStyle"
      loading="lazy"
    >
    <div
      v-else
      :style="placeholderStyle"
    >{{ t('请上传图片') }}</div>
  </div>

  <!-- 轮播图 -->
  <div
    v-else-if="type === 'carousel'"
    :style="carouselStyle"
  >
    <template v-if="parsedImages.length">
      <img
        :src="String(parsedImages[0].src || '')"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
      <div style="position:absolute;bottom:8px;left:50%;transform:translateX(-50%);display:flex;gap:4px">
        <span
          v-for="(_, i) in parsedImages"
          :key="i"
          :style="{ width:'6px', height:'6px', borderRadius:'50%', background: i===0 ? '#4f46e5' : 'rgba(255,255,255,0.6)' }"
        />
      </div>
    </template>
    <div
      v-else
      style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:13px"
    >{{ t('请添加轮播图') }}</div>
  </div>

  <!-- 视频 -->
  <div
    v-else-if="type === 'video'"
    :style="videoStyle"
  >
    <span
      v-if="!data.src"
      style="color:#666;font-size:13px"
    >{{ t('请输入视频地址') }}</span>
    <video
      v-else
      :src="String(data.src)"
      :poster="String(data.poster || '')"
      :controls="!!data.controls"
      :loop="!!data.loop"
      style="width:100%;height:100%;object-fit:cover"
      loading="lazy"
    />
  </div>

  <!-- 图片组 -->
  <div v-else-if="type === 'image-group'">
    <div
      v-if="data.layout === 'grid'"
      :style="gridStyle"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="gridItemStyle"
      >
        <img
          v-if="item.src"
          :src="String(item.src)"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
        <div
          v-else
          style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:12px"
        >
          {{ t('图片') }}{{ i+1 }}
        </div>
      </div>
    </div>
    <div
      v-else
      style="display:flex;gap:8px;overflow-x:auto"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="flexItemStyle"
      >
        <img
          v-if="item.src"
          :src="String(item.src)"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
      </div>
    </div>
  </div>

  <!-- 广告位 -->
  <div v-else-if="type === 'ad-banner'">
    <div
      v-if="data.src"
      :style="adBannerStyle"
    >
      <img
        :src="String(data.src)"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
    </div>
    <div
      v-else
      :style="adPlaceholderStyle"
    >{{ t('广告位') }}</div>
  </div>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, type CSSProperties } from 'vue'
import { parseJson, type BlockProps } from './shared'

const { t } = useI18n()
const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const parsedImages = computed(() => parseJson(data.images))

const imgStyle = computed<CSSProperties>(() => ({
  width: data.width ? String(data.width) : '100%',
  height: (Number(data.height) || 120) + 'px',
  borderRadius: (Number(data.borderRadius) || 8) + 'px',
  objectFit: data.mode === 'aspectFill' ? 'cover' : data.mode === 'aspectFit' ? 'contain' : data.mode === 'center' ? 'contain' : 'fill',
  display: 'block',
}))

const placeholderStyle = computed<CSSProperties>(() => ({
  width: data.width ? String(data.width) : '100%',
  height: (Number(data.height) || 120) + 'px',
  borderRadius: (Number(data.borderRadius) || 8) + 'px',
  background: '#f5f5f5',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  color: '#ccc',
  fontSize: '13px',
}))

const carouselStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 160) + 'px',
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
  position: 'relative',
}))

const videoStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 200) + 'px',
  borderRadius: (Number(data.borderRadius) || 8) + 'px',
  overflow: 'hidden',
  background: '#000',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
}))

const gridStyle = computed<CSSProperties>(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${data.columns || 3}, 1fr)`,
  gap: (Number(data.gap) || 8) + 'px',
}))

const gridItemStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 100) + 'px',
  borderRadius: (Number(data.borderRadius) || 8) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
}))

const flexItemStyle = computed<CSSProperties>(() => ({
  minWidth: (Number(data.height) || 100) + 'px',
  height: (Number(data.height) || 100) + 'px',
  borderRadius: (Number(data.borderRadius) || 8) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
}))

const adBannerStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 80) + 'px',
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
  overflow: 'hidden',
}))

const adPlaceholderStyle = computed<CSSProperties>(() => ({
  height: (Number(data.height) || 80) + 'px',
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
  background: 'linear-gradient(135deg, #667eea, #764ba2)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  color: '#fff',
  fontSize: '14px',
}))
</script>
