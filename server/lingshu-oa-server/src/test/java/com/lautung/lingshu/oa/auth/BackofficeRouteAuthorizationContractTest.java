package com.lautung.lingshu.oa.auth;

import com.lautung.lingshu.oa.attendance.controller.AttendanceGroupController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceHolidayController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceLeaveTypeController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceLedgerController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceMyApplicationController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceMyController;
import com.lautung.lingshu.oa.attendance.controller.AttendancePunchController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceRepairController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceShiftController;
import com.lautung.lingshu.oa.attendance.controller.AttendanceStatController;
import com.lautung.lingshu.oa.hr.controller.HrChangeController;
import com.lautung.lingshu.oa.expense.controller.ExpenseLedgerController;
import com.lautung.lingshu.oa.expense.controller.ExpenseMyClaimController;
import com.lautung.lingshu.oa.expense.controller.ExpenseStatController;
import com.lautung.lingshu.oa.hr.controller.HrContractController;
import com.lautung.lingshu.oa.hr.controller.HrEmployeeController;
import com.lautung.lingshu.oa.hr.controller.HrResignController;
import com.lautung.lingshu.oa.hr.controller.HrTransferController;
import com.lautung.lingshu.oa.kb.controller.KbImageController;
import com.lautung.lingshu.oa.kb.controller.KbSpaceController;
import com.lautung.lingshu.oa.kb.controller.KbWorkController;
import com.lautung.lingshu.oa.schedule.controller.MeetingBookingLedgerController;
import com.lautung.lingshu.oa.schedule.controller.MeetingMyBookingController;
import com.lautung.lingshu.oa.schedule.controller.MeetingRoomController;
import com.lautung.lingshu.oa.schedule.controller.ScheduleMyEventController;
import com.lautung.lingshu.oa.audit.controller.SysLoginLogController;
import com.lautung.lingshu.oa.audit.controller.SysOperLogController;
import com.lautung.lingshu.oa.auth.controller.IndexController;
import com.lautung.lingshu.oa.auth.controller.SysDeptController;
import com.lautung.lingshu.oa.auth.controller.SysMenuController;
import com.lautung.lingshu.oa.auth.controller.ProfileController;
import com.lautung.lingshu.oa.auth.controller.SysPostController;
import com.lautung.lingshu.oa.auth.controller.SysRoleController;
import com.lautung.lingshu.oa.auth.controller.SysUserController;
import com.lautung.lingshu.oa.config.controller.SysConfigController;
import com.lautung.lingshu.oa.dict.controller.DictLabelController;
import com.lautung.lingshu.oa.dict.controller.SysDictController;
import com.lautung.lingshu.oa.monitor.controller.CacheMonitorController;
import com.lautung.lingshu.oa.monitor.controller.DataMonitorController;
import com.lautung.lingshu.oa.monitor.controller.MonitorJobController;
import com.lautung.lingshu.oa.monitor.controller.OnlineSessionController;
import com.lautung.lingshu.oa.monitor.controller.ServerMonitorController;
import com.lautung.lingshu.oa.notice.controller.NoticeAdminController;
import com.lautung.lingshu.oa.notice.controller.NoticeReadController;
import com.lautung.lingshu.oa.process.attachment.AttachmentController;
import com.lautung.lingshu.oa.process.controller.OaProcessController;
import com.lautung.lingshu.oa.process.controller.OaProcessExceptionController;
import com.lautung.lingshu.oa.process.controller.OaProcessFragmentController;
import com.lautung.lingshu.oa.process.controller.OaProcessTemplateController;
import com.lautung.lingshu.oa.process.controller.OaProcessTypeController;
import com.lautung.lingshu.oa.process.controller.api.ProcessController;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.util.StringUtils;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_backoffice_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class BackofficeRouteAuthorizationContractTest {

    private static final Map<String, Gate> EXPECTED_GATES = new LinkedHashMap<>();
    /**
     * 只读但会一次带走大量行的数据动作：仍是 GET、仍不写服务端状态，但额外要求按钮点。
     * 普通 GET 仍只判页面（ADR 0052/0056），这里每加一个都必须有票面理由。
     */
    private static final Set<String> GET_DATA_ACTION_BUTTONS = Set.of(
            "SysUserController#export",
            // 模拟申请人选项（#581）：虽为只读 GET，但只允许持有模拟权限的人读取数据范围内的申请人，
            // 不能凭模板页面读权限拿全体用户名单。
            "OaProcessTemplateController#simulateApplicants",
            // 改派目标候选（#602）：只读 GET，但只允许持有异常改派按钮点的人读取候选用户。
            "OaProcessExceptionController#targets",
            // 模拟场景列表（#605）：只读 GET，但沿用模拟权限与数据范围，不凭模板页读权限读取场景。
            "OaProcessTemplateController#listSimulationScenarios");

    /**
     * 非后台 controller 的精确豁免（按类，不按包名/类名前缀）：这些端点登录即有、匿名公开或属于
     * 办事/审批/附件工作台，不挂页面授予与按钮点。新增豁免必须写明理由；未列入这里的每个后台
     * {@code /admin/**} controller 都会被自动扫描纳入契约，漏挂 {@link BackofficeCheck} 即红。
     */
    private static final Set<Class<?>> NON_BACKOFFICE_CONTROLLERS = Set.of(
            // 登录/续期/退出/注册与 /info 识别端点：匿名白名单或登录即有。
            IndexController.class,
            // 个人中心：登录即有，按本人构造，不是后台页。
            ProfileController.class,
            // 审批办事面（与配置 controller 共用 /admin/process 前缀）：发起/审批/撤回/催办/转办/加签，ADR 0054/0068。
            ProcessController.class,
            // 考勤办事面：打卡与本人记录，登录即有、构造上只读本人。
            AttendanceMyController.class,
            AttendanceMyApplicationController.class,
            // 报销办事面：我的报销单，登录即有、构造上只读本人。
            ExpenseMyClaimController.class,
            // 知识库办事面与正文内嵌图片：登录即有，权限由空间/文档成员模型判定。
            KbWorkController.class,
            KbImageController.class,
            // 日程/会议办事面：登录即有、构造上只读本人。
            MeetingMyBookingController.class,
            ScheduleMyEventController.class,
            // 字典标签读面：登录即有，不设页面授予。
            DictLabelController.class,
            // 公告内置读面：登录即有，不设页面授予、不套数据范围。
            NoticeReadController.class,
            // 审批附件工作台：登录即有，按业务对象本人/审批成员鉴权。
            AttachmentController.class);

    /**
     * 自动扫描 {@code com.lautung.lingshu.oa} 下所有后台 controller（{@code /admin/**} 基路径的
     * {@code @RestController}），不维护手工名单：新模块/新包的后台 controller 自动纳入契约。
     */
    private static final List<Class<?>> BACKOFFICE_CONTROLLERS = scanBackofficeControllers();

    static {
        expect(AttendanceShiftController.class, "/business/attendance/group", null,
                "pageQuery", "options");
        expect(AttendanceShiftController.class, "/business/attendance/group", "attendance:group:add", "save");
        expect(AttendanceShiftController.class, "/business/attendance/group", "attendance:group:edit", "update");
        expect(AttendanceShiftController.class, "/business/attendance/group", "attendance:group:remove", "remove");
        expect(AttendanceGroupController.class, "/business/attendance/group", null,
                "pageQuery", "members", "userOptions");
        expect(AttendanceGroupController.class, "/business/attendance/group", "attendance:group:add", "save");
        expect(AttendanceGroupController.class, "/business/attendance/group", "attendance:group:edit", "update");
        expect(AttendanceGroupController.class, "/business/attendance/group", "attendance:group:remove", "remove");
        expect(AttendanceHolidayController.class, "/business/attendance/group", null, "pageQuery");
        expect(AttendanceHolidayController.class, "/business/attendance/group", "attendance:group:add", "save");
        expect(AttendanceHolidayController.class, "/business/attendance/group", "attendance:group:edit", "update");
        expect(AttendanceHolidayController.class, "/business/attendance/group", "attendance:group:remove", "remove");
        // 打卡记录（#279）：读只判页面，数据范围由 DataScopeProvider 按参数应用；无按钮点。
        expect(AttendancePunchController.class, "/business/attendance/record", null, "pageQuery");
        // 补卡处理（#281）：列表/成员候选/当日下钻都只判页面；写再判补卡按钮点。
        expect(AttendanceRepairController.class, "/business/attendance/repair", null,
                "pageQuery", "users", "day");
        expect(AttendanceRepairController.class, "/business/attendance/repair",
                "attendance:record:repair", "save");
        // 假期类型（#280）：类型 CRUD 各要按钮点，读（分页/选项）只判页面。
        expect(AttendanceLeaveTypeController.class, "/business/attendance/leave", null,
                "pageQuery", "options");
        expect(AttendanceLeaveTypeController.class, "/business/attendance/leave",
                "attendance:type:add", "save");
        expect(AttendanceLeaveTypeController.class, "/business/attendance/leave",
                "attendance:type:edit", "update");
        expect(AttendanceLeaveTypeController.class, "/business/attendance/leave",
                "attendance:type:remove", "remove");
        // 发放流水（#280）：列表与成员候选只判页面，发放再判独立按钮点。
        expect(AttendanceLedgerController.class, "/business/attendance/leave", null,
                "pageQuery", "users");
        expect(AttendanceLedgerController.class, "/business/attendance/leave",
                "attendance:ledger:grant", "grant");
        // 月度统计（#283）：列表与下钻都只判页面授予，无新增按钮点。
        expect(AttendanceStatController.class, "/business/attendance/stat", null,
                "pageQuery", "daily");
        // 员工档案（#377）：读（列表/详情/统计/四个只读下拉）只判页面；四个写动作各要按钮点。
        expect(HrEmployeeController.class, "/business/hr/employee", null,
                "pageQuery", "get", "stats", "accounts", "depts", "posts", "leaders", "contracts");
        expect(HrEmployeeController.class, "/business/hr/employee", "hr:employee:add", "save");
        expect(HrEmployeeController.class, "/business/hr/employee", "hr:employee:edit", "update");
        expect(HrEmployeeController.class, "/business/hr/employee", "hr:employee:rehire", "rehire");
        expect(HrEmployeeController.class, "/business/hr/employee", "hr:employee:remove", "remove");
        // 劳动合同（#378）：读（列表/详情/按员工/员工候选）只判页面；三个写动作各要按钮点。
        expect(HrContractController.class, "/business/hr/contract", null,
                "pageQuery", "get", "byEmployee", "employees", "depts");
        expect(HrContractController.class, "/business/hr/contract", "hr:contract:add", "save");
        expect(HrContractController.class, "/business/hr/contract", "hr:contract:renew", "renew");
        expect(HrContractController.class, "/business/hr/contract", "hr:contract:terminate",
                "terminate");
        // 调岗单（#379）：读挂员工档案页（单据挂在员工详情，不新增列表页）；写再判调岗按钮点。
        expect(HrTransferController.class, "/business/hr/employee", null,
                "byEmployee", "get");
        expect(HrTransferController.class, "/business/hr/employee", "hr:employee:transfer",
                "save", "update", "remove", "submit");
        // 离职单（#379）：同上，写挂离职按钮点。
        expect(HrResignController.class, "/business/hr/employee", null,
                "byEmployee", "get");
        expect(HrResignController.class, "/business/hr/employee", "hr:employee:resign",
                "save", "update", "remove", "submit");
        // 人事异动台账（#379/#513）：只读分页与部门筛选树，无按钮点。
        expect(HrChangeController.class, "/business/hr/change", null, "pageQuery", "depts");
        // 报销台账（#386）：只读分页、详情与部门下拉只判页面授予；付款两个动作各要按钮点。
        expect(ExpenseLedgerController.class, "/business/expense/ledger", null,
                "page", "get", "depts");
        expect(ExpenseLedgerController.class, "/business/expense/ledger", "expense:claim:pay",
                "pay", "unpay");
        expect(ExpenseStatController.class, "/business/expense/stat", null, "summary", "monthly",
                "depts");
        // 会议室管理（#389）：读（含启用下拉）只判页面，四个写动作各要按钮点。
        expect(MeetingRoomController.class, "/business/meeting/room", null, "list", "enabled");
        expect(MeetingRoomController.class, "/business/meeting/room", "meeting:room:add", "save");
        expect(MeetingRoomController.class, "/business/meeting/room", "meeting:room:edit", "update");
        expect(MeetingRoomController.class, "/business/meeting/room", "meeting:room:status",
                "changeStatus");
        expect(MeetingRoomController.class, "/business/meeting/room", "meeting:room:remove",
                "remove");
        // 预约台账（#389）：列表与详情只判页面（五档 DataScope 由 provider 应用），强制取消要按钮点。
        expect(MeetingBookingLedgerController.class, "/business/meeting/booking", null,
                "page", "get");
        expect(MeetingBookingLedgerController.class, "/business/meeting/booking",
                "meeting:booking:cancel", "forceCancel");
        // 知识空间管理（#393）：读（含管理员用户下拉）只判页面，四个写动作各要按钮点。
        expect(KbSpaceController.class, "/business/kb/spaces", null, "list", "users");
        expect(KbSpaceController.class, "/business/kb/spaces", "kb:space:add", "save");
        expect(KbSpaceController.class, "/business/kb/spaces", "kb:space:edit", "update");
        expect(KbSpaceController.class, "/business/kb/spaces", "kb:space:archive", "changeStatus");
        expect(KbSpaceController.class, "/business/kb/spaces", "kb:space:remove", "remove");
        expect(SysUserController.class, "/system/sysUser", null,
                "updateStatus", "index", "get", "save", "updateById", "remove", "resetPassword",
                "depts", "posts", "importTemplate");
        expect(SysUserController.class, "/system/sysUser", "system:user:edit",
                "updateStatus", "ban", "unban");
        expect(SysUserController.class, "/system/sysUser", "system:user:add", "save");
        expect(SysUserController.class, "/system/sysUser", "system:user:edit", "updateById");
        expect(SysUserController.class, "/system/sysUser", "system:user:remove", "remove");
        // 重置密码是独立按钮点（#250）：不复用 system:user:edit。
        expect(SysUserController.class, "/system/sysUser", "system:user:resetPwd", "resetPassword");
        // 导出是只读的数据动作（#259）：GET 但一次带走大量行，额外要求独立按钮点。
        expect(SysUserController.class, "/system/sysUser", "system:user:export", "export");
        // 导入写用户行（#259）：POST 走独立按钮点；空模板下载只判页面。
        expect(SysUserController.class, "/system/sysUser", "system:user:import", "importUsers");
        expect(SysMenuController.class, "/system/sysRole", null, "toAssign");
        expect(SysMenuController.class, "/system/sysRole", "system:role:assignAuth", "doAssign");
        expect(SysMenuController.class, "/system/sysMenu", null, "findNodes");
        expect(SysMenuController.class, "/system/sysMenu", "system:menu:add", "save");
        expect(SysMenuController.class, "/system/sysMenu", "system:menu:edit", "updateById");
        expect(SysMenuController.class, "/system/sysMenu", "system:menu:remove", "remove");
        expect(SysRoleController.class, "/system/sysUser", null, "toAssign");
        expect(SysRoleController.class, "/system/sysUser", "system:user:assignRole", "doAssign");
        expect(SysRoleController.class, "/system/sysRole", null,
                "findAll", "pageQueryRole", "get", "depts", "roleUsers");
        expect(SysRoleController.class, "/system/sysRole", "system:role:add", "save");
        expect(SysRoleController.class, "/system/sysRole", "system:role:edit", "update");
        expect(SysRoleController.class, "/system/sysRole", "system:role:remove", "remove", "batchRemove");
        // 角色侧分配用户（#256）：读成员走页面授予，写成员要独立按钮点。
        expect(SysRoleController.class, "/system/sysRole", "system:role:assignUser", "doAssignUsers");
        // 部门管理（#247）：树读只走页面授予；新增/修改/删除各要自己的按钮点。
        // 负责人选择器的启用用户选项（#286）：只读，同走部门页授予。
        expect(SysDeptController.class, "/system/sysDept", null, "findTree", "userOptions");
        expect(SysDeptController.class, "/system/sysDept", "system:dept:add", "save");
        expect(SysDeptController.class, "/system/sysDept", "system:dept:edit", "update");
        expect(SysDeptController.class, "/system/sysDept", "system:dept:remove", "remove");
        // 岗位管理（#248）：读走页面授予，三个写动作各要按钮点。
        expect(SysPostController.class, "/system/sysPost", null, "pageQueryPost");
        expect(SysPostController.class, "/system/sysPost", "system:post:add", "save");
        expect(SysPostController.class, "/system/sysPost", "system:post:edit", "update");
        expect(SysPostController.class, "/system/sysPost", "system:post:remove", "remove");
        // 参数设置（#252）：读走页面授予，三个 CRUD 各要按钮点；手动刷新复用 edit。
        expect(SysConfigController.class, "/system/config", null, "pageQueryConfig");
        expect(SysConfigController.class, "/system/config", "system:config:add", "save");
        expect(SysConfigController.class, "/system/config", "system:config:edit", "update", "refresh");
        expect(SysConfigController.class, "/system/config", "system:config:remove", "remove");
        // 字典管理（#251，ADR 0062）：左类型/右数据两级读走页面授予；
        // 三个 CRUD 共用 add/edit/remove 按钮点，手动刷新复用 edit。标签读是登录即有的读面。
        expect(SysDictController.class, "/system/dict", null, "pageQueryType", "pageQueryData");
        expect(SysDictController.class, "/system/dict", "system:dict:add", "saveType", "saveData");
        expect(SysDictController.class, "/system/dict", "system:dict:edit",
                "updateType", "updateData", "refresh");
        expect(SysDictController.class, "/system/dict", "system:dict:remove",
                "removeType", "removeData");
        expect(OaProcessTypeController.class, "/system/processSet/processType", null,
                "findAll", "index", "get");
        expect(OaProcessTypeController.class, "/system/processSet/processType", "process:type:add", "save");
        expect(OaProcessTypeController.class, "/system/processSet/processType", "process:type:edit", "updateById");
        expect(OaProcessTypeController.class, "/system/processSet/processType", "process:type:remove", "remove");
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", null, "index", "get",
                "templateDetail", "approverRules", "ruleTargets", "typeOptions",
                "businessBindings", "businessTypes", "conditionFields", "publishCheck",
                "exportArtifact", "downloadOriginal", "publishSchedule", "packageReport",
                "versionDiff");
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:add", "save");
        // 审批人规则（#285）：读走页面授予，保存是模板编辑的一部分（复用 edit 按钮点）。
        // 模板用途确认、业务绑定管理、修订创建与启停切换（#567/#568/#569）：同样复用模板编辑按钮点。
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:edit", "updateById",
                "replaceApproverRules", "updatePurpose", "bindBusinessTemplate", "createRevision",
                "updateEnabled", "restoreVersion");
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:remove", "remove");
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:upload", "uploadProcessDefinition");
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:publish", "publish",
                "schedulePublish", "cancelPublishSchedule");
        // 只读模拟运行（#581）：设计（add/edit）、模拟（simulate）与发布（publish）分别授权；
        // 模拟端点只认 process:template:simulate，不凭页面读权限或登录放行。
        expect(OaProcessTemplateController.class, "/system/processSet/processTemplate", "process:template:simulate",
                "simulate", "simulateApplicants", "listSimulationScenarios",
                "saveSimulationScenario", "rerunSimulationScenarios", "deleteSimulationScenario");
        // 流程片段（#609，审批二期 P8a）：列表读走页面授予；保存/修改/删除/插入沿用模板设计权限（add 或 edit 任一）。
        expect(OaProcessFragmentController.class, "/system/processSet/processTemplate", null, "list", "detail");
        expectEither(OaProcessFragmentController.class, "/system/processSet/processTemplate",
                "process:template:add", "process:template:edit", "save", "update", "delete", "insert");
        expect(OaProcessController.class, "/system/processMgr/process", null, "index");
        // 审批异常清单（#602）：独立页面授予；改派与目标候选另需独立按钮点。
        expect(OaProcessExceptionController.class, "/system/processMgr/exception", null,
                "index", "reassignments");
        expect(OaProcessExceptionController.class, "/system/processMgr/exception",
                "process:exception:reassign", "targets", "reassign");
        // 操作日志（#214）：读走页面授予，删除/清空各要自己的按钮点。
        expect(SysOperLogController.class, "/system/log/operLog", null, "index", "get");
        expect(SysOperLogController.class, "/system/log/operLog", "system:operLog:remove", "remove");
        expect(SysOperLogController.class, "/system/log/operLog", "system:operLog:clean", "clean");
        // 登录日志（#216）：读走页面授予，删除/清空/解锁各要自己的按钮点。
        expect(SysLoginLogController.class, "/system/log/loginLog", null, "index");
        expect(SysLoginLogController.class, "/system/log/loginLog", "system:loginLog:remove", "remove");
        expect(SysLoginLogController.class, "/system/log/loginLog", "system:loginLog:clean", "clean");
        expect(SysLoginLogController.class, "/system/log/loginLog", "system:loginLog:unlock", "unlock");
        // 通知公告（#218）：读（列表/详情）只走页面授予；写各要按钮点，没有 :query 读权限。
        expect(NoticeAdminController.class, "/system/notice", null, "page", "detail");
        expect(NoticeAdminController.class, "/system/notice", "system:notice:add", "create");
        // 上传是新增与编辑共用的编辑器：add 或 edit 任一按钮点都可以（ADR 0055 修订）。
        expectEither(NoticeAdminController.class, "/system/notice",
                "system:notice:add", "system:notice:edit", "upload");
        expect(NoticeAdminController.class, "/system/notice", "system:notice:edit", "update");
        expect(NoticeAdminController.class, "/system/notice", "system:notice:remove", "delete");
        expect(NoticeAdminController.class, "/system/notice", "system:notice:publish", "publish", "withdraw");
        // 在线用户（#235，ADR 0060）：读走页面授予，强退要自己的按钮点。
        expect(OnlineSessionController.class, "/monitor/online", null, "index");
        expect(OnlineSessionController.class, "/monitor/online",
                "monitor:online:forceLogout", "forceLogout");
        // 服务监控与数据监控（#236，ADR 0060）：只读快照，无按钮点。
        expect(ServerMonitorController.class, "/monitor/server", null, "index");
        expect(DataMonitorController.class, "/monitor/data", null, "index");
        // 缓存监控与缓存列表（#237，ADR 0060）：缓存监控只读；缓存列表读 + 两个清理动作共一个按钮点。
        expect(CacheMonitorController.class, "/monitor/cache", null, "info");
        expect(CacheMonitorController.class, "/monitor/cacheList", null, "keys");
        expect(CacheMonitorController.class, "/monitor/cacheList",
                "monitor:cache:clean", "deleteKey", "clearPerm");
        // 定时任务（#238，ADR 0060）：列表与执行记录走页面授予，编辑与手动执行各要按钮点。
        expect(MonitorJobController.class, "/monitor/job", null, "list", "logs");
        expect(MonitorJobController.class, "/monitor/job", "monitor:job:edit", "update");
        expect(MonitorJobController.class, "/monitor/job", "monitor:job:run", "run");
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @AfterEach
    void cleanUpGrantedUsers() {
        ((InMemoryRedisTemplate) redisTemplate).clear();
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN (101, 102)");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id IN (101, 102)");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (101, 102)");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id IN (101, 102)");
        jdbcTemplate.update("UPDATE sys_user SET status = 1 WHERE id IN (2, 101)");
    }

    @Test
    void everyBackofficeRouteCarriesTheGateForItsMenu() {
        Map<String, Gate> actual = new LinkedHashMap<>();
        for (HandlerMethod handler : handlerMapping.getHandlerMethods().values()) {
            if (!BACKOFFICE_CONTROLLERS.contains(handler.getBeanType())) {
                continue;
            }
            String key = keyOf(handler);
            assertTrue(EXPECTED_GATES.containsKey(key),
                    "new backoffice route must be added to the contract: " + key);
            Gate gate = gateOf(handler);
            assertNotNull(gate, "missing or invalid backoffice gate on " + key);
            actual.put(key, gate);
        }

        assertEquals(EXPECTED_GATES, actual);
    }

    @Test
    void everyControllerInTheBackofficePackagesIsInTheGateContract() {
        assertTrue(BACKOFFICE_CONTROLLERS.size() >= 30,
                "后台 controller 自动扫描结果异常，只看到 " + BACKOFFICE_CONTROLLERS.size()
                        + " 个——守卫没有落在路径上");

        for (HandlerMethod handler : handlerMapping.getHandlerMethods().values()) {
            Class<?> bean = handler.getBeanType();
            if (!bean.getPackageName().startsWith("com.lautung.lingshu.oa")
                    || !isBackofficeContractController(bean)) {
                continue;
            }
            assertTrue(BACKOFFICE_CONTROLLERS.contains(bean),
                    "backoffice controller must be auto-discovered: " + bean.getName());
            assertTrue(EXPECTED_GATES.containsKey(keyOf(handler)),
                    "new backoffice controller route must be added to the contract: " + keyOf(handler));
        }

        List<String> unguarded = unguardedRoutes(BACKOFFICE_CONTROLLERS);
        assertTrue(unguarded.isEmpty(), "backoffice routes missing @BackofficeCheck: " + unguarded);

        List<String> missingButton = writeRoutesWithoutButtonPoint(BACKOFFICE_CONTROLLERS);
        assertTrue(missingButton.isEmpty(),
                "backoffice write routes missing a button point: " + missingButton);

        for (Class<?> exempt : NON_BACKOFFICE_CONTROLLERS) {
            for (Method method : exempt.getDeclaredMethods()) {
                assertNull(gateOf(method),
                        "exempt controller must not carry @BackofficeCheck: "
                                + exempt.getSimpleName() + "#" + method.getName());
            }
        }
    }

    /**
     * 反向自证（#527）：注入缺 {@link BackofficeCheck} 的 controller/路由与只声明页面点的写路由，
     * 扫描器必须指名违规；带完整页面+按钮点的写方法与对照读路由不得误报。样本不挂
     * {@code @RestController}、也不在 {@code /admin/**} 下，不会被自动扫描当真实后台 controller。
     */
    @Test
    void routeScannerFlagsInjectedUngatedControllerAndRoute() throws NoSuchMethodException {
        List<Class<?>> sample = List.of(InjectedUngatedController.class);

        assertEquals(Set.of(
                        "InjectedUngatedController#ungatedRead",
                        "InjectedUngatedController#ungatedWrite"),
                Set.copyOf(unguardedRoutes(sample)));
        assertNull(gateOf(InjectedUngatedController.class.getDeclaredMethod("ungatedWrite")));
        assertEquals(List.of("InjectedUngatedController#pageOnlyWrite"),
                writeRoutesWithoutButtonPoint(sample));
        assertFalse(writeRoutesWithoutButtonPoint(sample).contains(
                "InjectedUngatedController#gatedWrite"));
    }

    /**
     * 反向自证（#530）：没有类级 {@code @RequestMapping}、只在方法级写完整 {@code /admin/...}
     * 路径的 controller 也必须被自动发现并纳入 @BackofficeCheck / 按钮点扫描；非后台路径和
     * NON_BACKOFFICE_CONTROLLERS 的精确豁免不变。
     */
    @Test
    void routeScannerFlagsMethodLevelAdminControllerWithoutClassMapping() throws NoSuchMethodException {
        List<Class<?>> sample = List.of(InjectedMethodLevelAdminController.class);

        assertTrue(isAdminRouteController(InjectedMethodLevelAdminController.class));
        assertTrue(isBackofficeContractController(InjectedMethodLevelAdminController.class));
        assertFalse(isAdminRouteController(InjectedBusinessOnlyController.class));
        assertFalse(isBackofficeContractController(InjectedBusinessOnlyController.class));
        assertTrue(isAdminRouteController(ProcessController.class));
        assertFalse(isBackofficeContractController(ProcessController.class));

        assertEquals(Set.of(
                        "InjectedMethodLevelAdminController#ungatedRead",
                        "InjectedMethodLevelAdminController#ungatedWrite"),
                Set.copyOf(unguardedRoutes(sample)));
        assertNull(gateOf(InjectedMethodLevelAdminController.class.getDeclaredMethod("ungatedWrite")));
        assertEquals(List.of("InjectedMethodLevelAdminController#pageOnlyWrite"),
                writeRoutesWithoutButtonPoint(sample));
        assertFalse(writeRoutesWithoutButtonPoint(sample).contains(
                "InjectedMethodLevelAdminController#gatedWrite"));
    }

    @Test
    void everyBackofficeWriteRouteDeclaresAPageAndButtonPoint() {
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            if (!BACKOFFICE_CONTROLLERS.contains(handler.getBeanType())) {
                continue;
            }
            String key = keyOf(handler);
            Gate gate = gateOf(handler);
            assertNotNull(gate, "missing backoffice gate on " + key);

            if (isWrite(entry.getKey())) {
                assertFalse(gate.permissions().isEmpty(),
                        "backoffice write route must declare a button point: " + key);
            } else if (GET_DATA_ACTION_BUTTONS.contains(key)) {
                assertFalse(gate.permissions().isEmpty(),
                        "GET data action must declare its button point: " + key);
            } else {
                assertTrue(gate.permissions().isEmpty(),
                        "backoffice read route must pass only the page: " + key);
            }

            Integer pageId = jdbcTemplate.queryForObject(
                    "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND status = 1 AND is_deleted = 0",
                    Integer.class,
                    gate.page());
            assertNotNull(pageId, key + " must target a granted page row: " + gate.page());
            assertEquals(0, count("SELECT COUNT(*) FROM sys_menu p WHERE p.id = "
                            + "(SELECT parent_id FROM sys_menu WHERE id = " + pageId + ") AND p.type = 1"),
                    key + " must target a visible page, not a hidden page: " + gate.page());

            for (String permission : gate.permissions()) {
                Integer buttonParent = jdbcTemplate.queryForObject(
                        "SELECT parent_id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                        Integer.class,
                        permission);
                assertEquals(pageId, buttonParent,
                        key + " button " + permission + " must hang under " + gate.page());
            }
        }
    }

    @Test
    void statusToggleAndPublishAreWrittenOnlyByWriteMethods() throws Exception {
        assertOnlyMethod(SysUserController.class, "updateStatus", RequestMethod.PUT);
        assertOnlyMethod(OaProcessTemplateController.class, "publish", RequestMethod.POST);

        String token = authTokens.token(1L, "admin");
        Integer statusBefore = userStatus(1L);

        // 旧 GET 路径没有处理器：DispatcherServlet 抛方法不支持，由 GlobalExceptionHandler 收成失败信封。
        mockMvc.perform(get("/admin/system/sysUser/updateStatus/1/0").header("token", token))
                .andExpect(this::rejectsTheHttpMethod);
        assertEquals(statusBefore, userStatus(1L));
    }

    @Test
    void noWorkOrRecognitionRouteCarriesABackofficeGate() {
        boolean sawWorkController = false;
        boolean sawRecognitionController = false;
        for (HandlerMethod handler : handlerMapping.getHandlerMethods().values()) {
            if (handler.getBeanType().equals(ProcessController.class)) {
                sawWorkController = true;
            }
            if (handler.getBeanType().equals(IndexController.class)) {
                sawRecognitionController = true;
            }
            BackofficeCheck backofficeCheck = AnnotatedElementUtils.findMergedAnnotation(
                    handler.getMethod(), BackofficeCheck.class);
            if (backofficeCheck != null) {
                assertTrue(EXPECTED_GATES.containsKey(keyOf(handler)),
                        "unexpected backoffice gate on " + keyOf(handler));
            }
        }
        assertTrue(sawWorkController);
        assertTrue(sawRecognitionController);
    }

    @Test
    void gateScannerRecognizesBackofficeCheckAnnotations() throws NoSuchMethodException {
        assertEquals(new Gate("/system/sysUser", List.of()),
                gateOf(GateAnnotationSamples.class.getDeclaredMethod("checkPageOnly")));
        assertEquals(new Gate("/system/sysUser", List.of("system:user:add")),
                gateOf(GateAnnotationSamples.class.getDeclaredMethod("checkWithPermission")));
        assertEquals(new Gate("/system/notice", List.of("system:notice:add", "system:notice:edit")),
                gateOf(GateAnnotationSamples.class.getDeclaredMethod("checkWithAnyPermissions")));
        assertEquals(null,
                gateOf(GateAnnotationSamples.class.getDeclaredMethod("blankBackofficeCheck")));
    }

    @Test
    void seedAdminReachesEveryBackofficePageWhileRolelessUserIsDenied() throws Exception {
        long templateId = templateId();
        assertCode("/admin/system/sysUser/1/10", 1L, "admin", 200);
        assertCode("/admin/system/sysRole/1/10", 1L, "admin", 200);
        assertCode("/admin/system/sysMenu/findNodes", 1L, "admin", 200);
        assertCode("/admin/system/sysDept/findTree", 1L, "admin", 200);
        assertCode("/admin/process/processType/1/10", 1L, "admin", 200);
        assertCode("/admin/process/processTemplate/1/10", 1L, "admin", 200);
        assertCode("/admin/process/processTemplate/get/" + templateId, 1L, "admin", 200);
        assertCode("/admin/process/1/10", 1L, "admin", 200);

        assertCode("/admin/system/sysUser/1/10", 2L, "user", 205);
        assertCode("/admin/system/sysRole/1/10", 2L, "user", 205);
        assertCode("/admin/system/sysMenu/findNodes", 2L, "user", 205);
        assertCode("/admin/system/sysDept/findTree", 2L, "user", 205);
        assertCode("/admin/process/processType/1/10", 2L, "user", 205);
        assertCode("/admin/process/processTemplate/1/10", 2L, "user", 205);
        assertCode("/admin/process/processTemplate/get/" + templateId, 2L, "user", 205);
        assertCode("/admin/process/1/10", 2L, "user", 205);
    }

    @Test
    void adminInfoCarriesRolesPermissionsAndMenusWithoutLegacyFields() throws Exception {
        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(1L, "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.roles", hasItem("super_admin")))
                .andExpect(jsonPath("$.data.permissions", hasItems(
                        "system:user:add", "system:user:edit", "system:user:remove",
                        "system:user:assignRole", "system:user:resetPwd",
                        "system:role:add", "system:role:edit",
                        "system:role:remove", "system:role:assignAuth",
                        "system:menu:add", "system:menu:edit", "system:menu:remove",
                        "system:dept:add", "system:dept:edit", "system:dept:remove",
                        "system:post:add", "system:post:edit", "system:post:remove",
                        "system:config:add", "system:config:edit", "system:config:remove",
                        "system:dict:add", "system:dict:edit", "system:dict:remove",
                        "process:type:add", "process:type:edit", "process:type:remove",
                        "process:template:add", "process:template:edit", "process:template:remove",
                        "process:template:upload", "process:template:publish",
                        "system:operLog:remove", "system:operLog:clean",
                        "system:loginLog:remove", "system:loginLog:clean", "system:loginLog:unlock",
                        "monitor:online:forceLogout", "monitor:cache:clean",
                        "monitor:job:edit", "monitor:job:run")))
                .andExpect(jsonPath("$.data.menus[*].path", hasItems(
                        "/system",
                        "/system/sysUser",
                        "/system/sysRole",
                        "/system/sysDept",
                        "/system/sysPost",
                        "/system/config",
                        "/system/dict",
                        "/system/assignAuth",
                        "/system/processSet",
                        "/system/processSet/processType",
                        "/system/processSet/processTemplate",
                        "/system/processSet/templateSet",
                        "/system/processMgr",
                        "/system/processMgr/process",
                        "/system/log",
                        "/system/log/operLog",
                        "/system/log/loginLog",
                        "/monitor",
                        "/monitor/online",
                        "/monitor/server",
                        "/monitor/data",
                        "/monitor/cache",
                        "/monitor/cacheList",
                        "/monitor/job")))
                .andExpect(jsonPath("$.data.menus[*].type", not(hasItem(2))))
                .andExpect(jsonPath("$.data.menus[?(@.path == '/system/sysUser')].parentPath",
                        hasItem("/system")))
                .andExpect(jsonPath("$.data.menus[?(@.path == '/system/sysUser')].icon").exists())
                .andExpect(jsonPath("$.data.menus[?(@.path == '/system/assignAuth')].hidden",
                        hasItem(true)))
                .andExpect(jsonPath("$.data.configMenus").doesNotExist())
                .andExpect(jsonPath("$.data.buttons").doesNotExist());
    }

    @Test
    void directoryOnlyGrantDeniesEveryBackofficeRead() throws Exception {
        grant(101L, 101L, "route-directory", "/system");

        assertCode("/admin/system/sysUser/1/10", 101L, "route-directory", 205);
        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(101L, "route-directory")))
                .andExpect(jsonPath("$.data.menus").isEmpty())
                .andExpect(jsonPath("$.data.permissions").isEmpty());
    }

    @Test
    void buttonOnlyGrantDoesNotOpenItsPage() throws Exception {
        grantPermission(101L, 101L, "route-button-only", "system:user:add");

        assertCode("/admin/system/sysUser/1/10", 101L, "route-button-only", 205);
        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(101L, "route-button-only")))
                .andExpect(jsonPath("$.data.menus").isEmpty())
                .andExpect(jsonPath("$.data.permissions").isEmpty());
    }

    @Test
    void hiddenPageGrantedAloneStaysIneffective() throws Exception {
        grant(101L, 101L, "route-hidden-only", "/system/processSet/templateSet");

        assertCode("/admin/process/processTemplate/get/" + templateId(), 101L,
                "route-hidden-only", 205);
    }

    @Test
    void aPageGrantOpensReadsOnlyAndItsButtonOpensTheWrite() throws Exception {
        grant(101L, 101L, "route-page", "/system/sysUser");

        assertCode("/admin/system/sysUser/1/10", 101L, "route-page", 200);
        mockMvc.perform(put("/admin/system/sysUser/updateStatus/101/0")
                        .header("token", jwtCreatorToken(101L, "route-page")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        grantPermission(101L, 101L, "route-page", "system:user:edit");

        mockMvc.perform(put("/admin/system/sysUser/updateStatus/101/0")
                        .header("token", jwtCreatorToken(101L, "route-page")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(0, userStatus(101L));
    }

    @Test
    void aSinglePageGrantOpensThatPageOnly() throws Exception {
        grant(101L, 101L, "route-user", "/system/sysUser");

        assertCode("/admin/system/sysUser/1/10", 101L, "route-user", 200);
        assertCode("/admin/system/sysRole/1/10", 101L, "route-user", 205);
        assertCode("/admin/system/sysMenu/findNodes", 101L, "route-user", 205);
        assertCode("/admin/process/1/10", 101L, "route-user", 205);

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(101L, "route-user")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.menus[*].path", hasItems("/system", "/system/sysUser")))
                .andExpect(jsonPath("$.data.menus[*].path", not(hasItem("/system/sysRole"))));
    }

    @Test
    void hiddenTemplatePageUsesItsVisibleParentMenu() throws Exception {
        grant(102L, 102L, "route-template", "/system/processSet/processTemplate");

        assertCode("/admin/process/processTemplate/get/" + templateId(), 102L, "route-template", 200);
        assertCode("/admin/process/processTemplate/1/10", 102L, "route-template", 200);
        assertCode("/admin/process/processType/1/10", 102L, "route-template", 205);

        mockMvc.perform(get("/admin/system/index/info")
                        .header("token", authTokens.token(102L, "route-template")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.menus[*].path", hasItems(
                        "/system", "/system/processSet",
                        "/system/processSet/processTemplate", "/system/processSet/templateSet")))
                .andExpect(jsonPath("$.data.menus[?(@.path == '/system/processSet/templateSet')].parentPath",
                        hasItem("/system/processSet/processTemplate")))
                .andExpect(jsonPath("$.data.menus[?(@.path == '/system/processSet/templateSet')].hidden",
                        hasItem(true)))
                .andExpect(jsonPath("$.data.permissions").isEmpty());
    }

    @Test
    void templateTypeOptionsEndpointUsesTheTemplatePageGrantOnly() throws Exception {
        grant(102L, 102L, "route-template", "/system/processSet/processTemplate");

        mockMvc.perform(get("/admin/process/processTemplate/typeOptions")
                        .header("token", authTokens.token(102L, "route-template")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[*].name", hasItem("请假")));

        // 只有模板页授予、没有审批类型页授予：旧端点仍 205，模板编辑页改用专用端点。
        assertCode("/admin/process/processType/findAll", 102L, "route-template", 205);
        // 缺权限 205。
        assertCode("/admin/process/processTemplate/typeOptions", 2L, "user", 205);
    }

    @Test
    void validationRunsBeforeTheGate() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", jwtCreatorToken(101L, "route-validation"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "菜单名称不能为空；路由地址不能为空；上级菜单不能为空；菜单类型不能为空"));

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", jwtCreatorToken(101L, "route-validation"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "姓名不能为空；密码不能为空；用户名不能为空"));
    }

    @Test
    void workAndRecognitionRoutesStayAvailableWithoutBackofficeGrant() throws Exception {
        assertCode("/admin/process/findPending/1/10", 2L, "user", 200);
        assertCode("/admin/system/index/info", 2L, "user", 200);
    }

    private void assertCode(String path, long userId, String username, int code) throws Exception {
        mockMvc.perform(get(path).header("token", authTokens.token(userId, username)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code));
    }

    private String jwtCreatorToken(long userId, String username) {
        createUserIfMissing(userId, username);
        return authTokens.token(userId, username);
    }

    private void assertOnlyMethod(Class<?> controller, String methodName, RequestMethod expected) {
        Set<RequestMethod> methods = new LinkedHashSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            if (handler.getBeanType().equals(controller)
                    && handler.getMethod().getName().equals(methodName)) {
                methods.addAll(entry.getKey().getMethodsCondition().getMethods());
            }
        }
        assertEquals(Set.of(expected), methods,
                controller.getSimpleName() + "#" + methodName + " must be served only by " + expected);
    }

    private void grant(long roleId, long userId, String username, String menuPath) {
        createUserIfMissing(userId, username);
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND is_deleted = 0", Integer.class, menuPath);
        grantMenuId(roleId, userId, menuId);
    }

    private void grantPermission(long roleId, long userId, String username, String permission) {
        createUserIfMissing(userId, username);
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                Integer.class, permission);
        grantMenuId(roleId, userId, menuId);
    }

    private void grantMenuId(long roleId, long userId, Integer menuId) {
        if (count("SELECT COUNT(*) FROM sys_role WHERE id = " + roleId) == 0) {
            jdbcTemplate.update(
                    "INSERT INTO sys_role (id, role_name, role_code, is_deleted) VALUES (?, ?, ?, 0)",
                    roleId, "route-" + roleId, "route_" + roleId);
            jdbcTemplate.update(
                    "INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                    roleId, userId);
        }
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void createUserIfMissing(long userId, String username) {
        if (count("SELECT COUNT(*) FROM sys_user WHERE id = " + userId) == 0) {
            jdbcTemplate.update(
                    "INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                            + "VALUES (?, ?, '', ?, 1, 0)", userId, username, username);
        }
    }

    private long templateId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process_template WHERE name = '请假申请'", Long.class);
    }

    private Integer userStatus(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM sys_user WHERE id = ?", Integer.class, id);
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }

    private void rejectsTheHttpMethod(MvcResult result) {
        assertInstanceOf(HttpRequestMethodNotSupportedException.class, result.getResolvedException());
    }

    private static boolean isWrite(RequestMappingInfo mapping) {
        return isWriteMapping(mapping.getMethodsCondition().getMethods());
    }

    private static boolean isWriteMapping(RequestMapping mapping) {
        return isWriteMapping(Set.copyOf(Arrays.asList(mapping.method())));
    }

    private static boolean isWriteMapping(Set<RequestMethod> methods) {
        if (methods.isEmpty()) {
            // 未限定 method 的 @RequestMapping 匹配所有 HTTP 动词（含写请求），按写映射要求按钮点。
            return true;
        }
        return methods.stream().anyMatch(method -> method != RequestMethod.GET);
    }

    static List<String> unguardedRoutes(Collection<Class<?>> controllers) {
        List<String> missing = new ArrayList<>();
        for (Class<?> controller : controllers) {
            for (Method method : controller.getDeclaredMethods()) {
                if (AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class) == null) {
                    continue;
                }
                if (gateOf(method) == null) {
                    missing.add(controller.getSimpleName() + "#" + method.getName());
                }
            }
        }
        return missing;
    }

    static List<String> writeRoutesWithoutButtonPoint(Collection<Class<?>> controllers) {
        List<String> missing = new ArrayList<>();
        for (Class<?> controller : controllers) {
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null || !isWriteMapping(mapping)) {
                    continue;
                }
                Gate gate = gateOf(method);
                if (gate != null && gate.permissions().isEmpty()) {
                    missing.add(controller.getSimpleName() + "#" + method.getName());
                }
            }
        }
        return missing;
    }

    private static List<Class<?>> scanBackofficeControllers() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class, true, true));
        Set<BeanDefinition> candidates = scanner.findCandidateComponents("com.lautung.lingshu.oa");

        List<Class<?>> controllers = new ArrayList<>();
        for (BeanDefinition candidate : candidates) {
            Class<?> type;
            try {
                type = Class.forName(candidate.getBeanClassName());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(
                        "无法加载后台 controller 候选类: " + candidate.getBeanClassName(), e);
            }
            if (isBackofficeContractController(type)) {
                controllers.add(type);
            }
        }
        return controllers;
    }

    private static boolean isBackofficeContractController(Class<?> controller) {
        return !NON_BACKOFFICE_CONTROLLERS.contains(controller) && isAdminRouteController(controller);
    }

    /**
     * 后台 controller 识别同时看类级与方法级有效路径（#530）：没有类级 {@code @RequestMapping}、
     * 只在方法级声明完整 {@code /admin/...} 路径的 controller 也必须自动纳入契约，不能整类漏扫。
     */
    private static boolean isAdminRouteController(Class<?> controller) {
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        if (classMapping != null
                && Arrays.stream(classMapping.path()).anyMatch(BackofficeRouteAuthorizationContractTest::isAdminPath)) {
            return true;
        }
        for (Method method : controller.getDeclaredMethods()) {
            for (String path : effectivePaths(controller, method)) {
                if (isAdminPath(path)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isAdminPath(String path) {
        String normalized = normalizePath(path);
        return normalized.equals("/admin") || normalized.startsWith("/admin/");
    }

    private static String normalizePath(String path) {
        if (path == null || path.isBlank() || path.equals("/")) {
            return "";
        }
        String trimmed = path.trim();
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }

    private static List<String> effectivePaths(Class<?> controller, Method method) {
        RequestMapping methodMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (methodMapping == null) {
            return List.of();
        }
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        String[] basePaths = classMapping == null || classMapping.path().length == 0
                ? new String[]{""}
                : classMapping.path();
        String[] methodPaths = methodMapping.path().length == 0
                ? new String[]{""}
                : methodMapping.path();
        List<String> paths = new ArrayList<>();
        for (String base : basePaths) {
            for (String sub : methodPaths) {
                paths.add(joinPath(base, sub));
            }
        }
        return paths;
    }

    private static String joinPath(String base, String sub) {
        String left = base == null ? "" : base.trim();
        String right = sub == null ? "" : sub.trim();
        if (left.isEmpty()) {
            return normalizePath(right);
        }
        String prefix = left.endsWith("/") ? left.substring(0, left.length() - 1) : left;
        if (right.isEmpty()) {
            return prefix;
        }
        String suffix = right.startsWith("/") ? right : "/" + right;
        return prefix + suffix;
    }

    private static Gate gateOf(HandlerMethod handler) {
        return gateOf(handler.getMethod());
    }

    static Gate gateOf(Method method) {
        BackofficeCheck check = AnnotatedElementUtils.findMergedAnnotation(method, BackofficeCheck.class);
        return check == null ? null : parseBackofficeCheck(check);
    }

    private static Gate parseBackofficeCheck(BackofficeCheck check) {
        if (!StringUtils.hasText(check.value())) {
            return null;
        }
        List<String> permissions = Arrays.stream(check.permission())
                .filter(StringUtils::hasText)
                .toList();
        return new Gate(check.value(), permissions);
    }

    private static String keyOf(HandlerMethod handler) {
        return handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName();
    }

    private static void expect(Class<?> controller, String page, String permission, String... methods) {
        Gate gate = permission == null
                ? new Gate(page, List.of())
                : new Gate(page, List.of(permission));
        for (String method : methods) {
            EXPECTED_GATES.put(controller.getSimpleName() + "#" + method, gate);
        }
    }

    /** 同一页面上的两个等价按钮点：端点接受任一即可。 */
    private static void expectEither(Class<?> controller, String page,
                                     String first, String second, String... methods) {
        Gate gate = new Gate(page, List.of(first, second));
        for (String method : methods) {
            EXPECTED_GATES.put(controller.getSimpleName() + "#" + method, gate);
        }
    }

    record Gate(String page, List<String> permissions) {
    }

    static class GateAnnotationSamples {

        @BackofficeCheck("/system/sysUser")
        void checkPageOnly() {
        }

        @BackofficeCheck(value = "/system/sysUser", permission = "system:user:add")
        void checkWithPermission() {
        }

        @BackofficeCheck(value = "/system/notice", permission = {"system:notice:add", "system:notice:edit"})
        void checkWithAnyPermissions() {
        }

        @BackofficeCheck(" ")
        void blankBackofficeCheck() {
        }
    }

    static class InjectedUngatedController {

        @GetMapping("/probe/read")
        void ungatedRead() {
        }

        @PostMapping("/probe/write")
        void ungatedWrite() {
        }

        @BackofficeCheck("/system/sysUser")
        @PostMapping("/probe/page-only-write")
        void pageOnlyWrite() {
        }

        @BackofficeCheck(value = "/system/sysUser", permission = "system:user:edit")
        @PostMapping("/probe/gated-write")
        void gatedWrite() {
        }
    }

    static class InjectedMethodLevelAdminController {

        @GetMapping("/admin/process/probe/read")
        void ungatedRead() {
        }

        @PostMapping("/admin/process/probe/write")
        void ungatedWrite() {
        }

        @BackofficeCheck("/system/sysUser")
        @PostMapping("/admin/process/probe/page-only-write")
        void pageOnlyWrite() {
        }

        @BackofficeCheck(value = "/system/sysUser", permission = "system:user:edit")
        @PostMapping("/admin/process/probe/gated-write")
        void gatedWrite() {
        }
    }

    static class InjectedBusinessOnlyController {

        @PostMapping("/business/probe/write")
        void write() {
        }
    }
}
