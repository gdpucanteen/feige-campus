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
            :style="{ background: swatch, color: swatchInk(swatch) }"
            :data-test="`color-swatch-${swatch.slice(1)}`"
            :title="swatch"
            :aria-pressed="isActive(swatch)"
            @click="choose(swatch)"
          >
            <span v-if="isActive(swatch)" class="cf-swatch__check">✓</span>
          </button>
        </div>
      </div>

      <div class="cf-custom">
        <el-input
          :model-value="hexDraft"
          class="cf-custom__input"
          placeholder="#3B6FE0 / #FFFFFF"
          data-test="color-hex-input"
          @update:model-value="onHexDraft"
          @change="commitHex"
        />
      </div>
      <p
        v-if="hexError"
        class="cf-custom__error"
        data-test="color-hex-error"
        role="alert"
      >{{ hexError }}</p>
    </div>
  </el-popover>
</template>

<script setup lang="ts">
/**
 * 颜色字段（属性面板 style.kind === 'color' 的增强控件）。
 *
 * 输出仍是协议合法的颜色串（#RGB/#RRGGBB/#RRGGBBAA，见 page-schema-v3 COLOR_RE），
 * 面板提供蓝白品牌色板，任意自定义色通过 HEX 直输；不再挂原生彩虹取色器。
 */
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = defineProps<{ modelValue: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const HEX_RE = /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/

/** 蓝白品牌色板：主色深浅 + 冷白纸感 + 墨蓝正文 + 低饱和语义色；任意色仍可 HEX 直输。 */
const BRAND_SWATCHES = [
  '#3b6fe0', '#6a93ea', '#2f5bc0', '#dce8ff',
  '#f4f8fe', '#ffffff', '#182842', '#5a6e8a',
  '#1f8f68', '#b7791f', '#c2413b',
] as const

const colorGroups = computed(() => [
  { name: t('admin.v2.pageEditor.color.brand'), colors: [...BRAND_SWATCHES] },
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

const hexDraft = ref('')
/** 非法 HEX 就地提示：不再静默回滚输入，否则用户看不出为什么不生效。 */
const hexError = ref('')
watch(
  () => props.modelValue,
  (value) => {
    hexDraft.value = HEX_RE.test(value) ? value : ''
    hexError.value = ''
  },
  { immediate: true },
)

/** 深底用白勾、浅底用墨蓝勾，避免色板上出现看不见的选中标记。 */
function swatchInk(hex: string): string {
  const raw = hex.replace('#', '')
  if (raw.length < 6) return '#182842'
  const r = parseInt(raw.slice(0, 2), 16)
  const g = parseInt(raw.slice(2, 4), 16)
  const b = parseInt(raw.slice(4, 6), 16)
  return (r * 0.299 + g * 0.587 + b * 0.114) > 150 ? '#182842' : '#ffffff'
}

function isActive(swatch: string): boolean {
  const current = props.modelValue.toLowerCase()
  const target = swatch.toLowerCase()
  return current === target || normalizeHex(current).toLowerCase() === target
}

function choose(value: string): void {
  hexError.value = ''
  emit('update:modelValue', value)
}

function onHexDraft(value: string): void {
  hexDraft.value = value
  // 用户开始修正输入时先把红字撤掉，避免旧错误压在新内容上；提交时再校验。
  if (hexError.value) hexError.value = ''
}

function commitHex(): void {
  const raw = hexDraft.value.trim()
  // 清空输入 = 取消设置：emit ''，由视图层把该键从 schema 删除（无色 ≠ 黑色，不能静默维持旧值）
  if (!raw) {
    hexDraft.value = ''
    hexError.value = ''
    emit('update:modelValue', '')
    return
  }
  const normalized = normalizeHex(raw)
  if (normalized) {
    hexError.value = ''
    emit('update:modelValue', normalized)
    return
  }
  // 非法输入：保留用户所写并给出就地错误，不再无声回滚到旧值（否则看起来像"点了没反应"）。
  hexError.value = t('admin.v2.pageEditor.color.invalidHex')
}
</script>

<style scoped>
.cf-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px 0 4px;
  border: 1px solid var(--feige-border-color);
  border-radius: 6px;
  background: var(--feige-surface);
  cursor: pointer;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.cf-trigger:hover { border-color: var(--feige-primary-lighter, #dce8ff); }
.cf-trigger__dot {
  width: 20px;
  height: 20px;
  border-radius: 4px;
  border: 1px solid var(--feige-border-color);
  background: conic-gradient(#fff 0 25%, var(--feige-border-color) 0 50%, #fff 0 75%, var(--feige-border-color) 0);
}
.cf-trigger__hex { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }

.cf-panel { display: flex; flex-direction: column; gap: 10px; }
.cf-group__name {
  margin: 0 0 6px;
  font-size: 11px;
  font-weight: 600;
  color: var(--feige-text-secondary);
}
.cf-group__swatches {
  display: flex;
  gap: 6px;
}
.cf-swatch {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 1px solid var(--feige-border-color);
  border-radius: 4px;
  cursor: pointer;
  transition: transform 0.12s ease;
}
.cf-swatch__check { font-size: 14px; font-weight: 700; line-height: 1; }
.cf-swatch:hover { transform: scale(1.12); }
.cf-swatch.is-active {
  box-shadow: 0 0 0 2px var(--feige-surface), 0 0 0 4px var(--feige-primary);
}
.cf-custom { display: flex; align-items: center; gap: 8px; padding-top: 8px; border-top: 1px solid var(--feige-border-color); }
.cf-custom__input { flex: 1; }
.cf-custom__error {
  margin: 6px 0 0;
  font-size: 11px;
  line-height: 1.4;
  color: var(--feige-danger-text, #c22f3c);
}
</style>
