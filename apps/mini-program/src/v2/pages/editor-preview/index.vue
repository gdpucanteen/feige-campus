<template>
  <main
    class="editor-preview"
    :data-editor-theme="theme"
    :style="pageStyle"
    aria-live="polite"
  >
    <template v-if="isH5">
      <header v-if="page" class="preview-header">
        <span class="preview-eyebrow">FEIGE CAMPUS</span>
        <strong>{{ page.settings?.navTitle || pageKey || '校园页面' }}</strong>
        <span class="preview-status">实时预览 · v{{ revision }}</span>
      </header>

      <section v-if="page" class="preview-content">
        <BlockRenderer
          v-for="block in page.blocks"
          :key="block.id"
          :block="block"
          :global-tokens="globalTokens"
        />
      </section>

      <section v-else class="preview-empty">
        <div class="preview-empty__mark">F</div>
        <h1>请先在 Admin 编辑器点击打开真实 H5 预览</h1>
        <p>预览窗口会接收编辑器保存的页面、全局样式和主题变化。</p>
      </section>
    </template>

    <section v-else class="preview-empty">
      <div class="preview-empty__mark">F</div>
      <h1>请在 H5 打开预览</h1>
      <p>此页面只用于 Admin 编辑器的真实浏览器预览，不参与小程序运行时。</p>
    </section>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { createPreviewChannel, type PageSchema, type PreviewTheme } from '@feige/page-renderer-schema'
import BlockRenderer from './BlockRenderer.vue'
import { getPreviewPage } from './renderer'

const isH5 = typeof window !== 'undefined' && typeof document !== 'undefined'
const channel = isH5 ? createPreviewChannel() : null
const page = ref<(PageSchema & { schemaVersion: number }) | null>(null)
const pageKey = ref('')
const theme = ref<PreviewTheme>('light')
const revision = ref(0)
const globalTokens = ref<Record<string, unknown>>({})
// 本预览窗归属的编辑器会话（URL ?sourceId= 注入）：只接受同一会话的广播，多编辑器标签页不串台。
// 未携带 sourceId 的旧入口按"接受任意会话"运行（向后兼容），但 admin 端始终会带上。
const ownSourceId = ref<string | undefined>(readOwnSourceId())

function readOwnSourceId(): string | undefined {
  if (!isH5) return undefined
  try {
    const value = new URLSearchParams(window.location.search).get('sourceId')
    return value && value.length > 0 ? value : undefined
  } catch {
    return undefined
  }
}

const pageStyle = computed(() => {
  const pageBackground = page.value?.settings?.bgColor
  const tokenBackground = globalTokens.value.pageBackground
  const background = typeof pageBackground === 'string' && pageBackground.trim()
    ? pageBackground
    : typeof tokenBackground === 'string' && tokenBackground.trim()
      ? tokenBackground
      : '#f5f6fa'

  return {
    '--preview-page-bg': background,
    '--preview-font': typeof globalTokens.value.fontFamily === 'string' ? globalTokens.value.fontFamily : 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
  }
})

function acceptPreviewMessage(message: unknown): void {
  const next = getPreviewPage(message, revision.value, ownSourceId.value)
  if (!next) return

  pageKey.value = next.pageKey
  page.value = next.page
  theme.value = next.theme
  revision.value = next.revision
  globalTokens.value = next.global
}

function handleMessage(event: MessageEvent<unknown>): void {
  acceptPreviewMessage(event.data)
}

function handleWindowMessage(event: MessageEvent<unknown>): void {
  if (typeof window !== 'undefined' && window.opener && event.source !== window.opener) return
  acceptPreviewMessage(event.data)
}

onMounted(() => {
  channel?.addEventListener('message', handleMessage)
  if (isH5) window.addEventListener('message', handleWindowMessage)
})

onBeforeUnmount(() => {
  channel?.removeEventListener('message', handleMessage)
  if (isH5) window.removeEventListener('message', handleWindowMessage)
  channel?.close()
})
</script>

<style>
:root {
  color-scheme: light;
  background: #f5f6fa;
}

:root[data-editor-theme='dark'] {
  color-scheme: dark;
  background: #09090b;
}

html,
body,
#app {
  min-height: 100%;
  margin: 0;
}

body {
  background: var(--preview-page-bg, #f5f6fa);
  font-family: var(--preview-font, Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif);
}

.editor-preview {
  min-height: 100vh;
  color: #1d2433;
  background: var(--preview-page-bg, #f5f6fa);
  transition: background-color 180ms ease, color 180ms ease;
}

.editor-preview[data-editor-theme='dark'] {
  color: #f5f5f7;
}

.preview-header {
  position: sticky;
  top: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 56px;
  padding: 0 24px;
  color: inherit;
  background: color-mix(in srgb, var(--preview-page-bg, #f5f6fa) 86%, transparent);
  border-bottom: 1px solid color-mix(in srgb, currentColor 12%, transparent);
  backdrop-filter: blur(18px);
}

.preview-eyebrow {
  color: #4f46e5;
  font-size: 10px;
  font-weight: 800;
  letter-spacing: .14em;
}

.preview-header strong {
  font-size: 15px;
}

.preview-status {
  margin-left: auto;
  color: color-mix(in srgb, currentColor 55%, transparent);
  font-size: 11px;
}

.preview-content {
  width: min(100%, 920px);
  margin: 0 auto;
  padding: 24px 20px 72px;
}

.preview-empty {
  display: grid;
  min-height: 100vh;
  place-content: center;
  justify-items: center;
  gap: 10px;
  padding: 32px;
  text-align: center;
}

.preview-empty__mark {
  display: grid;
  width: 56px;
  height: 56px;
  place-items: center;
  border-radius: 18px;
  color: #fff;
  font-size: 26px;
  font-weight: 800;
  background: linear-gradient(135deg, #111827, #4f46e5);
  box-shadow: 0 14px 30px rgba(79, 70, 229, .24);
}

.preview-empty h1 {
  max-width: 520px;
  margin: 10px 0 0;
  font-size: 18px;
}

.preview-empty p {
  max-width: 520px;
  margin: 0;
  color: color-mix(in srgb, currentColor 58%, transparent);
  font-size: 13px;
  line-height: 1.6;
}

@media (max-width: 640px) {
  .preview-header {
    padding: 0 16px;
  }

  .preview-status {
    display: none;
  }

  .preview-content {
    padding: 16px 12px 48px;
  }
}
</style>