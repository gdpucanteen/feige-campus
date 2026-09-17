<template>
  <div style="padding:8px">
    <div
      v-for="i in 3"
      :key="i"
      style="background:#fff;border-radius:8px;padding:12px;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
    >
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span style="font-size:14px;font-weight:600">🎉 组局活动 {{ i }}</span>
        <el-tag size="small" type="success">报名中</el-tag>
      </div>
      <div style="font-size:12px;color:#999;margin-top:4px">周末篮球赛 / 密室逃脱 / 桌游聚会</div>
      <div style="display:flex;gap:12px;margin-top:8px;font-size:12px;color:#999">
        <span>🕐 本周末</span>
        <span>📍 体育馆</span>
        <span>👥 {{ i * 3 }}/{{ i * 5 }}人</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { TableRecord } from '@/api'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()
void props
</script>
