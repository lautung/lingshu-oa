package com.lautung.lingshu.oa.audit;

import com.lautung.lingshu.oa.auth.controller.IndexController;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.process.controller.api.ProcessController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采集守卫（ADR 0054）：{@code /admin/system/*}、{@code /admin/monitor/*}、{@code /admin/attendance/*}、
 * {@code /admin/hr/*}、{@code /admin/expense/*}、{@code /admin/schedule/*}、{@code /admin/kb/*} 与
 * {@code /admin/process/*} 下的后台 controller 写方法必须挂 {@link OperLog}，漏挂即红。
 * {@code IndexController} 是登录/续期/退出的传输端点，{@code ProcessController} 是审批办事面
 * （写动作记在审批账本，ADR 0054），两者均不是操作日志材料，按类显式排除。
 *
 * <p>知识库（#393/#394）原先只纳空间页，文档与附件写落在办事面 {@code /admin/kb/work} 上、
 * 图片是编辑器分片写，两者按子树豁免；空间页仍是唯一需要记日志的知识库后台写。
 *
 * <p>扫描整个 {@code com.lautung.lingshu.oa} 的 {@code @RestController}（含依赖 jar），不是维护一份
 * 名单：新后台模块落地时，漏注解会在本用例里指名到 controller#method。
 * {@code @RequestMapping} 未限定 method 时匹配所有 HTTP 动词（含写请求），同样按写映射纳入扫描。
 */
class OperLogCoverageTest {

    private static final List<String> BACKOFFICE_PREFIXES = List.of(
            "/admin/system", "/admin/monitor", "/admin/attendance", "/admin/hr", "/admin/expense",
            "/admin/schedule", "/admin/kb", "/admin/process");

    /**
     * 办事面（登录即有、构造上只读本人）的写动作不记操作日志（ADR 0054：办事与审批的
     * 写动作不重复记）。考勤/日程会议/知识库把办事端点收在 {@code /admin/<域>/my} 或
     * {@code /admin/kb/work} 下，与后台页共用域前缀，这里按子树豁免。
     *
     * <p>{@code /admin/kb/images} 是正文内嵌图的上传/读取分片写，也属编辑器内部动作。
     */
    private static final List<String> PERSONAL_PREFIXES =
            List.of("/admin/attendance/my", "/admin/expense/my", "/admin/schedule/my",
                    "/admin/kb/work", "/admin/kb/images");

    /**
     * 与后台配置共用路径前缀、但不属于操作日志采集范围的非后台 controller（按类精确豁免）：
     * {@link IndexController} 是登录/续期/退出/注册与识别端点；{@link ProcessController} 是
     * 审批办事面（{@code /admin/process} 下的发起/审批/撤回/催办/转办/加签，ADR 0054 明确不记）。
     */
    private static final Set<Class<?>> EXCLUDED_CONTROLLERS =
            Set.of(IndexController.class, ProcessController.class);

    @Test
    void everyBackofficeWriteMethodDeclaresOperLog() throws ClassNotFoundException {
        ScanResult result = scanOperLogCoverage(backofficeControllers());

        assertTrue(result.scannedWriteMethods() >= 14,
                "后台写方法扫描结果异常，只看到 " + result.scannedWriteMethods() + " 个——守卫没有落在路径上");
        assertTrue(result.missingOperLog().isEmpty(), "后台写方法缺少 @OperLog: " + result.missingOperLog());
    }

    /**
     * 反向自证（#527）：注入缺 {@link OperLog} 的写方法、无 method 的 {@code @RequestMapping}
     * 与已挂注解/只读对照，扫描器必须指名违规方法且不误报。样本不挂 {@code @RestController}，
     * 不会被生产扫描当真实 controller 捡到。
     */
    @Test
    void scannerFlagsInjectedMissingOperLog() throws NoSuchMethodException {
        assertTrue(isBackofficeController(InjectedMissingOperLogController.class));
        assertTrue(isWriteMapping(
                InjectedMissingOperLogController.class.getDeclaredMethod("emptyMethodRequestMapping")),
                "无 method 的 @RequestMapping 匹配写请求，必须按写映射扫描");

        ScanResult result = scanOperLogCoverage(List.of(InjectedMissingOperLogController.class));

        assertEquals(3, result.scannedWriteMethods());
        assertEquals(Set.of(
                        "InjectedMissingOperLogController#missingWrite",
                        "InjectedMissingOperLogController#emptyMethodRequestMapping"),
                Set.copyOf(result.missingOperLog()));
        assertFalse(isWriteMapping(
                InjectedMissingOperLogController.class.getDeclaredMethod("readOnly")));
    }

    /**
     * 反向自证（#530）：没有类级 {@code @RequestMapping}、只在方法级写完整 {@code /admin/...}
     * 路径的 controller 也必须被纳入扫描；非后台路径、个人办事子树与精确豁免类不误报。
     */
    @Test
    void scannerFlagsMethodLevelAdminController() {
        assertTrue(isBackofficeController(InjectedMethodLevelAdminController.class));
        assertFalse(isBackofficeController(InjectedBusinessOnlyController.class));

        ScanResult result = scanOperLogCoverage(List.of(InjectedMethodLevelAdminController.class));

        assertEquals(3, result.scannedWriteMethods());
        assertEquals(Set.of(
                        "InjectedMethodLevelAdminController#missingWrite",
                        "InjectedMethodLevelAdminController#emptyMethodRequestMapping"),
                Set.copyOf(result.missingOperLog()));

        ScanResult excluded = scanOperLogCoverage(List.of(ProcessController.class, IndexController.class));
        assertEquals(new ScanResult(0, List.of()), excluded);
    }

    private static List<Class<?>> backofficeControllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class, true, true));
        Set<BeanDefinition> candidates = scanner.findCandidateComponents("com.lautung.lingshu.oa");

        List<Class<?>> controllers = new ArrayList<>();
        for (BeanDefinition candidate : candidates) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            if (isBackofficeController(type)) {
                controllers.add(type);
            }
        }
        return controllers;
    }

    private static boolean isBackofficeController(Class<?> controller) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        if (mapping != null) {
            boolean anyBackoffice = Arrays.stream(mapping.path())
                    .anyMatch(path -> matchesAnyPrefix(path, BACKOFFICE_PREFIXES));
            boolean anyPersonal = Arrays.stream(mapping.path())
                    .anyMatch(path -> matchesAnyPrefix(path, PERSONAL_PREFIXES));
            if (anyBackoffice && !anyPersonal) {
                return true;
            }
        }
        // 没有类级 @RequestMapping（或类级前缀本身不在后台域）时，方法级完整 /admin/... 路径
        // 同样是后台路由：按方法级有效路径发现 controller，否则这类 controller 会整类漏扫（#530）。
        for (Method method : controller.getDeclaredMethods()) {
            if (isBackofficeRoute(controller, method)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBackofficeRoute(Class<?> controller, Method method) {
        for (String path : effectivePaths(controller, method)) {
            if (matchesAnyPrefix(path, BACKOFFICE_PREFIXES)
                    && !matchesAnyPrefix(path, PERSONAL_PREFIXES)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAnyPrefix(String path, List<String> prefixes) {
        String normalized = normalizePath(path);
        return prefixes.stream()
                .anyMatch(prefix -> normalized.equals(prefix) || normalized.startsWith(prefix + "/"));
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

    static ScanResult scanOperLogCoverage(List<Class<?>> controllers) {
        List<String> missing = new ArrayList<>();
        int scannedWriteMethods = 0;
        for (Class<?> controller : controllers) {
            if (EXCLUDED_CONTROLLERS.contains(controller) || !isBackofficeController(controller)) {
                continue;
            }
            for (Method method : controller.getDeclaredMethods()) {
                if (!isWriteMapping(method) || !isBackofficeRoute(controller, method)) {
                    continue;
                }
                scannedWriteMethods++;
                if (!method.isAnnotationPresent(OperLog.class)) {
                    missing.add(controller.getSimpleName() + "#" + method.getName());
                }
            }
        }
        return new ScanResult(scannedWriteMethods, missing);
    }

    static boolean isWriteMapping(Method method) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping == null) {
            return false;
        }
        RequestMethod[] methods = mapping.method();
        if (methods.length == 0) {
            // 未限定 method 的 @RequestMapping 匹配所有 HTTP 动词（含写请求），按写映射纳入扫描。
            return true;
        }
        return Arrays.stream(methods).anyMatch(requestMethod ->
                requestMethod == RequestMethod.POST
                        || requestMethod == RequestMethod.PUT
                        || requestMethod == RequestMethod.DELETE);
    }

    record ScanResult(int scannedWriteMethods, List<String> missingOperLog) {
    }

    @RequestMapping("/admin/process/probe")
    static class InjectedMissingOperLogController {

        @PostMapping("/missing")
        void missingWrite() {
        }

        @RequestMapping("/empty-method")
        void emptyMethodRequestMapping() {
        }

        @OperLog(title = "探针·新增", businessType = BusinessType.CREATE)
        @PostMapping("/logged")
        void loggedWrite() {
        }

        @GetMapping("/read")
        void readOnly() {
        }
    }

    static class InjectedMethodLevelAdminController {

        @PostMapping("/admin/process/probe/missing")
        void missingWrite() {
        }

        @RequestMapping("/admin/process/probe/empty-method")
        void emptyMethodRequestMapping() {
        }

        @OperLog(title = "探针·新增", businessType = BusinessType.CREATE)
        @PostMapping("/admin/process/probe/logged")
        void loggedWrite() {
        }

        @GetMapping("/admin/process/probe/read")
        void readOnly() {
        }

        @PostMapping("/admin/attendance/my/punch")
        void personalWrite() {
        }

        @PostMapping("/business/probe/missing")
        void businessWrite() {
        }
    }

    static class InjectedBusinessOnlyController {

        @PostMapping("/business/probe/missing")
        void missingWrite() {
        }
    }
}
