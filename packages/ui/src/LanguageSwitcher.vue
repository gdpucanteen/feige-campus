<template>
  <div class="lang-switcher" :class="`lang-switcher--${variant}`">
    <!-- 下拉菜单模式 -->
    <div v-if="variant === 'dropdown'" class="lang-dropdown" @click.stop="toggleDropdown">
      <svg class="lang-globe" width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="1.6" />
        <path d="M3.5 12h17M12 3.5c2.6 2.3 4 5.3 4 8.5s-1.4 6.2-4 8.5c-2.6-2.3-4-5.3-4-8.5s1.4-6.2 4-8.5z" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
      </svg>
      <span class="lang-current">{{ currentLabel }}</span>
      <svg class="lang-arrow" :class="{ 'is-open': dropdownOpen }" width="12" height="12" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
      </svg>
      <transition name="lang-fade">
        <ul v-if="dropdownOpen" class="lang-menu" @click.stop>
          <li
            v-for="loc in locales"
            :key="loc.value"
            class="lang-menu__item"
            :class="{ 'is-active': loc.value === current }"
            @click="selectLocale(loc.value)"
          >
            <span class="lang-menu__label">{{ loc.label }}</span>
            <svg v-if="loc.value === current" class="lang-check" width="14" height="14" viewBox="0 0 24 24" fill="none">
              <path d="M5 13l4 4L19 7" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </li>
        </ul>
      </transition>
    </div>

    <!-- 按钮组模式 -->
    <div v-else class="lang-buttons">
      <button
        v-for="loc in locales"
        :key="loc.value"
        class="lang-btn"
        :class="{ 'is-active': loc.value === current }"
        @click="selectLocale(loc.value)"
      >
        <span class="lang-btn__label">{{ shortLabel(loc) }}</span>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue'

type LocaleValue = 'zh-CN' | 'en-US' | 'zh-TW' | 'ja-JP'

interface LocaleOption {
  value: LocaleValue
  label: string
}

withDefaults(defineProps<{
  /** 显示模式: dropdown 下拉菜单 | buttons 按钮组 */
  variant?: 'dropdown' | 'buttons'
}>(), {
  variant: 'dropdown',
})

const emit = defineEmits<{
  change: [locale: LocaleValue]
}>()

const locales: LocaleOption[] = [
  { value: 'zh-CN', label: '简体中文' },
  { value: 'en-US', label: 'English' },
  { value: 'zh-TW', label: '繁體中文' },
  { value: 'ja-JP', label: '日本語' },
]

const current = ref<LocaleValue>('zh-CN')
const dropdownOpen = ref(false)

const currentLabel = computed(() => {
  const found = locales.find(l => l.value === current.value)
  return found ? found.label : '简体中文'
})

function shortLabel(loc: LocaleOption): string {
  const map: Record<string, string> = {
    'zh-CN': '中文',
    'en-US': 'EN',
    'zh-TW': '繁中',
    'ja-JP': '日',
  }
  return map[loc.value] || loc.label
}

function toggleDropdown() {
  dropdownOpen.value = !dropdownOpen.value
}

function selectLocale(locale: LocaleValue) {
  current.value = locale
  dropdownOpen.value = false
  emit('change', locale)

  // 动态导入 i18n 包进行切换 (避免循环依赖)
  import('@feige/i18n').then(({ changeLocale }) => {
    changeLocale(locale)
  }).catch(() => {
    // i18n 包未安装时静默忽略，仅通过事件通知父组件
  })
}

function handleClickOutside(e: Event) {
  const target = e.target as HTMLElement
  if (!target.closest('.lang-dropdown')) {
    dropdownOpen.value = false
  }
}

onMounted(() => {
  // 读取本地存储的语言偏好
  try {
    const stored = typeof localStorage !== 'undefined'
      ? localStorage.getItem('lang')
      : null
    if (stored && locales.some(l => l.value === stored)) {
      current.value = stored as LocaleValue
    }
  } catch {
    // localStorage 不可用
  }
  document.addEventListener('click', handleClickOutside)
})

onUnmounted(() => {
  document.removeEventListener('click', handleClickOutside)
})
</script>

<style scoped>
.lang-switcher {
  display: inline-flex;
  font-size: 13px;
  user-select: none;
}

/* ===== Dropdown 模式 =====
   去掉国旗 emoji：彩色 emoji 在深色顶栏里像贴纸，而且不同系统渲染差异很大。
   改成图标 + 文字 + 令牌化配色，暗色自动跟随。 */
.lang-dropdown {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 9px;
  border-radius: 8px;
  border: 1px solid transparent;
  cursor: pointer;
  color: var(--feige-text-regular, #3f4c48);
  background: transparent;
  transition:
    background-color 0.16s var(--feige-ease-default, ease),
    border-color 0.16s var(--feige-ease-default, ease),
    color 0.16s var(--feige-ease-default, ease);
}

.lang-dropdown:hover {
  background: var(--feige-surface-2, #f7f9f8);
  border-color: var(--feige-border-color, rgba(15, 32, 29, 0.09));
  color: var(--feige-primary-text, #1d4ed8);
}

.lang-globe {
  flex: none;
  color: var(--feige-text-secondary, #5c6b66);
}

.lang-current {
  font-weight: 500;
  white-space: nowrap;
}

.lang-arrow {
  opacity: 0.7;
  color: inherit;
  transition: transform 0.18s var(--feige-ease-default, ease);
}

.lang-arrow.is-open {
  transform: rotate(180deg);
}

.lang-menu {
  position: absolute;
  top: calc(100% + 8px);
  left: 0;
  min-width: 168px;
  margin: 0;
  padding: 6px;
  list-style: none;
  background: var(--feige-surface, #fff);
  border: 1px solid var(--feige-border-color, rgba(15, 32, 29, 0.09));
  border-radius: 10px;
  box-shadow:
    0 12px 28px -10px rgba(15, 32, 29, 0.24),
    0 2px 6px rgba(15, 32, 29, 0.06);
  z-index: 9999;
}

.lang-menu__item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  font-size: 13px;
  color: var(--feige-text-regular, #3f4c48);
  transition:
    background-color 0.16s var(--feige-ease-default, ease),
    color 0.16s var(--feige-ease-default, ease);
}

.lang-menu__item:hover {
  background: var(--feige-surface-hover, #f5f9f7);
  color: var(--feige-primary-text, #1d4ed8);
}

.lang-menu__item.is-active {
  color: var(--feige-primary-text, #1d4ed8);
  font-weight: 600;
  background: rgba(20, 82, 76, 0.07);
}

.lang-menu__label {
  flex: 1;
}

.lang-check {
  margin-left: auto;
  color: var(--feige-primary-text, #1d4ed8);
}

/* ===== Buttons 模式 ===== */
.lang-buttons {
  display: inline-flex;
  gap: 2px;
  padding: 3px;
  border-radius: 10px;
  background: var(--feige-surface-sunken, #e9eeec);
}

.lang-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 5px 10px;
  border: none;
  border-radius: 6px;
  background: transparent;
  cursor: pointer;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--feige-text-secondary, #5c6b66);
  transition:
    background-color 0.16s var(--feige-ease-default, ease),
    color 0.16s var(--feige-ease-default, ease);
}

.lang-btn:hover {
  color: var(--feige-primary-text, #1d4ed8);
}

.lang-btn.is-active {
  background: var(--feige-surface, #fff);
  color: var(--feige-text-primary, #16211e);
  box-shadow: 0 1px 2px rgba(15, 32, 29, 0.08);
}

/* ===== 过渡动画 ===== */
.lang-fade-enter-active,
.lang-fade-leave-active {
  transition:
    opacity 0.16s var(--feige-ease-default, ease),
    transform 0.16s var(--feige-ease-default, ease);
}

.lang-fade-enter-from,
.lang-fade-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

/* ===== 暗色 ===== */
:global(html.dark) .lang-dropdown:hover {
  background: rgba(255, 255, 255, 0.05);
  border-color: rgba(255, 255, 255, 0.08);
}

:global(html.dark) .lang-menu {
  background: #17211f;
  border-color: rgba(255, 255, 255, 0.08);
  box-shadow:
    0 20px 40px -16px rgba(0, 0, 0, 0.7),
    0 2px 8px rgba(0, 0, 0, 0.4);
}

:global(html.dark) .lang-menu__item.is-active {
  background: rgba(127, 214, 196, 0.12);
}

:global(html.dark) .lang-buttons {
  background: rgba(255, 255, 255, 0.05);
}

:global(html.dark) .lang-btn.is-active {
  background: rgba(255, 255, 255, 0.1);
  color: var(--feige-text-primary, #e9efec);
  box-shadow: none;
}
</style>
