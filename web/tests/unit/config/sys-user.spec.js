import { describe, expect, it } from 'vitest'
import { emptyMessageOf } from '../support/form-rules'
import {
  deptTreeRequest,
  emptyForm,
  emptyResetPasswordForm,
  formRules,
  getRequest,
  listRequest,
  PASSWORD_LENGTH_MESSAGE,
  PASSWORD_MAX_LENGTH,
  PASSWORD_MIN_LENGTH,
  postOptionsRequest,
  presentDeptFilterTree,
  presentDeptFormTree,
  presentForm,
  presentListPage,
  presentPostOptions,
  removeRequest,
  resetPasswordRequest,
  resetPasswordRules,
  SYS_USER_PERMISSIONS,
  updateStatusRequest,
  writeRequest,
} from '@/config/sys-user'

function messageOf(rule, value) {
  let error
  rule.validator({}, value, (result) => {
    error = result
  })
  return error && error.message
}

describe('config/sys-user', () => {
  describe('presentListPage', () => {
    it('presents a paginated 用户 list with username, name, phone, and status', () => {
      const page = presentListPage({
        records: [
          {
            id: 2,
            username: 'zhangsan',
            name: '张三',
            phone: '13800001111',
            status: 1,
            createTime: '2026-08-01 10:00:00',
          },
        ],
        total: 1,
        pages: 1,
      })

      expect(page).toEqual({
        records: [
          {
            id: 2,
            username: 'zhangsan',
            name: '张三',
            phone: '13800001111',
            status: 1,
            statusEnabled: true,
            createTime: '2026-08-01 10:00:00',
          },
        ],
        total: 1,
        pages: 1,
      })
    })

    it('treats a missing payload as an empty page', () => {
      expect(presentListPage()).toEqual({
        records: [],
        total: 0,
        pages: 0,
      })
    })
  })

  describe('用户 API', () => {
    it('pages 用户 with GET /admin/system/sysUser/{page}/{limit}', () => {
      expect(listRequest(1, 10, { keyword: '张三' })).toEqual({
        method: 'get',
        url: '/admin/system/sysUser/1/10',
        params: { keyword: '张三' },
      })
    })

    it('loads one 用户 with GET /admin/system/sysUser/get/{id}', () => {
      expect(getRequest(2)).toEqual({
        method: 'get',
        url: '/admin/system/sysUser/get/2',
      })
    })

    it('creates a 用户 with POST /admin/system/sysUser/save', () => {
      expect(
        writeRequest({
          username: 'lisi',
          password: '123456',
          name: '李四',
          phone: '13900002222',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/system/sysUser/save',
        data: {
          username: 'lisi',
          password: '123456',
          name: '李四',
          phone: '13900002222',
          status: 1,
          postIds: [],
        },
      })
    })

    it('trims user text fields in write payloads but leaves passwords untouched', () => {
      const create = writeRequest({
        username: '  lisi  ',
        password: ' 123456 ',
        name: ' 李四 ',
        phone: ' 13900002222 ',
      })
      expect(create.data).toMatchObject({
        username: 'lisi',
        password: ' 123456 ',
        name: '李四',
        phone: '13900002222',
      })

      const update = writeRequest({
        id: 2,
        username: ' zhangsan ',
        name: ' 张三 ',
        phone: ' 13800001111 ',
        status: 1,
      })
      expect(update.data).toMatchObject({
        username: 'zhangsan',
        name: '张三',
        phone: '13800001111',
      })
    })

    it('sends the chosen department and posts on create', () => {
      expect(
        writeRequest({
          username: 'lisi',
          password: '123456',
          name: '李四',
          phone: '',
          status: 1,
          deptId: 11,
          postIds: [301, 302],
        }),
      ).toMatchObject({
        method: 'post',
        url: '/admin/system/sysUser/save',
        data: { deptId: 11, postIds: [301, 302] },
      })
    })

    it('updates a 用户 with PUT /admin/system/sysUser/update and omits password', () => {
      expect(
        writeRequest({
          id: 2,
          username: 'zhangsan',
          password: 'should-not-send',
          name: '张三',
          phone: '13800001111',
          status: 1,
        }),
      ).toEqual({
        method: 'put',
        url: '/admin/system/sysUser/update',
        data: {
          id: 2,
          username: 'zhangsan',
          name: '张三',
          phone: '13800001111',
          status: 1,
          postIds: [],
        },
      })
    })

    it('omits an empty department so update keeps the current one', () => {
      expect(
        writeRequest({
          id: 2,
          username: 'zhangsan',
          name: '张三',
          phone: '',
          status: 1,
          deptId: '',
          postIds: [301],
        }),
      ).toMatchObject({
        method: 'put',
        url: '/admin/system/sysUser/update',
        data: { postIds: [301] },
      })
      expect(
        writeRequest({
          id: 2,
          username: 'zhangsan',
          name: '张三',
          phone: '',
          status: 1,
          deptId: '',
          postIds: [301],
        }).data,
      ).not.toHaveProperty('deptId')
    })

    it('omits unchanged dept and posts on update so disabled orgs do not block profile edits (#514)', () => {
      const original = {
        id: 2,
        username: 'zhangsan',
        name: '张三',
        phone: '13800001111',
        status: 1,
        deptId: 11,
        postIds: [301],
      }
      const request = writeRequest({ ...original, name: '张三丰' }, { original })

      expect(request).toMatchObject({
        method: 'put',
        url: '/admin/system/sysUser/update',
        data: { id: 2, name: '张三丰' },
      })
      expect(request.data).not.toHaveProperty('deptId')
      expect(request.data).not.toHaveProperty('postIds')
    })

    it('sends only the changed organization field on update', () => {
      const original = {
        id: 2,
        username: 'zhangsan',
        name: '张三',
        phone: '',
        status: 1,
        deptId: 11,
        postIds: [301, 302],
      }

      const deptChanged = writeRequest({ ...original, deptId: 12 }, { original })
      expect(deptChanged.data).toMatchObject({ deptId: 12 })
      expect(deptChanged.data).not.toHaveProperty('postIds')

      const postsChanged = writeRequest({ ...original, postIds: [301] }, { original })
      expect(postsChanged.data).toMatchObject({ postIds: [301] })
      expect(postsChanged.data).not.toHaveProperty('deptId')

      const postsCleared = writeRequest({ ...original, postIds: [] }, { original })
      expect(postsCleared.data).toMatchObject({ postIds: [] })
      expect(postsCleared.data).not.toHaveProperty('deptId')

      const reordered = writeRequest({ ...original, postIds: [302, 301] }, { original })
      expect(reordered.data).not.toHaveProperty('postIds')
      expect(reordered.data).not.toHaveProperty('deptId')
    })

    it('keeps the chosen organization on create even when a baseline is supplied', () => {
      const original = {
        id: '',
        username: 'zhangsan',
        name: '张三',
        phone: '',
        status: 1,
        deptId: 11,
        postIds: [301],
      }
      expect(writeRequest(original, { original }).data).toMatchObject({
        deptId: 11,
        postIds: [301],
      })
    })

    it('deletes a 用户 with DELETE /admin/system/sysUser/remove/{id}', () => {
      expect(removeRequest(2)).toEqual({
        method: 'delete',
        url: '/admin/system/sysUser/remove/2',
      })
    })

    it('enables or disables a 用户 with PUT /admin/system/sysUser/updateStatus/{id}/{status}', () => {
      expect(updateStatusRequest(2, 0)).toEqual({
        method: 'put',
        url: '/admin/system/sysUser/updateStatus/2/0',
      })
    })

    it('resets a 用户 password with POST /admin/system/sysUser/{id}/resetPassword', () => {
      expect(resetPasswordRequest(2, '654321')).toEqual({
        method: 'post',
        url: '/admin/system/sysUser/2/resetPassword',
        data: { newPassword: '654321' },
      })
    })

    it('encodes 用户 path params', () => {
      expect(getRequest('u/2').url).toBe('/admin/system/sysUser/get/u%2F2')
      expect(removeRequest('u 2').url).toBe('/admin/system/sysUser/remove/u%202')
      expect(updateStatusRequest('u/2', 1).url).toBe('/admin/system/sysUser/updateStatus/u%2F2/1')
      expect(resetPasswordRequest('u?2', '654321').url).toBe(
        '/admin/system/sysUser/u%3F2/resetPassword',
      )
    })

    it('skips both organization keys when the account has an employee archive (#377)', () => {
      const request = writeRequest(
        {
          id: 2,
          username: 'zhangsan',
          name: '张三',
          phone: '13800001111',
          status: 1,
          deptId: 11,
          postIds: [301],
        },
        { orgReadOnly: true },
      )
      expect(request).toEqual({
        method: 'put',
        url: '/admin/system/sysUser/update',
        data: { id: 2, username: 'zhangsan', name: '张三', phone: '13800001111', status: 1 },
      })
      expect(request.data).not.toHaveProperty('deptId')
      expect(request.data).not.toHaveProperty('postIds')
    })
  })

  describe('重置密码', () => {
    it('names the standalone button point and starts from an empty form', () => {
      expect(SYS_USER_PERMISSIONS.resetPassword).toBe('system:user:resetPwd')
      expect(emptyResetPasswordForm()).toEqual({ newPassword: '', confirmPassword: '' })
    })

    it('mirrors the server min 6 / max 100 password policy', () => {
      const form = emptyResetPasswordForm()
      const rules = resetPasswordRules(() => form)

      expect(messageOf(rules.newPassword[0], '')).toBe('密码不能为空')
      expect(messageOf(rules.newPassword[1], '12345')).toBe('密码长度必须在 6 到 100 位之间')
      expect(messageOf(rules.newPassword[1], '1'.repeat(101))).toBe(
        '密码长度必须在 6 到 100 位之间',
      )
      expect(messageOf(rules.newPassword[1], '123456')).toBeUndefined()
    })

    it('requires the confirmation to match the new password', () => {
      const form = emptyResetPasswordForm()
      const rules = resetPasswordRules(() => form)

      expect(messageOf(rules.confirmPassword[0], '')).toBe('确认密码不能为空')

      form.newPassword = '123456'
      expect(messageOf(rules.confirmPassword[1], '123456')).toBeUndefined()
      expect(messageOf(rules.confirmPassword[1], '654321')).toBe('两次输入的密码不一致')
      expect(messageOf(rules.confirmPassword[1], '123456')).toBeUndefined()
    })
  })

  describe('presentForm', () => {
    it('starts 新建 with an empty form', () => {
      expect(emptyForm()).toEqual({
        id: '',
        username: '',
        password: '',
        name: '',
        phone: '',
        status: 1,
        deptId: '',
        postIds: [],
      })
    })

    it('loads an existing 用户 without echoing the password', () => {
      expect(
        presentForm({
          id: 2,
          username: 'zhangsan',
          password: 'hashed',
          name: '张三',
          phone: '13800001111',
          status: 1,
          deptId: 11,
          postIds: [301],
        }),
      ).toEqual({
        id: 2,
        username: 'zhangsan',
        password: '',
        name: '张三',
        phone: '13800001111',
        status: 1,
        deptId: 11,
        postIds: [301],
      })
    })

    it('falls back to no department and no posts for older payloads', () => {
      expect(presentForm({ id: 2, username: 'zhangsan' })).toMatchObject({
        deptId: '',
        postIds: [],
      })
    })
  })

  describe('部门树与岗位选项', () => {
    const deptTree = [
      {
        id: 10,
        parentId: 0,
        name: '研发部',
        status: 1,
        children: [{ id: 11, parentId: 10, name: '前端组', status: 0, children: [] }],
      },
      { id: 20, parentId: 0, name: '市场部', status: 1, children: [] },
    ]

    it('reads the read-only dept tree and post options under the user page gate', () => {
      expect(deptTreeRequest()).toEqual({
        method: 'get',
        url: '/admin/system/sysUser/depts',
      })
      expect(postOptionsRequest()).toEqual({
        method: 'get',
        url: '/admin/system/sysUser/posts',
      })
    })

    it('prepends an 全部 node and keeps the dept hierarchy for the left filter', () => {
      const tree = presentDeptFilterTree(deptTree)

      expect(tree).toHaveLength(1)
      expect(tree[0]).toMatchObject({ id: 0, name: '全部' })
      expect(tree[0].children.map((node) => node.name)).toEqual(['研发部', '市场部'])
      expect(tree[0].children[0].children[0]).toMatchObject({ id: 11, name: '前端组' })
    })

    it('marks disabled departments as unselectable in the form tree', () => {
      const tree = presentDeptFormTree(deptTree)

      expect(tree).toHaveLength(2)
      expect(tree[0]).toMatchObject({ id: 10, disabled: false })
      expect(tree[0].children[0]).toMatchObject({ id: 11, disabled: true })
    })

    it('maps post options to id and name', () => {
      expect(
        presentPostOptions([
          { id: 301, name: '经理' },
          { id: 302, name: '专员' },
        ]),
      ).toEqual([
        { id: 301, name: '经理' },
        { id: 302, name: '专员' },
      ])
      expect(presentPostOptions()).toEqual([])
    })
  })

  describe('formRules', () => {
    it('mirrors the server 必填, length and password messages and leaves phone optional', () => {
      expect(PASSWORD_MIN_LENGTH).toBe(6)
      expect(PASSWORD_MAX_LENGTH).toBe(100)
      expect(PASSWORD_LENGTH_MESSAGE).toBe('密码长度必须在 6 到 100 位之间')
      const rules = formRules()
      expect(Object.keys(rules).sort()).toEqual(['name', 'password', 'phone', 'username'])
      expect(emptyMessageOf(rules.username[0])).toBe('用户名不能为空')
      expect(messageOf(rules.username[1], 'x'.repeat(21))).toBe('用户名过长')
      expect(messageOf(rules.username[1], 'x'.repeat(20))).toBeUndefined()
      expect(emptyMessageOf(rules.password[0])).toBe('密码不能为空')
      expect(messageOf(rules.password[1], '12345')).toBe('密码长度必须在 6 到 100 位之间')
      expect(messageOf(rules.password[1], 'a'.repeat(101))).toBe('密码长度必须在 6 到 100 位之间')
      expect(messageOf(rules.password[1], '123456')).toBeUndefined()
      expect(emptyMessageOf(rules.name[0])).toBe('姓名不能为空')
      expect(messageOf(rules.name[1], 'x'.repeat(21))).toBe('姓名过长')
      expect(messageOf(rules.name[1], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.phone[0], 'x'.repeat(21))).toBe('手机号过长')
      expect(messageOf(rules.phone[0], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.phone[0], '')).toBeUndefined()
    })
  })
})
