<template>
  <div
    class="pb-preview"
    :style="pageStyle"
  >
    <!-- 顶部信息条 -->
    <header class="pb-preview__bar">
      <el-button
        :icon="ArrowLeft"
        size="small"
        circle
        @click="goBack"
      />
      <span class="pb-preview__title">{{ pageName || t('页面预览') }}</span>
      <el-tag
        size="small"
        type="success"
      >{{ t('admin.pageBuilder.statePublished') }}</el-tag>
      <span class="pb-preview__spacer" />
      <el-radio-group
        :model-value="canvasWidth"
        size="small"
        @update:model-value="(v: string | number | boolean | undefined) => (canvasWidth = Number(v))"
      >
        <el-radio-button :value="375">
          {{ t('admin.pageBuilder.phone') }}
        </el-radio-button>
        <el-radio-button :value="768">
          {{ t('admin.pageBuilder.tablet') }}
        </el-radio-button>
        <el-radio-button :value="1200">
          PC
        </el-radio-button>
      </el-radio-group>
    </header>

    <!-- 渲染区 -->
    <div class="pb-preview__stage">
      <div
        v-if="loading"
        class="pb-preview__status"
      >
        <el-icon
          class="is-loading"
          size="28"
        ><Loading /></el-icon>
      </div>
      <el-result
        v-else-if="loadError"
        icon="error"
        :title="t('admin.pageBuilder.previewFail')"
        :sub-title="loadError"
      />
      <div
        v-else-if="blocks.length === 0"
        class="pb-preview__status"
      >
        <el-empty :description="t('admin.pageBuilder.emptyBlocks')" />
      </div>
      <div
        v-else
        class="pb-preview__canvas"
        :style="{ maxWidth: canvasWidth + 'px' }"
      >
        <component
          :is="BlockRenderers"
          v-for="block in blocks"
          :key="block.id"
          :type="block.type"
          :data="block.props"
          :preview="false"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ArrowLeft, Loading } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { pageBuilderApi } from '@/api'
import { parsePageSchema } from '@feige/page-renderer-schema'
import BlockRenderers from './block-renderers.vue'

/**
 * V58 工程三: PC 端页面渲染消费者
 *
 * 全屏渲染「已发布」的装修页面 — 与小程序动态页消费同一份 schema，
 * 使装修产物真正跨端（小程序动态页 + PC 全屏页）。
 * 认证沿用管理后台路由守卫（管理端可见）。
 */
const { t } = useI18n()
const route = useRoute()
const router = useRouter()

const loading = ref(true)
const loadError = ref('')
const pageName = ref('')
const blocks = ref<{ id: string; type: string; props: Record<string, unknown> }[]>([])
const canvasWidth = ref(1200)

const pageSettings = ref<{ bgColor?: string; accentColor?: string }>({})
const hexToRgbChannels = (hex: string): string => {
  const m = /^#?([0-9a-fA-F]{6})$/.exec(hex.trim())
  if (!m) return ''
  const n = parseInt(m[1], 16)
  return `${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}`
}

const pageStyle = computed(() => {
  const style: Record<string, string> = {}
  if (pageSettings.value.bgColor) style.background = pageSettings.value.bgColor
  if (pageSettings.value.accentColor) {
    const c = pageSettings.value.accentColor
    style['--accent'] = c
    style['--accent-light'] = `color-mix(in srgb, ${c}, white 30%)`
    style['--accent-dark'] = `color-mix(in srgb, ${c}, black 15%)`
    const rgb = hexToRgbChannels(c)
    if (rgb) {
      style['--accent-rgb'] = rgb
      style['--accent-soft'] = `rgba(${rgb}, 0.10)`
    }
  }
  return style
})

const goBack = () => {
  if (window.history.length > 1) router.back()
  else router.push('/page-builder/list')
}

onMounted(async () => {
  const id = String(route.params.id || '')
  if (!id) {
    loadError.value = t('admin.pageBuilder.missingParam')
    loading.value = false
    return
  }
  try {
    const page = await pageBuilderApi.detail(id)
    pageName.value = (page as { pageName?: string }).pageName || ''
    const raw = (page as { schema?: string }).schema
    const parsed = parsePageSchema(raw || '')
    if (!parsed.ok || !parsed.schema) {
      loadError.value = t('admin.pageBuilder.previewValidateFail')
      loading.value = false
      return
    }
    blocks.value = parsed.schema.blocks.map((b, i) => ({
      id: b.id || `block-${i}`,
      type: b.type,
      props: (b.props || {}) as Record<string, unknown>,
    }))
    pageSettings.value = {
      bgColor: parsed.schema.settings?.bgColor,
      accentColor: parsed.schema.settings?.accentColor,
    }
  } catch (e) {
    loadError.value = (e as Error).message || t('网络异常，请稍后重试')
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.pb-preview {
  min-height: 100vh;
  background: var(--feige-main-bg);
  display: flex;
  flex-direction: column;
}

.pb-preview__bar {
  position: sticky;
  top: 0;
  z-index: 100;
  display: flex;
  align-items: center;
  gap: var(--feige-space-3);
  padding: var(--feige-space-3) var(--feige-space-5);
  background: var(--feige-glass-bg);
  backdrop-filter: var(--feige-glass-blur);
  -webkit-backdrop-filter: var(--feige-glass-blur);
  border-bottom: 1px solid var(--feige-glass-border-subtle);
}

.pb-preview__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--feige-text-primary);
}

.pb-preview__spacer {
  flex: 1;
}

.pb-preview__stage {
  flex: 1;
  display: flex;
  justify-content: center;
  padding: var(--feige-space-6);
}

.pb-preview__status {
  padding: var(--feige-space-10);
  color: var(--feige-text-secondary);
}

.pb-preview__canvas {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-4);
}
</style>
