<template>
  <div style="padding:8px">
    <div
      v-for="i in 3"
      :key="i"
      style="background:#fff;border-radius:8px;padding:12px;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
    >
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span style="font-size:14px;font-weight:600">🎯 悬赏任务 {{ i }}</span>
        <el-tag size="small" type="success">进行中</el-tag>
      </div>
      <div style="font-size:12px;color:#999;margin-top:4px">帮助解答编程问题，提供详细思路</div>
      <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px">
        <span style="font-size:12px;color:#999">👤 发布者{{ i }}</span>
        <span style="font-size:16px;color:#ff4d4f;font-weight:bold">{{ i * 50 }} 积分</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { TableRecord } from '@/api'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()
void props
</script>
