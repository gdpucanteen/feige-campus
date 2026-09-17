<template>
  <div class="icon-picker">
    <el-input
      v-model="iconValue"
      size="small"
      :placeholder="t('输入 emoji 或文字')"
      style="flex: 1"
      @change="emit('change')"
    >
      <template #prepend>
        <span style="font-size: 18px">{{ iconValue || '?' }}</span>
      </template>
    </el-input>
    <el-popover
      trigger="click"
      width="280"
      placement="bottom"
    >
      <template #reference>
        <el-button
          size="small"
          :icon="Grid"
        >{{ t('选择') }}</el-button>
      </template>
      <div class="icon-grid">
        <div
          v-for="emoji in emojiList"
          :key="emoji"
          class="icon-cell"
          @click="select(emoji)"
        >
          {{ emoji }}
        </div>
      </div>
    </el-popover>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Grid } from '@element-plus/icons-vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { modelValue } = defineProps<{ modelValue: string }>()
const emit = defineEmits<{
  'update:modelValue': [value: string]
  change: []
}>()

const iconValue = computed({
  get: () => modelValue,
  set: (val: string) => emit('update:modelValue', val),
})

const select = (emoji: string) => {
  emit('update:modelValue', emoji)
  emit('change')
}

const emojiList = [
  '📢', '🔔', '🎯', '🎉', '🎁', '🎰', '🏆', '🏆',
  '🎒', '🛍️', '📝', '💬', '👤', '💰', '📊', '📈',
  '🔥', '⭐', '❤️', '👍', '✅', '❌', '⚠️', '🚀',
  '📚', '🎓', '🏫', '📅', '⏰', '🕐', '📌', '📍',
  '🍔', '☕', '🍕', '🍜', '🎮', '⚽', '🏀', '🎵',
  '📱', '💻', '🖥️', '📷', '🎥', '🎬', '🔍', '🔎',
  '🏠', '🏥', '🚗', '✈️', '🚂', '🚌', '🚲', '🛵',
  '1️⃣', '2️⃣', '3️⃣', '4️⃣', '5️⃣', '6️⃣', '7️⃣', '8️⃣',
  '🌟', '✨', '💫', '🌈', '☀️', '🌙', '❄️', '⚡',
  '🏃', '🚶', '💪', '🤝', '👏', '🙏', '💯', '🔔',
  '🛒', '🏷️', '💳', '💵', '🪙', '💎', '👑', '🎖️',
  '🔴', '🟠', '🟡', '🟢', '🔵', '🟣', '⚫', '⚪',
]
</script>

<style scoped>
.icon-picker { display: flex; gap: 4px; align-items: center; }
.icon-grid { display: grid; grid-template-columns: repeat(8, 1fr); gap: 4px; max-height: 240px; overflow-y: auto; }
.icon-cell { width: 32px; height: 32px; display: flex; align-items: center; justify-content: center; font-size: 20px; cursor: pointer; border-radius: 4px; transition: all 0.15s; }
.icon-cell:hover { background: #f0f0ff; transform: scale(1.2); }
</style>
