import { describe, expect, it } from 'vitest'
import {
  EXCEPTION_PHASE_LABELS,
  EXCEPTION_TYPE_LABELS,
  PROCESS_EXCEPTION_PERMISSIONS,
  REASSIGN_REASON_MAX_LENGTH,
  formRules,
  listRequest,
  presentExceptionRecord,
  presentReassignRecord,
  REASSIGN_TARGET_SEARCH_DEBOUNCE_MS,
  reassignConfirmMessage,
  reassignRequest,
  reassignmentsRequest,
  targetsRequest,
} from '@/config/process-exception'
import { PATHS, returnPathOfRoute } from '@/router/paths'

describe('审批异常清单', () => {
  it('declares the independent 异常改派 button point and page path', () => {
    expect(PROCESS_EXCEPTION_PERMISSIONS).toEqual({ reassign: 'process:exception:reassign' })
    expect(PATHS.PROCESS_MGR_EXCEPTION).toBe('/system/processMgr/exception')
    expect(returnPathOfRoute('/system/processMgr/exception')).toBe('/system/processMgr/exception')
  })

  it('presents disabled handler rows for reassign without exposing body or attachments', () => {
    const row = presentExceptionRecord({
      processId: 12,
      processCode: 'PC-12',
      title: '请假申请',
      applicantName: '小艾',
      processTemplateName: '请假模板',
      exceptionType: 'HANDLER_DISABLED',
      phase: 'TASK',
      taskId: 'task-1',
      taskKind: 'ENGINE',
      handlerName: '张三',
      reason: '处理人账号已停用',
      reassignable: true,
      occurredAt: '2026-12-31 10:00:00',
    })

    expect(row.exceptionTypeLabel).toBe(EXCEPTION_TYPE_LABELS.HANDLER_DISABLED)
    expect(row.phaseLabel).toBe(EXCEPTION_PHASE_LABELS.TASK)
    expect(row.taskSummary).toBe('引擎任务 task-1')
    expect(row.handlerLabel).toBe('张三')
    expect(row.processLabel).toBe('PC-12')
    expect(row.reassignable).toBe(true)
    expect(row.rowKey).toBe(':12:task-1')
    expect(row.formValues).toBeUndefined()
    expect(row.attachments).toBeUndefined()
  })

  it('presents blocked nodes without process and missing handler rows as non-null labels', () => {
    const blocked = presentExceptionRecord({
      exceptionType: 'NO_APPROVER_BLOCKED',
      phase: 'START',
      nodeName: '财务审批',
      reason: '第 1 步审批人无法解析（备用审批人：指定人员）：指定人员不存在或已停用',
      reassignable: false,
    })
    expect(blocked.processLabel).toBe('发起阻断（未生成审批）')
    expect(blocked.exceptionTypeLabel).toBe('无人可审阻断')
    expect(blocked.phaseLabel).toBe('发起阻断')
    expect(blocked.taskSummary).toBe('—')
    expect(blocked.reassignable).toBe(false)

    const missing = presentExceptionRecord({
      processId: 13,
      exceptionType: 'HANDLER_MISSING',
      phase: 'TASK',
      taskId: '5',
      taskKind: 'ADD_SIGN',
      handlerUsername: 'zhangsan',
      reassignable: true,
    })
    expect(missing.handlerLabel).toBe('zhangsan')
    expect(missing.taskSummary).toBe('加签任务 5')
  })

  it('builds list, trail, targets and reassign requests', () => {
    expect(listRequest(2, 20)).toEqual({ method: 'get', url: '/admin/process/exception/2/20' })
    expect(reassignmentsRequest(1, 10)).toEqual({
      method: 'get',
      url: '/admin/process/exception/reassignments/1/10',
    })
    expect(targetsRequest(9)).toEqual({ method: 'get', url: '/admin/process/exception/targets/9' })
    expect(targetsRequest(9, ' 小 ')).toEqual({
      method: 'get',
      url: '/admin/process/exception/targets/9',
      params: { keyword: '小' },
    })
    expect(targetsRequest(9, '   ')).toEqual({
      method: 'get',
      url: '/admin/process/exception/targets/9',
    })
    expect(REASSIGN_TARGET_SEARCH_DEBOUNCE_MS).toBeGreaterThan(0)
    expect(
      reassignRequest({
        processId: 9,
        taskId: 'task-1',
        targetUserId: 4,
        reason: '  账号停用  ',
      }),
    ).toEqual({
      method: 'post',
      url: '/admin/process/exception/reassign',
      data: { processId: 9, taskId: 'task-1', targetUserId: 4, reason: '账号停用' },
    })
  })

  it('requires target and reason and confirms trail-preserving copy', () => {
    const rules = formRules()
    expect(REASSIGN_REASON_MAX_LENGTH).toBe(200)
    expect(errorOf(rules.reason[0], '   ')).toBe('改派原因不能为空')
    expect(errorOf(rules.reason[0], '账号停用')).toBeUndefined()
    expect(errorOf(rules.targetUserId[0], '')).toBe('改派目标不能为空')

    const message = reassignConfirmMessage(
      presentExceptionRecord({
        title: '请假申请',
        processCode: 'PC-12',
        handlerName: '张三',
        reassignable: true,
      }),
      '李四',
    )
    expect(message).toContain('张三')
    expect(message).toContain('李四')
    expect(message).toContain('已完成决定不会重置')
  })

  it('presents reassign trail rows with old/new handlers, operator and time', () => {
    const row = presentReassignRecord({
      id: 1,
      processId: 12,
      processCode: 'PC-12',
      title: '请假申请',
      applicantName: '小艾',
      previousUserName: '张三',
      targetUserName: '李四',
      operateUser: '管理员',
      reason: '账号停用',
      createTime: '2026-12-31 10:05:00',
    })
    expect(row.previousUserLabel).toBe('张三')
    expect(row.targetUserLabel).toBe('李四')
    expect(row.operateUser).toBe('管理员')
    expect(row.createTimeText).toBe('2026-12-31 10:05:00')
  })
})

function errorOf(rule, value) {
  let message
  rule.validator({}, value, (error) => {
    message = error && error.message
  })
  return message
}
