<template>
  <header class="top-bar">
    <div class="top-bar-left">
      <button
        v-if="narrow"
        type="button"
        class="shell-icon-btn menu-toggle"
        :title="t('shell.menu')"
        :aria-label="t('shell.menu')"
        @click="$emit('toggle-menu')"
      >
        <el-icon><component :is="shellIcon('Menu')" /></el-icon>
      </button>
      <brand-mark class="top-brand" size="sm" />
      <span class="brand-text">{{ t('shell.brand') }}</span>
      <span v-if="narrow && currentTitle" class="narrow-title">{{ currentTitle }}</span>
    </div>

    <div class="top-bar-center" :class="{ 'is-narrow': narrow }">
      <command-palette :hide-trigger="narrow" />
    </div>

    <div class="top-tools">
      <el-tag v-if="desktopHint" class="desktop-hint" size="small" type="warning">
        {{ t('shell.desktopHint') }}
      </el-tag>
      <button
        v-if="narrow"
        type="button"
        class="shell-icon-btn narrow-search"
        :title="t('shell.commandPalette.trigger')"
        :aria-label="t('shell.commandPalette.trigger')"
        :disabled="lockScreen.isLocked()"
        @click="openCommand"
      >
        <el-icon><component :is="shellIcon('Search')" /></el-icon>
      </button>
      <fullscreen-button />
      <notice-bell />
      <el-dropdown class="locale-switch" trigger="click" @command="switchLocale">
        <button
          type="button"
          class="locale-btn"
          :title="t('shell.locale.label')"
          :aria-label="t('shell.locale.label')"
        >
          <el-icon><component :is="shellIcon('Language')" /></el-icon>
          <span class="locale-code">{{ locale === 'en' ? 'EN' : '中' }}</span>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item
              v-for="option in LOCALE_OPTIONS"
              :key="option.value"
              :command="option.value"
            >
              {{ t(option.labelKey) }}
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
      <user-menu />
    </div>
  </header>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import NoticeBell from './NoticeBell.vue'
import FullscreenButton from './FullscreenButton.vue'
import CommandPalette from './CommandPalette.vue'
import UserMenu from './UserMenu.vue'
import BrandMark from './BrandMark.vue'
import { shellIcon } from './shell-icons'
import { useLockScreenStore } from './lock-screen'
import { useShellStore } from './shell-state'
import { LOCALE_OPTIONS, currentLocale, isLocale, setLocale, translate as t } from '@/i18n'

defineProps<{
  narrow: boolean
  desktopHint: boolean
  /** 窄屏顶栏显示的当前页标题（ADR 0078 §1）。 */
  currentTitle?: string
}>()

defineEmits<{
  (event: 'toggle-menu'): void
}>()

const shell = useShellStore()
const lockScreen = useLockScreenStore()
const locale = computed(() => currentLocale())

function openCommand(): void {
  if (lockScreen.isLocked()) return
  shell.openCommand()
}

function switchLocale(value: unknown): void {
  if (isLocale(value)) setLocale(value)
}

defineExpose({ switchLocale })
</script>

<style lang="scss" scoped>
.top-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 48px;
  flex-shrink: 0;
  padding: 0 14px;
  background: var(--ls-surface);
  border-bottom: 1px solid var(--ls-border);
}

.top-bar-left {
  min-width: 0;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 9px;
}

.top-brand {
  flex-shrink: 0;
}

.brand-text {
  font-size: 14px;
  font-weight: 700;
  letter-spacing: 0.02em;
  white-space: nowrap;
}

.narrow-title {
  min-width: 0;
  margin-left: 4px;
  padding-left: 10px;
  border-left: 1px solid var(--ls-border);
  font-size: 13px;
  color: var(--ls-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.top-bar-center {
  flex: 1;
  min-width: 0;
  display: flex;
  justify-content: center;
}

.top-bar-center.is-narrow {
  display: none;
}

.top-tools {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.shell-icon-btn {
  width: 32px;
  height: 32px;
  padding: 0;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--ls-text-muted);
  cursor: pointer;
}

.shell-icon-btn:hover,
.shell-icon-btn:focus-visible {
  background: var(--ls-surface-subtle);
  color: var(--ls-text-primary);
  outline: none;
}

.locale-btn {
  height: 32px;
  padding: 0 7px;
  display: flex;
  align-items: center;
  gap: 3px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--ls-text-muted);
  font-size: 13px;
  cursor: pointer;
}

.locale-btn:hover,
.locale-btn:focus-visible {
  background: var(--ls-surface-subtle);
  color: var(--ls-text-primary);
  outline: none;
}

.locale-code {
  font-size: 12px;
  line-height: 1;
}

@media (max-width: 899px) {
  .top-bar {
    gap: 8px;
  }

  .brand-text {
    display: none;
  }
}
</style>
