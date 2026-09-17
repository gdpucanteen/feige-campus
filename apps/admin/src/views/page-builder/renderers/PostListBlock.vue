<template>
  <div style="padding:8px">
    <div style="display:flex;gap:8px;flex-direction:column">
      <div
        v-for="i in 3"
        :key="i"
        :style="postCardStyle(data)"
      >
        <div
          v-if="data.showAuthor"
          style="display:flex;align-items:center;gap:8px;margin-bottom:8px"
        >
          <div style="width:28px;height:28px;border-radius:50%;background:var(--accent, var(--feige-primary));display:flex;align-items:center;justify-content:center;color:#fff;font-size:12px">
            U
          </div>
          <span style="font-size:13px;color:#666">{{ t('用户') }}{{ i }}</span>
        </div>
        <div style="display:flex;gap:8px">
          <div style="flex:1">
            <div style="font-size:14px;font-weight:600;margin-bottom:4px">
              {{ t('示例帖子标题') }} {{ i }}
            </div>
            <div style="font-size:12px;color:#999;line-height:1.5">
              {{ t('这是帖子的摘要内容，支持多行文字展示...') }}
            </div>
          </div>
          <div
            v-if="data.showImage"
            style="width:60px;height:60px;border-radius:6px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:20px"
          >
            🖼️
          </div>
        </div>
        <div
          v-if="data.showStats"
          style="font-size:12px;color:#999;margin-top:8px;display:flex;gap:12px"
        >
          <span>👍 {{ i * 3 }}</span><span>💬 {{ i * 2 }}</span><span>👁 {{ i * 10 }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
defineProps<{ data: TableRecord; preview?: boolean }>()

const postCardStyle = (d: TableRecord) => ({
  background: d.bgColor && d.bgColor !== 'transparent' ? d.bgColor : '#fff',
  borderRadius: '8px',
  padding: '12px',
  boxShadow: '0 1px 4px rgba(0,0,0,0.04)',
})
</script>
