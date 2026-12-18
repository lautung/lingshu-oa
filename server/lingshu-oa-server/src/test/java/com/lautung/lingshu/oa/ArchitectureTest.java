package com.lautung.lingshu.oa;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.spring.service.IService;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.metaAnnotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

/**
 * 冻结 #195 的模块依赖边，并守住 ADR 0086 的 service 内四层边界（controller-service-repository-mapper）
 * 与未迁移域整域白名单。包根即模块边界，只约束生产类：测试类跨模块引用是装配模块
 * （{@code lingshu-oa-server}）的合法用法，因此用 {@link ImportOption.DoNotIncludeTests} 排除；
 * 每条四层规则的反向自测（合成违规夹具必红）在 {@link ArchitectureRulesSelfTest}。
 * 新增模块必须同时声明为 {@code lingshu-oa-server} 的依赖，否则不在本测试的分析集内。
 *
 * <pre>
 * common ← framework
 * common, model ← security
 * common ← storage
 * common, framework, security, model ← audit
 * common, framework, security, model, storage ← auth
 * common, framework, security, model, storage ← notice
 * common, framework, security, model, auth, storage ← process
 * common, framework, security, model ← monitor
 * common, framework, security, model ← dict
 * common, framework, security, model ← config
 * common, framework, security, model, config ← auth
 * common, framework, security, model ← attendance（ADR 0073：配置/打卡/账本）
 * common, framework, security, model, process ← attendance（#282：请假/加班单经业务审批端口）
 * common, framework, security, model, auth, process ← hr（ADR 0071：档案回写账号与单据走审批端口）
 * common, framework, security, model, dict, process ← expense（ADR 0072：报销单与发票附件）
 * common, framework, security, model, process ← schedule（ADR 0080：日程与会议室预约）
 * common, framework, security, model, storage, process ← kb（ADR 0081：知识库空间/目录/文档）
 * 全模块 ← server
 * </pre>
 */
@AnalyzeClasses(packages = "com.lautung.lingshu.oa", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule MODULE_DEPENDENCY_EDGES = layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer("Common").definedBy("com.lautung.lingshu.oa.common..")
            .layer("Framework").definedBy("com.lautung.lingshu.oa.framework..")
            .layer("Security").definedBy("com.lautung.lingshu.oa.security..")
            // vo 是 model 模块里的请求 DTO 包，与 model 同属数据层
            .layer("Model").definedBy("com.lautung.lingshu.oa.model..", "com.lautung.lingshu.oa.vo..")
            // 私有对象存储的共享缝（#218）：只接 common，不依赖任何域模块
            .layer("Storage").definedBy("com.lautung.lingshu.oa.storage..")
            .layer("Audit").definedBy("com.lautung.lingshu.oa.audit..")
            .layer("Auth").definedBy("com.lautung.lingshu.oa.auth..")
            .layer("Notice").definedBy("com.lautung.lingshu.oa.notice..")
            .layer("Process").definedBy("com.lautung.lingshu.oa.process..")
            // 系统监控（ADR 0060）：只调用 security 的会话端口与自己的只读 Mapper
            .layer("Monitor").definedBy("com.lautung.lingshu.oa.monitor..")
            // 字典模块（ADR 0062）：只访问 common/framework/security/model，向上只给 server
            .layer("Dict").definedBy("com.lautung.lingshu.oa.dict..")
            // 参数模块（ADR 0062）：只访问 common/framework/security/model，向上只给 auth 端口
            .layer("Config").definedBy("com.lautung.lingshu.oa.config..")
            // 考勤模块（ADR 0073）：配置面只访问 common/framework/security/model；打卡/单据等
            // 后续票再扩 process 边。向上只给 server。
            .layer("Attendance").definedBy("com.lautung.lingshu.oa.attendance..")
            // 人事模块（#376，ADR 0071）：档案/合同/异动与两张单据。依赖 auth 的用户读写与
            // process 的业务审批端口；auth/process/attendance 不反向依赖 hr。
            .layer("Hr").definedBy("com.lautung.lingshu.oa.hr..")
            // 报销模块（#383，ADR 0072）：三表与审批/附件端口。依赖 dict（expense_type 校验）
            // 与 process（业务审批端口 + 业务附件端口）；auth/process/dict 不反向依赖 expense。
            .layer("Expense").definedBy("com.lautung.lingshu.oa.expense..")
            // 日程会议模块（#388，ADR 0080）：四表与可选审批的会议室预约。只经 process 的业务
            // 审批端口；不依赖 auth/attendance/hr/expense，用户姓名自建只读 Mapper。
            .layer("Schedule").definedBy("com.lautung.lingshu.oa.schedule..")
            // 知识库模块（#391，ADR 0081）：五表与三层模型。只经 storage 与 process（oa_attachment
            // 业务键端口）；不依赖 auth/notice/attendance/hr/expense/schedule。
            .layer("Kb").definedBy("com.lautung.lingshu.oa.kb..")
            // 启动类在 com.lautung.lingshu.oa 包根，demo seeder 在 com.lautung.lingshu.oa.demo
            .layer("Server").definedBy("com.lautung.lingshu.oa", "com.lautung.lingshu.oa.demo..")
            .whereLayer("Common").mayNotAccessAnyLayer()
            .whereLayer("Framework").mayOnlyAccessLayers("Common")
            .whereLayer("Security").mayOnlyAccessLayers("Common", "Model")
            .whereLayer("Model").mayNotAccessAnyLayer()
            .whereLayer("Storage").mayOnlyAccessLayers("Common")
            // 审计只接 framework/model/security 的端口，不依赖任何域模块，所以登录/业务路径不动（ADR 0054）
            .whereLayer("Audit").mayOnlyAccessLayers("Common", "Framework", "Security", "Model")
            // config ← auth（ADR 0062）：注册开关等由 auth 注入只读端口，auth 不直连 sys_config；
            // auth → storage（#254）：个人中心头像复用私有对象存储。
            .whereLayer("Auth").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Config", "Storage")
            .whereLayer("Notice").mayOnlyAccessLayers("Common", "Framework", "Security", "Model", "Storage")
            .whereLayer("Process").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Auth", "Storage")
            .whereLayer("Monitor").mayOnlyAccessLayers("Common", "Framework", "Security", "Model")
            .whereLayer("Dict").mayOnlyAccessLayers("Common", "Framework", "Security", "Model")
            .whereLayer("Config").mayOnlyAccessLayers("Common", "Framework", "Security", "Model")
            // 考勤单据（#282，ADR 0067/0073）：只经 process 的业务审批端口发起与回写。
            .whereLayer("Attendance").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Process")
            .whereLayer("Hr").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Auth", "Process")
            .whereLayer("Expense").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Dict", "Process")
            .whereLayer("Schedule").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Process")
            .whereLayer("Kb").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Storage", "Process")
            .whereLayer("Server").mayOnlyAccessLayers(
                    "Common", "Framework", "Security", "Model", "Storage", "Audit", "Auth", "Notice",
                    "Process", "Monitor", "Dict", "Config", "Attendance", "Hr", "Expense", "Schedule",
                    "Kb")
            .whereLayer("Common").mayOnlyBeAccessedByLayers(
                    "Framework", "Security", "Storage", "Audit", "Auth", "Notice", "Process", "Monitor",
                    "Dict", "Config", "Attendance", "Hr", "Expense", "Schedule", "Kb", "Server")
            .whereLayer("Framework").mayOnlyBeAccessedByLayers(
                    "Audit", "Auth", "Notice", "Process", "Monitor", "Dict", "Config", "Attendance",
                    "Hr", "Expense", "Schedule", "Kb", "Server")
            .whereLayer("Security").mayOnlyBeAccessedByLayers(
                    "Audit", "Auth", "Notice", "Process", "Monitor", "Dict", "Config", "Attendance",
                    "Hr", "Expense", "Schedule", "Kb", "Server")
            .whereLayer("Model").mayOnlyBeAccessedByLayers(
                    "Security", "Audit", "Auth", "Notice", "Process", "Monitor", "Dict", "Config",
                    "Attendance", "Hr", "Expense", "Schedule", "Kb", "Server")
            .whereLayer("Storage").mayOnlyBeAccessedByLayers("Auth", "Notice", "Process", "Kb", "Server")
            .whereLayer("Audit").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Auth").mayOnlyBeAccessedByLayers("Process", "Hr", "Server")
            .whereLayer("Notice").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Process").mayOnlyBeAccessedByLayers(
                    "Attendance", "Hr", "Expense", "Schedule", "Kb", "Server")
            .whereLayer("Monitor").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Dict").mayOnlyBeAccessedByLayers("Expense", "Server")
            .whereLayer("Config").mayOnlyBeAccessedByLayers("Auth", "Server")
            .whereLayer("Attendance").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Hr").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Expense").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Schedule").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Kb").mayOnlyBeAccessedByLayers("Server")
            .whereLayer("Server").mayNotBeAccessedByAnyLayer()
            // 新顶层包必须先归入某个层，否则会静默绕过上面的全部边
            .ensureAllClassesAreContainedInArchitecture()
            .as("模块依赖边与 #195 冻结的 DAG 一致");

    @ArchTest
    static final ArchRule MODULE_CYCLES = SlicesRuleDefinition.slices()
            .matching("com.lautung.lingshu.oa.(*)..")
            .should().beFreeOfCycles()
            .as("模块包之间无环");

    @ArchTest
    static final ArchRule PENDING_INTERNAL_BOUNDARY = noClasses()
            .that(resideOutsideOfPackage("com.lautung.lingshu.oa.process..")
                    .or(resideInAPackage("..controller.."))
                    .or(annotatedWith(RestController.class))
                    .or(annotatedWith(Controller.class))
                    .or(metaAnnotatedWith(Controller.class)))
            .should().dependOnClassesThat().resideInAPackage("com.lautung.lingshu.oa.process.pending..")
            .as("com.lautung.lingshu.oa.process.pending.. 为 process 模块内部域服务，禁止模块外类与任意 Controller 直接依赖（#305，ADR 0076）");

    /**
     * ADR 0086 四层架构未迁移域整域白名单，随迁移波次只减不增。
     * 样板波仅 config 已迁移，故 config 不在此列；server 模块只放开 demo，
     * 包根启动类 {@code com.lautung.lingshu.oa.LautungOaApplication} 仍受规则约束。
     */
    private static final String[] UNMIGRATED_DOMAINS = {
            "com.lautung.lingshu.oa.notice..",
            "com.lautung.lingshu.oa.dict..",
            "com.lautung.lingshu.oa.audit..",
            "com.lautung.lingshu.oa.monitor..",
            "com.lautung.lingshu.oa.attendance..",
            "com.lautung.lingshu.oa.hr..",
            "com.lautung.lingshu.oa.expense..",
            "com.lautung.lingshu.oa.schedule..",
            "com.lautung.lingshu.oa.kb..",
            "com.lautung.lingshu.oa.auth..",
            "com.lautung.lingshu.oa.process..",
            "com.lautung.lingshu.oa.demo..",
    };

    private static final DescribedPredicate<JavaClass> NOT_YET_MIGRATED =
            resideInAnyPackage(UNMIGRATED_DOMAINS).as("ADR 0086 未迁移域白名单");

    private static final DescribedPredicate<JavaClass> MIGRATED =
            not(NOT_YET_MIGRATED).as("已受 ADR 0086 四层规则约束的类");

    private static final DescribedPredicate<JavaClass> CONTROLLERS =
            resideInAPackage("com.lautung.lingshu.oa..controller..")
                    .or(annotatedWith(RestController.class))
                    .or(annotatedWith(Controller.class))
                    .or(metaAnnotatedWith(Controller.class));

    private static final DescribedPredicate<JavaClass> REPOSITORY_PACKAGE =
            resideInAPackage("com.lautung.lingshu.oa..repository..");

    private static final DescribedPredicate<JavaClass> MAPPER_PACKAGE =
            resideInAPackage("com.lautung.lingshu.oa..mapper..");

    private static final DescribedPredicate<JavaClass> MAY_DEPEND_ON_MAPPERS =
            resideInAnyPackage(
                    "com.lautung.lingshu.oa..repository..",
                    "com.lautung.lingshu.oa..mapper..",
                    "com.lautung.lingshu.oa..config..",
                    "com.lautung.lingshu.oa.framework..");

    @ArchTest
    static final ArchRule CONTROLLERS_MUST_NOT_DEPEND_ON_MAPPERS_OR_REPOSITORIES = noClasses()
            .that(MIGRATED.and(CONTROLLERS))
            .should().dependOnClassesThat(MAPPER_PACKAGE.or(REPOSITORY_PACKAGE))
            .as("Controller 不得依赖 Mapper 或 Repository（ADR 0086）");

    @ArchTest
    static final ArchRule MAPPERS_ONLY_REACHED_FROM_REPOSITORY_OR_CONFIG = noClasses()
            .that(MIGRATED.and(not(MAY_DEPEND_ON_MAPPERS)))
            .should().dependOnClassesThat(MAPPER_PACKAGE)
            .as("除 Repository/Mapper 包、Mapper 配置与 framework 外，业务包不得依赖 Mapper 接口（ADR 0086）");

    @ArchTest
    static final ArchRule WRAPPERS_ONLY_IN_REPOSITORY = noClasses()
            .that(MIGRATED.and(not(REPOSITORY_PACKAGE)))
            .should().dependOnClassesThat(assignableTo(Wrapper.class))
            .as("Wrapper 不得出现在 ..repository.. 包外（ADR 0086）");

    @ArchTest
    static final ArchRule NO_SERVICE_IMPL_OR_ISERVICE = noClasses()
            .that(MIGRATED)
            .should().beAssignableTo(IService.class)
            .as("禁止 extends ServiceImpl 或 implements IService（ADR 0086）");

    @ArchTest
    static final ArchRule NO_JDBC_TEMPLATE_OR_CLIENT = noClasses()
            .that(MIGRATED)
            .should().dependOnClassesThat(
                    assignableTo(JdbcTemplate.class).or(assignableTo(JdbcClient.class)))
            .as("生产类不得依赖 JdbcTemplate/JdbcClient（ADR 0086）");

    @ArchTest
    static final ArchRule REPOSITORIES_MUST_NOT_DEPEND_ON_UPPER_LAYERS = noClasses()
            .that(MIGRATED.and(REPOSITORY_PACKAGE))
            .should().dependOnClassesThat(resideInAnyPackage(
                    "com.lautung.lingshu.oa..controller..",
                    "com.lautung.lingshu.oa..service..",
                    "com.lautung.lingshu.oa..application.."))
            .as("Repository 不得依赖 Controller/Service/Application（ADR 0086）");

    @ArchTest
    static final ArchRule REPOSITORY_CLASSES_MUST_RESIDE_IN_REPOSITORY_PACKAGE = classes()
            .that(MIGRATED.and(simpleNameEndingWith("Repository")))
            .should().resideInAPackage("com.lautung.lingshu.oa..repository..")
            .as("XxxRepository 必须落在 ..repository.. 包（ADR 0086）");
}
