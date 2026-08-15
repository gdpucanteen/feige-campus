<template>
  <el-container class="layout-container">
    <!-- 侧边栏 -->
    <el-aside
      :width="isCollapse ? '64px' : '220px'"
      class="layout-sider"
    >
      <div class="logo">
        <el-icon
          size="28"
          :color="'var(--feige-primary)'"
        >
          <HomeFilled />
        </el-icon>
        <span
          v-show="!isCollapse"
          class="logo-text"
        >{{ t('admin.appName') }}</span>
      </div>
      <el-scrollbar>
        <el-menu
          :default-active="activeMenu"
          :collapse="isCollapse"
          :collapse-transition="false"
          router
          background-color="var(--feige-sidebar-bg)"
          text-color="var(--feige-text-placeholder)"
          active-text-color="#fff"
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
    <el-container>
      <el-header class="layout-header">
        <div class="header-left">
          <el-icon
            class="collapse-btn"
            size="20"
            @click="appStore.toggleSidebar()"
          >
            <Fold v-if="!isCollapse" />
            <Expand v-else />
          </el-icon>
          <span class="header-title">{{ t('admin.adminPanel') }}</span>
        </div>
        <div class="header-right">
          <LanguageSwitcher variant="dropdown" />
          <el-badge
            :value="unreadCount || 0"
            :max="99"
            :hidden="!unreadCount"
          >
            <el-icon
              size="20"
              class="cursor-pointer"
            >
              <Bell />
            </el-icon>
          </el-badge>
          <el-dropdown @command="handleCommand">
            <span class="user-info">
              <el-avatar
                :size="32"
                color="var(--feige-primary)"
              >{{ adminInitial }}</el-avatar>
              <span class="username">{{ adminUser }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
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

      <el-main class="layout-main">
        <router-view v-slot="{ Component }">
          <transition
            name="fade"
            mode="out-in"
          >
            <component :is="Component" />
          </transition>
        </router-view>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted } from 'vue'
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
// 修复 H10: 未读数加载失败时不显示badge(不误导用户)
// P2-11修复: 使用 authEvents 替代 window 事件，类型安全
const handleAuthLogout = (detail: AuthEventDetail) => {
  console.warn('认证失效:', detail.reason)
  import('element-plus').then(({ ElMessage }) => {
    ElMessage.warning(t('common.loginExpired'))
  }).catch(() => { /* element-plus 加载失败，忽略 */ })
  authStore.logout()
  router.push('/login')
}

// P2-11修复: 通过 authEvents 注册监听（替代 window.addEventListener）
// authEvents.on 返回取消注册函数，存以便卸载时调用
let unsubAuthLogout: (() => void) | null = null

onMounted(async () => {
  try {
    const count = await remindApi.unread()
    appStore.setUnreadCount(count)
  } catch (err) {
    // 修复 H10: 失败不显示badge，不设置默认0
    console.error('加载未读消息数失败:', err)
    appStore.setUnreadCount(null) // null 表示加载失败，不显示badge
  }

  // P2-11修复: 通过 authEvents 注册监听
  unsubAuthLogout = authEvents.on(handleAuthLogout)
})

// P1修复: 卸载时移除监听，防止重复注册
onUnmounted(() => {
  if (unsubAuthLogout) unsubAuthLogout()
  // P1修复: 移除 matchMedia 监听器，防止内存泄漏
  appStore.destroyTheme()
})
</script>

<style scoped>
.layout-container {
  height: 100vh;
}
.layout-sider {
  background: var(--feige-sidebar-bg);
  transition: width 0.3s;
  overflow: hidden;
}
.logo {
  height: 60px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--feige-text-inverse);
}
.logo-text {
  font-size: 18px;
  font-weight: bold;
  white-space: nowrap;
}
.layout-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: var(--feige-header-bg);
  box-shadow: var(--feige-shadow-light);
  padding: 0 20px;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.collapse-btn {
  cursor: pointer;
}
.header-title {
  font-size: 16px;
  font-weight: 600;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 20px;
}
.cursor-pointer {
  cursor: pointer;
}
.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
}
.username {
  font-size: 14px;
}
.layout-main {
  background: var(--feige-main-bg);
  padding: 16px;
}
:deep(.el-menu) {
  border-right: none;
}
</style>
