import type { ApiRequestConfig, EntityId, MenuForm, MenuNode } from '@/types/domain'
import { lengthRule, requiredRule, type LengthRule, type RequiredRule } from './form-rules'

const SYS_MENU_API = '/admin/system/sysMenu'

/** 菜单管理页的按钮点（ADR 0052/0056，V110 种子）。 */
export const SYS_MENU_PERMISSIONS = {
  add: 'system:menu:add',
  edit: 'system:menu:edit',
  remove: 'system:menu:remove',
} as const

function presentMenuNode(menu: MenuNode = {}): MenuNode {
  return {
    id: menu.id,
    parentId: menu.parentId,
    name: menu.name,
    type: menu.type,
    path: menu.path,
    component: menu.component,
    perms: menu.perms || '',
    icon: menu.icon || '',
    sortValue: menu.sortValue,
    status: menu.status,
    select: !!(menu.select || menu.isSelect),
    children: [],
  }
}

function presentMenuTree(nodes: MenuNode[]): MenuNode[] {
  return nodes.map((node) => {
    const presented = presentMenuNode(node)
    presented.children = presentMenuTree(node.children || [])
    return presented
  })
}

/** 服务端只发配置类菜单；客户端只做展示字段映射。 */
export function presentConfigMenuTree(nodes: MenuNode[] = []): MenuNode[] {
  return presentMenuTree(nodes)
}

/** 服务端只发可授予的配置类菜单（目录/页面/按钮）；客户端只做展示字段映射。 */
export function presentAssignableConfigMenus(nodes: MenuNode[] = []): MenuNode[] {
  return presentMenuTree(nodes)
}

/** 授权树节点文案：按钮点带出权限标识，与页面同名时也能区分（#225）。 */
export function assignMenuLabel(node: MenuNode = {}): string {
  const name = node.name || ''
  if (node.type === 2) {
    return node.perms ? `${name}（${node.perms}）` : name
  }
  return name
}

/**
 * 授权树初始勾选：授给这个角色的页面与按钮逐项还原（目录不单独构成权限，不还原）。
 * 树用 check-strictly（父子不级联），所以页面与按钮各自独立勾选。
 */
export function collectCheckedIds(nodes: MenuNode[] = []): EntityId[] {
  return nodes.reduce<EntityId[]>((ids, node) => {
    if (node.select && node.id != null && node.type !== 0) {
      ids.push(node.id)
    }
    return ids.concat(collectCheckedIds(node.children || []))
  }, [])
}

export function mergeAssignMenuIds(checkedConfigIds: EntityId[] = []): EntityId[] {
  return Array.from(new Set(checkedConfigIds))
}

export type AssignAuthTreeStatus = 'idle' | 'loading' | 'ready' | 'error'

export interface AssignAuthSaveState {
  roleId: string
  treeStatus: AssignAuthTreeStatus
  menuCount: number
  saving: boolean
}

/**
 * 菜单授权页保存门槛（#513）：只有授权树已成功加载且非空时才允许提交。
 * 未加载、加载中、加载失败与空树一律拒绝保存，避免 doAssign(roleId, []) 清空角色全部菜单。
 */
export function canSaveAssignAuth({
  roleId,
  treeStatus,
  menuCount,
  saving,
}: AssignAuthSaveState): boolean {
  return !!roleId && treeStatus === 'ready' && menuCount > 0 && !saving
}

export function findNodesRequest(): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_MENU_API}/findNodes`,
  }
}

export function toAssignRequest(roleId: EntityId): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_MENU_API}/toAssign/${encodeURIComponent(String(roleId))}`,
  }
}

export function doAssignRequest(roleId: EntityId, menuIdList: EntityId[]): ApiRequestConfig {
  return {
    method: 'post',
    url: `${SYS_MENU_API}/doAssign`,
    data: { roleId, menuIdList },
  }
}

export function removeRequest(id: EntityId): ApiRequestConfig {
  return {
    method: 'delete',
    url: `${SYS_MENU_API}/remove/${encodeURIComponent(String(id))}`,
  }
}

function trimmedText(value?: string): string | undefined {
  return typeof value === 'string' ? value.trim() : value
}

function menuPayload(form: MenuForm): Record<string, unknown> {
  const prepared = applyDirectoryComponent(form)
  const isButton = prepared.type === 2
  const data: Record<string, unknown> = {
    parentId: prepared.parentId,
    name: trimmedText(prepared.name),
    type: prepared.type,
    path: isButton ? '' : trimmedText(prepared.path),
    component: isButton ? '' : trimmedText(prepared.component),
    perms: (prepared.perms || '').trim(),
    icon: (prepared.icon || '').trim(),
    sortValue: prepared.sortValue,
    status: prepared.status,
  }

  if (prepared.id) {
    data.id = prepared.id
  }

  return data
}

export function applyDirectoryComponent(form: MenuForm): MenuForm {
  if (form.type !== 0) {
    return form
  }
  if (form.parentId !== 0) {
    return { ...form, component: 'ParentView' }
  }
  return { ...form, component: form.component || 'Layout' }
}

/**
 * 切换菜单类型：按钮（type=2）不展示路由地址与组件路径，切过去时清空两个
 * 隐藏字段，避免残留值命中 #524 的按钮空值规则且用户看不到可改的输入框。
 */
export function applyMenuType(form: MenuForm, type: number): MenuForm {
  if (type !== 2) {
    return { ...form, type }
  }
  return { ...form, type, path: '', component: '' }
}

export function writeRequest(form: MenuForm): ApiRequestConfig {
  if (form.id) {
    return {
      method: 'put',
      url: `${SYS_MENU_API}/update`,
      data: menuPayload(form),
    }
  }

  return {
    method: 'post',
    url: `${SYS_MENU_API}/save`,
    data: menuPayload(form),
  }
}

export function emptyForm(): MenuForm {
  return {
    id: '',
    parentId: 0,
    parentName: '',
    name: '',
    type: 0,
    path: '',
    component: 'Layout',
    perms: '',
    icon: '',
    sortValue: 1,
    status: 1,
  }
}

export function presentForm(record: MenuNode = {}): MenuForm {
  return {
    id: record.id || '',
    parentId: record.parentId == null ? 0 : record.parentId,
    parentName: record.parentName || '',
    name: record.name || '',
    type: record.type == null ? 0 : record.type,
    path: record.path || '',
    component: record.component || '',
    perms: record.perms || '',
    icon: record.icon || '',
    sortValue: record.sortValue == null ? 1 : record.sortValue,
    status: record.status == null ? 1 : record.status,
  }
}

export interface MenuFormRuleOptions {
  /** 当前父节点类型：`null` 表示顶级（无父级），缺省表示未知、不做父级挂载判定。 */
  parentType?: number | null
}

export interface MenuFormRule {
  validator(rule: unknown, value: unknown, callback: (error?: Error) => void): void
}

export type MenuFormRules = Record<
  'name' | 'path' | 'component' | 'perms' | 'icon' | 'status' | 'type' | 'parentId',
  (RequiredRule | LengthRule | MenuFormRule)[]
>

function hasText(value: unknown): boolean {
  return typeof value === 'string'
    ? value.trim() !== ''
    : value != null && String(value).trim() !== ''
}

function emptyValueRule(message: string): MenuFormRule {
  return {
    validator(_rule, value, callback) {
      if (hasText(value)) {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

function enumRule(values: readonly number[], message: string): MenuFormRule {
  return {
    validator(_rule, value, callback) {
      if (value === null || value === undefined || value === '') {
        callback()
        return
      }
      if (!values.includes(Number(value)) || typeof value !== 'number') {
        callback(new Error(message))
        return
      }
      callback()
    },
  }
}

function buttonParentRule(form: MenuForm, options: MenuFormRuleOptions): MenuFormRule {
  return {
    validator(_rule, _value, callback) {
      if (options.parentType === undefined) {
        callback()
        return
      }
      if (form.type === 2 && options.parentType !== 1) {
        callback(new Error('按钮必须挂在页面下'))
        return
      }
      callback()
    },
  }
}

/** 按钮父级挂载：从菜单树找当前 parentId 对应节点的类型（顶级/找不到返回 null）。 */
export function parentMenuTypeOf(
  nodes: MenuNode[] = [],
  parentId: EntityId | null | undefined,
): number | null {
  if (parentId == null || parentId === '' || String(parentId) === '0') return null
  for (const node of nodes) {
    if (node.id != null && String(node.id) === String(parentId)) {
      return node.type == null ? null : node.type
    }
    const nested = parentMenuTypeOf(node.children || [], parentId)
    if (nested !== null) return nested
  }
  return null
}

/**
 * 菜单表单规则（镜像服务端 SysMenuSaveRequest / UpdateRequest 与 service 的按钮挂载判定）：
 * 非按钮必填路由地址、菜单必填组件路径、按钮必填权限标识且 path/component 为空并挂在页面下；
 * 文案逐字对齐服务端 201。
 */
export function formRules(form: MenuForm, options: MenuFormRuleOptions = {}): MenuFormRules {
  const isButton = form.type === 2
  const typeRules: (RequiredRule | LengthRule | MenuFormRule)[] = [
    requiredRule('菜单类型不能为空'),
    enumRule([0, 1, 2], '菜单类型只能为 0、1 或 2'),
  ]
  return {
    name: [requiredRule('菜单名称不能为空'), lengthRule(1, 50, '菜单名称过长')],
    type: typeRules,
    parentId: [requiredRule('上级菜单不能为空'), buttonParentRule(form, options)],
    path: [
      lengthRule(1, 200, '路由地址过长'),
      isButton ? emptyValueRule('按钮的路由地址必须为空') : requiredRule('路由地址不能为空'),
    ],
    component: [
      lengthRule(1, 200, '组件路径过长'),
      ...(isButton
        ? [emptyValueRule('按钮的组件路径必须为空')]
        : form.type === 1
          ? [requiredRule('类型为菜单时组件路径不能为空')]
          : []),
    ],
    perms: [
      lengthRule(1, 100, '权限标识过长'),
      ...(isButton ? [requiredRule('按钮权限标识不能为空')] : []),
    ],
    icon: [lengthRule(1, 100, '图标过长')],
    status: [enumRule([0, 1], '状态只能为 0 或 1')],
  }
}

export function formForCreate(parent?: MenuNode): MenuForm {
  const form = emptyForm()
  if (!parent) {
    return form
  }

  form.parentId = parent.id ?? 0
  form.parentName = parent.name || ''
  form.component = ''
  // 页面下挂按钮点（ADR 0056）；目录下仍是页面。
  form.type = parent.type === 1 ? 2 : 1

  return form
}
