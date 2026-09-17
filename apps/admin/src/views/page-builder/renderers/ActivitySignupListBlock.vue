<template>
  <div style="padding:8px">
    <div
      v-for="i in 3"
      :key="i"
      style="background:#fff;border-radius:12px;overflow:hidden;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.06)"
    >
      <div style="height:80px;background:linear-gradient(135deg,#667eea,#764ba2);display:flex;align-items:center;justify-content:center;font-size:28px;color:#fff">🎯</div>
      <div style="padding:12px">
        <div style="font-size:14px;font-weight:600">活动报名 {{ i }}</div>
        <div style="font-size:12px;color:#999;margin-top:2px">校园歌手大赛 / 社团招新 / 志愿活动</div>
        <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px">
          <span style="font-size:12px;color:var(--accent, var(--feige-primary))">已报名 {{ i * 15 }} 人</span>
          {{ t('立即报名') }}
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()
void props
</script>
