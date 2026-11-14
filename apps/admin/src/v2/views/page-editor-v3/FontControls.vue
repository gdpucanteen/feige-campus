<template>
  <div class="fc-group" :data-test="`font-controls-${variant}`" role="group">
    <button
      v-for="opt in options"
      :key="opt"
      type="button"
      class="fc-btn"
      :class="{ 'is-active': modelValue === opt }"
      :data-test="`font-control-${variant}-${opt}`"
      :title="labelOf(opt)"
      :aria-pressed="modelValue === opt"
      @click="choose(opt)"
    >
      <span v-if="variant === 'align'" class="fc-align" :data-align="opt">
        <i /><i /><i />
      </span>
      <span v-else>{{ labelOf(opt) }}</span>
    </button>
  </div>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
/**
 * 字体类枚举的分段控件（fontWeight / textAlign）。
 *
 * 候选值由调用方（style-spec enumValues）注入：面板只渲染协议允许的值，
 * 不会造出一个发不出去的「中等(500)」「两端对齐」按钮——那些值不在 style-spec 的
 * enumValues 里，写进文档会被发布校验判 STYLE_INVALID。所见即所发。
 * 对齐用纯 CSS 三横条绘制（左/中/右），不依赖具体版本的 EP 图标导出。
 */
const props = defineProps<{
  modelValue: string
  variant: 'weight' | 'align'
  /** 协议允许的枚举值（来自 styleField.enumValues）。 */
  options: readonly string[]
}>()
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const { t } = useI18n()

function labelOf(opt: string): string {
  if (props.variant === 'weight') {
    if (opt === 'bold' || opt === '700') return t('admin.v2.pageEditor.font.bold')
    if (opt === '500') return t('admin.v2.pageEditor.font.medium')
    if (opt === 'normal' || opt === '400') return t('admin.v2.pageEditor.font.normal')
    return opt
  }
  if (opt === 'left') return t('admin.v2.pageEditor.font.alignLeft')
  if (opt === 'center') return t('admin.v2.pageEditor.font.alignCenter')
  if (opt === 'right') return t('admin.v2.pageEditor.font.alignRight')
  if (opt === 'justify') return t('admin.v2.pageEditor.font.alignJustify')
  return opt
}

function choose(opt: string): void {
  emit('update:modelValue', opt)
}
</script>

<style scoped>
.fc-group {
  display: inline-flex;
  padding: 2px;
  border: 1px solid var(--feige-border-color);
  border-radius: 6px;
  background: var(--feige-surface-2);
}
.fc-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 30px;
  height: 24px;
  padding: 0 8px;
  border: none;
  border-radius: 4px;
  background: transparent;
  color: var(--feige-text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.fc-btn:hover { color: var(--feige-primary); }
.fc-btn.is-active {
  background: var(--feige-surface);
  color: var(--feige-primary);
  font-weight: 600;
  box-shadow: none;
}

/* 对齐示意：三条横线，按 data-align 对齐 */
.fc-align {
  display: inline-flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  width: 14px;
  height: 12px;
}
.fc-align i {
  display: block;
  height: 1.5px;
  border-radius: 1px;
  background: currentColor;
}
.fc-align i:nth-child(1) { width: 100%; }
.fc-align i:nth-child(2) { width: 70%; }
.fc-align i:nth-child(3) { width: 85%; }
.fc-align[data-align='center'] i { margin-left: auto; margin-right: auto; }
.fc-align[data-align='center'] i:nth-child(1) { width: 100%; }
.fc-align[data-align='right'] i { margin-left: auto; }
.fc-align[data-align='right'] i:nth-child(1) { width: 100%; margin-left: 0; }
</style>
