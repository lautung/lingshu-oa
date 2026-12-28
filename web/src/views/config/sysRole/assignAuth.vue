<template>
  <div class="ls-page ls-page--narrow">
    <PageHeader
      title="菜单授权"
      subtitle="勾选该角色可访问的目录、菜单与按钮权限节点"
      show-back
      @back="$router.push(sysRolePath())"
    >
      <template #badge>
        <el-tag v-if="roleName" type="primary" effect="plain" class="role-name"
          >角色：{{ roleName }}</el-tag
        >
        <span v-else class="role-name">角色：{{ roleName }}</span>
      </template>
      <template #actions>
        <div class="actions">
          <el-button
            v-hasPermi="permissions.assignAuth"
            type="primary"
            :loading="saving"
            :disabled="!canSave"
            @click="save"
          >
            保存
          </el-button>
        </div>
      </template>
    </PageHeader>

    <el-alert
      v-if="treeStatus === 'error'"
      class="tree-status-alert"
      type="error"
      :closable="false"
      :title="treeError || '授权树加载失败'"
    >
      <el-button link @click="fetchTree">重试</el-button>
    </el-alert>
    <el-alert
      v-else-if="treeStatus === 'ready' && menuTree.length === 0"
      class="tree-status-alert"
      type="warning"
      :closable="false"
      title="暂无可授权的菜单节点，无法保存"
    />

    <DataCard title="权限节点树">
      <p v-if="treeStatus === 'loading'" role="status" class="tree-status">正在加载授权树…</p>
      <el-tree
        ref="tree"
        v-loading="treeStatus === 'loading'"
        :data="menuTree"
        node-key="id"
        show-checkbox
        check-strictly
        default-expand-all
        :props="treeProps"
      />
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'

import { doAssign, getByIdForAssign } from '@/api/sysMenu'
import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  assignMenuLabel,
  canSaveAssignAuth,
  collectCheckedIds,
  mergeAssignMenuIds,
  presentAssignableConfigMenus,
  type AssignAuthTreeStatus,
} from '@/config/sys-menu'
import { SYS_ROLE_PERMISSIONS } from '@/config/sys-role'
import { sysRolePath } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import type { EntityId, MenuNode } from '@/types/domain'

interface MenuTreeInstance {
  setCheckedKeys(keys: EntityId[]): void
  getCheckedNodes(leafOnly?: boolean, includeHalfChecked?: boolean): MenuNode[]
}

function queryValue(value: string | null | Array<string | null> | undefined): string {
  return Array.isArray(value) ? value[0] || '' : value || ''
}

export default defineComponent({
  name: 'AssignAuth',
  components: { DataCard, PageHeader },
  data() {
    return {
      saving: false,
      treeStatus: 'idle' as AssignAuthTreeStatus,
      treeError: '',
      treeLoadNumber: 0,
      permissions: SYS_ROLE_PERMISSIONS,
      fullTree: [] as MenuNode[],
      menuTree: [] as MenuNode[],
      treeProps: {
        children: 'children',
        label: (node: MenuNode) => assignMenuLabel(node),
      },
    }
  },
  computed: {
    roleId(): string {
      return queryValue(this.$route.query.id)
    },
    roleName() {
      return queryValue(this.$route.query.roleName)
    },
    canSave(): boolean {
      return canSaveAssignAuth({
        roleId: this.roleId,
        treeStatus: this.treeStatus,
        menuCount: this.menuTree.length,
        saving: this.saving,
      })
    },
  },
  created() {
    this.fetchTree()
  },
  methods: {
    sysRolePath,
    fetchTree() {
      const roleId = this.roleId
      const number = ++this.treeLoadNumber
      this.treeError = ''
      this.fullTree = []
      this.menuTree = []
      if (!roleId) {
        this.treeStatus = 'idle'
        return
      }
      this.treeStatus = 'loading'
      getByIdForAssign(roleId)
        .then((response) => {
          if (number !== this.treeLoadNumber) return
          this.fullTree = response.data || []
          this.menuTree = presentAssignableConfigMenus(this.fullTree)
          this.treeStatus = 'ready'
          this.$nextTick(() => {
            if (number !== this.treeLoadNumber) return
            const tree = this.$refs.tree as unknown as MenuTreeInstance | undefined
            tree?.setCheckedKeys(collectCheckedIds(this.menuTree))
          })
        })
        .catch((error: unknown) => {
          if (number !== this.treeLoadNumber) return
          this.treeStatus = 'error'
          this.treeError = error instanceof Error ? error.message : '授权树加载失败'
        })
    },
    save() {
      if (!this.canSave) return
      const roleId = this.roleId
      const tree = this.$refs.tree as unknown as MenuTreeInstance | undefined
      if (!roleId || !tree) return
      const checkedNodes = tree.getCheckedNodes(false, true)
      const checkedIds = checkedNodes.flatMap((node) => (node.id == null ? [] : [node.id]))
      const menuIdList = mergeAssignMenuIds(checkedIds)
      this.saving = true
      doAssign(roleId, menuIdList)
        .then((response) => {
          this.$message.success(response.message || '保存成功')
          return useUserStore().recognition?.resume(sysRolePath())
        })
        .catch(() => {})
        .finally(() => {
          this.saving = false
        })
    },
  },
})
</script>

<style lang="scss" scoped>
.role-name {
  font-size: 13px;
}

.actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tree-status-alert {
  margin-bottom: 12px;
  border-radius: var(--ls-radius-md);
}

.tree-status {
  margin: 0 0 8px;
  color: var(--ls-text-muted);
  font-size: 13px;
}
</style>
