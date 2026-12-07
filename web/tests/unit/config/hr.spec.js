import { describe, expect, it } from 'vitest'
import { emptyMessageOf } from '../support/form-rules'
import {
  CONTRACT_API,
  CONTRACT_EXPIRING_DAYS,
  CONTRACT_STATUS_OPTIONS,
  CONTRACT_TYPE_OPTIONS,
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
  addDaysText,
  contractEndDateRule,
  contractFormRules,
  contractGetRequest,
  contractListRequest,
  contractQueryOf,
  contractRemainingDays,
  contractRenewFormRules,
  contractRenewRequest,
  contractSaveRequest,
  contractStatusOf,
  contractTerminateRequest,
  contractTypeLabel,
  employeeWriteRequest,
  emptyContractForm,
  emptyEmployeeForm,
  emptyRenewForm,
  isContractExpired,
  isContractExpiring,
  presentContractEmployeeOptions,
  presentContractForm,
  presentContractListPage,
  presentContractRecord,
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
        contractExpired: 0,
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

  describe('劳动合同（#378）', () => {
    it('declares the four contract types and the five status filters in order', () => {
      expect(CONTRACT_API).toBe('/admin/hr/contract')
      expect(CONTRACT_EXPIRING_DAYS).toBe(30)
      expect(CONTRACT_TYPE_OPTIONS.map((option) => option.label)).toEqual([
        '固定期限',
        '无固定期限',
        '实习',
        '劳务',
      ])
      expect(CONTRACT_STATUS_OPTIONS.map((option) => option.value)).toEqual([1, 2, 3, 4, 5])
      expect(CONTRACT_STATUS_OPTIONS.map((option) => option.label)).toEqual([
        '生效',
        '已续签',
        '已终止',
        '已到期',
        '30 天内到期',
      ])
      expect(contractTypeLabel(3)).toBe('实习')
      expect(contractTypeLabel(null)).toBe('未知')
    })

    it('derives 已到期 and 30 天内到期 only for active contracts, with inclusive bounds', () => {
      expect([[contractStatusOf({ status: 1, endDate: '2026-12-07' }, TODAY), '已到期']]).toEqual([
        ['已到期', '已到期'],
      ])
      expect(isContractExpired({ status: 1, endDate: '2026-12-07' }, TODAY)).toBe(true)
      expect(isContractExpired({ status: 1, endDate: TODAY }, TODAY)).toBe(false)
      expect(isContractExpiring({ status: 1, endDate: TODAY }, TODAY)).toBe(true)
      expect(isContractExpiring({ status: 1, endDate: '2027-01-07' }, TODAY)).toBe(true)
      expect(isContractExpiring({ status: 1, endDate: '2027-01-08' }, TODAY)).toBe(false)
      expect(isContractExpired({ status: 2, endDate: '2000-01-01' }, TODAY)).toBe(false)
      expect(isContractExpiring({ status: 3, endDate: TODAY }, TODAY)).toBe(false)
      expect(isContractExpiring({ status: 1, endDate: null }, TODAY)).toBe(false)
      expect(contractStatusOf({ status: 2, endDate: '2000-01-01' }, TODAY)).toBe('已续签')
      expect(contractStatusOf({ status: 3, endDate: null }, TODAY)).toBe('已终止')
      expect(contractStatusOf({ status: 1, endDate: null }, TODAY)).toBe('生效')
      expect(contractStatusOf({ status: 1, endDate: '2026-12-20' }, TODAY)).toBe('30 天内到期')
      expect(contractStatusOf({}, TODAY)).toBe('生效')
    })

    it('computes remaining days and date arithmetic without drifting on month ends', () => {
      expect(contractRemainingDays({ status: 1, endDate: '2026-12-18' }, TODAY)).toBe(10)
      expect(contractRemainingDays({ status: 1, endDate: '2026-12-07' }, TODAY)).toBe(-1)
      expect(contractRemainingDays({ status: 1, endDate: null }, TODAY)).toBeNull()
      expect(contractRemainingDays({ status: 2, endDate: '2026-12-18' }, TODAY)).toBeNull()
      expect(addDaysText('2026-12-31', 1)).toBe('2027-01-01')
      expect(addDaysText('2026-02-28', 1)).toBe('2026-03-01')
    })

    it('pages and reads contracts under the contract page gate', () => {
      expect(contractListRequest(2, 20, { keyword: '张' })).toEqual({
        method: 'get',
        url: '/admin/hr/contract/2/20',
        params: { keyword: '张' },
      })
      expect(contractGetRequest(7)).toEqual({ method: 'get', url: '/admin/hr/contract/get/7' })
    })

    it('omits empty filters but keeps status 4/5 and contractType', () => {
      expect(contractQueryOf({ keyword: '', deptId: '', contractType: '', status: '' })).toEqual({})
      expect(contractQueryOf({ keyword: ' 张 ', deptId: 0, contractType: 1, status: 5 })).toEqual({
        keyword: '张',
        deptId: 0,
        contractType: 1,
        status: 5,
      })
      expect(contractQueryOf({ status: 4 })).toEqual({ status: 4 })
    })

    it('writes save with the employee and renew/terminate without touching the employee', () => {
      expect(
        contractSaveRequest({
          employeeId: 11,
          contractType: 1,
          startDate: '2026-01-01',
          endDate: '2026-12-31',
          signedDate: '2026-01-01',
          remark: ' 首签 ',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/hr/contract/save',
        data: {
          employeeId: 11,
          contractType: 1,
          startDate: '2026-01-01',
          endDate: '2026-12-31',
          signedDate: '2026-01-01',
          remark: '首签',
        },
      })
      // 无固定期限：即使表单里留了结束日期，载荷也置 null（服务端同口径）。
      expect(
        contractSaveRequest({
          employeeId: 11,
          contractType: 2,
          startDate: '2026-01-01',
          endDate: '2026-12-31',
          signedDate: '',
          remark: '',
        }).data,
      ).toMatchObject({ endDate: null, signedDate: null })
      expect(
        contractRenewRequest(7, {
          contractType: 1,
          startDate: '2027-01-01',
          endDate: '2028-01-01',
          signedDate: '',
          remark: '',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/hr/contract/7/renew',
        data: {
          contractType: 1,
          startDate: '2027-01-01',
          endDate: '2028-01-01',
          signedDate: null,
          remark: '',
        },
      })
      expect(contractTerminateRequest(7)).toEqual({
        method: 'post',
        url: '/admin/hr/contract/7/terminate',
      })
    })

    it('fills defaults and derives labels, expiring flags and remaining days', () => {
      expect(presentContractRecord({}, TODAY)).toEqual({
        id: '',
        employeeId: '',
        employeeNo: '',
        employeeName: '',
        userId: null,
        deptId: '',
        deptName: '',
        contractType: 1,
        startDate: '',
        endDate: '',
        signedDate: '',
        status: 1,
        remark: '',
        contractTypeLabel: '固定期限',
        statusLabel: '生效',
        expiring: false,
        expired: false,
        remainingDays: null,
      })
      expect(presentContractListPage()).toEqual({ records: [], total: 0, pages: 0 })
      const row = presentContractRecord(
        { id: 3, contractType: 3, status: 1, endDate: '2026-12-20' },
        TODAY,
      )
      expect(row).toMatchObject({
        contractTypeLabel: '实习',
        statusLabel: '30 天内到期',
        expiring: true,
        expired: false,
        remainingDays: 12,
      })
      expect(
        presentContractRecord({ id: 4, status: 1, endDate: '2026-12-01' }, TODAY),
      ).toMatchObject({ statusLabel: '已到期', expiring: false, expired: true, remainingDays: -7 })
    })

    it('round-trips the create and renew forms', () => {
      expect(emptyContractForm()).toEqual({
        employeeId: '',
        contractType: 1,
        startDate: todayText(),
        endDate: '',
        signedDate: todayText(),
        remark: '',
      })
      expect(
        presentContractForm({ employeeId: 5, contractType: 2, startDate: '2026-01-01' }),
      ).toEqual({
        employeeId: 5,
        contractType: 2,
        startDate: '2026-01-01',
        endDate: '',
        signedDate: '',
        remark: '',
      })
      expect(emptyRenewForm({ contractType: 3, endDate: '2026-12-31' })).toMatchObject({
        contractType: 3,
        startDate: '2027-01-01',
        endDate: '',
      })
      expect(emptyRenewForm().startDate).toBe(todayText())
    })

    it('projects contract employee options with a display label', () => {
      expect(
        presentContractEmployeeOptions([
          { id: 1, employeeNo: 'EMP0001', name: '张三' },
          { id: 2, employeeNo: '', name: '李四' },
          { name: '无 id' },
        ]),
      ).toEqual([
        { id: 1, employeeNo: 'EMP0001', name: '张三', label: '张三（EMP0001）' },
        { id: 2, employeeNo: '', name: '李四', label: '李四' },
      ])
    })

    it('mirrors the server contract validation messages', () => {
      const rules = contractFormRules()
      expect(Object.keys(rules).sort()).toEqual([
        'contractType',
        'employeeId',
        'endDate',
        'startDate',
      ])
      expect(emptyMessageOf(rules.employeeId[0])).toBe('员工档案不能为空')
      expect(emptyMessageOf(rules.contractType[0])).toBe('合同类型不能为空')
      expect(emptyMessageOf(rules.startDate[0])).toBe('开始日期不能为空')

      const openEnded = contractEndDateRule(() => ({
        contractType: 2,
        startDate: '2026-01-01',
        endDate: '',
      }))
      expect(messageOf(openEnded, '')).toBeUndefined()

      const fixed = contractEndDateRule(() => ({
        contractType: 1,
        startDate: '2026-01-01',
        endDate: '',
      }))
      expect(messageOf(fixed, '')).toBe('结束日期不能为空')
      expect(messageOf(fixed, '2025-12-31')).toBe('结束日期不能早于开始日期')
      expect(messageOf(fixed, '2026-01-01')).toBeUndefined()

      const renewRules = contractRenewFormRules(() => ({
        contractType: 1,
        startDate: '2026-01-01',
        endDate: '',
        signedDate: '',
        remark: '',
      }))
      expect(Object.keys(renewRules).sort()).toEqual(['contractType', 'endDate', 'startDate'])
      expect(messageOf(renewRules.endDate[0], '')).toBe('结束日期不能为空')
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
