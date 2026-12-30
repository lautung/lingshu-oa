# 审批拒绝终结参数化到结束节点且不改共享 BpmnModel，缺失终点显式失败

#465（来源：全仓审查 2026-12-19 #460 高危 3）。`ProcessEngineApproval.rejectToEnd` 为了把当前无法走正常出边的任务直接拒绝到终态，曾直接改写
`repositoryService.getBpmnModel(...)` 返回的当前节点 `outgoingFlows`：清空原出边、塞入一条合成
`rejectToEnd` 序列流指向结束节点，`taskService.complete` 后再在 `finally` 里恢复。Flowable 的
`RepositoryService.getBpmnModel` 返回进程定义缓存里的**共享** `BpmnModel` 实例，同一流程定义的所有
并发审批都指向同一份模型对象；两个拒绝并发时，一侧会捕获另一侧已改写的出边，导致任务被错误带向
结束或节点出边被永久替换成合成流，后续正常审批（通过）也会跳过剩余节点。另一个缺口是找不到
`EndEvent` 时方法直接 `return`：引擎任务留在活动态，而 `ApprovalWriter` 继续写拒绝账本、把审批状态
置为 −1 并回调业务终态，账本与引擎状态分裂且不可恢复。

决定：

- **不修改共享 `BpmnModel`**：拒绝终结改为参数化路径——只读读取流程定义里的首个 `EndEvent`，再用
  `RuntimeService.createChangeActivityStateBuilder().processInstanceId(...).moveExecutionToActivityId(task.executionId, endEventId).changeState()`
  把任务所在执行迁移到结束节点。Flowable 按目标活动 id 走正常的结束节点行为并结束运行时实例
  （历史记录结束时间、待处理任务消失），不再生成合成序列流、不再对共享缓存做任何写操作，并发审批
  互不污染，进程定义缓存保持原样。`ProcessEngineApproval.rejectToEnd` 因此增加 `RuntimeService`
  参数（内部 helper，经 `ApprovalEngine`/`FlowableApprovalEngine` 端口对外形状不变）。
- **拒绝是终结而非正常通过**：动态迁移直接删除当前执行及其任务（任务历史按引擎删除语义收尾），
  不触发 `TASK_COMPLETED` 任务监听器/事件。审批域不依赖任务完成监听器承载拒绝语义（拒绝账本与
  状态档由 `ApprovalWriter` 单独写入，抄送/审批人解析监听挂在 `TASK_CREATED`，ADR 0001/0069），
  故这一语义差异可接受且正是「终止」应有的含义。
- **缺少结束节点显式失败**：`ProcessEngineApproval.rejectToEnd` 找不到 `EndEvent`（或任务缺少执行
  信息）时抛出 `ProcessEngineApproval.MissingEndEventException`（`FlowableException` 子类），
  消息命名流程定义与任务 id，不再静默返回。`ApprovalWriter` 的两条拒绝终结路径（引擎任务拒绝、
  加签任务拒绝）都把该异常翻译成稳定业务失败 `BusinessException(201, "流程缺少结束节点，无法拒绝审批")`。
  两条路径的**事务内写入位置不同**：引擎任务路径在调用 `rejectToEnd` 之前没有任何账本写入，异常
  直接冒泡；加签任务路径先做加签任务状态条件更新（`transitionPendingStatus`）与拒绝账本 `record`，
  再调用 `rejectToEnd`，异常发生时这两笔写入已在同一个 `@Transactional` 事务内落库，但随异常抛出
  整体回滚。因此两条路径的**最终可观察状态一致**：审批保持审批中、加签任务仍 `PENDING`、账本不写
  拒绝记录、引擎任务原样活动。两条路径都有合同测试钉住回滚后的状态（引擎任务路径
  `missingEndEventReject...`，加签路径 `signTaskRejectOnMissingEnd...`）。
- **撤回路径不受影响且一并核验**：撤回走 `ApprovalEngine.cancel` → `RuntimeService.deleteProcessInstance`
  （ADR 0068：历史落 `cancelled`），从不读写共享模型，也不要求存在结束节点；无结束节点的流程仍可
  撤回，账本落 −2 且引擎实例结束。两条终结路径（拒绝/撤回）都有真引擎合同测试覆盖。
- **测试先红后绿**：域单测 `ProcessEngineApprovalTest` 在真 Flowable 引擎上用
  `ACTIVITY_STARTED` 事件监听 + `CountDownLatch` 屏障（不使用 sleep）在第一个拒绝到达结束节点时
  暂停执行，断言共享 `BpmnModel` 原出边未被改写且并发另一审批的正常通过仍进入第二节点；缺失
  终点的流程断言显式异常且任务/实例保持活动。装配模块合同测试 `ApprovalContractTest` 通过 HTTP
  信封断言缺失终点时 `code=201/message` 且账本与引擎任务一致，并并行拒绝/通过两个审批断言互不
  污染，撤回同一无终点流程成功。

考虑过的替代方案：

- **复制 `BpmnModel` 后替换 Flowable 进程定义缓存条目再完成**（否决）：`taskService.complete`
  在命令内部按 `task.processDefinitionId` 从引擎全局 `ProcessDefinitionCache` 取模型，临时替换
  共享缓存条目同样会被并发命令看到，除非额外串行化整个流程定义；且自定义命令与缓存生命周期
  无公开稳定 API，异常路径仍可能留下被污染的缓存。
- **每次拒绝部署一份改写后的流程定义副本**（否决）：会产生新定义版本/部署记录、污染发布证据与
  模板绑定，且运行中实例仍绑定原定义版本，无法直接复用。
- **继续改写共享模型但在 JVM 内对同一流程定义加锁**（否决）：仍把全局可变状态留在进程定义缓存里，
  锁粒度粗、跨实例与异常/崩溃路径无法保证恢复，且只能掩盖而非消除共享写。
- **找不到 `EndEvent` 时保持静默返回**（否决）：会继续产生「账本已拒绝、引擎任务仍活动」的分裂
  状态；显式 201 让失败确定且未提交。
- **拒绝改用 `deleteProcessInstance` 取消实例**（否决）：拒绝的业务语义是走到结束节点完成流程
  （历史落完成而非 `cancelled`，删除原因不同），取消语义只适用于撤回（ADR 0068）。
- **撤回改用 `changeState` 跳到结束节点**（否决，沿用 ADR 0068）：撤回需要 `cancelled` 删除原因
  与整实例取消语义，`deleteProcessInstance` 才正确。

后果：

- 并发拒绝/通过与正常审批共享同一流程定义缓存不再互相污染；`ProcessEngineApproval.rejectToEnd`
  读模型只读、执行迁移仅作用于目标任务所在执行。
- 缺失结束节点的发布模板拒绝操作返回稳定业务失败 201 文案「流程缺少结束节点，无法拒绝审批」，
  账本状态/流转记录与引擎任务保持一致；撤回仍可用。
- 拒绝路径在引擎历史里不再出现合成的 `rejectToEnd` 序列流与 `TASK_COMPLETED` 监听事件，任务
  历史通过动态迁移删除收尾；审批域内没有依赖该合成流或任务完成监听器的业务行为。
- 新增真引擎并发合同测试（事件监听 + `CountDownLatch` 屏障）与缺失终点 HTTP/账本一致性合同
  测试（引擎任务路径、加签任务路径各一条），先红后绿；`./scripts/verify.sh` 全绿。本改动不涉及
  DB 行锁/事务隔离级别，并发缺陷位于 Flowable 内存共享模型，真引擎合同测试直接覆盖该共享缓存，
  不需要额外的 MySQL 隔离级别探针。

**2026-12-31 修订（#598）**：拒绝收尾从单任务扩展到整实例：`ProcessEngineApproval.rejectToEnd`
在参数化迁移拒绝任务到结束节点的同时，取消其他并行路径的活动执行（含等待汇合的执行），
并在引擎历史记录删除原因「审批被拒绝」；拒绝任务仍以结束节点完成（历史落 `completed`），
不改成撤回的 `cancelled` 语义。`ApprovalWriter` 的普通拒绝与加签拒绝都销毁该审批全部未决加签
任务并写入 `cancel_reason`（拒绝「审批被拒绝」/撤回「申请人撤回」），保留先前决定、不把取消
计为其他人的拒绝；缺失结束节点仍显式失败并整体回滚。

Related: #465、#461、#460（高危 3）、ADR 0001（抄送监听挂 TASK_CREATED）、ADR 0012（审批写入与
引擎端口）、ADR 0019（Flowable 读证据收进端口）、ADR 0068（撤回取消语义与动作层）、
`ProcessEngineApproval`、`ApprovalWriter`、`FlowableApprovalEngine`。
