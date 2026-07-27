<template>
  <div class="lang-switcher" :class="`lang-switcher--${variant}`">
    <!-- 下拉菜单模式 -->
    <div v-if="variant === 'dropdown'" class="lang-dropdown" @click.stop="toggleDropdown">
      <span class="lang-current">{{ currentLabel }}</span>
      <svg class="lang-arrow" :class="{ 'is-open': dropdownOpen }" width="12" height="12" viewBox="0 0 24 24" fill="none">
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
            <span class="lang-menu__flag">{{ flagMap[loc.value] }}</span>
            <span>{{ loc.label }}</span>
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
        <span class="lang-btn__flag">{{ flagMap[loc.value] }}</span>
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

const props = withDefaults(defineProps<{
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

const flagMap: Record<string, string> = {
  'zh-CN': '🇨🇳',
  'en-US': '🇺🇸',
  'zh-TW': '🇹🇼',
  'ja-JP': '🇯🇵',
}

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
  font-size: 14px;
  user-select: none;
}

/* ===== Dropdown 模式 ===== */
.lang-dropdown {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 12px;
  border-radius: 8px;
  cursor: pointer;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(0, 0, 0, 0.08);
  transition: background 0.2s;
}
.lang-dropdown:hover {
  background: rgba(0, 0, 0, 0.04);
}
.lang-current {
  font-weight: 500;
  white-space: nowrap;
}
.lang-arrow {
  transition: transform 0.2s;
  opacity: 0.6;
}
.lang-arrow.is-open {
  transform: rotate(180deg);
}

.lang-menu {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  min-width: 160px;
  margin: 0;
  padding: 4px 0;
  list-style: none;
  background: #fff;
  border-radius: 10px;
  box-shadow: 0 4px 24px rgba(0, 0, 0, 0.12);
  z-index: 9999;
}
.lang-menu__item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 14px;
  cursor: pointer;
  transition: background 0.15s;
}
.lang-menu__item:hover {
  background: rgba(0, 0, 0, 0.04);
}
.lang-menu__item.is-active {
  color: #4f46e5;
  font-weight: 600;
}
.lang-menu__flag {
  font-size: 18px;
  line-height: 1;
}
.lang-check {
  margin-left: auto;
  color: #4f46e5;
}

/* ===== Buttons 模式 ===== */
.lang-buttons {
  display: inline-flex;
  gap: 4px;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid rgba(0, 0, 0, 0.08);
}
.lang-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border: none;
  background: transparent;
  cursor: pointer;
  font-size: 13px;
  color: inherit;
  transition: background 0.15s;
}
.lang-btn:hover {
  background: rgba(0, 0, 0, 0.04);
}
.lang-btn.is-active {
  background: #4f46e5;
  color: #fff;
}
.lang-btn__flag {
  font-size: 16px;
}

/* ===== 过渡动画 ===== */
.lang-fade-enter-active,
.lang-fade-leave-active {
  transition: opacity 0.15s, transform 0.15s;
}
.lang-fade-enter-from,
.lang-fade-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
</style>
