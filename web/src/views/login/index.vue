<template>
  <div class="auth-split login-container">
    <section class="auth-brand-panel" aria-hidden="true">
      <div class="auth-dot-grid" />
      <div class="auth-glow auth-glow--top" />
      <div class="auth-glow auth-glow--bottom" />

      <div class="auth-brand-top">
        <BrandMark size="lg" />
        <div class="auth-brand-names">
          <span class="auth-brand-zh">{{ t('shell.brand') }}</span>
          <span class="auth-brand-en">LINGSHU OA</span>
        </div>
      </div>

      <div class="auth-brand-hero">
        <div class="auth-pill">
          <span class="auth-pill-dot" />
          <span>ENTERPRISE WORKSPACE</span>
        </div>
        <h1 class="auth-hero-title">精密协同 ·<br />桌面优先泛 OA 后台</h1>
        <p class="auth-hero-desc">
          围绕审批流转、组织人事、考勤台账、全员公告与可观测运维构建的一体化协同工作台。
        </p>
        <ul class="auth-feature-list">
          <li><span class="feature-dot" />双轨聚焦外壳与 ⌘K 全局命令面板</li>
          <li><span class="feature-dot" />审批、转办、加签与待确认状态可核实</li>
          <li><span class="feature-dot" />细粒度角色、按钮点与五档数据范围隔离</li>
        </ul>
      </div>

      <div class="auth-brand-foot">Crisp Slate &amp; Indigo · Lingshu OA</div>
    </section>

    <section class="auth-form-panel">
      <div class="auth-form-box">
        <div class="auth-mobile-brand">
          <BrandMark size="md" />
          <span>{{ t('shell.brand') }}</span>
        </div>

        <div class="title-container">
          <h2 class="title">{{ t('shell.brand') }}</h2>
          <p class="subtitle">{{ t('login.submit') }}</p>
        </div>

        <el-form
          ref="loginFormRef"
          :model="loginForm"
          :rules="loginRules"
          class="login-form"
          label-position="top"
        >
          <el-form-item :label="t('login.username')" prop="username">
            <el-input
              v-model="loginForm.username"
              :placeholder="t('login.username')"
              size="large"
              @keyup.enter="handleLogin"
            />
          </el-form-item>

          <el-form-item :label="t('login.password')" prop="password">
            <el-input
              v-model="loginForm.password"
              type="password"
              :placeholder="t('login.password')"
              size="large"
              show-password
              @keyup.enter="handleLogin"
            />
          </el-form-item>

          <p v-if="loginError" class="login-error" role="alert">{{ loginError }}</p>

          <el-button
            :loading="loading"
            type="primary"
            size="large"
            class="login-btn"
            @click="handleLogin"
          >
            {{ t('login.submit') }}
          </el-button>

          <div v-if="registerEnabled" class="register-entry">
            <router-link :to="PATHS.REGISTER">{{ t('login.register') }}</router-link>
          </div>
        </el-form>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
defineOptions({ name: 'LoginPage' })

import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { FormInstance } from 'element-plus'

import { loadRegisterSwitch } from '@/api/register'
import { translate as t } from '@/i18n'
import { buildLoginRedirectPath } from '@/navigation'
import { RecognitionFailure } from '@/recognition'
import { PATHS } from '@/router/paths'
import BrandMark from '@/shell/BrandMark.vue'
import { useUserStore } from '@/store/modules/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const loginFormRef = ref<FormInstance | null>(null)
const loading = ref(false)
const loginError = ref('')
const redirect = ref<string | undefined>(undefined)
/** 注册开关只在登录页初始化时探测一次；失败按关闭处理，入口不闪。 */
const registerEnabled = ref(false)

const loginForm = ref({
  username: '',
  password: '',
})

const loginRules = {
  username: [{ required: true, message: t('login.usernameRequired'), trigger: 'blur' }],
  password: [{ required: true, message: t('login.passwordRequired'), trigger: 'blur' }],
}

watch(
  () => route.query,
  (query) => {
    const target = query?.redirect
    redirect.value = typeof target === 'string' ? target : undefined
    // 注册成功后跳回登录页并预填用户名（#253），不自动登录。
    const username = query?.username
    if (typeof username === 'string' && username) {
      loginForm.value.username = username
    }
  },
  { immediate: true },
)

onMounted(async () => {
  try {
    registerEnabled.value = await loadRegisterSwitch()
  } catch {
    registerEnabled.value = false
  }
})

async function handleLogin() {
  if (!loginFormRef.value) return
  loginError.value = ''
  await loginFormRef.value.validate(async (valid: boolean) => {
    if (!valid) return
    loading.value = true
    try {
      await userStore.login(loginForm.value)
      router.push(buildLoginRedirectPath(redirect.value))
    } catch (error) {
      if (!(error instanceof RecognitionFailure && error.kind === 'superseded')) {
        loginError.value =
          error instanceof Error && error.message ? error.message : t('login.failed')
      }
    } finally {
      loading.value = false
    }
  })
}
</script>

<style lang="scss" scoped>
.auth-split {
  min-height: 100vh;
  min-height: 100dvh;
  display: flex;
  background: var(--ls-canvas);
  color: var(--ls-text-primary);
}

.auth-brand-panel {
  position: relative;
  width: 45%;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 48px 52px;
  background: var(--ls-rail-bg);
  color: #f8fafc;
  overflow: hidden;
}

.auth-dot-grid {
  position: absolute;
  inset: 0;
  opacity: 0.18;
  background-image: radial-gradient(
    circle at 1px 1px,
    rgba(255, 255, 255, 0.55) 1px,
    transparent 0
  );
  background-size: 24px 24px;
  pointer-events: none;
}

.auth-glow {
  position: absolute;
  border-radius: 9999px;
  filter: blur(72px);
  pointer-events: none;
}

.auth-glow--top {
  top: -110px;
  left: -90px;
  width: 340px;
  height: 340px;
  background: rgba(79, 70, 229, 0.34);
}

.auth-glow--bottom {
  right: -100px;
  bottom: -120px;
  width: 380px;
  height: 380px;
  background: rgba(99, 102, 241, 0.22);
}

.auth-brand-top {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 12px;
}

.auth-brand-names {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.auth-brand-zh {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.auth-brand-en {
  font-family: var(--ls-font-mono);
  font-size: 11px;
  letter-spacing: 0.14em;
  color: #94a3b8;
}

.auth-brand-hero {
  position: relative;
  z-index: 1;
  max-width: 420px;
}

.auth-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 12px;
  margin-bottom: 20px;
  border-radius: var(--ls-radius-pill);
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.12);
  font-family: var(--ls-font-mono);
  font-size: 11px;
  letter-spacing: 0.08em;
  color: #c7d2fe;
}

.auth-pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #818cf8;
}

.auth-hero-title {
  margin: 0 0 14px;
  font-size: 32px;
  line-height: 1.25;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: #ffffff;
}

.auth-hero-desc {
  margin: 0 0 24px;
  font-size: 14px;
  line-height: 1.65;
  color: #cbd5e1;
}

.auth-feature-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  font-size: 13px;
  color: #e2e8f0;
}

.auth-feature-list li {
  display: flex;
  align-items: center;
  gap: 10px;
}

.feature-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #6366f1;
  flex-shrink: 0;
}

.auth-brand-foot {
  position: relative;
  z-index: 1;
  font-size: 12px;
  color: #64748b;
}

.auth-form-panel {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
  background: var(--ls-canvas);
}

.auth-form-box {
  width: 100%;
  max-width: 400px;
  padding: 32px 28px;
  background: var(--ls-surface);
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-lg);
  box-shadow: var(--ls-shadow-sm);
}

.auth-mobile-brand {
  display: none;
  align-items: center;
  gap: 10px;
  margin-bottom: 18px;
  font-size: 15px;
  font-weight: 700;
  color: var(--ls-text-primary);
}

.title-container {
  margin-bottom: 24px;

  .title {
    margin: 0;
    font-size: 22px;
    font-weight: 700;
    letter-spacing: -0.01em;
    color: var(--ls-text-primary);
  }

  .subtitle {
    margin: 6px 0 0;
    font-size: 13px;
    color: var(--ls-text-muted);
  }
}

.login-btn {
  width: 100%;
  margin-top: 6px;
}

.login-error {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ls-danger);
}

.register-entry {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid var(--ls-border-subtle);
  text-align: center;
  font-size: 13px;

  a {
    color: var(--ls-primary);
    font-weight: 500;
    text-decoration: none;

    &:hover {
      color: var(--ls-primary-hover);
      text-decoration: underline;
    }
  }
}

@media (max-width: 899px) {
  .auth-brand-panel {
    display: none;
  }

  .auth-mobile-brand {
    display: flex;
  }

  .auth-form-panel {
    padding: 20px 16px;
  }

  .auth-form-box {
    padding: 24px 20px;
  }
}
</style>
