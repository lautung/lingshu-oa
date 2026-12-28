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
  employeeContractsRequest,
  employeeDeptsRequest,
  birthdayRule,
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
  employeeStatusTagType,
  addDaysText,
  contractEndDateRule,
  contractFormRules,
  contractGetRequest,
  contractDeptsRequest,
  contractListRequest,
  contractQueryOf,
  contractRemainingDays,
  contractRemainingText,
  contractTagType,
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
  presentEmployeeStatsTiles,
  presentLeaderOptions,
  presentRehireForm,
  rehireFormRules,
  todayText,
  CHANGE_API,
  RESIGN_API,
  TRANSFER_API,
  APPLY_STATUS_OPTIONS,
  CHANGE_TYPE_OPTIONS,
  applyStatusLabel,
  applyStatusTagType,
  applyDeletable,
  applyEditable,
  changeTypeLabel,
  changeTypeTagType,
  transferGetRequest,
  transferByEmployeeRequest,
  transferSaveRequest,
  transferUpdateRequest,
  transferRemoveRequest,
  transferSubmitRequest,
  presentTransferRecord,
  presentTransferList,
  emptyTransferForm,
  presentTransferForm,
  transferFormRules,
  resignSaveRequest,
  resignUpdateRequest,
  resignSubmitRequest,
  presentResignRecord,
  emptyResignForm,
  presentResignForm,
  resignFormRules,
  changeDeptsRequest,
  changeListRequest,
  changeQueryOf,
  presentChangeRecord,
  presentChangeListPage,
  newIdempotencyKey,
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

    it('formats today on the business day, not the browser time zone', () => {
      // 2026-12-09T16:24Z = Asia/Shanghai 2026-12-10 00:24：UTC 的 12-09 与业务日 12-10 分叉。
      expect(todayText(new Date('2026-12-09T16:24:00Z'))).toBe('2026-12-10')
      expect(todayText(new Date('2026-12-10T15:59:00Z'))).toBe('2026-12-10')
      expect(todayText(new Date('2026-01-05T00:00:00Z'))).toBe('2026-01-05')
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

    it('prefers the server-derived pendingOnboard over the local clock', () => {
      // 业务日 12-10、浏览器 UTC 仍是 12-09：hireDate=12-10 时服务端判「在职」。
      // 客户端若按本地 today 重新派生，会把这行翻成「待入职」，与统计卡数字相反。
      expect(
        employeeStatusLabel(
          { status: 1, hireDate: '2026-12-10', pendingOnboard: false },
          '2026-12-09',
        ),
      ).toBe('在职')
      expect(
        employeeStatusLabel(
          { status: 1, hireDate: '2026-12-10', pendingOnboard: true },
          '2026-12-09',
        ),
      ).toBe('待入职')
    })

    it('matches the server rule (hireDate isAfter LocalDate.now()) on a fixed instant', () => {
      // 服务端口径 = hireDate.isAfter(LocalDate.now())，其中 now 是 +08:00 的业务日。
      // 这条用例把固定瞬间喂给 todayText() 得到业务日，再与服务端规则对照：
      // 2026-12-09T16:24Z 的业务日是 12-10，所以 hireDate=12-10 不是「未来」，12-11 才是。
      const now = new Date('2026-12-09T16:24:00Z')
      const today = todayText(now)
      expect(today).toBe('2026-12-10')

      // oracle 不能复用实现里的那个表达式（`hireDate > today` 与 hr.ts:105 逐字相同，
      // 只能证明「自己等于自己」，测不出比较方向或边界的偏离）。这里给两条独立来源：
      //   1) 按服务端 `isAfter` 语义手写的期望表（业务日 12-10 的三种 hireDate）；
      //   2) 把两个日期各自解析成 UTC 零点毫秒数再比大小——与字符串字典序是两套机制，
      //      一旦实现误用 `>=` 或把方向写反，这里会分叉。
      const expectedByHireDate = {
        '2026-12-09': '在职',
        '2026-12-10': '在职', // 当天入职不是「未来」：服务端用 isAfter 而不是 !isBefore
        '2026-12-11': '待入职',
      }
      const dayMillis = (dateText) => Date.parse(`${dateText}T00:00:00Z`)

      for (const [hireDate, expectedLabel] of Object.entries(expectedByHireDate)) {
        const record = { status: 1, hireDate }
        // 两条独立路径对「未来」的判定必须先一致，再用它去断言实现。
        expect(dayMillis(hireDate) > dayMillis(today)).toBe(expectedLabel === '待入职')
        expect(isPendingOnboard(record, today)).toBe(expectedLabel === '待入职')
        expect(employeeStatusLabel(record, today)).toBe(expectedLabel)
      }
    })

    it('derives the row tag colour from pendingOnboard then status', () => {
      expect(employeeStatusTagType({ status: 1, pendingOnboard: true })).toBe('warning')
      expect(employeeStatusTagType({ status: 0 })).toBe('info')
      expect(employeeStatusTagType({ status: 1 })).toBe('success')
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

    it('sends explicit null to clear the bound account on update and keeps a chosen account', () => {
      const cleared = employeeWriteRequest({ ...emptyEmployeeForm(), id: 5, userId: '' })
      expect(cleared.method).toBe('put')
      expect(cleared.data).toHaveProperty('userId', null)
      // el-select 清空默认发出 undefined，同样必须序列化成显式 null 清空。
      const clearedUndefined = employeeWriteRequest({ ...emptyEmployeeForm(), id: 5 })
      expect(clearedUndefined.data).toHaveProperty('userId', null)
      const clearedNull = employeeWriteRequest({ ...emptyEmployeeForm(), id: 5, userId: null })
      expect(clearedNull.data).toHaveProperty('userId', null)
      expect(
        employeeWriteRequest({ ...emptyEmployeeForm(), id: 5, userId: 11 }).data,
      ).toMatchObject({ userId: 11 })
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

    it('projects the server pendingOnboard onto the row instead of recomputing it', () => {
      // issue #409 的跨口径场景：业务日 12-10，hireDate=12-10 → 服务端 pendingOnboard=false。
      // 客户端若按浏览器本地 today=12-09 重新派生，这行会被翻成「待入职」。
      const row = presentEmployeeRecord(
        { id: 5, status: 1, hireDate: '2026-12-10', pendingOnboard: false },
        '2026-12-09',
      )
      expect(row.pendingOnboard).toBe(false)
      expect(row.statusLabel).toBe('在职')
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

    it('derives tag colour and remaining text from one place for both hr pages', () => {
      // 已续签/已终止：不参与到期判定，恒 info。
      expect(contractTagType({ status: 2, expiring: true })).toBe('info')
      expect(contractTagType({ status: 3 })).toBe('info')
      expect(contractTagType({ status: 1, expired: true })).toBe('danger')
      expect(contractTagType({ status: 1, expiring: true })).toBe('warning')
      expect(contractTagType({ status: 1 })).toBe('success')

      expect(contractRemainingText({ status: 1, endDate: '2026-12-18' }, TODAY)).toBe('剩 10 天')
      expect(contractRemainingText({ status: 1, endDate: '2026-12-07' }, TODAY)).toBe('已过期 1 天')
      expect(contractRemainingText({ status: 1, endDate: null }, TODAY)).toBe('')
      expect(contractRemainingText({ status: 2, endDate: '2026-12-18' }, TODAY)).toBe('')
      // 服务端算好的 remainingDays 优先于本地重算。
      expect(contractRemainingText({ status: 1, remainingDays: 3 }, TODAY)).toBe('剩 3 天')
    })

    it('pages and reads contracts under the contract page gate', () => {
      expect(contractListRequest(2, 20, { keyword: '张' })).toEqual({
        method: 'get',
        url: '/admin/hr/contract/2/20',
        params: { keyword: '张' },
      })
      expect(contractGetRequest(7)).toEqual({ method: 'get', url: '/admin/hr/contract/get/7' })
    })

    it('keeps contract/change depts and employee contracts on their own pages', () => {
      expect(contractDeptsRequest()).toEqual({
        method: 'get',
        url: '/admin/hr/contract/depts',
      })
      expect(changeDeptsRequest()).toEqual({
        method: 'get',
        url: '/admin/hr/change/depts',
      })
      expect(employeeContractsRequest(5)).toEqual({
        method: 'get',
        url: '/admin/hr/employee/5/contracts',
      })
      expect(employeeDeptsRequest()).toEqual({ method: 'get', url: '/admin/hr/employee/depts' })
    })

    it('encodes the employee id in the employee contracts path', () => {
      expect(employeeContractsRequest('e/1').url).toBe('/admin/hr/employee/e%2F1/contracts')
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
        'remark',
        'startDate',
      ])
      expect(emptyMessageOf(rules.employeeId[0])).toBe('员工档案不能为空')
      expect(emptyMessageOf(rules.contractType[0])).toBe('合同类型不能为空')
      expect(messageOf(rules.contractType[1], 5)).toBe('合同类型不正确')
      expect(messageOf(rules.contractType[1], 2)).toBeUndefined()
      expect(emptyMessageOf(rules.startDate[0])).toBe('开始日期不能为空')
      expect(messageOf(rules.remark[0], 'x'.repeat(256))).toBe('备注过长')
      expect(messageOf(rules.remark[0], 'x'.repeat(255))).toBeUndefined()
      expect(messageOf(rules.remark[0], '')).toBeUndefined()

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
      expect(Object.keys(renewRules).sort()).toEqual([
        'contractType',
        'endDate',
        'remark',
        'startDate',
      ])
      expect(messageOf(renewRules.contractType[1], 9)).toBe('合同类型不正确')
      expect(messageOf(renewRules.endDate[0], '')).toBe('结束日期不能为空')
      expect(messageOf(renewRules.remark[0], 'x'.repeat(256))).toBe('备注过长')
      expect(messageOf(renewRules.remark[0], 'x'.repeat(255))).toBeUndefined()
    })
  })

  describe('formRules', () => {
    it('mirrors the server required messages and the exact key set', () => {
      const rules = employeeFormRules()
      expect(Object.keys(rules).sort()).toEqual([
        'birthday',
        'deptId',
        'emergencyContactName',
        'emergencyContactPhone',
        'gender',
        'hireDate',
        'idCard',
        'name',
        'phone',
        'postId',
        'remark',
      ])
      expect(emptyMessageOf(rules.name[0])).toBe('姓名不能为空')
      expect(emptyMessageOf(rules.phone[0])).toBe('手机号不能为空')
      expect(emptyMessageOf(rules.hireDate[0])).toBe('入职日期不能为空')
      expect(emptyMessageOf(rules.deptId[0])).toBe('部门不能为空')
      expect(emptyMessageOf(rules.postId[0])).toBe('主岗位不能为空')
    })

    it('mirrors the server length limits for the employee form', () => {
      const rules = employeeFormRules()
      expect(messageOf(rules.name[1], 'x'.repeat(21))).toBe('姓名过长')
      expect(messageOf(rules.name[1], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.phone[1], 'x'.repeat(21))).toBe('手机过长')
      expect(messageOf(rules.phone[1], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.emergencyContactName[1], 'x'.repeat(21))).toBe('紧急联系人姓名过长')
      expect(messageOf(rules.emergencyContactName[1], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.emergencyContactPhone[1], 'x'.repeat(21))).toBe('紧急联系人电话过长')
      expect(messageOf(rules.emergencyContactPhone[1], 'x'.repeat(20))).toBeUndefined()
      expect(messageOf(rules.remark[0], 'x'.repeat(256))).toBe('备注过长')
      expect(messageOf(rules.remark[0], 'x'.repeat(255))).toBeUndefined()
      expect(messageOf(rules.remark[0], '')).toBeUndefined()
    })

    it('allows empty name/phone only when creating with a bound account for backfill', () => {
      const backfillRules = employeeFormRules(() => ({
        id: '',
        userId: 11,
        name: '',
        phone: '',
        emergencyContactName: '',
        emergencyContactPhone: '',
      }))
      expect(backfillRules.name.some((rule) => rule.required)).toBe(false)
      expect(backfillRules.phone.some((rule) => rule.required)).toBe(false)
      expect(backfillRules.name.map((rule) => messageOf(rule, ''))).toEqual([undefined])
      expect(backfillRules.phone.map((rule) => messageOf(rule, ''))).toEqual([undefined])

      const noAccountRules = employeeFormRules(() => ({
        id: '',
        userId: '',
        name: '',
        phone: '',
        emergencyContactName: '',
        emergencyContactPhone: '',
      }))
      expect(messageOf(noAccountRules.name[0], '')).toBe('姓名不能为空')
      expect(messageOf(noAccountRules.phone[0], '')).toBe('手机号不能为空')

      const editRules = employeeFormRules(() => ({
        id: 5,
        userId: 11,
        name: '',
        phone: '',
        emergencyContactName: '',
        emergencyContactPhone: '',
      }))
      expect(messageOf(editRules.name[0], '')).toBe('姓名不能为空')
      expect(messageOf(editRules.phone[0], '')).toBe('手机号不能为空')
    })

    it('mirrors birthday, gender and id-card length rules', () => {
      const future = birthdayRule('2026-12-08')
      expect(messageOf(future, '2026-12-09')).toBe('生日不能晚于今天')
      expect(messageOf(future, '2026-12-08')).toBeUndefined()
      expect(messageOf(future, '')).toBeUndefined()
      const rules = employeeFormRules()
      expect(messageOf(rules.gender[0], 3)).toBe('性别取值不正确')
      expect(messageOf(rules.gender[0], 2)).toBeUndefined()
      expect(messageOf(rules.idCard[1], 'x'.repeat(19))).toBe('身份证号过长')
      expect(messageOf(rules.idCard[1], 'x'.repeat(18))).toBeUndefined()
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
      expect(Object.keys(rules).sort()).toEqual(['deptId', 'hireDate', 'postId', 'remark'])
      expect(emptyMessageOf(rules.hireDate[0])).toBe('入职日期不能为空')
      expect(emptyMessageOf(rules.deptId[0])).toBe('部门不能为空')
      expect(emptyMessageOf(rules.postId[0])).toBe('主岗位不能为空')
      expect(messageOf(rules.remark[0], 'x'.repeat(256))).toBe('备注过长')
      expect(messageOf(rules.remark[0], 'x'.repeat(255))).toBeUndefined()
      expect(messageOf(rules.remark[0], '')).toBeUndefined()
    })
  })

  // ---------------- 人事单据（#379，ADR 0071） ----------------

  describe('单据状态与常量', () => {
    it('pins the two document API prefixes', () => {
      expect(TRANSFER_API).toBe('/admin/hr/transfer')
      expect(RESIGN_API).toBe('/admin/hr/resign')
      expect(CHANGE_API).toBe('/admin/hr/change')
    })

    it('keeps the five lifecycle statuses from ADR 0071 in order', () => {
      expect(APPLY_STATUS_OPTIONS.map((option) => option.value)).toEqual([0, 1, 2, -1, -2])
      expect(APPLY_STATUS_OPTIONS.map((option) => option.label)).toEqual([
        '草稿',
        '审批中',
        '通过',
        '拒绝',
        '撤回',
      ])
    })

    it('keeps the four change types from ADR 0071 in order', () => {
      expect(CHANGE_TYPE_OPTIONS.map((option) => option.value)).toEqual([1, 2, 3, 9])
      expect(CHANGE_TYPE_OPTIONS.map((option) => option.label)).toEqual([
        '入职',
        '调岗',
        '离职',
        '其他',
      ])
    })

    it('derives the status label and tag from the code', () => {
      expect(applyStatusLabel(0)).toBe('草稿')
      expect(applyStatusLabel(1)).toBe('审批中')
      expect(applyStatusLabel(2)).toBe('通过')
      expect(applyStatusLabel(-1)).toBe('拒绝')
      expect(applyStatusLabel(-2)).toBe('撤回')
      expect(applyStatusLabel(9)).toBe('草稿')
      expect(applyStatusTagType(0)).toBe('info')
      expect(applyStatusTagType(1)).toBe('primary')
      expect(applyStatusTagType(2)).toBe('success')
      expect(applyStatusTagType(-1)).toBe('danger')
      expect(applyStatusTagType(-2)).toBe('warning')
    })

    it('treats draft/rejected/withdrawn as editable and only draft as deletable', () => {
      expect([0, -1, -2].every((code) => applyEditable(code))).toBe(true)
      expect([1, 2].some((code) => applyEditable(code))).toBe(false)
      expect(applyDeletable(0)).toBe(true)
      expect([-1, -2, 1, 2].some((code) => applyDeletable(code))).toBe(false)
      expect(presentTransferRecord({ status: -1 }).editable).toBe(true)
      expect(presentTransferRecord({ status: -1 }).canDelete).toBe(false)
      expect(presentResignRecord({ status: -2 }).editable).toBe(true)
      expect(presentResignRecord({ status: -2 }).canDelete).toBe(false)
      expect(employeeQueryOf({ contractFilter: 'expiring' })).toEqual({ contractExpiring: 'true' })
      expect(employeeQueryOf({ contractFilter: 'expired' })).toEqual({ contractExpired: 'true' })
      expect(
        presentEmployeeStatsTiles({
          onboard: 3,
          pendingOnboard: 1,
          contractExpiring: 2,
          contractExpired: 0,
        }),
      ).toEqual([
        { label: '在职', value: 3 },
        { label: '待入职', value: 1 },
        { label: '合同 30 天内到期', value: 2 },
        { label: '合同已到期', value: 0 },
      ])
    })

    it('labels the change types and their tag colours', () => {
      expect(changeTypeLabel(1)).toBe('入职')
      expect(changeTypeLabel(2)).toBe('调岗')
      expect(changeTypeLabel(3)).toBe('离职')
      expect(changeTypeLabel(9)).toBe('其他')
      expect(changeTypeLabel(7)).toBe('其他')
      expect(changeTypeTagType(1)).toBe('success')
      expect(changeTypeTagType(2)).toBe('primary')
      expect(changeTypeTagType(3)).toBe('warning')
      expect(changeTypeTagType(9)).toBe('info')
    })

    it('builds a non-empty idempotency key', () => {
      expect(newIdempotencyKey()).toMatch(/[0-9a-z-]{8,}/i)
      expect(newIdempotencyKey()).not.toBe(newIdempotencyKey())
    })
  })

  describe('调岗单请求', () => {
    it('reads by employee and by document id with GET', () => {
      expect(transferByEmployeeRequest(5, { status: 1 })).toEqual({
        method: 'get',
        url: '/admin/hr/transfer/by-employee/5',
        params: { status: 1 },
      })
      expect(transferByEmployeeRequest(5)).toEqual({
        method: 'get',
        url: '/admin/hr/transfer/by-employee/5',
        params: {},
      })
      expect(transferGetRequest(7)).toEqual({ method: 'get', url: '/admin/hr/transfer/get/7' })
    })

    it('creates with POST and updates with PUT (id decides)', () => {
      expect(
        transferSaveRequest({
          employeeId: 5,
          newDeptId: 10,
          newPostId: 20,
          effectiveDate: '2026-12-20',
          reason: ' 组织调整 ',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/hr/transfer/save',
        data: {
          employeeId: 5,
          newDeptId: 10,
          newPostId: 20,
          effectiveDate: '2026-12-20',
          reason: '组织调整',
        },
      })
      expect(
        transferUpdateRequest({
          id: 9,
          employeeId: 5,
          newDeptId: 10,
          newPostId: 20,
          effectiveDate: '2026-12-20',
          reason: '',
        }),
      ).toEqual({
        method: 'put',
        url: '/admin/hr/transfer/update',
        data: {
          id: 9,
          employeeId: 5,
          newDeptId: 10,
          newPostId: 20,
          effectiveDate: '2026-12-20',
          reason: '',
        },
      })
    })

    it('removes and submits with the path id', () => {
      expect(transferRemoveRequest(9)).toEqual({
        method: 'delete',
        url: '/admin/hr/transfer/remove/9',
      })
      expect(transferSubmitRequest(9, 'key-1')).toEqual({
        method: 'post',
        url: '/admin/hr/transfer/9/submit',
        data: { idempotencyKey: 'key-1' },
      })
    })

    it('projects a sparse transfer row with defaults', () => {
      expect(presentTransferRecord({})).toEqual({
        id: '',
        employeeId: '',
        employeeNo: '',
        employeeName: '',
        userId: null,
        deptId: '',
        deptName: '',
        postName: '',
        newDeptId: '',
        newDeptName: '',
        newPostId: '',
        newPostName: '',
        effectiveDate: '',
        reason: '',
        status: 0,
        statusLabel: '草稿',
        statusTagType: 'info',
        editable: true,
        submittable: true,
        canDelete: true,
        detailText: ' → ',
        approval: null,
      })
    })

    it('builds the readable from → to line and locks approved documents', () => {
      const record = presentTransferRecord({
        id: 3,
        deptName: '研发部',
        postName: '工程师',
        newDeptName: '销售部',
        newPostName: '主管',
        status: 2,
      })
      expect(record.detailText).toBe('研发部 / 工程师 → 销售部 / 主管')
      expect(record.statusLabel).toBe('通过')
      expect(record.editable).toBe(false)
      expect(record.canDelete).toBe(false)
    })

    it('treats a missing payload as an empty list', () => {
      expect(presentTransferList()).toEqual([])
    })

    it('empties and back-fills the transfer form', () => {
      expect(emptyTransferForm()).toEqual({
        employeeId: '',
        newDeptId: '',
        newPostId: '',
        effectiveDate: todayText(),
        reason: '',
      })
      expect(
        presentTransferForm({
          id: 3,
          employeeId: 5,
          newDeptId: 10,
          newPostId: 20,
          effectiveDate: '2026-12-20',
        }),
      ).toMatchObject({
        id: 3,
        employeeId: 5,
        newDeptId: 10,
        newPostId: 20,
        effectiveDate: '2026-12-20',
      })
    })

    it('mirrors the server required messages', () => {
      const rules = transferFormRules()
      expect(Object.keys(rules).sort()).toEqual([
        'effectiveDate',
        'employeeId',
        'newDeptId',
        'newPostId',
        'reason',
      ])
      expect(emptyMessageOf(rules.employeeId[0])).toBe('员工档案不能为空')
      expect(emptyMessageOf(rules.newDeptId[0])).toBe('新部门不能为空')
      expect(emptyMessageOf(rules.newPostId[0])).toBe('新岗位不能为空')
      expect(emptyMessageOf(rules.effectiveDate[0])).toBe('生效日期不能为空')
      expect(messageOf(rules.reason[0], 'x'.repeat(256))).toBe('原因过长')
      expect(messageOf(rules.reason[0], 'x'.repeat(255))).toBeUndefined()
      expect(messageOf(rules.reason[0], '')).toBeUndefined()
    })
  })

  describe('离职单请求', () => {
    it('saves, updates and submits with the right verbs', () => {
      expect(
        resignSaveRequest({
          employeeId: 5,
          leaveDate: '2027-01-10',
          reasonCode: '1',
          handoverNote: '交接',
        }),
      ).toEqual({
        method: 'post',
        url: '/admin/hr/resign/save',
        data: { employeeId: 5, leaveDate: '2027-01-10', reasonCode: '1', handoverNote: '交接' },
      })
      expect(
        resignUpdateRequest({
          id: 9,
          employeeId: 5,
          leaveDate: '2027-01-10',
          reasonCode: '2',
          handoverNote: '',
        }),
      ).toEqual({
        method: 'put',
        url: '/admin/hr/resign/update',
        data: { id: 9, employeeId: 5, leaveDate: '2027-01-10', reasonCode: '2', handoverNote: '' },
      })
      expect(resignSubmitRequest(9, 'key-1')).toEqual({
        method: 'post',
        url: '/admin/hr/resign/9/submit',
        data: { idempotencyKey: 'key-1' },
      })
    })

    it('projects a sparse resign row with the fallback reason label', () => {
      const row = presentResignRecord({})
      expect(row).toMatchObject({
        id: '',
        leaveDate: '',
        reasonCode: '',
        reasonLabel: '',
        handoverNote: '',
        statusLabel: '草稿',
        editable: true,
        canDelete: true,
        detailText: '',
      })
      expect(presentResignRecord({ reasonCode: '1', leaveDate: '2027-01-10' }).detailText).toBe(
        '1 离职，2027-01-10',
      )
      expect(
        presentResignRecord({ reasonCode: '1', reasonLabel: '个人原因', leaveDate: '2027-01-10' })
          .detailText,
      ).toBe('个人原因 离职，2027-01-10')
    })

    it('empties and back-fills the resign form', () => {
      expect(emptyResignForm()).toEqual({
        employeeId: '',
        leaveDate: todayText(),
        reasonCode: '',
        handoverNote: '',
      })
      expect(presentResignForm({ id: 4, leaveDate: '2027-02-01', reasonCode: '9' })).toEqual({
        id: 4,
        employeeId: '',
        leaveDate: '2027-02-01',
        reasonCode: '9',
        handoverNote: '',
      })
    })

    it('requires the leave date and rejects an empty reason', () => {
      const rules = resignFormRules()
      expect(Object.keys(rules).sort()).toEqual([
        'employeeId',
        'handoverNote',
        'leaveDate',
        'reasonCode',
      ])
      expect(emptyMessageOf(rules.employeeId[0])).toBe('员工档案不能为空')
      expect(emptyMessageOf(rules.leaveDate[0])).toBe('离职日期不能为空')
      expect(emptyMessageOf(rules.reasonCode[0])).toBe('离职原因不能为空')
      expect(messageOf(rules.reasonCode[1], 'x'.repeat(65))).toBe('离职原因过长')
      expect(messageOf(rules.reasonCode[1], 'x'.repeat(64))).toBeUndefined()
      expect(messageOf(rules.handoverNote[0], 'x'.repeat(501))).toBe('交接说明过长')
      expect(messageOf(rules.handoverNote[0], 'x'.repeat(500))).toBeUndefined()
      expect(messageOf(rules.handoverNote[0], '')).toBeUndefined()
    })
  })

  describe('异动台账', () => {
    it('pages with GET and omits empty filters', () => {
      expect(changeListRequest(1, 20, {})).toEqual({
        method: 'get',
        url: '/admin/hr/change/1/20',
        params: {},
      })
      expect(
        changeQueryOf({
          keyword: ' 张三 ',
          changeType: 2,
          deptId: '',
          beginDate: '2026-01-01',
          endDate: '',
        }),
      ).toEqual({ keyword: '张三', changeType: 2, beginDate: '2026-01-01' })
      expect(changeQueryOf({ changeType: 0 })).toEqual({ changeType: 0 })
    })

    it('projects a change row into from → to and source text', () => {
      const row = presentChangeRecord({
        id: 1,
        changeType: 2,
        oldDeptName: '研发部',
        oldPostName: '工程师',
        deptName: '销售部',
        postName: '主管',
        businessType: 'hr.transfer',
        businessId: 7,
      })
      expect(row.changeTypeLabel).toBe('调岗')
      expect(row.fromText).toBe('研发部 / 工程师')
      expect(row.toText).toBe('销售部 / 主管')
      expect(row.sourceText).toBe('调岗单 #7')

      expect(presentChangeRecord({ changeType: 1 }).sourceText).toBe('—')
      expect(
        presentChangeRecord({ changeType: 3, businessType: 'hr.resign', businessId: 9 }).sourceText,
      ).toBe('离职单 #9')
    })

    it('treats a missing payload as an empty page', () => {
      expect(presentChangeListPage()).toEqual({ records: [], total: 0, pages: 0 })
    })
  })
})

describe('config/hr 路径参数编码', () => {
  it('encodes 员工、合同与异动 path params', () => {
    expect(employeeGetRequest('7/1').url).toBe('/admin/hr/employee/get/7%2F1')
    expect(contractGetRequest('7 1').url).toBe('/admin/hr/contract/get/7%201')
    expect(transferGetRequest('7?1').url).toBe('/admin/hr/transfer/get/7%3F1')
  })
})
