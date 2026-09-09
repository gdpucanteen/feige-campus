<template>
  <div :style="noticeStyle">
    <span style="font-size:16px;flex-shrink:0">{{ data.icon || '📢' }}</span>
    <div style="flex:1;overflow:hidden">
      <span
        v-if="data.scrollable"
        class="notice-scroll-text"
        :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', display: 'inline-block', whiteSpace: 'nowrap', animation: `notice-scroll ${data.speed || 60}s linear infinite` }"
      >{{ data.text }}</span>
      <span
        v-else
        :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', display: 'block', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }"
      >{{ data.text }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { computeNoticeStyle } from '@feige/page-renderer-schema'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const noticeStyle = computed(() => ({
  ...computeNoticeStyle(props.data, 'admin'),
  borderRadius: '8px',
  background: `linear-gradient(90deg, ${props.data.bgColor || '#fff7e6'}, ${props.data.bgColor || '#fff7e6'}dd)`,
}))
</script>

<style scoped>
/* P2-27: 公告栏滚动动画 — 从右侧滑入，向左侧滑出 */
.notice-scroll-text {
  animation-name: notice-scroll;
}
@keyframes notice-scroll {
  0% { transform: translateX(100%); }
  100% { transform: translateX(-100%); }
}
</style>
