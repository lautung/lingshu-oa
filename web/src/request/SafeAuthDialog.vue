<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { translate as t } from '@/i18n'
import { useSafeAuthStore } from '@/request/safe-auth'

/**
 * 敏感操作二次验证弹窗（#415 收口，ADR 0079 §5）。
 *
 * 由 transport 在收到 210 时打开；验证通过后原请求自动重放，用户感知是
 * 「输一次密码 → 操作直接完成」。挂在 AppShell 上，全应用只有一份。
 */
const safeAuth = useSafeAuthStore()
const passwordInput = ref<HTMLInputElement | null>(null)

watch(
  () => safeAuth.visible,
  async (visible) => {
    if (!visible) return
    await nextTick()
    passwordInput.value?.focus()
  },
)

onBeforeUnmount(() => {
  safeAuth.cancel()
})
</script>

<template>
  <el-dialog
    :model-value="safeAuth.visible"
    :title="t('safeAuth.title')"
    width="380px"
    align-center
    :close-on-click-modal="false"
    :close-on-press-escape="!safeAuth.submitting"
    :show-close="!safeAuth.submitting"
    @close="safeAuth.cancel()"
  >
    <p class="safe-auth-hint">{{ t('safeAuth.hint') }}</p>
    <form @submit.prevent="safeAuth.submit()">
      <input
        ref="passwordInput"
        v-model="safeAuth.password"
        class="safe-auth-password"
        type="password"
        autocomplete="current-password"
        :placeholder="t('safeAuth.passwordPlaceholder')"
        :disabled="safeAuth.submitting"
      />
      <p v-if="safeAuth.error" class="safe-auth-error" role="alert">{{ safeAuth.error }}</p>
    </form>
    <template #footer>
      <el-button :disabled="safeAuth.submitting" @click="safeAuth.cancel()">
        {{ t('safeAuth.cancel') }}
      </el-button>
      <el-button
        type="primary"
        :loading="safeAuth.submitting"
        :disabled="!safeAuth.password"
        @click="safeAuth.submit()"
      >
        {{ t('safeAuth.confirm') }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style lang="scss" scoped>
.safe-auth-hint {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--el-text-color-regular);
}

.safe-auth-password {
  width: 100%;
  box-sizing: border-box;
  padding: 8px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 4px;
  background: var(--el-fill-color-blank);
  color: var(--el-text-color-primary);
  font-size: 14px;
}

.safe-auth-password:focus {
  border-color: var(--el-color-primary);
  outline: none;
}

.safe-auth-error {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--el-color-danger);
}
</style>
