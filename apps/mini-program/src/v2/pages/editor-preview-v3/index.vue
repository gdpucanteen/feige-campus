<template>
  <main class="lowcode-preview-v3" :data-editor-theme="theme" :style="pageStyle" aria-live="polite">
    <header v-if="schema" class="preview-header">
      <span class="preview-eyebrow">FEIGE CAMPUS</span>
      <strong>{{ schema.pageMeta.title || pageKey }}</strong>
      <span class="preview-status">实时预览 · v{{ revision }}</span>
    </header>

    <section v-if="schema" class="preview-content">
      <div
        v-for="region in schema.regions"
        :key="region.id"
        class="preview-region"
        :style="regionStyle(region.layout)"
      >
        <LowcodeNode
          v-for="node in region.nodes"
          :key="node.id"
          :node="node"
          :theme="themeTokens"
          :resolve-asset="resolveAsset"
          @action="onAction"
        />
      </div>
    </section>

    <section v-else class="preview-empty">
      <div class="preview-empty__mark">F</div>
      <h1>请先在 V3 编辑器打开 H5 预览</h1>
      <p>编辑器会通过同源实时通道推送页面、主题和节点变化。</p>
    </section>

    <div v-if="actionMessage" class="preview-toast">{{ actionMessage }}</div>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { createLowcodePreviewChannel, getLowcodePreviewState, type LowcodePreviewMessageEvent, type LowcodePreviewTheme } from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { resolveThemeTokens } from '../../lowcode/render/theme'
import type { LowcodeThemeTokens } from '../../lowcode/render/tokens'
import type { LowcodePageSchemaV3 } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

const isH5 = typeof window !== 'undefined' && typeof document !== 'undefined'
const channel = isH5 ? createLowcodePreviewChannel() : null
const schema = ref<LowcodePageSchemaV3 | null>(null)
const pageKey = ref('')
const theme = ref<LowcodePreviewTheme>('light')
const revision = ref(0)
const globalTokens = ref<Record<string, unknown>>({})
const actionMessage = ref('')
const ownSourceId = readOwnSourceId()
let actionTimer: ReturnType<typeof setTimeout> | undefined

function readOwnSourceId(): string | undefined {
  if (!isH5) return undefined
  const value = new URLSearchParams(window.location.search).get('sourceId')
  return value?.trim() || undefined
}

const themeTokens = computed<LowcodeThemeTokens>(() => resolveThemeTokens(schema.value?.themeRef))
const pageStyle = computed(() => ({
  '--preview-page-bg': typeof globalTokens.value.pageBackground === 'string'
    ? globalTokens.value.pageBackground
    : theme.value === 'dark' ? '#09090b' : '#f5f6fa',
  '--preview-font': typeof globalTokens.value.fontFamily === 'string'
    ? globalTokens.value.fontFamily
    : 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
}))

function acceptMessage(value: unknown): void {
  const next = getLowcodePreviewState(value, revision.value, ownSourceId)
  if (!next) return
  schema.value = next.schema
  pageKey.value = next.pageKey
  theme.value = next.theme
  revision.value = next.revision
  globalTokens.value = next.global
}

function onMessage(event: LowcodePreviewMessageEvent): void { acceptMessage(event.data) }
function onWindowMessage(event: MessageEvent<unknown>): void {
  if (window.opener && event.source !== window.opener) return
  acceptMessage(event.data)
}
function onAction(payload: { actionId: string }): void {
  actionMessage.value = `预览动作：${payload.actionId}`
  if (actionTimer) clearTimeout(actionTimer)
  actionTimer = setTimeout(() => { actionMessage.value = '' }, 1800)
}
function resolveAsset(assetId: string): string | Promise<string> { return resolveLowcodeAsset(assetId) }

onMounted(() => {
  channel?.addEventListener('message', onMessage)
  if (isH5) window.addEventListener('message', onWindowMessage)
})

onBeforeUnmount(() => {
  channel?.removeEventListener('message', onMessage)
  if (isH5) window.removeEventListener('message', onWindowMessage)
  channel?.close()
  if (actionTimer) clearTimeout(actionTimer)
})
</script>

<style>
:root { color-scheme: light; background: #f5f6fa; }
html, body, #app { min-height: 100%; margin: 0; }
body { background: var(--preview-page-bg, #f5f6fa); font-family: var(--preview-font, Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif); }
.lowcode-preview-v3 { min-height: 100vh; color: #1d2433; background: var(--preview-page-bg, #f5f6fa); transition: background-color 180ms ease, color 180ms ease; }
.lowcode-preview-v3[data-editor-theme='dark'] { color: #f5f5f7; }
.preview-header { position: sticky; top: 0; z-index: 10; display: flex; align-items: center; gap: 12px; min-height: 56px; padding: 0 24px; color: inherit; background: color-mix(in srgb, var(--preview-page-bg, #f5f6fa) 86%, transparent); border-bottom: 1px solid color-mix(in srgb, currentColor 12%, transparent); backdrop-filter: blur(18px); }
.preview-eyebrow { color: #4f46e5; font-size: 10px; font-weight: 800; letter-spacing: .14em; }
.preview-header strong { font-size: 15px; }
.preview-status { margin-left: auto; color: color-mix(in srgb, currentColor 55%, transparent); font-size: 11px; }
.preview-content { width: min(100%, 920px); margin: 0 auto; padding: 24px 20px 72px; }
.preview-region { width: 100%; }
.preview-empty { display: grid; min-height: 100vh; place-content: center; justify-items: center; gap: 10px; padding: 32px; text-align: center; }
.preview-empty__mark { display: grid; width: 56px; height: 56px; place-items: center; border-radius: 18px; color: #fff; font-size: 26px; font-weight: 800; background: linear-gradient(135deg, #111827, #4f46e5); box-shadow: 0 14px 30px rgba(79, 70, 229, .24); }
.preview-empty h1 { max-width: 520px; margin: 10px 0 0; font-size: 18px; }
.preview-empty p { max-width: 520px; margin: 0; color: color-mix(in srgb, currentColor 58%, transparent); font-size: 13px; line-height: 1.6; }
.preview-toast { position: fixed; right: 18px; bottom: 18px; z-index: 30; padding: 10px 14px; border: 1px solid rgba(79, 70, 229, .24); border-radius: 12px; color: #3730a3; background: rgba(238, 242, 255, .94); box-shadow: 0 12px 30px rgba(15, 23, 42, .12); font-size: 12px; }
@media (max-width: 640px) { .preview-header { padding: 0 16px; } .preview-status { display: none; } .preview-content { padding: 16px 12px 48px; } }
</style>
