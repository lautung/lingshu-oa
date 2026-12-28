package com.lautung.lingshu.oa.auth.controller;

import com.lautung.lingshu.oa.auth.grant.BackofficeGrant;
import com.lautung.lingshu.oa.auth.register.RegisterAttemptLimiter;
import com.lautung.lingshu.oa.auth.service.AuthSessionService;
import com.lautung.lingshu.oa.auth.service.ProfileService;
import com.lautung.lingshu.oa.auth.service.SysRoleService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.common.result.AuthFailureSemantics;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.common.validation.ValidationMessages;
import com.lautung.lingshu.oa.config.service.ConfigReader;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.security.address.ClientAddressResolver;
import com.lautung.lingshu.oa.security.cache.PermissionCacheKey;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.login.LoginAudit;
import com.lautung.lingshu.oa.security.login.LoginEvent;
import com.lautung.lingshu.oa.security.login.LoginEventKind;
import com.lautung.lingshu.oa.security.login.LoginEventType;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.response.AuthenticationRejections;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.vo.system.BackofficeMenuVo;
import com.lautung.lingshu.oa.vo.system.LoginVo;
import com.lautung.lingshu.oa.vo.system.OpenSafeVo;
import com.lautung.lingshu.oa.vo.system.RefreshTokenVo;
import com.lautung.lingshu.oa.vo.system.RegisterVo;
import com.lautung.lingshu.oa.vo.system.VerifyPasswordVo;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Tag(name = "后台登录管理")
@RestController
@RequestMapping("/admin/system/index")
public class IndexController {

    /** 注册开关的参数键（V127 种子为 false）；真正取值走 config 的只读端口（ADR 0062）。 */
    static final String REGISTER_SWITCH_KEY = "sys.account.registerUser";
    static final String REGISTER_CLOSED_MESSAGE = "注册未开放";
    static final String REGISTER_TOO_FREQUENT_MESSAGE = "注册尝试过于频繁，请稍后再试";
    static final String REGISTER_PASSWORD_MISMATCH_MESSAGE = "两次输入的密码不一致";
    static final String REGISTER_SUCCESS_MESSAGE = "注册成功";

    private static final String LOGIN_INVALID_INPUT_MESSAGE = "请输入用户名和密码";

    @Autowired
    private AuthSessionService authSessionService;

    @Autowired
    private SysUserService sysUserService;

    @Autowired
    private SysRoleService sysRoleService;

    @Autowired
    private BackofficeGrant backofficeGrant;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    @Autowired
    private TokenSessionService tokenSessionService;

    @Autowired
    private PasswordCodec passwordCodec;

    @Autowired
    private ConfigReader configReader;

    @Autowired
    private LoginAudit loginAudit;

    @Autowired
    private Validator validator;

    @Autowired
    private RegisterAttemptLimiter registerAttemptLimiter;

    @Autowired
    private ClientAddressResolver clientAddressResolver;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 登录认证（#352 切至 Sa-Token 双令牌）：沿用入参校验（不入限流）、来源解析、失败限流、
     * 历史 MD5 透明升级至 BCrypt、停用态判定（401 + 209）与登录审计（ADR 0023/0054/0064）。
     */
    @PostMapping("login")
    public ResponseEntity<Result> login(HttpServletRequest request) {
        LoginVo loginVo;
        try {
            loginVo = objectMapper.readValue(request.getInputStream(), LoginVo.class);
            if (loginVo == null) {
                loginVo = new LoginVo();
            }
        } catch (IOException | JacksonException e) {
            return AuthenticationRejections.entity(
                    AuthFailureSemantics.INVALID_TOKEN, LOGIN_INVALID_INPUT_MESSAGE);
        }

        String loginFieldError = loginFieldMessage(loginVo);
        if (loginFieldError != null) {
            return AuthenticationRejections.entity(AuthFailureSemantics.INVALID_TOKEN, loginFieldError);
        }

        AuthSessionService.AuthOutcome outcome = authSessionService.login(
                loginVo.getUsername(),
                loginVo.getPassword(),
                clientAddressResolver.resolve(request),
                request.getHeader("User-Agent"));
        return toAuthResponse(outcome);
    }

    private String loginFieldMessage(LoginVo loginVo) {
        Set<ConstraintViolation<LoginVo>> violations = validator.validate(loginVo);
        if (violations.isEmpty()) {
            return null;
        }
        return ValidationMessages.join(violations.stream()
                .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
                .map(ConstraintViolation::getMessage)
                .toList());
    }

    /**
     * 注册开关的匿名探测（#253）：登录页据此决定是否显示注册入口，注册页据此决定整页状态。
     * 只回一个布尔，不泄漏参数表。
     */
    @GetMapping("register/switch")
    public Result registerSwitch() {
        return Result.ok(Map.of("enabled", configReader.getBoolean(REGISTER_SWITCH_KEY, false)));
    }

    /**
     * 匿名注册（#253，ADR 0062）：开关关闭 → 201「注册未开放」；按来源 5 次/分钟（独立键前缀，
     * 不进登录失败限流）；字段校验、确认密码与用户名唯一都落在此处。新用户 status 正常、
     * 零后台角色、无部门；成功/失败各写一条 {@code event=register} 的登录日志，不自动登录。
     *
     * <p>校验放在 controller 而不是 {@code @Valid}，是为了让每次失败都能在写审计行之后再
     * 以命名 201 拒绝（校验先于业务规则，ADR 0033/0034）。被限流挡下的尝试只留应用日志，
     * 不落库（ADR 0054 的写放大边界）。
     */
    @PostMapping("register")
    public Result register(HttpServletRequest request,
                           @RequestBody(required = false) RegisterVo registerVo) {
        RegisterVo form = registerVo == null ? new RegisterVo() : registerVo;
        String sourceAddress = clientAddressResolver.resolve(request);
        String userAgent = request.getHeader("User-Agent");
        String username = form.getUsername() == null ? null : form.getUsername().trim();

        // 限流先于开关：关闭态也会写审计行，没有计数就会被刷成写放大面（ADR 0054）。
        if (!registerAttemptLimiter.tryAcquire(sourceAddress)) {
            loginAudit.recordLogOnly(new LoginEvent(
                    LoginEventType.FAILURE, username, sourceAddress, userAgent,
                    REGISTER_TOO_FREQUENT_MESSAGE, LoginEventKind.REGISTER));
            throw new BusinessException(201, REGISTER_TOO_FREQUENT_MESSAGE);
        }
        if (!configReader.getBoolean(REGISTER_SWITCH_KEY, false)) {
            throw registerFailure(username, sourceAddress, userAgent, REGISTER_CLOSED_MESSAGE);
        }

        String fieldMessage = fieldMessage(form);
        if (fieldMessage != null) {
            throw registerFailure(username, sourceAddress, userAgent, fieldMessage);
        }
        if (!form.getPassword().equals(form.getConfirm())) {
            throw registerFailure(username, sourceAddress, userAgent, REGISTER_PASSWORD_MISMATCH_MESSAGE);
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword(passwordCodec.encode(form.getPassword()));
        user.setName(form.getName().trim());
        user.setPhone(StringUtils.hasText(form.getPhone()) ? form.getPhone().trim() : null);
        user.setStatus(1);
        // 零角色、无部门是默认值：注册路径不碰 sys_user_role / dept_id，后台权限必须管理员授予。
        boolean saved;
        try {
            saved = sysUserService.save(user);
        } catch (BusinessException conflict) {
            // ADR 0042 的命名拒绝（查重命中或唯一索引翻译）原样成为 201 文案。
            throw registerFailure(username, sourceAddress, userAgent, conflict.getMsg());
        }
        if (!saved) {
            throw registerFailure(username, sourceAddress, userAgent, "注册失败");
        }

        loginAudit.record(new LoginEvent(
                LoginEventType.SUCCESS, username, sourceAddress, userAgent,
                REGISTER_SUCCESS_MESSAGE, LoginEventKind.REGISTER));
        return Result.ok();
    }

    /** 先写 {@code event=register} 的失败行，再返回一个命名 201 给调用点抛出。 */
    private BusinessException registerFailure(
            String username, String sourceAddress, String userAgent, String message) {
        loginAudit.record(new LoginEvent(
                LoginEventType.FAILURE, username, sourceAddress, userAgent,
                message, LoginEventKind.REGISTER));
        return new BusinessException(201, message);
    }

    private String fieldMessage(RegisterVo form) {
        Set<ConstraintViolation<RegisterVo>> violations = validator.validate(form);
        if (violations.isEmpty()) {
            return null;
        }
        return ValidationMessages.join(violations.stream()
                .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
                .map(ConstraintViolation::getMessage)
                .toList());
    }

    @GetMapping("info")
    public Result info() {
        // /info 不是匿名路径：过滤器已完成会话核验并设置了当前用户（#173），这里不再重解析令牌。
        Long userId = LoginUserInfoHelper.getUserId();
        SysUser sysUser = sysUserService.getById(userId);
        BackofficeGrant.Snapshot grant = backofficeGrant.snapshot(userId);
        List<BackofficeMenuVo> menus = grant.menus().stream()
                .map(entry -> new BackofficeMenuVo(
                        entry.path(),
                        entry.parentPath(),
                        entry.title(),
                        entry.type(),
                        entry.hidden(),
                        entry.sort(),
                        entry.icon()))
                .collect(Collectors.toList());
        List<String> permissions = List.copyOf(grant.permissions());
        refreshCachedAuthorities(sysUser.getUsername(), permissions);

        Map<String, Object> map = new HashMap<>();
        // 当前用户 id 供办事详情按身份过滤转办/加签候选，不按显示姓名猜测（#526）。
        map.put("userId", userId);
        map.put("roles", sysRoleService.findRoleCodesByUserId(userId));
        map.put("name", sysUser.getName());
        // 头像走已认证同源二进制端点（#254），空串由客户端默认图兜底；
        // 不再下发第三方占位图（#139 CSP）。
        map.put("avatar", ProfileService.avatarUrl(sysUser));
        map.put("permissions", permissions);
        map.put("menus", menus);
        // ADR 0058 的小扩展（ADR 0060）：客户端据此标出本机会话；不改既有三段。
        map.put("sessionId", LoginUserInfoHelper.getSessionId());
        return Result.ok(map);
    }

    /**
     * 锁屏解锁（#255）：已认证会话只校验当前用户的密码。错误口令是业务失败（200 + 201），
     * 不是登录失败——不计入 LoginAttemptLimiter、不写审计、不签发令牌、不改会话。
     */
    @PostMapping("verifyPassword")
    public Result verifyPassword(@Valid @RequestBody VerifyPasswordVo verifyPasswordVo) {
        SysUser sysUser = sysUserService.getById(LoginUserInfoHelper.getUserId());
        if (sysUser == null || !passwordCodec.matches(verifyPasswordVo.getPassword(), sysUser.getPassword())) {
            throw new BusinessException(201, "密码错误");
        }
        return Result.ok();
    }

    /**
     * 敏感操作二级认证（#354）：校验当前用户密码并在当前会话开启 Sa-Token 二级认证窗口；
     * 错密走业务 201 且不计入登录限流与登录审计。
     */
    @PostMapping("openSafe")
    public Result openSafe(@Valid @RequestBody OpenSafeVo openSafeVo) {
        SysUser sysUser = sysUserService.getById(LoginUserInfoHelper.getUserId());
        if (sysUser == null || !passwordCodec.matches(openSafeVo.getPassword(), sysUser.getPassword())) {
            throw new BusinessException(201, "密码错误");
        }
        String resolvedService = tokenSessionService.openSafe(
                openSafeVo.getService(),
                TokenSessionService.DEFAULT_SAFE_TIMEOUT_SECONDS);
        return Result.ok(Map.of("safe", true, "service", resolvedService));
    }

    /**
     * 查询当前会话是否已通过指定业务的二级认证（#354）。
     */
    @GetMapping("isSafe")
    public Result isSafe(@RequestParam(required = false) String service) {
        String resolvedService = TokenSessionService.normalizeSafeService(service);
        return Result.ok(Map.of(
                "safe", tokenSessionService.isSafe(resolvedService),
                "service", resolvedService));
    }

    /**
     * Anonymous on purpose: an idle client's access token may already be expired, and refusing
     * that request would leave its still-valid refresh token usable. The client turns in both,
     * and any token that parses revokes the session it belongs to.
     */
    @PostMapping("logout")
    public Result logout(
            HttpServletRequest request,
            @RequestBody(required = false) RefreshTokenVo refreshTokenVo) {
        tokenSessionService.logout(
                request.getHeader("token"),
                refreshTokenVo == null ? null : refreshTokenVo.getRefreshToken());
        return Result.ok();
    }

    /**
     * Anonymous on purpose: the access token that would carry the user here may already be
     * expired — the refresh token is the credential. Its absence or failure is an authentication
     * failure, so rejections join the filter family at HTTP 401 + code 208/209 (#155) instead of
     * the 200-envelope business failures other endpoints return.
     */
    @PostMapping("refresh")
    public ResponseEntity<Result> refresh(@RequestBody(required = false) RefreshTokenVo refreshTokenVo) {
        String refreshToken = refreshTokenVo == null ? null : refreshTokenVo.getRefreshToken();
        return toAuthResponse(authSessionService.refresh(refreshToken));
    }

    private static ResponseEntity<Result> toAuthResponse(AuthSessionService.AuthOutcome outcome) {
        return switch (outcome) {
            case AuthSessionService.AuthOutcome.Success success -> {
                Map<String, Object> tokenMap = new HashMap<>();
                tokenMap.put("token", success.tokenPair().token());
                // Keep the refresh token's original 7-day expiry instead of extending it on each refresh.
                tokenMap.put("refreshToken", success.tokenPair().refreshToken());
                yield ResponseEntity.ok(Result.ok(tokenMap));
            }
            case AuthSessionService.AuthOutcome.Failure failure -> failure.messageOverride() == null
                    ? AuthenticationRejections.entity(failure.failure())
                    : AuthenticationRejections.entity(failure.failure(), failure.messageOverride());
        };
    }

    private void refreshCachedAuthorities(String username, List<String> permsList) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        List<Map<String, String>> authorities = permsList.stream()
                .filter(StringUtils::hasText)
                .map(perm -> Map.of("authority", perm.trim()))
                .collect(Collectors.toList());
        // 权限缓存键唯一构造点（#237/#476，ADR 0060）：所有写操作严格收敛在 perm:cache:<username>
        // 命名空间内，不再按裸 username 删键，防止构造用户名触达任意 Redis 键。
        redisTemplate.opsForValue().set(PermissionCacheKey.of(username),
                objectMapper.writeValueAsString(authorities));
    }
}
