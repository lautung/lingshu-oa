package com.lautung.lingshu.oa.audit;

import com.lautung.lingshu.oa.framework.operlog.OperLog;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采集守卫（ADR 0054）：{@code /admin/system/*}、{@code /admin/monitor/*}、{@code /admin/attendance/*}、
 * {@code /admin/hr/*}、{@code /admin/expense/*}、{@code /admin/schedule/*} 与 {@code /admin/kb/*}
 * 下的后台 controller 写方法必须挂 {@link OperLog}，漏挂即红。
 * {@code IndexController} 是登录/续期/退出的传输端点，不是操作日志材料，显式排除。
 *
 * <p>知识库（#393/#394）原先只纳空间页，文档与附件写落在办事面 {@code /admin/kb/work} 上、
 * 图片是编辑器分片写，两者按子树豁免；空间页仍是唯一需要记日志的知识库后台写。
 *
 * <p>扫描整个 {@code com.lautung.lingshu.oa} 的 {@code @RestController}（含依赖 jar），不是维护一份
 * 名单：新后台模块落地时，漏注解会在本用例里指名到 controller#method。
 */
class OperLogCoverageTest {

    private static final List<String> BACKOFFICE_PREFIXES = List.of(
            "/admin/system", "/admin/monitor", "/admin/attendance", "/admin/hr", "/admin/expense",
            "/admin/schedule", "/admin/kb");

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

    private static final String EXCLUDED_CONTROLLER = "IndexController";

    @Test
    void everyBackofficeWriteMethodDeclaresOperLog() throws ClassNotFoundException {
        List<String> missing = new ArrayList<>();
        int scannedWriteMethods = 0;

        for (Class<?> controller : backofficeControllers()) {
            if (EXCLUDED_CONTROLLER.equals(controller.getSimpleName())) {
                continue;
            }
            for (Method method : controller.getDeclaredMethods()) {
                if (!isWriteMapping(method)) {
                    continue;
                }
                scannedWriteMethods++;
                if (!method.isAnnotationPresent(OperLog.class)) {
                    missing.add(controller.getSimpleName() + "#" + method.getName());
                }
            }
        }

        assertTrue(scannedWriteMethods >= 14,
                "后台写方法扫描结果异常，只看到 " + scannedWriteMethods + " 个——守卫没有落在路径上");
        assertTrue(missing.isEmpty(), "后台写方法缺少 @OperLog: " + missing);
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
        if (mapping == null) {
            return false;
        }
        return Arrays.stream(mapping.path())
                .anyMatch(path -> BACKOFFICE_PREFIXES.stream()
                        .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/")))
                && Arrays.stream(mapping.path())
                .noneMatch(path -> PERSONAL_PREFIXES.stream()
                        .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/")));
    }

    private static boolean isWriteMapping(Method method) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping == null) {
            return false;
        }
        return Arrays.stream(mapping.method()).anyMatch(requestMethod ->
                requestMethod == RequestMethod.POST
                        || requestMethod == RequestMethod.PUT
                        || requestMethod == RequestMethod.DELETE);
    }
}
