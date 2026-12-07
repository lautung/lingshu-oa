import { describe, expect, it } from 'vitest'
import { emptyMessageOf } from '../support/form-rules'
import {
  EMPLOYEE_API,
  EMPLOYEE_STATUS_OPTIONS,
  GENDER_OPTIONS,
  HR_PERMISSIONS,
  employeeAccountsRequest,
  employeeDeptsRequest,
  employeeFormRules,
  employeeGetRequest,
  employeeLeadersRequest,
  employeeListRequest,
  employeePostsRequest,
  employeeQueryOf,
  employeeRehireRequest,
  employeeRemoveRequest,
  employeeStatsRequest,
  employeeStatusLabel,
  employeeWriteRequest,
  emptyEmployeeForm,
  emptyRehireForm,
  genderLabel,
  isPendingOnboard,
  presentAccountOptions,
  presentEmployeeForm,
  presentEmployeeListPage,
  presentEmployeeRecord,
  presentEmployeeStats,
  presentLeaderOptions,
  presentRehireForm,
  rehireFormRules,
  todayText,
} from '@/config/hr'

const TODAY = '2026-12-08'

function messageOf(rule, value) {
  let error
  rule.validator({}, value, (result) => {
    error = result
  })
  return error && error.message
}

describe('config/hr', () => {
  describe('权限与常量', () => {
    it('declares exactly the nine button points from ADR 0071', () => {
      expect(HR_PERMISSIONS).toEqual({
        add: 'hr:employee:add',
        edit: 'hr:employee:edit',
        remove: 'hr:employee:remove',
        transfer: 'hr:employee:transfer',
        resign: 'hr:employee:resign',
        rehire: 'hr:employee:rehire',
        contractAdd: 'hr:contract:add',
        contractRenew: 'hr:contract:renew',
        contractTerminate: 'hr:contract:terminate',
      })
      expect(EMPLOYEE_API).toBe('/admin/hr/employee')
    })

    it('keeps the three status labels and three genders in the fixed order', () => {
      expect(EMPLOYEE_STATUS_OPTIONS.map((option) => option.label)).toEqual([
        '在职',
        '离职',
        '待入职',
      ])
      expect(GENDER_OPTIONS.map((option) => option.label)).toEqual(['未知', '男', '女'])
      expect(genderLabel(2)).toBe('女')
      expect(genderLabel(null)).toBe('未知')
    })

    it('formats today as local yyyy-MM-dd', () => {
      expect(todayText(new Date(2026, 0, 5))).toBe('2026-01-05')
    })
  })

  describe('派生状态', () => {
    it('derives 待入职 only from an active archive with a future hire date', () => {
      expect(isPendingOnboard({ status: 1, hireDate: '2026-12-09' }, TODAY)).toBe(true)
      expect(isPendingOnboard({ status: 1, hireDate: TODAY }, TODAY)).toBe(false)
      expect(isPendingOnboard({ status: 1, hireDate: '2026-12-01' }, TODAY)).toBe(false)
      expect(isPendingOnboard({ status: 0, hireDate: '2999-01-01' }, TODAY)).toBe(false)
      expect(isPendingOnboard({ status: 1, hireDate: null }, TODAY)).toBe(false)
      expect(isPendingOnboard(undefined, TODAY)).toBe(false)
    })

    it('labels 待入职 before 离职/在职', () => {
      expect(employeeStatusLabel({ status: 1, hireDate: '2999-01-01' }, TODAY)).toBe('待入职')
      expect(employeeStatusLabel({ status: 0, hireDate: '2000-01-01' }, TODAY)).toBe('离职')
      expect(employeeStatusLabel({ status: 1, hireDate: '2000-01-01' }, TODAY)).toBe('在职')
      expect(employeeStatusLabel({}, TODAY)).toBe('在职')
    })
  })

  describe('请求', () => {
    it('pages employees with GET /admin/hr/employee/{page}/{limit}', () => {
      expect(employeeListRequest(2, 20, { keyword: '张' })).toEqual({
        method: 'get',
        url: '/admin/hr/employee/2/20',
        params: { keyword: '张' },
      })
    })

    it('reads detail, stats and the four read-only option endpoints', () => {
      expect(employeeGetRequest(7)).toEqual({ method: 'get', url: '/admin/hr/employee/get/7' })
      expect(employeeStatsRequest()).toEqual({ method: 'get', url: '/admin/hr/employee/stats' })
      expect(employeeDeptsRequest()).toEqual({ method: 'get', url: '/admin/hr/employee/depts' })
      expect(employeePostsRequest()).toEqual({ method: 'get', url: '/admin/hr/employee/posts' })
      expect(employeeAccountsRequest()).toEqual({
        method: 'get',
        url: '/admin/hr/employee/accounts',
        params: {},
      })
      expect(employeeAccountsRequest(3)).toEqual({
        method: 'get',
        url: '/admin/hr/employee/accounts',
        params: { employeeId: '3' },
      })
      expect(employeeLeadersRequest()).toEqual({
        method: 'get',
        url: '/admin/hr/employee/leaders',
        params: {},
      })
      expect(employeeLeadersRequest(9)).toEqual({
        method: 'get',
        url: '/admin/hr/employee/leaders',
        params: { excludeId: '9' },
      })
    })

    it('creates with POST and updates with PUT (id decides) without employeeNo', () => {
      expect(employeeWriteRequest({ ...emptyEmployeeForm(), name: ' 甲 ' })).toMatchObject({
        method: 'post',
        url: '/admin/hr/employee/save',
        data: { name: '甲' },
      })
      expect(employeeWriteRequest({ ...emptyEmployeeForm(), id: 3 })).toEqual({
        method: 'put',
        url: '/admin/hr/employee/update',
        data: expect.objectContaining({ id: 3 }),
      })
      expect(employeeWriteRequest({ ...emptyEmployeeForm(), id: 3 }).data).not.toHaveProperty(
        'employeeNo',
      )
    })

    it('normalises blank optional fields to null and empty selections to null', () => {
      const request = employeeWriteRequest({
        ...emptyEmployeeForm(),
        name: '甲',
        phone: '138',
        idCard: ' ',
        emergencyContactName: '',
        leaderId: '',
        userId: '',
        birthday: '',
      })
      expect(request.data).toMatchObject({
        idCard: null,
        emergencyContactName: null,
        leaderId: null,
        userId: null,
        birthday: null,
      })
    })

    it('omits empty filters but keeps status 0', () => {
      expect(employeeQueryOf({ keyword: '', deptId: '', status: '' })).toEqual({})
      expect(employeeQueryOf({ keyword: ' 张 ', deptId: 0, status: 1 })).toEqual({
        keyword: '张',
        deptId: 0,
        status: 1,
      })
      expect(employeeQueryOf({ status: 0 })).toEqual({ status: 0 })
      expect(employeeQueryOf({ contractExpiring: true })).toEqual({ contractExpiring: 'true' })
    })

    it('deletes via DELETE .../remove/{id} and rehires via POST .../{id}/rehire', () => {
      expect(employeeRemoveRequest(7)).toEqual({
        method: 'delete',
        url: '/admin/hr/employee/remove/7',
      })
      expect(
        employeeRehireRequest(7, {
          hireDate: '2026-12-08',
          deptId: 3,
          postId: 4,
          leaderId: '',
          remark: ' 再入职 ',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/hr/employee/7/rehire',
        data: {
          hireDate: '2026-12-08',
          deptId: 3,
          postId: 4,
          leaderId: null,
          remark: '再入职',
        },
      })
    })
  })

  describe('投影', () => {
    it('fills defaults for a sparse record', () => {
      expect(presentEmployeeRecord({}, TODAY)).toEqual({
        id: '',
        employeeNo: '',
        userId: null,
        username: '',
        name: '',
        phone: '',
        gender: 0,
        birthday: '',
        idCard: '',
        emergencyContactName: '',
        emergencyContactPhone: '',
        deptId: '',
        deptName: '',
        postId: '',
        postName: '',
        leaderId: null,
        leaderName: '',
        hireDate: '',
        leaveDate: '',
        status: 1,
        remark: '',
        statusLabel: '在职',
        pendingOnboard: false,
        accountBound: false,
        contractExpiring: false,
      })
    })

    it('derives 待入职, accountBound and the status label from one record', () => {
      const row = presentEmployeeRecord(
        { id: 5, status: 1, hireDate: '2999-01-01', userId: 11 },
        TODAY,
      )
      expect(row.statusLabel).toBe('待入职')
      expect(row.pendingOnboard).toBe(true)
      expect(row.accountBound).toBe(true)
      expect(row.contractExpiring).toBe(false)
      expect(presentEmployeeRecord({ status: 0, hireDate: '2000-01-01' }, TODAY).statusLabel).toBe(
        '离职',
      )
    })

    it('treats a missing payload as an empty page', () => {
      expect(presentEmployeeListPage()).toEqual({ records: [], total: 0, pages: 0 })
      expect(presentEmployeeStats()).toEqual({
        onboard: 0,
        pendingOnboard: 0,
        contractExpiring: 0,
      })
    })

    it('presents the employee page with projection per row', () => {
      const page = presentEmployeeListPage(
        {
          records: [{ id: 1, name: '甲', status: 1, hireDate: '2999-01-01' }],
          total: 1,
          pages: 1,
        },
        TODAY,
      )
      expect(page.total).toBe(1)
      expect(page.records[0]).toMatchObject({ name: '甲', statusLabel: '待入职' })
    })

    it('round-trips the form and clears the write-only fields', () => {
      expect(emptyEmployeeForm()).toEqual({
        id: '',
        userId: '',
        name: '',
        phone: '',
        gender: 0,
        birthday: '',
        idCard: '',
        emergencyContactName: '',
        emergencyContactPhone: '',
        deptId: '',
        postId: '',
        leaderId: '',
        hireDate: '',
        remark: '',
      })
      expect(
        presentEmployeeForm({
          id: 2,
          userId: 4,
          name: '甲',
          deptId: 11,
          postId: 301,
          leaderId: 9,
          hireDate: '2026-01-01',
        }),
      ).toMatchObject({
        id: 2,
        userId: 4,
        deptId: 11,
        postId: 301,
        leaderId: 9,
        hireDate: '2026-01-01',
      })
    })

    it('presents rehire form from the record but defaults hire date to today', () => {
      expect(emptyRehireForm()).toEqual({
        hireDate: todayText(),
        deptId: '',
        postId: '',
        leaderId: '',
        remark: '',
      })
      expect(presentRehireForm({ deptId: 11, postId: 301, leaderId: 9 })).toMatchObject({
        hireDate: todayText(),
        deptId: 11,
        postId: 301,
        leaderId: 9,
      })
    })

    it('projects account and leader options with display labels', () => {
      expect(
        presentAccountOptions([
          { id: 1, username: 'zhang', name: '张三', label: '' },
          { id: 2, username: 'li', name: '', label: '' },
        ]),
      ).toEqual([
        { id: 1, username: 'zhang', name: '张三', label: '张三（zhang）' },
        { id: 2, username: 'li', name: '', label: 'li' },
      ])
      expect(presentLeaderOptions([{ id: 7, employeeNo: 'EMP0001', name: '甲' }])).toEqual([
        { id: 7, username: 'EMP0001', name: '甲', label: '甲（EMP0001）' },
      ])
    })
  })

  describe('formRules', () => {
    it('mirrors the server required messages and the exact key set', () => {
      const rules = employeeFormRules()
      expect(Object.keys(rules).sort()).toEqual([
        'deptId',
        'emergencyContactName',
        'emergencyContactPhone',
        'hireDate',
        'idCard',
        'name',
        'phone',
        'postId',
      ])
      expect(emptyMessageOf(rules.name[0])).toBe('姓名不能为空')
      expect(emptyMessageOf(rules.phone[0])).toBe('手机号不能为空')
      expect(emptyMessageOf(rules.hireDate[0])).toBe('入职日期不能为空')
      expect(emptyMessageOf(rules.deptId[0])).toBe('部门不能为空')
      expect(emptyMessageOf(rules.postId[0])).toBe('主岗位不能为空')
    })

    it('validates the 18-digit id card only when filled', () => {
      const rule = employeeFormRules().idCard[0]
      expect(messageOf(rule, '')).toBeUndefined()
      expect(messageOf(rule, '123')).toBe('身份证号格式不正确')
      expect(messageOf(rule, '11010119900307123X')).toBeUndefined()
      expect(messageOf(rule, '110101199003071234')).toBeUndefined()
    })

    it('requires the emergency contact name and phone as a pair', () => {
      const withName = employeeFormRules(() => ({
        emergencyContactName: '甲',
        emergencyContactPhone: '',
      })).emergencyContactName[0]
      expect(messageOf(withName, '甲')).toBe('紧急联系人姓名与电话必须同时填写')

      const withPhone = employeeFormRules(() => ({
        emergencyContactName: '',
        emergencyContactPhone: '138',
      })).emergencyContactPhone[0]
      expect(messageOf(withPhone, '138')).toBe('紧急联系人姓名与电话必须同时填写')

      const paired = employeeFormRules(() => ({
        emergencyContactName: '甲',
        emergencyContactPhone: '138',
      })).emergencyContactPhone[0]
      expect(messageOf(paired, '138')).toBeUndefined()

      const empty = employeeFormRules(() => ({
        emergencyContactName: '',
        emergencyContactPhone: '',
      })).emergencyContactName[0]
      expect(messageOf(empty, '')).toBeUndefined()
    })

    it('requires hire date, dept and post on the rehire form', () => {
      const rules = rehireFormRules()
      expect(Object.keys(rules).sort()).toEqual(['deptId', 'hireDate', 'postId'])
      expect(emptyMessageOf(rules.hireDate[0])).toBe('入职日期不能为空')
      expect(emptyMessageOf(rules.deptId[0])).toBe('部门不能为空')
      expect(emptyMessageOf(rules.postId[0])).toBe('主岗位不能为空')
    })
  })
})
