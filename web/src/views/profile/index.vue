<template>
  <div v-loading="profile.state.loading" class="ls-page ls-page--narrow profile-page">
    <PageHeader :title="t('profile.title')" />

    <div class="profile-layout">
      <div class="profile-col">
        <DataCard :title="t('profile.avatar')" class="profile-card avatar-card">
          <div class="avatar-row">
            <img
              class="avatar-preview"
              :src="profile.state.avatarUrl || DEFAULT_AVATAR"
              :alt="t('profile.avatar')"
            />
            <div class="avatar-actions">
              <label class="avatar-upload" :class="{ disabled: profile.state.uploading }">
                <input
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  :disabled="profile.state.uploading"
                  @change="onAvatarSelected"
                />
                <span>{{
                  profile.state.uploading ? t('profile.uploading') : t('profile.chooseImage')
                }}</span>
              </label>
              <p class="hint">{{ t('profile.avatarHint') }}</p>
              <p v-if="profile.state.avatarError" class="error-row" role="alert">
                {{ profile.state.avatarError }}
              </p>
            </div>
          </div>
        </DataCard>

        <DataCard :title="t('profile.basicInfo')" class="profile-card">
          <el-form label-position="top" @submit.prevent="save">
            <el-form-item :label="t('profile.username')">
              <el-input :model-value="profile.state.username" disabled />
            </el-form-item>
            <el-form-item :label="t('profile.name')">
              <el-input v-model="profile.state.name" maxlength="20" />
            </el-form-item>
            <el-form-item :label="t('profile.phone')">
              <el-input v-model="profile.state.phone" maxlength="20" />
            </el-form-item>
            <p v-if="profile.state.formError" class="error-row" role="alert">
              {{ profile.state.formError }}
            </p>
            <el-button type="primary" :loading="profile.state.saving" @click="save">
              {{ t('profile.save') }}
            </el-button>
          </el-form>
        </DataCard>
      </div>

      <div class="profile-col">
        <DataCard :title="t('profile.changePassword')" class="profile-card">
          <el-form label-position="top" @submit.prevent="submitPassword">
            <el-form-item :label="t('profile.oldPassword')">
              <el-input v-model="profile.state.oldPassword" type="password" show-password />
            </el-form-item>
            <el-form-item :label="t('profile.newPassword')">
              <el-input v-model="profile.state.newPassword" type="password" show-password />
            </el-form-item>
            <el-form-item :label="t('profile.confirmPassword')">
              <el-input v-model="profile.state.confirmPassword" type="password" show-password />
            </el-form-item>
            <p class="hint hint--block">{{ t('profile.changePasswordHint') }}</p>
            <p v-if="profile.state.passwordError" class="error-row" role="alert">
              {{ profile.state.passwordError }}
            </p>
            <el-button
              type="primary"
              :loading="profile.state.changingPassword"
              @click="submitPassword"
            >
              {{ t('profile.changePassword') }}
            </el-button>
          </el-form>
        </DataCard>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
defineOptions({ name: 'ProfilePage' })

import { onBeforeUnmount, onMounted } from 'vue'

import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import { translate as t } from '@/i18n'
import { createProfilePage } from '@/profile/profile-browser'

const DEFAULT_AVATAR = '/avatar.svg'

const profile = createProfilePage()

onMounted(() => {
  void profile.load()
})

onBeforeUnmount(() => {
  profile.dispose()
})

function onAvatarSelected(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  // 允许重新选择同一个文件：清空后 change 才会再次触发。
  input.value = ''
  if (file) void profile.uploadAvatar(file)
}

function save(): void {
  void profile.save()
}

function submitPassword(): void {
  void profile.changePassword()
}
</script>

<style lang="scss" scoped>
.profile-layout {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  align-items: start;
}

.profile-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.avatar-row {
  display: flex;
  align-items: center;
  gap: 20px;
}

.avatar-preview {
  width: 88px;
  height: 88px;
  border-radius: 9999px;
  object-fit: cover;
  border: 2px solid var(--ls-border);
  background: var(--ls-surface-subtle);
  flex-shrink: 0;
}

.avatar-actions {
  flex: 1;
  min-width: 0;
}

.avatar-upload {
  position: relative;
  display: inline-flex;
  align-items: center;
  padding: 7px 14px;
  border: 1px solid var(--ls-primary-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.avatar-upload:hover,
.avatar-upload:focus-within {
  border-color: var(--ls-primary);
}

.avatar-upload.disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.avatar-upload input {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}

.hint {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.hint--block {
  margin: 0 0 12px;
}

.error-row {
  margin: 8px 0 12px;
  font-size: 13px;
  color: var(--ls-danger);
}

@media (max-width: 780px) {
  .profile-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
