<template>
  <div :style="cardStyle">
    <div
      v-if="data.showAvatar"
      :style="avatarStyle"
    >
      U
    </div>
    <div style="flex:1">
      <div
        v-if="data.showNickname"
        style="font-size:16px;font-weight:600"
      >{{ t('用户昵称') }}</div>
      <div style="display:flex;gap:8px;margin-top:2px">
        <span
          v-if="data.showScore"
          style="font-size:12px;color:#999"
        >{{ t('admin.pageBuilder.blocks.points') }}: 1000</span>
        <span
          v-if="data.showLevel"
          style="font-size:12px;color:var(--accent, var(--feige-primary))"
        >Lv.{{ data.level || 1 }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const cardStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  display: 'flex',
  alignItems: 'center',
  gap: '12px',
}))
const avatarStyle = computed(() => {
  const size = toNumber(props.data.avatarSize, 48)
  return {
    width: size + 'px',
    height: size + 'px',
    borderRadius: '50%',
    background: 'linear-gradient(135deg, #667eea, #764ba2)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    color: '#fff',
    fontSize: size * 0.4 + 'px',
  }
})
</script>
