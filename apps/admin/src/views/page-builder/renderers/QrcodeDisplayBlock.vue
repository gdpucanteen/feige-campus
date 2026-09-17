<template>
  <div :style="frameStyle">
    <div v-if="data.showTitle" style="font-size:16px;font-weight:700;color:#333;margin-bottom:4px">{{ data.title }}</div>
    <div v-if="data.showDesc" style="font-size:13px;color:#999;margin-bottom:16px">{{ data.desc }}</div>
    <div :style="qrBoxStyle">
      <img v-if="qrCodeDataUrl" :src="qrCodeDataUrl" :style="{ width:toNumber(data.qrSize, 160)+'px', height:toNumber(data.qrSize, 160)+'px' }" alt="QR Code">
      <span v-else style="font-size:48px;color:#999">📋</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { TableRecord } from '@/api'
import QRCode from 'qrcode'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameStyle = computed(() => ({
  background: props.data.bgColor || '#fff',
  borderRadius: toNumber(props.data.borderRadius, 16) + 'px',
  padding: toNumber(props.data.paddingTop, 24) + 'px 20px',
  textAlign: 'center' as const,
}))
const qrBoxStyle = computed(() => ({
  width: toNumber(props.data.qrSize, 160) + 'px',
  height: toNumber(props.data.qrSize, 160) + 'px',
  margin: '0 auto',
  background: '#f5f5f5',
  borderRadius: '12px',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  border: '1px solid #e8e8e8',
  overflow: 'hidden',
}))

// #134修复: 集成 qrcode 库生成真实二维码
const qrCodeDataUrl = ref('')
const generateQrCode = async () => {
  const content = String(props.data.qrContent || '')
  if (!content) { qrCodeDataUrl.value = ''; return }
  try {
    const size = Number(props.data.qrSize) || 160
    qrCodeDataUrl.value = await QRCode.toDataURL(content, { width: size, margin: 1 })
  } catch {
    qrCodeDataUrl.value = ''
  }
}
watch(() => [props.data.qrContent, props.data.qrSize], generateQrCode, { immediate: true })

// 暴露内部状态供测试与父级调试（script setup 默认封闭）
defineExpose({ qrCodeDataUrl })
</script>
