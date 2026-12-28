<template>
  <el-config-provider :size="shell.density">
    <div
      class="app-shell"
      :class="{ 'is-narrow': narrow, 'is-single-page': hideSidebar }"
      v-inert="lockScreen.locked"
    >
      <app-rail
        v-if="!narrow"
        class="shell-rail"
        :modules="navModules"
        :active-module="shell.activeModule"
        @switch-module="switchModule"
      />

      <div class="shell-frame">
        <app-top-bar
          :narrow="narrow"
          :desktop-hint="showDesktopHint"
          :current-title="currentTitle"
          @toggle-menu="shell.toggleDrawer"
        />

        <div class="shell-body">
          <div
            v-if="narrow && shell.drawerOpen"
            class="shell-backdrop"
            aria-hidden="true"
            @click="shell.closeDrawer"
          />
          <app-sidebar
            v-if="!hideSidebar || (narrow && shell.drawerOpen)"
            :module="activeModuleView"
            :active-path="route.path"
            :collapsed="shell.collapsed && !narrow"
            :narrow="narrow"
            :drawer-open="shell.drawerOpen"
            :modules="navModules"
            :active-module="shell.activeModule"
            @toggle-collapse="shell.toggleCollapsed"
            @switch-module="switchModule"
            @navigate="shell.closeDrawer"
            @close="shell.closeDrawer"
          />

          <div class="shell-main">
            <shell-breadcrumb :items="breadcrumb" />
            <main v-if="!lockScreen.locked" class="shell-content">
              <router-view />
            </main>
          </div>
        </div>
      </div>
    </div>
    <LockScreen v-if="lockScreen.locked" />
    <!-- 敏感操作二次验证（#415 收口，ADR 0079 §5）：全应用只有一份，由 210 驱动显隐。 -->
    <SafeAuthDialog />
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/store/modules/user'
import AppRail from './AppRail.vue'
import AppTopBar from './AppTopBar.vue'
import AppSidebar from './AppSidebar.vue'
import LockScreen from './LockScreen.vue'
import SafeAuthDialog from '@/request/SafeAuthDialog.vue'
import ShellBreadcrumb from './ShellBreadcrumb.vue'
import { buildBreadcrumb } from './breadcrumb'
import { useLockScreenStore } from './lock-screen'
import { lastViewForModule } from './recent-views'
import { activeModuleKey, buildShellNav, type ShellModuleKey } from './shell-nav'
import { useShellStore } from './shell-state'
import { vInert } from '@/utils/inert'

const NARROW_BREAKPOINT = 900

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const shell = useShellStore()
const lockScreen = useLockScreenStore()

const viewportWidth = ref(typeof window === 'undefined' ? NARROW_BREAKPOINT : window.innerWidth)
const narrow = computed(() => viewportWidth.value < NARROW_BREAKPOINT)

const navModules = computed(() => buildShellNav(userStore.menus || []))
const activeModuleView = computed(
  () =>
    navModules.value.find((module) => module.key === shell.activeModule) ||
    navModules.value[0] ||
    null,
)
/**
 * 单页模块智能隐身（ADR 0078）：只有工作台是「单页模块」，隐藏 216px 二级栏让
 * Bento 拿到最大横向画布。
 *
 * 不能按「叶子数量 ≤ 1」判定：这会两头出错——工作台模块的叶子其实有两项
 * （工作台 + 全部公告），永远不隐身；而某些模块只是当前用户恰好只被授了一页
 * （如系统监控只有「在线用户」），侧栏被隐藏反而让人看不出还有别的页。
 * 判定按模块身份，与授权多少无关。
 */
const hideSidebar = computed(() => shell.activeModule === 'workbench')
const showDesktopHint = computed(() => narrow.value && route.meta.menuGroup === 'config')
const currentTitle = computed(() =>
  typeof route.meta.title === 'string' ? route.meta.title : route.path,
)
const breadcrumb = computed(() =>
  buildBreadcrumb({
    path: route.path,
    title: typeof route.meta.title === 'string' ? route.meta.title : undefined,
    menus: userStore.menus || [],
  }),
)

function syncRoute(): void {
  shell.syncRoute({
    path: route.path,
    fullPath: route.fullPath,
    title: typeof route.meta.title === 'string' ? route.meta.title : route.path,
  })
}

function handleResize(): void {
  viewportWidth.value = window.innerWidth
}

function handleKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Escape' || event.defaultPrevented) return
  if (narrow.value && shell.drawerOpen) shell.closeDrawer()
}

function pushIfChanged(path: string): void {
  if (path !== route.fullPath) void router.push(path)
}

function switchModule(key: ShellModuleKey): void {
  const module = navModules.value.find((candidate) => candidate.key === key)
  if (!module || !module.firstPath) return
  shell.closeDrawer()
  if (shell.activeModule === key) return

  // 优先回到该模块最近一次访问的页面（ADR 0078 的最近访问栈）。
  pushIfChanged(lastViewForModule(shell.recentViews, key) || module.firstPath)
}

watch(
  () => route.fullPath,
  () => {
    syncRoute()
    if (narrow.value) shell.closeDrawer()
  },
  { immediate: true },
)

watch(narrow, (isNarrow) => {
  if (!isNarrow) shell.closeDrawer()
})

watch(
  navModules,
  (modules) => {
    if (shell.activeModule && !modules.some((module) => module.key === shell.activeModule)) {
      shell.setActiveModule(activeModuleKey(route.path))
    }
  },
  { deep: true },
)

shell.applyTheme()

onMounted(() => {
  window.addEventListener('resize', handleResize)
  window.addEventListener('keydown', handleKeydown)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  window.removeEventListener('keydown', handleKeydown)
})
</script>

<style lang="scss" scoped>
.app-shell {
  height: 100vh;
  height: 100dvh;
  display: flex;
  overflow: hidden;
  background: var(--ls-canvas);
  color: var(--ls-text-primary);
}

.shell-rail {
  height: 100%;
}

.shell-frame {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.shell-body {
  flex: 1;
  min-height: 0;
  min-width: 0;
  display: flex;
}

.shell-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.shell-content {
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: auto;
  padding: 16px;
}

.shell-backdrop {
  position: fixed;
  inset: 52px 0 0;
  z-index: 110;
  background: var(--ls-backdrop);
}

@media (max-width: 899px) {
  .shell-content {
    padding: 12px;
  }
}
</style>
