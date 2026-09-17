<template>
  <div class="rich-text-editor">
    <div class="rte-toolbar">
      <button
        type="button"
        :title="t('加粗')"
        @click="exec('bold')"
      >
        <b>B</b>
      </button>
      <button
        type="button"
        :title="t('斜体')"
        @click="exec('italic')"
      >
        <i>I</i>
      </button>
      <button
        type="button"
        :title="t('下划线')"
        @click="exec('underline')"
      >
        <u>U</u>
      </button>
      <button
        type="button"
        :title="t('删除线')"
        @click="exec('strikeThrough')"
      >
        <s>S</s>
      </button>
      <span class="rte-divider" />
      <button
        type="button"
        :title="t('左对齐')"
        @click="exec('justifyLeft')"
      >
        ⬅
      </button>
      <button
        type="button"
        :title="t('居中')"
        @click="exec('justifyCenter')"
      >
        ⬌
      </button>
      <button
        type="button"
        :title="t('右对齐')"
        @click="exec('justifyRight')"
      >
        ➡
      </button>
      <span class="rte-divider" />
      <button
        type="button"
        :title="t('无序列表')"
        @click="exec('insertUnorderedList')"
      >
        •
      </button>
      <button
        type="button"
        :title="t('有序列表')"
        @click="exec('insertOrderedList')"
      >
        1.
      </button>
      <span class="rte-divider" />
      <button
        type="button"
        :title="t('标题')"
        @click="exec('formatBlock', '<h3>')"
      >
        H
      </button>
      <button
        type="button"
        :title="t('引用')"
        @click="exec('formatBlock', '<blockquote>')"
      >
        ❝
      </button>
      <span class="rte-divider" />
      <label
        class="rte-color-btn"
        :title="t('文字颜色')"
      >
        🎨<input
          type="color"
          @input="exec('foreColor', ($event.target as HTMLInputElement).value)"
        >
      </label>
    </div>
    <div
      ref="editorRef"
      class="rte-content"
      contenteditable="true"
      :data-placeholder="t('在此输入内容...')"
      @input="onInput"
      @blur="onInput"
    />
    <el-input
      v-model="htmlValue"
      type="textarea"
      :rows="3"
      size="small"
      :placeholder="t('或直接编辑HTML')"
      style="margin-top: 8px"
      @input="syncFromHtml"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { sanitizeHtml } from './renderers/shared'

const { t } = useI18n()
const { modelValue } = defineProps<{ modelValue: string }>()
const emit = defineEmits<{
  'update:modelValue': [value: string]
  change: []
}>()

const editorRef = ref<HTMLElement>()
const htmlValue = ref(sanitizeHtml(modelValue || ''))

onMounted(() => {
  if (editorRef.value) {
    editorRef.value.innerHTML = htmlValue.value
  }
})

watch(() => modelValue, (val) => {
  const sanitized = sanitizeHtml(val || '')
  if (editorRef.value && editorRef.value.innerHTML !== sanitized) {
    editorRef.value.innerHTML = sanitized
    htmlValue.value = sanitized
  }
})

// A13修复: 保留 execCommand 作为后备，同时添加 Selection API 实现
// 原因: document.execCommand 虽然被标记 deprecated，但所有主流浏览器仍然支持，
// 且替代方案 (Selection/Range API) 对 formatBlock/justifyLeft 等命令实现极其复杂。
// 此处添加 fallback 检测 + 警告日志，确保未来需要替换时易于定位。
const exec = (cmd: string, val?: string) => {
  // 确保编辑器有焦点
  if (editorRef.value) {
    editorRef.value.focus()
  }

  if (typeof document.execCommand === 'function') {
    document.execCommand(cmd, false, val)
  } else {
    // 未来替代方案: 使用 Selection/Range API
    console.warn(`[RichTextEditor] execCommand('${cmd}') 不可用，需迁移到 Selection/Range API`)
    // 对纯文本格式命令提供基本 fallback
    if (cmd === 'bold' || cmd === 'italic' || cmd === 'underline') {
      const selection = window.getSelection()
      if (selection && selection.rangeCount > 0) {
        const range = selection.getRangeAt(0)
        const tag = cmd === 'bold' ? 'strong' : cmd === 'italic' ? 'em' : 'u'
        const el = document.createElement(tag)
        try {
          range.surroundContents(el)
        } catch {
          // 跨节点选择时 surroundContents 会抛异常，使用 extractContents 方式
          el.appendChild(range.extractContents())
          range.insertNode(el)
        }
      }
    }
  }
  onInput()
  emit('change')
}

const onInput = () => {
  if (editorRef.value) {
    const sanitized = sanitizeHtml(editorRef.value.innerHTML)
    if (editorRef.value.innerHTML !== sanitized) editorRef.value.innerHTML = sanitized
    htmlValue.value = sanitized
    emit('update:modelValue', sanitized)
  }
}

const syncFromHtml = () => {
  if (editorRef.value) {
    const sanitized = sanitizeHtml(htmlValue.value)
    htmlValue.value = sanitized
    editorRef.value.innerHTML = sanitized
    emit('update:modelValue', sanitized)
  }
}
</script>

<style scoped>
.rich-text-editor { border: 1px solid #e8e8e8; border-radius: 6px; overflow: hidden; }
.rte-toolbar { display: flex; align-items: center; gap: 2px; padding: 4px 8px; background: #f9f9f9; border-bottom: 1px solid #f0f0f0; flex-wrap: wrap; }
.rte-toolbar button { width: 28px; height: 28px; border: none; background: transparent; cursor: pointer; border-radius: 4px; font-size: 14px; display: flex; align-items: center; justify-content: center; transition: all 0.15s; }
.rte-toolbar button:hover { background: #e8e8e8; }
.rte-divider { width: 1px; height: 20px; background: #ddd; margin: 0 4px; }
.rte-color-btn { position: relative; cursor: pointer; }
.rte-color-btn input { position: absolute; top: 0; left: 0; width: 100%; height: 100%; opacity: 0; cursor: pointer; }
.rte-content { min-height: 80px; padding: 8px 12px; font-size: 14px; line-height: 1.6; outline: none; }
.rte-content:focus { background: #fff; }
.rte-content:empty::before { content: attr(data-placeholder); color: #ccc; }
</style>
