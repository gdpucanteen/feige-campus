<template>
  <div class="builder-sidebar builder-sidebar--left">
    <div class="sidebar-header">
      <div class="sidebar-title-row">
        <div class="sidebar-title-left">
          <el-icon
            size="16"
            color="#4f46e5"
          >
            <GridIcon />
          </el-icon>
          <span class="sidebar-title-text">{{ t('组件库') }}</span>
        </div>
        <el-tag
          size="small"
          type="info"
          round
        >
          {{ totalComponentCount }} 个
        </el-tag>
      </div>
      <el-input
        v-model="searchQuery"
        :placeholder="t('搜索组件...')"
        :prefix-icon="Search"
        clearable
        size="small"
        style="margin-top: 10px"
      />
    </div>

    <el-scrollbar class="sidebar-scroll">
      <!-- P1: 收藏的组件置顶展示 -->
      <div
        v-if="favoriteComponents.length > 0"
        class="component-category favorite-category"
      >
        <div class="category-header">
          <div
            class="category-bar"
            style="background: #f59e0b"
          />
          <span class="category-title">{{ t('收藏') }}</span>
          <span class="category-count">{{ favoriteComponents.length }}</span>
        </div>
        <div class="component-grid">
          <div
            v-for="comp in favoriteComponents"
            :key="`fav-${comp.type}`"
            class="component-item component-item--fav"
            draggable="true"
            @dragstart="$emit('dragStart', $event, comp.type)"
            @click="$emit('addBlock', comp.type)"
          >
            <span
              class="fav-star"
              :title="t('取消收藏')"
              @click.stop="toggleFavorite(comp.type)"
            >★</span>
            <div class="component-icon">
              <el-icon size="20">
                <component :is="comp.icon" />
              </el-icon>
            </div>
            <span class="component-name">{{ comp.name }}</span>
            <div class="component-add-badge">
              +
            </div>
          </div>
        </div>
      </div>

      <div
        v-if="filteredCategories.length === 0 && favoriteComponents.length === 0"
        class="search-empty"
      >
        <el-icon
          size="32"
          color="#dcdfe6"
        >
          <Search />
        </el-icon>
        <p>{{ t('未找到匹配的组件') }}</p>
        <span>{{ t('尝试其他关键词') }}</span>
      </div>

      <div
        v-for="cat in filteredCategories"
        :key="cat.name"
        class="component-category"
      >
        <div class="category-header">
          <div
            class="category-bar"
            :style="{ background: cat.color }"
          />
          <span class="category-title">{{ cat.label }}</span>
          <span class="category-count">{{ cat.items.length }}</span>
        </div>
        <div class="component-grid">
          <div
            v-for="comp in cat.items"
            :key="comp.type"
            class="component-item"
            draggable="true"
            @dragstart="$emit('dragStart', $event, comp.type)"
            @click="$emit('addBlock', comp.type)"
          >
            <span
              class="fav-star fav-star--ghost"
              :class="{ 'fav-star--active': favoriteTypes.includes(comp.type) }"
              :title="t('收藏组件')"
              @click.stop="toggleFavorite(comp.type)"
            >★</span>
            <div class="component-icon">
              <el-icon size="20">
                <component :is="comp.icon" />
              </el-icon>
            </div>
            <span class="component-name">{{ comp.name }}</span>
            <div class="component-add-badge">
              +
            </div>
          </div>
        </div>
      </div>
    </el-scrollbar>
  </div>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { Search, Grid as GridIcon } from '@element-plus/icons-vue'
import { componentRegistry, getCategoryName } from '../registry'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const searchQuery = ref('')

// ============ P1: 块收藏（localStorage 持久化） ============
const FAVORITES_KEY = 'pb_favorite_blocks'
const loadFavorites = (): string[] => {
  try {
    const raw = localStorage.getItem(FAVORITES_KEY)
    const parsed = raw ? JSON.parse(raw) : []
    return Array.isArray(parsed) ? parsed.filter((v): v is string => typeof v === 'string') : []
  } catch {
    return []
  }
}
const favoriteTypes = ref<string[]>(loadFavorites())
const toggleFavorite = (type: string) => {
  if (favoriteTypes.value.includes(type)) {
    favoriteTypes.value = favoriteTypes.value.filter(t => t !== type)
  } else {
    favoriteTypes.value = [...favoriteTypes.value, type]
  }
  try { localStorage.setItem(FAVORITES_KEY, JSON.stringify(favoriteTypes.value)) } catch { /* 仅内存态 */ }
}
const favoriteComponents = computed(() =>
  favoriteTypes.value
    .map(type => componentRegistry.find(c => c.type === type))
    .filter((c): c is (typeof componentRegistry)[number] => !!c),
)

const totalComponentCount = computed(() => componentRegistry.length)

const filteredCategories = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  const cats = ['basic', 'media', 'layout', 'business', 'advanced', 'utility']
  const categoryColors: Record<string, string> = {
    basic: '#4f46e5',
    media: '#0ea5e9',
    layout: '#10b981',
    business: '#f59e0b',
    advanced: '#ef4444',
    utility: '#8b5cf6',
  }
  return cats.map(cat => ({
    name: cat,
    label: getCategoryName(cat, (s: string) => t(s)),
    color: categoryColors[cat] || '#4f46e5',
    items: componentRegistry.filter(c => {
      if (c.category !== cat) return false
      if (!q) return true
      return c.name.toLowerCase().includes(q) || c.type.toLowerCase().includes(q)
    }),
  })).filter(c => c.items.length > 0)
})

defineEmits<{
  dragStart: [event: DragEvent, type: string]
  addBlock: [type: string]
}>()
</script>

<style scoped>
.builder-sidebar {
  width: 260px; background: var(--feige-glass-bg);
  backdrop-filter: var(--feige-glass-blur-light);
  -webkit-backdrop-filter: var(--feige-glass-blur-light);
  border-right: 1px solid var(--feige-glass-border-subtle);
  display: flex; flex-direction: column; flex-shrink: 0;
}
.sidebar-header { padding: 14px 14px 10px; border-bottom: 1px solid var(--feige-divider-color); }
.sidebar-title-row { display: flex; align-items: center; justify-content: space-between; }
.sidebar-title-left { display: flex; align-items: center; gap: 8px; }
.sidebar-title-text { font-size: 14px; font-weight: 700; color: var(--feige-text-primary); }
.sidebar-scroll { flex: 1; }
.search-empty { text-align: center; padding: 48px 24px; color: #c0c4cc; }
.search-empty p { margin-top: 12px; font-size: 13px; color: #606266; }
.search-empty span { font-size: 11px; color: #c0c4cc; }
.component-category { padding: 12px 14px; }
.favorite-category { background: #fffbeb; margin: 8px 8px 0; border-radius: 8px; }
.category-header { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; padding: 4px 0; }
.category-bar { width: 4px; height: 14px; border-radius: 2px; }
.category-title { font-size: 13px; font-weight: 700; color: var(--feige-text-primary); flex: 1; }
.category-count { font-size: 10px; color: var(--feige-text-secondary); background: var(--feige-bg-hover); padding: 2px 8px; border-radius: 999px; }
.component-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.component-item {
  display: flex; flex-direction: column; align-items: center; gap: 4px;
  padding: 14px 8px; border: 1px solid #ebeef5; border-radius: 8px;
  cursor: grab; transition: all 0.15s var(--feige-ease-spring); font-size: 12px;
  position: relative; overflow: hidden;
}
.component-item:hover {
  border-color: #4f46e5; background: #f5f3ff;
  transform: translateY(-2px); box-shadow: 0 4px 12px rgba(79, 70, 229, 0.15);
}
.component-item:active { cursor: grabbing; transform: translateY(0) scale(0.98); }
.component-icon {
  width: 40px; height: 40px; border-radius: 8px; background: #f5f5fa;
  display: flex; align-items: center; justify-content: center; color: #4f46e5;
  transition: all 0.15s ease;
}
.component-item:hover .component-icon {
  background: linear-gradient(135deg, #4f46e5, #6366f1); color: #fff;
  transform: scale(1.08) rotate(5deg);
}
.component-name { font-size: 12px; font-weight: 600; color: var(--feige-text-regular); }
.component-add-badge {
  position: absolute; bottom: 4px; right: 4px;
  width: 18px; height: 18px; border-radius: 50%; background: #4f46e5; color: #fff;
  display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: bold;
  opacity: 0; transition: opacity 0.15s;
}
.component-item:hover .component-add-badge { opacity: 1; animation: pulse 1s infinite; }
@keyframes pulse { 0%, 100% { transform: scale(1); } 50% { transform: scale(1.15); } }

/* P1: 收藏星标 */
.fav-star {
  position: absolute; top: 4px; left: 6px; font-size: 13px; line-height: 1;
  color: #f59e0b; cursor: pointer; z-index: 2; user-select: none;
}
.fav-star--ghost { color: #dcdfe6; opacity: 0; transition: opacity 0.15s; }
.component-item:hover .fav-star--ghost { opacity: 1; }
.fav-star--ghost:hover, .fav-star--ghost.fav-star--active { color: #f59e0b; opacity: 1; }
</style>
