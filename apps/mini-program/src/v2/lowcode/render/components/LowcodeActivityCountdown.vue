<template><text class="lowcode-countdown">{{ prefixText }}{{ remaining }}</text></template>
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
const props = withDefaults(defineProps<{ endsAt: string; prefixText?: string }>(), { prefixText: '' })
const now = ref(Date.now())
let timer: ReturnType<typeof setInterval> | undefined
const remaining = computed(() => {
  const seconds = Math.max(0, Math.floor((Date.parse(props.endsAt) - now.value) / 1000))
  const h = String(Math.floor(seconds / 3600)).padStart(2, '0')
  const m = String(Math.floor((seconds % 3600) / 60)).padStart(2, '0')
  const s = String(seconds % 60).padStart(2, '0')
  return seconds > 0 ? `${h}:${m}:${s}` : t('mini.lowcode.ended')
})
onMounted(() => { timer = setInterval(() => { now.value = Date.now() }, 1000) })
onBeforeUnmount(() => { if (timer) clearInterval(timer) })
</script>
<style>.lowcode-countdown { color: inherit; font-size: inherit; }</style>