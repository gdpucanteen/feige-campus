<template>
  <el-popover
    :width="264"
    placement="bottom-start"
    trigger="click"
    :show-arrow="false"
    popper-class="cf-popper"
  >
    <template #reference>
      <button
        type="button"
        class="cf-trigger"
        data-test="color-field-trigger"
        :title="modelValue || peTitleFallback"
      >
        <span class="cf-trigger__dot" :style="{ background: displaySwatch }" />
        <span class="cf-trigger__hex">{{ displayHex }}</span>
      </button>
    </template>

    <div class="cf-panel">
      <div v-for="group in colorGroups" :key="group.name" class="cf-group">
        <p class="cf-group__name">{{ group.name }}</p>
        <div class="cf-group__swatches">
          <button
            v-for="swatch in group.colors"
            :key="swatch"
            type="button"
            class="cf-swatch"
            :class="{ 'is-active': isActive(swatch) }"
            :style="{ background: swatch }"
            :data-test="`color-swatch-${swatch.slice(1)}`"
            :title="swatch"
            @click="choose(swatch)"
          />
        </div>
      </div>

      <div class="cf-custom">
        <el-color-picker
          class="cf-custom__picker"
          :model-value="hexSafe"
          @update:model-value="onNativePick"
        />
        <el-input
          :model-value="hexDraft"
          class="cf-custom__input"
          placeholder="#1a1a1a"
          data-test="color-hex-input"
          @update:model-value="onHexDraft"
          @change="commitHex"
        />
      </div>
    </div>
  </el-popover>
</template>

<script setup lang="ts">
/**
 * 颜色字段（属性面板 style.kind === 'color' 的增强控件）。
 *
 * 输出仍是协议合法的颜色串（#RGB/#RRGGBB/#RRGGBBAA，见 page-schema-v3 COLOR_RE），
 * 只是把原来光秃秃的 el-color-picker 换成「分组预设色板 + HEX 直输 + 原生取色器」，
 * 对标微搭/宜搭/Figma 的取色面板。不引入 token:xxx 的编辑——那是主题 token 引用，
 * 预设与自定义一律落 HEX，运营在面板里所见即所得。
 */
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = defineProps<{ modelValue: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const HEX_RE = /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/

/** 品牌色阶（10）：以品牌主色 #4f46e5 为中心的深浅渐变。 */
const BRAND_SCALE = [
  '#eef2ff', '#e0e7ff', '#c7d2fe', '#a5b4fc', '#818cf8',
  '#6366f1', '#4f46e5', '#4338ca', '#3730a3', '#312e81',
] as const

/** 中性色阶（10）：白 → 黑的灰阶。 */
const NEUTRAL_SCALE = [
  '#ffffff', '#f9fafb', '#f3f4f6', '#e5e7eb', '#d1d5db',
  '#9ca3af', '#6b7280', '#4b5563', '#1f2937', '#111827',
] as const

/** 语义色（5）：success / warning / danger / info / neutral。 */
const SEMANTIC_COLORS = [
  '#22c55e', '#f59e0b', '#ef4444', '#64748b', '#94a3b8',
] as const

/** 流行色（25）：运营高频配色，避开品牌/中性/语义三族以保持分组互斥。 */
const TRENDY_COLORS = [
  '#f43f5e', '#e11d48', '#fb7185', '#f97316', '#fb923c',
  '#fbbf24', '#eab308', '#fde047', '#84cc16', '#10b981',
  '#14b8a6', '#2dd4bf', '#06b6d4', '#22d3ee', '#38bdf8',
  '#0ea5e9', '#3b82f6', '#a855f7', '#8b5cf6', '#d946ef',
  '#ec4899', '#f472b6', '#78350f', '#92400e', '#475569',
] as const

const colorGroups = computed(() => [
  { name: t('admin.v2.pageEditor.color.brand'), colors: [...BRAND_SCALE] },
  { name: t('admin.v2.pageEditor.color.neutral'), colors: [...NEUTRAL_SCALE] },
  { name: t('admin.v2.pageEditor.color.semantic'), colors: [...SEMANTIC_COLORS] },
  { name: t('admin.v2.pageEditor.color.trendy'), colors: [...TRENDY_COLORS] },
])

const peTitleFallback = computed(() => t('admin.v2.pageEditor.color.pickTitle'))

function normalizeHex(raw: string): string {
  const trimmed = String(raw ?? '').trim()
  if (HEX_RE.test(trimmed)) return trimmed
  if (/^[0-9a-fA-F]{6}$/.test(trimmed)) return `#${trimmed}`
  if (/^[0-9a-fA-F]{3}$/.test(trimmed)) return `#${trimmed}`
  return ''
}

/** 当前值是否是可展示的 HEX（token:xxx 或空值不进色板高亮）。 */
const displaySwatch = computed(() => (HEX_RE.test(props.modelValue) ? props.modelValue : 'transparent'))
const displayHex = computed(() => (HEX_RE.test(props.modelValue) ? props.modelValue.toUpperCase()
  : props.modelValue || t('admin.v2.pageEditor.color.unset')))

/** el-color-picker 只吃 HEX；非 HEX 当前值（token 引用）给空，避免它渲染报错。 */
const hexSafe = computed(() => (HEX_RE.test(props.modelValue) ? props.modelValue : ''))

const hexDraft = ref('')
watch(
  () => props.modelValue,
  (value) => { hexDraft.value = HEX_RE.test(value) ? value : '' },
  { immediate: true },
)

function isActive(swatch: string): boolean {
  const current = props.modelValue.toLowerCase()
  const target = swatch.toLowerCase()
  return current === target || normalizeHex(current).toLowerCase() === target
}

function choose(value: string): void {
  emit('update:modelValue', value)
}

function onNativePick(value: string | null): void {
  if (value) emit('update:modelValue', value)
}

function onHexDraft(value: string): void {
  hexDraft.value = value
}

function commitHex(): void {
  const normalized = normalizeHex(hexDraft.value)
  if (normalized) emit('update:modelValue', normalized)
  else hexDraft.value = HEX_RE.test(props.modelValue) ? props.modelValue : ''
}
</script>

<style scoped>
.cf-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px 0 4px;
  border: 1px solid #dcdfe6;
  border-radius: 6px;
  background: #fff;
  cursor: pointer;
  font-size: 12px;
  color: #606266;
}
.cf-trigger:hover { border-color: #a5b4fc; }
.cf-trigger__dot {
  width: 20px;
  height: 20px;
  border-radius: 4px;
  border: 1px solid rgba(0, 0, 0, 0.12);
  background: conic-gradient(#fff 0 25%, #e5e7eb 0 50%, #fff 0 75%, #e5e7eb 0);
}
.cf-trigger__hex { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }

.cf-panel { display: flex; flex-direction: column; gap: 10px; }
.cf-group__name {
  margin: 0 0 6px;
  font-size: 11px;
  font-weight: 600;
  color: #909399;
}
.cf-group__swatches {
  display: grid;
  grid-template-columns: repeat(10, 1fr);
  gap: 4px;
}
.cf-swatch {
  aspect-ratio: 1 / 1;
  padding: 0;
  border: 1px solid rgba(0, 0, 0, 0.1);
  border-radius: 4px;
  cursor: pointer;
  transition: transform 0.12s ease;
}
.cf-swatch:hover { transform: scale(1.12); }
.cf-swatch.is-active {
  box-shadow: 0 0 0 2px #fff, 0 0 0 4px #4f46e5;
}
.cf-custom { display: flex; align-items: center; gap: 8px; padding-top: 8px; border-top: 1px solid #ebeef5; }
.cf-custom__input { flex: 1; }
</style>
