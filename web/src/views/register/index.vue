<template>
  <div v-loading="register.state.loading" class="auth-split register-container">
    <section class="auth-brand-panel" aria-hidden="true">
      <div class="auth-dot-grid" />
      <div class="auth-glow auth-glow--top" />
      <div class="auth-glow auth-glow--bottom" />

      <div class="auth-brand-top">
        <BrandMark size="lg" />
        <div class="auth-brand-names">
          <span class="auth-brand-zh">灵枢办公</span>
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
          注册新账号后可立即登录进入工作台与个人办事，后台页面权限由角色统一授予。
        </p>
        <ul class="auth-feature-list">
          <li><span class="feature-dot" />登录后自动落点工作台与办事列表</li>
          <li><span class="feature-dot" />全站支持亮/暗模式与桌面/移动自适应</li>
          <li><span class="feature-dot" />注册开关由平台参数实时控制</li>
        </ul>
      </div>

      <div class="auth-brand-foot">Crisp Slate &amp; Indigo · Lingshu OA</div>
    </section>

    <section class="auth-form-panel">
      <div class="register-card">
        <div class="auth-mobile-brand">
          <BrandMark size="md" />
          <span>灵枢办公</span>
        </div>

        <div class="title-container">
          <h2 class="title">灵枢办公</h2>
          <p class="subtitle">注册账号</p>
        </div>

        <div v-if="register.state.loaded && !register.state.enabled" class="register-closed">
          <el-alert
            title="注册未开放"
            type="warning"
            description="管理员尚未开放自助注册，请联系管理员开通账号。"
            :closable="false"
            show-icon
          />
          <router-link class="back-login" :to="PATHS.LOGIN">返回登录</router-link>
        </div>

        <template v-else-if="register.state.enabled">
          <el-form
            class="register-form"
            label-position="top"
            :model="register.state"
            @submit.prevent="handleSubmit"
          >
            <el-form-item label="用户名">
              <el-input
                v-model="register.state.username"
                maxlength="20"
                placeholder="用户名"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>
            <el-form-item label="密码">
              <el-input
                v-model="register.state.password"
                type="password"
                placeholder="至少 6 位密码"
                show-password
                @keyup.enter="handleSubmit"
              />
            </el-form-item>
            <el-form-item label="确认密码">
              <el-input
                v-model="register.state.confirm"
                type="password"
                placeholder="再次输入密码"
                show-password
                @keyup.enter="handleSubmit"
              />
            </el-form-item>
            <el-form-item label="姓名">
              <el-input
                v-model="register.state.name"
                maxlength="20"
                placeholder="姓名"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>
            <el-form-item label="手机（可选）">
              <el-input
                v-model="register.state.phone"
                maxlength="20"
                placeholder="手机号"
                @keyup.enter="handleSubmit"
              />
            </el-form-item>
          </el-form>

          <p v-if="register.state.formError" class="error-row" role="alert">
            {{ register.state.formError }}
          </p>

          <el-button
            :loading="register.state.submitting"
            type="primary"
            size="large"
            class="register-btn"
            @click="handleSubmit"
          >
            注册
          </el-button>
          <router-link class="back-login" :to="PATHS.LOGIN">已有账号？返回登录</router-link>
        </template>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
defineOptions({ name: 'RegisterPage' })

import { onMounted } from 'vue'

import { createRegisterPage } from '@/auth/register-browser'
import { PATHS } from '@/router/paths'
import BrandMark from '@/shell/BrandMark.vue'

const register = createRegisterPage()

onMounted(() => {
  register.loadSwitch()
})

async function handleSubmit() {
  await register.submit()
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

.register-card {
  width: 100%;
  max-width: 420px;
  padding: 30px 28px;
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
  margin-bottom: 20px;

  .title {
    margin: 0;
    font-size: 22px;
    font-weight: 700;
    color: var(--ls-text-primary);
  }

  .subtitle {
    margin: 6px 0 0;
    font-size: 13px;
    color: var(--ls-text-muted);
  }
}

.register-closed {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 16px;
}

.register-btn {
  width: 100%;
  margin-top: 4px;
}

.error-row {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ls-danger);
}

.back-login {
  display: block;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--ls-border-subtle);
  text-align: center;
  font-size: 13px;
  font-weight: 500;
  color: var(--ls-primary);
  text-decoration: none;

  &:hover {
    color: var(--ls-primary-hover);
    text-decoration: underline;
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

  .register-card {
    padding: 24px 20px;
  }
}
</style>
