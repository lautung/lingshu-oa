package com.lautung.lingshu.oa.audit.aspect;

import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.service.OperLogWriter;
import com.lautung.lingshu.oa.audit.support.AuditText;
import com.lautung.lingshu.oa.audit.support.OperParamSanitizer;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.observability.SensitiveDataMasker;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.security.address.ClientAddressResolver;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * {@link OperLog} 的采集切面（ADR 0054）。
 *
 * <p>只包住真正进入方法体的调用：{@code @Valid} 失败发生在 MVC 参数解析期、{@code @BackofficeCheck}
 * 的 205 与 {@code @SafeCheck} 的 210 发生在方法级安全 AOP 切面，三者都在本切面之前。为此
 * {@code @Order} 必须大于 {@code BackofficeAuthorizeAspect.ORDER}（200）与
 * {@code SafeAuthorizeAspect.ORDER}（210，值越小越外层），否则被拒绝的调用也会留下审计行。
 *
 * <p>成功判定看信封：正常返回且 {@code Result.code == 200} 为成功；非 200 的 Result 或抛异常
 * 为失败，失败行同样记 {@code oper_param}（排障要看到尝试了什么）。同步落库，写失败只 WARN。
 */
@Aspect
@Component
@Order(OperLogAspect.ORDER)
public class OperLogAspect {

    /** 大于方法级安全切面（@BackofficeCheck 200 / @SafeCheck 210），保证切面在门禁与二级认证之内。 */
    public static final int ORDER = 1000;

    private static final Logger log = LoggerFactory.getLogger(OperLogAspect.class);

    private static final int SUCCESS_CODE = 200;

    private static final int TITLE_LIMIT = 100;

    private static final int METHOD_LIMIT = 200;

    private static final int URL_LIMIT = 255;

    private final OperLogWriter writer;

    private final OperParamSanitizer sanitizer;

    private final ClientAddressResolver clientAddressResolver;

    public OperLogAspect(OperLogWriter writer, OperParamSanitizer sanitizer,
                         ClientAddressResolver clientAddressResolver) {
        this.writer = writer;
        this.sanitizer = sanitizer;
        this.clientAddressResolver = clientAddressResolver;
    }

    @Around("@annotation(operLog)")
    public Object record(ProceedingJoinPoint joinPoint, OperLog operLog) throws Throwable {
        long startedAt = System.currentTimeMillis();
        SysOperLog entry = newEntry(joinPoint, operLog);

        Object result;
        try {
            result = joinPoint.proceed();
        } catch (Throwable error) {
            entry.setStatus(SysOperLog.STATUS_FAILURE);
            entry.setErrorMsg(maskAndTruncate(describe(error), OperParamSanitizer.ERROR_MSG_LIMIT));
            entry.setCostTime(System.currentTimeMillis() - startedAt);
            persist(entry);
            throw error;
        }

        entry.setCostTime(System.currentTimeMillis() - startedAt);
        judge(entry, result);
        persist(entry);
        return result;
    }

    private SysOperLog newEntry(ProceedingJoinPoint joinPoint, OperLog operLog) {
        SysOperLog entry = new SysOperLog();
        entry.setTitle(AuditText.truncate(operLog.title(), TITLE_LIMIT));
        entry.setBusinessType(operLog.businessType().getCode());
        entry.setMethod(AuditText.truncate(
                joinPoint.getSignature().getDeclaringTypeName() + "#" + joinPoint.getSignature().getName(),
                METHOD_LIMIT));
        entry.setOperParam(sanitizer.sanitize(joinPoint.getArgs(), parameterNames(joinPoint)));
        entry.setOperId(LoginUserInfoHelper.getUserId());
        entry.setOperName(LoginUserInfoHelper.getUsername());
        fillRequest(entry);
        return entry;
    }

    /** 参数名来自编译期 {@code -parameters}（Boot parent 已开），裸密码参数靠它打码。 */
    private static String[] parameterNames(ProceedingJoinPoint joinPoint) {
        return joinPoint.getSignature() instanceof MethodSignature signature
                ? signature.getParameterNames()
                : null;
    }

    private void fillRequest(SysOperLog entry) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return;
        }
        HttpServletRequest request = attributes.getRequest();
        entry.setRequestMethod(request.getMethod());
        entry.setOperUrl(AuditText.truncate(request.getRequestURI(), URL_LIMIT));
        entry.setOperIp(clientAddressResolver.resolve(request));
    }

    private void judge(SysOperLog entry, Object result) {
        if (result instanceof Result<?> envelope) {
            Integer code = envelope.getCode();
            entry.setResultCode(code);
            entry.setResultMessage(maskAndTruncate(
                    envelope.getMessage(), OperParamSanitizer.RESULT_MESSAGE_LIMIT));
            entry.setStatus(code != null && code == SUCCESS_CODE
                    ? SysOperLog.STATUS_SUCCESS
                    : SysOperLog.STATUS_FAILURE);
            return;
        }
        // 带注解的方法目前都返回 Result；非 Result 的正常返回按成功记，不臆造业务码。
        entry.setStatus(SysOperLog.STATUS_SUCCESS);
    }

    private void persist(SysOperLog entry) {
        try {
            writer.write(entry);
        } catch (RuntimeException e) {
            // 落库是旁路：写失败不能把已成功的响应变成异常（ADR 0054）。
            log.warn("Operation log persistence skipped for {}", entry.getMethod(), e);
        }
    }

    private static String maskAndTruncate(String message, int limit) {
        return AuditText.truncate(SensitiveDataMasker.maskText(message), limit);
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank()
                ? error.getClass().getSimpleName()
                : error.getClass().getSimpleName() + ": " + message;
    }
}
