<template>
  <div class="command-palette-host">
    <button
      v-if="!hideTrigger"
      type="button"
      class="menu-search-trigger command-trigger"
      :title="t('shell.menuSearch.trigger')"
      :aria-label="t('shell.menuSearch.trigger')"
      :disabled="lockScreen.isLocked()"
      @click="openPalette"
    >
      <el-icon class="trigger-icon"><component :is="shellIcon('Search')" /></el-icon>
      <span class="trigger-text">{{ t('shell.commandPalette.trigger') }}</span>
      <kbd class="trigger-kbd">⌘K</kbd>
    </button>

    <teleport to="body">
      <div v-if="open" class="command-backdrop" role="presentation" @mousedown.self="closePalette">
        <div
          ref="dialogRef"
          class="command-dialog"
          role="dialog"
          aria-modal="true"
          :aria-label="t('shell.commandPalette.aria')"
          @keydown="onDialogKeydown"
        >
          <div class="command-input-row">
            <el-icon class="command-search-icon"><component :is="shellIcon('Search')" /></el-icon>
            <input
              ref="inputRef"
              v-model="query"
              type="text"
              class="menu-search-input command-input"
              :placeholder="t('shell.menuSearch.placeholder')"
              :aria-label="t('shell.menuSearch.placeholder')"
              @keydown.down.prevent="move(1)"
              @keydown.up.prevent="move(-1)"
              @keydown.enter.prevent="executeActive"
              @keydown.esc.prevent="closePalette"
            />
            <kbd class="command-esc" @click="closePalette">ESC</kbd>
          </div>

          <div class="command-body">
            <template v-if="items.length">
              <template v-for="group in groupedItems" :key="group.kind">
                <div class="command-group-label">{{ group.label }}</div>
                <ul class="menu-search-results command-list" role="listbox">
                  <li v-for="entry in group.entries" :key="entry.item.key">
                    <button
                      type="button"
                      class="menu-search-item command-item"
                      :class="{ active: entry.flatIndex === activeIndex }"
                      role="option"
                      :aria-selected="entry.flatIndex === activeIndex"
                      @mouseenter="activeIndex = entry.flatIndex"
                      @click="executeItem(entry.item)"
                    >
                      <span class="command-item-left">
                        <el-icon class="command-item-icon">
                          <component :is="shellIcon(entry.item.icon)" />
                        </el-icon>
                        <span class="menu-search-title command-item-title">{{
                          entry.item.title
                        }}</span>
                      </span>
                      <span class="menu-search-trail command-item-sub">{{
                        entry.item.subtitle
                      }}</span>
                    </button>
                  </li>
                </ul>
              </template>
            </template>

            <p v-else-if="query.trim()" class="menu-search-empty command-empty">
              {{ t('shell.menuSearch.noMatch') }}
            </p>
            <p v-else class="menu-search-hint command-empty">
              {{ t('shell.menuSearch.hint') }}
            </p>
          </div>

          <footer class="command-footer">
            <span>{{ t('shell.commandPalette.footerHint') }}</span>
          </footer>
        </div>
      </div>
    </teleport>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { currentLocale, setLocale, translate as t } from '@/i18n'
import { PATHS } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import {
  queryCommandPalette,
  resolveActionPath,
  type CommandItemKind,
  type CommandPaletteItem,
} from './command-palette'
import { useLockScreenStore } from './lock-screen'
import { shellIcon } from './shell-icons'
import { useShellStore } from './shell-state'

defineProps<{
  /** 窄屏顶栏用自己的搜索图标按钮唤起，隐藏面板自带的胶囊触发器。 */
  hideTrigger?: boolean
}>()

const router = useRouter()
const userStore = useUserStore()
const shell = useShellStore()
const lockScreen = useLockScreenStore()

const FOCUSABLE_SELECTOR =
  'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'

const open = ref(false)
const query = ref('')
const activeIndex = ref(0)
const inputRef = ref<HTMLInputElement | null>(null)
const dialogRef = ref<HTMLElement | null>(null)
let previouslyFocused: HTMLElement | null = null

const items = computed(() =>
  queryCommandPalette({
    menus: userStore.menus || [],
    recentViews: shell.recentViews,
    query: query.value,
  }),
)

const groupedItems = computed(() => {
  const order: { kind: CommandItemKind; label: string }[] = [
    { kind: 'recent', label: t('shell.commandPalette.recentGroup') },
    { kind: 'action', label: t('shell.commandPalette.actionGroup') },
    { kind: 'page', label: t('shell.commandPalette.pageGroup') },
  ]
  const indexed = items.value.map((item, flatIndex) => ({ item, flatIndex }))
  return order
    .map((group) => ({
      ...group,
      entries: indexed.filter((entry) => entry.item.kind === group.kind),
    }))
    .filter((group) => group.entries.length > 0)
})

watch(query, () => {
  activeIndex.value = 0
})

watch(
  () => shell.commandOpen,
  (isOpen) => {
    if (isOpen && lockScreen.isLocked()) {
      shell.closeCommand()
      return
    }
    if (isOpen && !open.value) openPalette()
    else if (!isOpen && open.value) closePalette()
  },
)

watch(
  () => lockScreen.isLocked(),
  (locked) => {
    if (locked && open.value) closePalette()
  },
)

function rememberFocus(): void {
  const active = document.activeElement
  if (
    active instanceof HTMLElement &&
    active !== document.body &&
    !dialogRef.value?.contains(active)
  ) {
    previouslyFocused = active
  }
}

function restoreFocus(): void {
  const target = previouslyFocused
  previouslyFocused = null
  if (target?.isConnected) target.focus()
}

function focusableElements(): HTMLElement[] {
  const dialog = dialogRef.value
  if (!dialog) return []
  return Array.from(dialog.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (element) => !element.hasAttribute('disabled') && element.tabIndex !== -1,
  )
}

function trapFocus(event: KeyboardEvent): void {
  if (event.key !== 'Tab') return
  const dialog = dialogRef.value
  const focusable = focusableElements()
  if (!dialog) return
  if (!focusable.length) {
    event.preventDefault()
    return
  }
  const first = focusable[0]
  const last = focusable[focusable.length - 1]
  const active = document.activeElement
  const inside = active instanceof HTMLElement && dialog.contains(active)
  if (!inside) {
    event.preventDefault()
    ;(event.shiftKey ? last : first).focus()
    return
  }
  if (event.shiftKey && active === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus()
  }
}

function onDialogKeydown(event: KeyboardEvent): void {
  if (event.key === 'Tab') trapFocus(event)
}

function openPalette(): void {
  if (lockScreen.isLocked()) return
  rememberFocus()
  open.value = true
  shell.openCommand()
  activeIndex.value = 0
  void nextTick(() => {
    if (open.value && !lockScreen.isLocked()) inputRef.value?.focus()
  })
}

function closePalette(): void {
  const wasOpen = open.value
  open.value = false
  query.value = ''
  activeIndex.value = 0
  shell.closeCommand()
  // 锁屏关闭（#517）不把焦点抢回被 inert 的应用；正常关闭还原到打开前的焦点。
  if (wasOpen && !lockScreen.isLocked()) restoreFocus()
  else previouslyFocused = null
}

function move(step: number): void {
  const total = items.value.length
  if (!total) return
  activeIndex.value = (activeIndex.value + step + total) % total
}

function executeItem(item: CommandPaletteItem): void {
  if (lockScreen.isLocked()) return
  closePalette()
  if (item.path) {
    void router.push(item.path)
    return
  }
  if (!item.actionId) return
  const targetPath = resolveActionPath(item.actionId)
  if (targetPath) {
    void router.push(targetPath)
    return
  }
  if (item.actionId === 'toggleTheme') {
    shell.toggleTheme()
    return
  }
  if (item.actionId === 'toggleLocale') {
    setLocale(currentLocale() === 'en' ? 'zh-CN' : 'en')
    return
  }
  if (item.actionId === 'lockScreen') {
    lockScreen.lock()
    return
  }
  if (item.actionId === 'logout') {
    void logoutFromPalette()
  }
}

async function logoutFromPalette(): Promise<void> {
  await userStore.logout()
  await nextTick()
  if (router.currentRoute.value.path !== PATHS.LOGIN) {
    await router.push(PATHS.LOGIN)
  }
}

function executeActive(): void {
  const item = items.value[activeIndex.value]
  if (item) executeItem(item)
}

function onGlobalKeydown(event: KeyboardEvent): void {
  if (lockScreen.isLocked()) return
  if (open.value && event.key === 'Tab') {
    if (!event.defaultPrevented) trapFocus(event)
    return
  }
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    if (open.value) closePalette()
    else openPalette()
  }
}

onMounted(() => window.addEventListener('keydown', onGlobalKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onGlobalKeydown))
</script>

<style lang="scss" scoped>
.command-palette-host {
  display: flex;
  align-items: center;
}

.command-trigger {
  height: 32px;
  min-width: 240px;
  max-width: 320px;
  padding: 0 10px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-pill, 9999px);
  background: var(--ls-surface-subtle);
  color: var(--ls-text-muted);
  font-size: 12.5px;
  cursor: pointer;
  transition:
    border-color 0.14s ease,
    background-color 0.14s ease,
    color 0.14s ease;
}

.command-trigger:hover,
.command-trigger:focus-visible {
  border-color: var(--ls-border-strong);
  background: var(--ls-surface);
  color: var(--ls-text-primary);
  outline: none;
}

.trigger-icon {
  font-size: 14px;
  flex-shrink: 0;
}

.trigger-text {
  flex: 1;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trigger-kbd {
  font-family: var(--ls-font-sans);
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--ls-surface);
  border: 1px solid var(--ls-border);
  color: var(--ls-text-muted);
}

.command-backdrop {
  position: fixed;
  inset: 0;
  z-index: 2600;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 12vh 16px 24px;
  background: var(--ls-backdrop);
  backdrop-filter: blur(4px);
}

.command-dialog {
  width: min(620px, 100%);
  max-height: 70vh;
  display: flex;
  flex-direction: column;
  border-radius: var(--ls-radius-lg, 12px);
  background: var(--ls-surface);
  border: 1px solid var(--ls-border-strong);
  box-shadow: var(--ls-shadow-spotlight);
  overflow: hidden;
}

.command-input-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--ls-border-subtle);
}

.command-search-icon {
  font-size: 16px;
  color: var(--ls-primary);
  flex-shrink: 0;
}

.command-input {
  flex: 1;
  min-width: 0;
  border: 0;
  background: transparent;
  color: var(--ls-text-primary);
  font-size: 14px;
  outline: none;
}

.command-input::placeholder {
  color: var(--ls-text-subtle);
}

.command-esc {
  font-family: var(--ls-font-sans);
  font-size: 10px;
  font-weight: 600;
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border);
  color: var(--ls-text-muted);
  cursor: pointer;
}

.command-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px;
}

.command-group-label {
  padding: 6px 10px 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--ls-text-muted);
  letter-spacing: 0.03em;
}

.command-list {
  list-style: none;
  margin: 0 0 6px;
  padding: 0;
}

.command-item {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--ls-radius-sm, 6px);
  background: transparent;
  color: var(--ls-text-primary);
  text-align: left;
  cursor: pointer;
}

.command-item.active,
.command-item:hover {
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
}

.command-item-left {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.command-item-icon {
  font-size: 15px;
  flex-shrink: 0;
  opacity: 0.82;
}

.command-item-title {
  font-size: 13.5px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.command-item-sub {
  font-size: 12px;
  color: var(--ls-text-muted);
  white-space: nowrap;
  flex-shrink: 0;
}

.command-item.active .command-item-sub {
  color: var(--ls-primary);
  opacity: 0.85;
}

.command-empty {
  margin: 24px 0;
  text-align: center;
  font-size: 13px;
  color: var(--ls-text-muted);
}

.command-footer {
  padding: 8px 14px;
  border-top: 1px solid var(--ls-border-subtle);
  background: var(--ls-surface-subtle);
  font-size: 11.5px;
  color: var(--ls-text-muted);
}

@media (max-width: 899px) {
  .command-trigger {
    min-width: 32px;
    width: 32px;
    padding: 0;
    justify-content: center;
    border: 0;
    background: transparent;
  }

  .trigger-text,
  .trigger-kbd {
    display: none;
  }
}
</style>
