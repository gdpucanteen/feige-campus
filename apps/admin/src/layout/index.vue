<template>
  <el-container class="layout-container">
    <!-- 毛玻璃侧边栏 -->
    <el-aside
      :width="isCollapse ? '72px' : '240px'"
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
      <el-scrollbar>
        <el-menu
          :default-active="activeMenu"
          :collapse="isCollapse"
          :collapse-transition="false"
          router
          class="sider-menu"
        >
          <template
            v-for="route in menuRoutes"
            :key="route.path"
          >
            <!-- 单层菜单 -->
            <el-menu-item
              v-if="route.children?.length === 1 && !route.meta?.title"
              :index="(route.path === '/' ? '' : route.path) + '/' + route.children[0].path"
            >
              <el-icon><component :is="route.children[0].meta?.icon" /></el-icon>
              <span>{{ route.children[0].meta?.i18nKey ? t(route.children[0].meta.i18nKey) : route.children[0].meta?.title }}</span>
            </el-menu-item>
            <!-- 多层菜单 -->
            <el-sub-menu
              v-else-if="route.children?.length"
              :index="route.path"
            >
              <template #title>
                <el-icon><component :is="route.meta?.icon" /></el-icon>
                <span>{{ route.meta?.i18nKey ? t(route.meta.i18nKey) : route.meta?.title }}</span>
              </template>
              <template
                v-for="child in route.children"
                :key="child.path"
              >
                <el-menu-item
                  v-if="!child.meta?.hidden"
                  :index="route.path + '/' + child.path"
                >
                  <el-icon><component :is="child.meta?.icon" /></el-icon>
                  <span>{{ child.meta?.i18nKey ? t(child.meta.i18nKey) : child.meta?.title }}</span>
                </el-menu-item>
              </template>
            </el-sub-menu>
          </template>
        </el-menu>
      </el-scrollbar>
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
          <span class="header-title">{{ t('admin.adminPanel') }}</span>
        </div>
        <div class="header-right">
          <LanguageSwitcher variant="dropdown" />
          <button class="header-icon-btn">
            <el-badge
              :value="unreadCount || 0"
              :max="99"
              :hidden="!unreadCount"
            >
              <el-icon size="20">
                <Bell />
              </el-icon>
            </el-badge>
          </button>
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
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { HomeFilled, Fold, Expand, Bell, ArrowDown, User, SwitchButton } from '@element-plus/icons-vue'
import { routes } from '@/router'
import { ElMessage } from 'element-plus'
import { remindApi } from '@/api'
import { useAuthStore, useAppStore } from '@/stores'
import { LanguageSwitcher } from '@feige/ui'
import { authEvents, type AuthEventDetail } from '@/utils/auth-events'

const { t } = useI18n()

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const appStore = useAppStore()

const isCollapse = computed(() => appStore.sidebarCollapsed)
const unreadCount = computed(() => appStore.unreadCount)

// UX: 路由切换后主内容区滚动复位（el-main 为滚动容器，window.scrollBehavior 不生效）
const mainRef = ref<InstanceType<typeof import('element-plus')['ElMain']>>()
watch(() => route.path, () => {
  mainRef.value?.$el?.scrollTo?.({ top: 0 })
})

// RBAC: 按角色过滤菜单
const menuRoutes = computed(() => {
  return routes
    .filter(r => !r.meta?.hidden && r.path !== '/login')
    .map(r => {
      // 过滤子路由中无权限的项
      if (r.children) {
        return {
          ...r,
          children: r.children.filter(child => {
            const childRoles = child.meta?.roles as string[] | undefined
            if (!childRoles || childRoles.length === 0) return true
            return childRoles.includes(authStore.role)
          })
        }
      }
      return r
    })
    // 如果父路由的所有子路由都被过滤掉，隐藏整个父菜单
    .filter(r => !r.children || r.children.length > 0)
})

const activeMenu = computed(() => route.path)

const adminUser = computed(() => authStore.username || t('admin.administrator'))
const adminInitial = computed(() => authStore.adminInitial)

const handleCommand = (cmd: string) => {
  if (cmd === 'logout') {
    authStore.logout()
    ElMessage.success(t('admin.loggedOut'))
    router.push('/login')
  } else if (cmd === 'profile') {
    router.push('/settings/config')
  }
}

// 加载未读消息数
const handleAuthLogout = (detail: AuthEventDetail) => {
  console.warn('认证失效:', detail.reason)
  ElMessage.warning(t('common.loginExpired'))
  // E1修复: 认证失效属被动登出，传 revoke=false 避免对已失效 token 再调登出接口（401 循环）
  authStore.logout(false)
  router.push('/login')
}

let unsubAuthLogout: (() => void) | null = null

onMounted(async () => {
  try {
    const count = await remindApi.unread()
    appStore.setUnreadCount(count)
  } catch (err) {
    console.error('加载未读消息数失败:', err)
    appStore.setUnreadCount(null)
  }

  unsubAuthLogout = authEvents.on(handleAuthLogout)
})

onUnmounted(() => {
  if (unsubAuthLogout) unsubAuthLogout()
  // BUG-6修复: 不再调用 appStore.destroyTheme()。
  // 主题监听由 App.vue（根组件，只挂载一次）在 onMounted 中 initTheme 注册，
  // 生命周期属于整个应用；而 /login 在 Layout 之外，登出会卸载 Layout，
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

:deep(.el-menu-item) {
  margin: 2px 0;
  border-radius: var(--feige-radius-md);
  height: 42px;
  line-height: 42px;
  color: var(--feige-text-regular);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

:deep(.el-menu-item:hover) {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
}

:deep(.el-menu-item.is-active) {
  background: var(--feige-primary-15);
  color: var(--feige-primary);
  font-weight: 600;
  box-shadow: inset 3px 0 0 var(--feige-primary);
  border-radius: var(--feige-radius-md);
}

:deep(.el-sub-menu__title) {
  margin: 2px 0;
  border-radius: var(--feige-radius-md);
  height: 42px;
  line-height: 42px;
  color: var(--feige-text-regular);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

:deep(.el-sub-menu__title:hover) {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
}

:deep(.el-sub-menu .el-menu-item) {
  padding-left: 52px !important;
  min-width: auto;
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

.header-icon-btn {
  width: 36px;
  height: 36px;
  border: none;
  background: transparent;
  border-radius: var(--feige-radius-md);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  color: var(--feige-text-secondary);
  transition: all var(--feige-duration-fast) var(--feige-ease-default);
}

.header-icon-btn:hover {
  background: var(--feige-primary-8);
  color: var(--feige-primary);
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

html.dark .logo-text {
  background: linear-gradient(135deg, #f0f1f3 0%, #d0d5dd 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

html.dark :deep(.el-menu-item) {
  color: #a1a9b8;
}

html.dark :deep(.el-menu-item:hover) {
  background: rgba(var(--feige-primary-rgb), 0.12);
  color: var(--feige-primary-lighter);
}

html.dark :deep(.el-menu-item.is-active) {
  background: rgba(var(--feige-primary-rgb), 0.18);
  color: var(--feige-primary-lighter);
}

html.dark :deep(.el-sub-menu__title) {
  color: #a1a9b8;
}

html.dark :deep(.el-sub-menu__title:hover) {
  background: rgba(var(--feige-primary-rgb), 0.12);
  color: var(--feige-primary-lighter);
}

/* 暗色头部 */
html.dark .header-title {
  color: #f0f1f3;
}

html.dark .collapse-btn,
html.dark .header-icon-btn {
  color: #8b95a5;
}

html.dark .collapse-btn:hover,
html.dark .header-icon-btn:hover {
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
