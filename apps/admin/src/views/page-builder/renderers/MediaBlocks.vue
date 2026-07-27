<template>
  <!-- 图片 -->
  <div v-if="type === 'image'">
    <img
      v-if="data.src"
      :src="data.src"
      :style="imgStyle"
      loading="lazy"
    >
    <div
      v-else
      :style="{ width: data.width, height: (data.height||120)+'px', borderRadius: (data.borderRadius||8)+'px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#ccc', fontSize: '13px' }"
    >{{ t('请上传图片') }}</div>
  </div>

  <!-- 轮播图 -->
  <div
    v-else-if="type === 'carousel'"
    :style="{ height: (data.height||160)+'px', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden', background: '#f5f5f5', position: 'relative' }"
  >
    <template v-if="parsedImages.length">
      <img
        :src="parsedImages[0].src"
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
    :style="{ height: (data.height||200)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#000', display: 'flex', alignItems: 'center', justifyContent: 'center' }"
  >
    <span
      v-if="!data.src"
      style="color:#666;font-size:13px"
    >{{ t('请输入视频地址') }}</span>
    <video
      v-else
      :src="data.src"
      :poster="data.poster"
      :controls="data.controls"
      :loop="data.loop"
      style="width:100%;height:100%;object-fit:cover"
      loading="lazy"
    />
  </div>

  <!-- 图片组 -->
  <div v-else-if="type === 'image-group'">
    <div
      v-if="data.layout === 'grid'"
      :style="{ display: 'grid', gridTemplateColumns: `repeat(${data.columns||3}, 1fr)`, gap: (data.gap||8)+'px' }"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="{ height: (data.height||100)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
      >
        <img
          v-if="item.src"
          :src="item.src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
        <div
          v-else
          style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:12px"
        >
          图片{{ i+1 }}
        </div>
      </div>
    </div>
    <div
      v-else
      style="display:flex;gap:(data.gap||8)+'px';overflow-x:auto"
    >
      <div
        v-for="(item, i) in parsedImages"
        :key="i"
        :style="{ minWidth: (data.height||100)+'px', height: (data.height||100)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
      >
        <img
          v-if="item.src"
          :src="item.src"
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
      :style="{ height: (data.height||80)+'px', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden' }"
    >
      <img
        :src="data.src"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
    </div>
    <div
      v-else
      :style="{ height: (data.height||80)+'px', borderRadius: (data.borderRadius||12)+'px', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: '14px' }"
    >{{ t('广告位') }}</div>
  </div>
</template>

<script setup lang="ts">
const { t } = useI18n()
import { useI18n } from 'vue-i18n'
import { computed, type CSSProperties } from 'vue'
import { parseJson, type BlockProps } from './shared'

const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const parsedImages = computed(() => parseJson(data.images))

const imgStyle = computed<CSSProperties>(() => ({
  width: data.width || '100%',
  height: (data.height || 120) + 'px',
  borderRadius: (data.borderRadius || 8) + 'px',
  objectFit: data.mode === 'aspectFill' ? 'cover' : data.mode === 'aspectFit' ? 'contain' : data.mode === 'center' ? 'contain' : 'fill',
  display: 'block',
}))
</script>
