<template>
  <el-container class="layout-container">
    <!-- 毛玻璃侧边栏：分组菜单（menu.ts 是唯一事实源） -->
    <el-aside
      :width="isCollapse ? '72px' : '248px'"
      class="layout-sider"
    >
      <div class="sider-logo">
        <div class="logo-icon">
          <el-icon
            size="26"
            color="#fff"
          >
            <HomeFilled />
          </el-icon>
        </div>
        <transition name="fade">
          <span
            v-show="!isCollapse"
            class="logo-text"
          >{{ t('admin.appName') }}</span>
        </transition>
      </div>
      <el-scrollbar class="sider-scrollbar">
        <el-menu
          ref="menuRef"
          :default-active="activeMenu"
          :default-openeds="defaultOpeneds"
          :collapse="isCollapse"
          :collapse-transition="false"
          router
          class="sider-menu"
        >
          <!-- 一级直达项（运营概况） -->
          <el-menu-item
            v-for="leaf in MENU_ROOT_ITEMS"
            :key="leaf.path"
            :index="leaf.path"
            class="sider-menu__root-item"
          >
            <el-icon><component :is="iconOf(leaf.icon)" /></el-icon>
            <span>{{ menuLabel(leaf.i18nKey, leaf.title) }}</span>
          </el-menu-item>
          <!-- 业务模块分组 -->
          <el-sub-menu
            v-for="group in MENU_GROUPS"
            :key="group.key"
            :index="group.key"
          >
            <template #title>
              <el-icon><component :is="iconOf(group.icon)" /></el-icon>
              <span>{{ menuLabel(group.i18nKey, group.title) }}</span>
            </template>
            <el-menu-item
              v-for="child in group.children"
              :key="child.path"
              :index="child.path"
            >
              <el-icon><component :is="iconOf(child.icon)" /></el-icon>
              <span>{{ menuLabel(child.i18nKey, child.title) }}</span>
            </el-menu-item>
          </el-sub-menu>
        </el-menu>
      </el-scrollbar>
      <div
        v-show="!isCollapse"
        class="sider-footer"
      >
        <span>{{ t('admin.adminPanel') }}</span>
      </div>
    </el-aside>

    <!-- 主区域 -->
    <el-container class="layout-main-container">
      <!-- 毛玻璃头部 -->
      <el-header class="layout-header">
        <div class="header-left">
          <button
            class="collapse-btn"
            @click="appStore.toggleSidebar()"
          >
            <el-icon size="18">
              <Fold v-if="!isCollapse" />
              <Expand v-else />
            </el-icon>
          </button>
          <span class="header-title">{{ headerTitle }}</span>
        </div>
        <div class="header-right">
          <!-- 暗色/亮色模式切换：auto → dark → light 循环 -->
          <button
            class="collapse-btn"
            :title="themeToggleTitle"
            @click="appStore.toggleDarkMode()"
          >
            <el-icon size="18">
              <Sunny v-if="appStore.isDark" />
              <Moon v-else />
            </el-icon>
          </button>
          <LanguageSwitcher
            variant="dropdown"
            @change="onLocaleChange"
          />
          <el-dropdown @command="handleCommand">
            <div class="user-info">
              <div class="user-avatar">
                <el-avatar :size="34">{{ adminInitial }}</el-avatar>
              </div>
              <transition name="fade">
                <span
                  v-show="!isCollapse"
                  class="username"
                >{{ adminUser }}</span>
              </transition>
              <el-icon size="14"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item
                  command="profile"
                  :icon="User"
                >
                  {{ t('admin.profile') }}
                </el-dropdown-item>
                <el-dropdown-item
                  command="logout"
                  :icon="SwitchButton"
                  divided
                >
                  {{ t('admin.logout') }}
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <!-- 主内容区 -->
      <el-main
        ref="mainRef"
        class="layout-main"
      >
        <div class="layout-content-wrapper">
          <router-view v-slot="{ Component }">
            <transition
              name="slide-fade"
              mode="out-in"
            >
              <component :is="Component" />
            </transition>
          </router-view>
        </div>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  HomeFilled, Fold, Expand, ArrowDown, User, SwitchButton, Sunny, Moon,
  Odometer, ChatDotRound, CircleCheck, Warning, Collection, Grid, Setting,
  Van, List, ShoppingCart, Stamp, Money, Star, UserFilled, Medal,
  OfficeBuilding, Iphone, MagicStick, Upload, Notification, Calendar,
  Reading, Headset, Service, Cpu, TrendCharts, DataAnalysis, Tickets,
  Lock, Key, Wallet, Avatar,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useAppStore } from '@/stores'
import { LanguageSwitcher } from '@feige/ui'
// 静态导入 changeLocale：与 main.ts 装的是同一个 i18n 实例。LanguageSwitcher 内部走
// 动态 import，dev 下依赖重优化后可能解析到第二个实例——那里切了、这里没切，
// 症状就是"语言切换器显示已切换、页面文案纹丝不动"。@change 在布局侧兜底同实例切换。
import { changeLocale, type AppLocale } from '@feige/i18n'
import { createSessionTokenStore, V2_SESSION_PATH } from '@/v2/api/session'
import { logout, me } from '@/v2/api/auth'
import { describeActionFailure } from '@/v2/views/shared/errors'
import { MENU_ROOT_ITEMS, MENU_GROUPS, groupKeyOf } from './menu'

const { t } = useI18n()

const route = useRoute()
const router = useRouter()
const appStore = useAppStore()

const isCollapse = computed(() => appStore.sidebarCollapsed)

// UX: 路由切换后主内容区滚动复位（el-main 为滚动容器，window.scrollBehavior 不生效）
const mainRef = ref<InstanceType<typeof import('element-plus')['ElMain']>>()
watch(() => route.path, () => {
  mainRef.value?.$el?.scrollTo?.({ top: 0 })
})

// 图标按名查表：菜单配置里存的是名字，渲染必须用真实组件。
// 之前用 <component :is="字符串"> 依赖全局注册，图标从未被注册过，侧边栏一直是空的——
// 这里显式 import 后既修了渲染，也让 tree-shaking 保留用到的这些图标。
const ICON_MAP: Record<string, Component> = {
  HomeFilled, Odometer, ChatDotRound, CircleCheck, Warning, Collection, Grid,
  Setting, Van, List, ShoppingCart, Stamp, Money, Star, UserFilled, User,
  Medal, OfficeBuilding, Iphone, MagicStick, Upload, Notification, Calendar,
  Reading, Headset, Service, Cpu, TrendCharts, DataAnalysis, Tickets, Lock,
  Key, Wallet, Avatar,
}

function iconOf(name: string): Component {
  return ICON_MAP[name] ?? Odometer
}

/** 语言切换：走主应用同一 i18n 实例（见 changeLocale 导入处注释）。 */
function onLocaleChange(locale: string | number): void {
  void changeLocale(locale as AppLocale)
}

/**
 * 菜单文案：优先 i18nKey，键缺译（t 返回键名本身）时回退中文 title。
 * 菜单的历史决定是中文 title 直出（router/index.ts 顶部注释）；接 i18n 后
 * 测试环境的恒等 t() 也自然落到 title，不会把键名裸奔到界面上。
 */
function menuLabel(i18nKey: string | undefined, title: string): string {
  if (!i18nKey) return title
  const label = t(i18nKey)
  return label === i18nKey ? title : label
}

const activeMenu = computed(() => route.path)

/** 分组默认全部展开：运营后台要一眼看到全部入口，收起是管理员的选择而不是初始状态。 */
const defaultOpeneds: string[] = MENU_GROUPS.map(group => group.key)

/** 导航后确保目标分组展开（管理员手动收起又从别处跳进该组时兜底）。 */
const menuRef = ref<{ open: (index: string) => void }>()
watch(() => route.path, (path) => {
  const key = groupKeyOf(path)
  if (key) menuRef.value?.open(key)
})

const headerTitle = computed(() => {
  const current = route.meta?.title
  return current ? `${t('admin.adminPanel')} · ${current}` : t('admin.adminPanel')
})

const v2Tokens = createSessionTokenStore()
const signingOut = ref(false)
const adminName = ref('')

const adminUser = computed(() => adminName.value || t('admin.administrator'))
const adminInitial = computed(() => adminUser.value.slice(0, 1).toUpperCase())

const themeToggleTitle = computed(() => {
  const pref = appStore.themePreference
  if (pref === 'dark') return '当前暗色 → 切亮色'
  if (pref === 'light') return '当前亮色 → 切暗色'
  return '当前跟随系统 → 切暗色'
})

const handleCommand = (cmd: string) => {
  if (cmd === 'logout') {
    void signOut()
  } else if (cmd === 'profile') {
    // 账号/会话管理在 V2 会话页（登录、会话列表、换校都在那里）
    router.push(V2_SESSION_PATH)
  }
}

/** 登出：先撤销服务端会话，本地令牌无论如何都清（留着服务端已不认的令牌只会处处 401）。 */
const signOut = async () => {
  signingOut.value = true
  try {
    await logout({ scope: 'CURRENT_SESSION' })
    ElMessage.success(t('admin.loggedOut'))
  } catch (cause) {
    ElMessage.warning(`撤销会话未完成，本地令牌已清除：${describeActionFailure(cause)}`)
  } finally {
    v2Tokens.clear()
    signingOut.value = false
    router.push(V2_SESSION_PATH)
  }
}

onMounted(async () => {
  // 顶栏只做身份展示：拿不到 me() 不拦路（会话有效性由守卫与 401 刷新链负责）
  try {
    const user = await me({ skipCache: true })
    adminName.value = user.nickname
  } catch {
    adminName.value = ''
  }
  // BUG-6修复: 不在卸载时调用 appStore.destroyTheme()。
  // 主题监听由 App.vue（根组件，只挂载一次）在 onMounted 中 initTheme 注册，
  // 生命周期属于整个应用；而会话页在 Layout 之外，登出会卸载 Layout，
  // 若在此销毁监听，再次登录后没有任何代码重新 initTheme，导致暗色跟随永久失效。
})
</script>

<style scoped>
.layout-container {
  height: 100vh;
  background: var(--feige-main-bg);
}

/* ─── 毛玻璃侧边栏 ────────────────────────────────── */
.layout-sider {
  background: var(--feige-glass-bg);
  backdrop-filter: var(--feige-glass-blur);
  -webkit-backdrop-filter: var(--feige-glass-blur);
  border-right: 1px solid var(--feige-glass-border-subtle);
  transition: width 0.35s var(--feige-ease-default);
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

/* Logo */
.sider-logo {
  height: var(--feige-header-height);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--feige-space-3);
  padding: 0 var(--feige-space-4);
  flex-shrink: 0;
}

.logo-icon {
  width: 38px;
  height: 38px;
  border-radius: var(--feige-radius-lg);
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-light) 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 4px 12px rgba(var(--feige-primary-rgb), 0.30);
  flex-shrink: 0;
}

.logo-text {
  font-size: 17px;
  font-weight: 700;
  background: linear-gradient(135deg, var(--feige-text-primary) 0%, var(--feige-text-regular) 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
  white-space: nowrap;
  letter-spacing: -0.3px;
}

.sider-scrollbar {
  flex: 1;
}

/* 菜单 */
.sider-menu {
  border-right: none;
  background: transparent;
  padding: var(--feige-space-2) var(--feige-space-3);
  --el-menu-bg-color: transparent;
  --el-menu-hover-bg-color: transparent;
  --el-menu-collapse-width: 48px;
}

/* 折叠态弹出子菜单 — 圆角毛玻璃 */
:global(.el-menu--popup) {
  border-radius: var(--feige-radius-lg);
}

.sider-menu :deep(.el-menu-item) {
  margin: 2px 0;
  border-radius: var(--feige-radius-md);
  height: 40px;
  line-height: 40px;
  color: var(--feige-text-regular);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

.sider-menu :deep(.el-menu-item:hover) {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
}

.sider-menu :deep(.el-menu-item.is-active) {
  background: var(--feige-primary-15);
  color: var(--feige-primary);
  font-weight: 600;
  box-shadow: inset 3px 0 0 var(--feige-primary);
  border-radius: var(--feige-radius-md);
}

/* 一级直达项（运营概况）：略强一档的字重，与分组项区分 */
.sider-menu :deep(.sider-menu__root-item) {
  font-weight: 600;
  margin-bottom: var(--feige-space-2);
}

.sider-menu :deep(.el-sub-menu__title) {
  margin: 2px 0;
  border-radius: var(--feige-radius-md);
  height: 40px;
  line-height: 40px;
  color: var(--feige-text-secondary);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.2px;
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

.sider-menu :deep(.el-sub-menu__title:hover) {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
}

.sider-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  color: var(--feige-primary);
}

.sider-menu :deep(.el-sub-menu .el-menu-item) {
  padding-left: 52px !important;
  min-width: auto;
  font-size: 13px;
  height: 38px;
  line-height: 38px;
}

/* 侧边栏底部标识 */
.sider-footer {
  flex-shrink: 0;
  padding: var(--feige-space-3) var(--feige-space-4);
  border-top: 1px solid var(--feige-glass-border-subtle);
  font-size: 12px;
  color: var(--feige-text-secondary);
  text-align: center;
  letter-spacing: 0.3px;
}

/* ─── 毛玻璃头部 ──────────────────────────────────── */
.layout-header {
  height: var(--feige-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--feige-space-6);
  background: var(--feige-glass-bg);
  backdrop-filter: var(--feige-glass-blur);
  -webkit-backdrop-filter: var(--feige-glass-blur);
  border-bottom: 1px solid var(--feige-glass-border-subtle);
}

.header-left {
  display: flex;
  align-items: center;
  gap: var(--feige-space-4);
}

.collapse-btn {
  width: 36px;
  height: 36px;
  border: none;
  background: transparent;
  border-radius: var(--feige-radius-md);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  color: var(--feige-text-regular);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

.collapse-btn:hover {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
}

.header-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--feige-text-primary);
  letter-spacing: -0.2px;
}

.header-right {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3);
}

/* 用户头像区域 */
.user-info {
  display: flex;
  align-items: center;
  gap: var(--feige-space-2);
  cursor: pointer;
  padding: 4px 10px 4px 4px;
  border-radius: var(--feige-radius-2xl);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

.user-info:hover {
  background: var(--feige-primary-5);
}

.user-avatar {
  position: relative;
}

.user-avatar :deep(.el-avatar) {
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-light) 100%);
  font-size: 14px;
}

.username {
  font-size: 14px;
  font-weight: 500;
  color: var(--feige-text-primary);
}

/* ─── 主内容区 ─────────────────────────────────────── */
.layout-main-container {
  overflow: hidden;
}

.layout-main {
  background: var(--feige-main-bg);
  padding: var(--feige-space-6);
  overflow-y: auto;
}

.layout-content-wrapper {
  max-width: var(--feige-content-max-width);
  width: 100%;
  margin: 0 auto;
}

/* ─── 暗色模式覆盖 ─────────────────────────────────── */

/* 暗色侧边栏 */
html.dark .sider-logo {
  border-bottom: 1px solid rgba(255, 255, 255, 0.04);
}

html.dark .sider-footer {
  border-top: 1px solid rgba(255, 255, 255, 0.04);
}

html.dark .logo-text {
  background: linear-gradient(135deg, #f0f1f3 0%, #d0d5dd 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

html.dark .sider-menu :deep(.el-menu-item) {
  color: #a1a9b8;
}

html.dark .sider-menu :deep(.el-menu-item:hover) {
  background: rgba(var(--feige-primary-rgb), 0.12);
  color: var(--feige-primary-lighter);
}

html.dark .sider-menu :deep(.el-menu-item.is-active) {
  background: rgba(var(--feige-primary-rgb), 0.18);
  color: var(--feige-primary-lighter);
}

html.dark .sider-menu :deep(.el-sub-menu__title) {
  color: #8b95a5;
}

html.dark .sider-menu :deep(.el-sub-menu__title:hover) {
  background: rgba(var(--feige-primary-rgb), 0.12);
  color: var(--feige-primary-lighter);
}

html.dark .sider-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  color: var(--feige-primary-lighter);
}

/* 暗色头部 */
html.dark .header-title {
  color: #f0f1f3;
}

html.dark .collapse-btn {
  color: #8b95a5;
}

html.dark .collapse-btn:hover {
  background: rgba(var(--feige-primary-rgb), 0.12);
  color: var(--feige-primary-lighter);
}

html.dark .username {
  color: #f0f1f3;
}

html.dark .user-info:hover {
  background: rgba(var(--feige-primary-rgb), 0.08);
}
</style>
