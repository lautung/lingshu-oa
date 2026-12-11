# 认证授权底座迁移至 Sa-Token 双令牌体系与 Hutool 工具链

2026-12-04 将后端安全底座从 Spring Security 7 + 自研无状态 JWT（jjwt）整体迁移至 **Sa-Token 1.46.0（`sa-token-spring-boot4-starter` + `sa-token-redis-template` + `SaJsonTemplateForJackson3`）+ Hutool 5.8.48（`hutool-crypto`）**（#346–#354），在保留客户端认证协议（`token` 请求头、非轮换 7 天 Refresh Token、HTTP 401 + 208/209/210 信封与 205 后台门禁）的同时，收口每请求查库、补齐原生同端互斥/强退/临时封禁与二级认证能力。

本文档明确对既有安全相关 ADR（[ADR 0029](0029-改密作废该用户全部会话.md)、[ADR 0037](0037-refresh失败按认证家族返回401与208.md)、[ADR 0044](0044-会话核验收成一个module且401写出收进一处.md)、[ADR 0052](0052-权限模型收成页面按钮点与数据范围三层.md)、[ADR 0056](0056-权限底座落地为组织表菜单012与单方法gate.md)、[ADR 0060](0060-系统监控收成一个模块且在线会话用Redis登记actuator不外扩.md)）的**替代、修订与保留边界**。

## 决定

### 1. 有状态双令牌与 Redis 会话模型

- **Access Token（2 小时）**：由 `StpUtil` 签发 UUID 风格令牌（`sa-token.is-share: false`、`is-concurrent: true` 默认允许多端，可按需切同端互斥或限制登录数）；请求仅从 `token` 请求头读取（不读 Cookie/Body）。会话元数据（`sessionId`、`refreshToken`、`username`、`name`、`ip`、`userAgent`、`browser`、`os`、`loginTime`、`lastActive`、`lastTouchAt`）写入原生 `SaSession`（TokenSession）。
- **Refresh Token（7 天固定、不轮换）**：由带索引 `SaTempUtil.createToken(userId, 7d, true)` 签发，并与 Access Token 在 `TokenSessionService` 中建立双向配对（TokenSession 存 `refreshToken`，`satoken:refresh-pair:<refreshToken>` 存反向索引与会话快照）。
  - 续期（`POST /admin/system/index/refresh`）仍仅签发新 Access Token、保留原 Refresh Token 及其剩余 TTL，并在 `SaTokenSessionListener` 中以 `KEY_ROTATED` 标记防止轮换旧 Access Token 时误删配对 Refresh Token。
  - 单端退出（`POST /admin/system/index/logout`）、在线强退（`forceLogout` → `StpUtil.kickoutByTokenValue`）与同端互斥顶号（`StpUtil.replaced`）均同步销毁配对 Refresh Token；改密/重置密码通过 `TokenSessionService.invalidateAllForUser(userId)`（`StpUtil.logout(userId)` + 清理 `SaTempUtil.getTempTokenList(userId)`）立即作废全端双令牌。
- **Jackson 3 序列化**：使用 `sa-token-redis-template`（`StringRedisTemplate`）配合 `sa-token-spring-boot4-starter` 自带的 `sa-token-jackson3`（`SaJsonTemplateForJackson3`），不引入会拉入 Jackson 2 的 `sa-token-redis-jackson`。

### 2. 无库请求核验与认证过滤器链

- **移除 `spring-security-*` 与 `jjwt`**：认证主链收进 `SaTokenSecurityConfig` 与 `SaTokenAuthFilter`（Order 0）；方法级授权与二级认证由自定义 AOP 切面承担。
- **请求路径核验**：`SaTokenAuthFilter` 放行 `PublicApiPaths.permitsAnonymous(method, uri)`；其余请求执行 `StpUtil.checkLogin()` + `StpUtil.checkDisable(loginId)`，不回查 `sys_user` 表（仅登录与 `/refresh` 查库核验账号最新状态），并按 60 秒节流刷新 TokenSession 的 `lastActive`（保持原 TTL 不续期）。
- **密码编码端口**：`PasswordCodec`（`HutoolBcryptPasswordCodec`）替代 `org.springframework.security.crypto.password.PasswordEncoder`，内部使用 Hutool `BCrypt` 与 `DigestUtil.md5Hex`；保留登录/锁屏校验对历史 32 位 MD5 哈希的只读兼容及登录成功后的透明升级写回，不修改数据库密码格式也不清洗历史数据。

### 3. 自定义 AOP 门禁与敏感操作二级认证（`checkSafe`）

- **后台权限门禁**：以 `@BackofficeCheck` + `BackofficeAuthorizeAspect`（`@Order(200)`）替代 `@PreAuthorize("@backofficeGate.isAllowed(...)")`，保持三层权限模型（页面绝对路径授权闭包 + 按钮权限标识 + `DataScopeProvider` 五档数据范围）与 `HTTP 200 + code=205`（「没有操作权限」）拒绝语义完全不变。
- **敏感操作二级认证**：新增 `@SafeCheck` + `SafeAuthorizeAspect`（`@Order(210)`），`IndexController` 暴露已认证端点 `POST /admin/system/index/openSafe`（校验当前用户密码，错密业务 201 不入登录限流，通过后 `StpUtil.openSafe(service, 120s)`）与 `GET /admin/system/index/isSafe`。
- **冻结拦截顺位**：`SaTokenAuthFilter`（401 + 208/209）→ MVC `@Valid` 参数校验（200 + 201）→ `@BackofficeCheck`（Order 200，200 + 205）→ `@SafeCheck`（Order 210，200 + 210）→ `OperLogAspect`（Order 1000）。未通过授权或二级认证的写请求不会进入 `OperLogAspect`，保证 `sys_oper_log` 零脏记录。

### 3.1 接线范围与扩展（2026-12-11 修订，#415 收口）

本 ADR 初版只建成了二级认证的**两端**——切面 `SafeAuthorizeAspect` + 端点 `openSafe`/`isSafe`
——但**没有任何产品端点带 `@SafeCheck`**，客户端 `openSafe()` 也零调用方，于是 210 永不下发、
`SafeAuthRequestFailure` 永不产生，整条链路是死代码。2026-12-11 起把它接到第一个真实端点：

- **第一个接线点**：`SysUserController#resetPassword` 加 `@SafeCheck("resetPwd")`。选它的理由：
  它改的是别人的登录凭证、误操作代价高，且不像「停用」那样可逆，适合要求操作者现场再验一次身份。
  service 名 `resetPwd` 与按钮点 `system:user:resetPwd` 对齐，客户端据此弹窗与重放。
- **客户端闭环**：`Recognition` 装配时注册 `onSafeAuthRequired` → 弹窗（`request/SafeAuthDialog.vue`）
  收集当前密码 → `openSafe` → resolve(true) → transport **重放原请求**（与 208 续期重放同一套机制，
  都在 `processEnvelope` 内）。`_safeAuthRetried` 标记保证第二次 210 只抛出、不再循环弹窗。
- **为什么只接一个**：先证明这条链是活的、可测的。其余高危写操作按需同样加一行注解——`SafeCheck`
  是方法级注解，接线成本是一次注解 + 客户端无需改动（弹窗与重放是通用的）。**不要**再把端点建成
  却不加注解，那是初版留下死代码的成因。
- **测试锁**：`SysUserResetPasswordContractTest#requiresSafeAuthBeforeResetAndPassesAfterOpenSafe`
  （210 → openSafe → 200，且 210 不写库、不产操作日志）与 `#gateAndValidationRunBeforeSafeAuthOnReset`
  （201/205 先于 210）；安全侧 `SEC-AUTH-08` 在真实栈上覆盖同一链路。`@SafeCheck` 一旦从端点掉下来，
  这三处同时翻红。


### 4. 细分认证失效语义与客户端响应拦截

- **`AuthFailureSemantics`（`lingshu-oa-common`）** 统一映射 `SaTokenAuthFilter`、`IndexController` 与 `GlobalExceptionHandler` 的认证/二级认证拒绝（HTTP 401 + `code=208/209` 或 HTTP 200 + `code=210`）：
  - `208` 细分 `data.reason`：`BE_REPLACED`（「账号已在其他设备登录，当前会话已被顶下线」）、`KICK_OUT`（「当前会话已被管理员强制下线」）、`TOKEN_TIMEOUT` / `INVALID_TOKEN`（「认证失败」）。登录失败（不存在用户 vs 密码错误）保持同码同文案。
  - `209` 细分 `data.reason`：`ACCOUNT_DISABLED`（停用，`disableTime <= 0`，「账号已停用」）与 `ACCOUNT_BANNED`（临时封禁，`disableTime > 0`，「账号已被临时封禁」）。
  - `210`（`SAFE_AUTH_REQUIRED`）：`NotSafeException` 返回 `code=210`、`message="敏感操作需要二级认证"`、`data={ reason: "SAFE_AUTH_REQUIRED", service }`。
- **客户端统一拦截器（`web/src/request/`）**：
  - `isNonRenewableAuthFailure` 识别 `BE_REPLACED` / `KICK_OUT` 后直接跳过 `/refresh`（因配对 Refresh Token 已被服务端同步删除），立刻调用 `recognition.reject` 清理会话、提示精确文案并跳转登录页。
  - `209` 保持 `kind: 'disabled'`；`210` 映射为 `SafeAuthRequestFailure`（`kind: 'retryable'`, `businessCode: 210`, `safeService`），不清理登录态，支持可选 `onSafeAuthRequired` 引导回调，并在 `submission-outcome.ts` 中归类为 `'refused'`（写入前明确拒绝）。

## 对既有安全 ADR 的替代与边界

| 既有 ADR | 关系 | 变更与保留边界 |
|---|---|---|
| [ADR 0029](0029-改密作废该用户全部会话.md) | **部分替代** | 改密/重置密码全端失效改由 `TokenSessionService.invalidateAllForUser`（`StpUtil.logout(userId)` + 清理 `SaTempUtil` 索引）在会话层直接完成，不再于每次业务请求回查比较 `sys_user.token_version`；为保持零破坏性 DDL，保留 `sys_user.token_version` 列及原子 SQL 自增语义不变，历史 MD5 透明升级仍走 `updateById` 不触发全端登出。 |
| [ADR 0037](0037-refresh失败按认证家族返回401与208.md) | **修订沿用** | `POST /admin/system/index/refresh` 保持 HTTP 401 + 208/209 认证家族与畸形 JSON `200+201` 边界不变；内部核验切至 `SaTempUtil` + `StpUtil.isDisable` + `sys_user` 现值，并补充 `data.reason`（含 `ACCOUNT_BANNED`）。 |
| [ADR 0044](0044-会话核验收成一个module且401写出收进一处.md) | **部分替代** | 退役原 `SessionVerifier`（过滤器无库核验改由 `SaTokenAuthFilter` 调 `StpUtil.checkLogin/checkDisable`，续期核验由 `TokenSessionService` + `IndexController.refresh` 承担）；保留并扩展 `AuthenticationRejections` 作为 401 写出唯一出口，并与 `GlobalExceptionHandler` 共用 `AuthFailureSemantics`。 |
| [ADR 0052](0052-权限模型收成页面按钮点与数据范围三层.md) | **沿用修订实现** | 页面授权闭包、按钮权限点与数据范围三层模型及办事免后台授权语义完全不变；方法级执行载体从 Spring Security `@PreAuthorize` 迁至 `@BackofficeCheck` + `BackofficeAuthorizeAspect`。 |
| [ADR 0056](0056-权限底座落地为组织表菜单012与单方法gate.md) | **沿用修订实现** | 组织表、`sys_menu` 0/1/2、`BackofficeGrant` 与 `<module>:<entity>:<action>` 命名不变；控制器注解从 `@PreAuthorize("@backofficeGate.isAllowed(...)")` 收口为 `@BackofficeCheck(value, permission)`，并保持 `@Valid` 先于门禁与零操作日志不变量。 |
| [ADR 0060](0060-系统监控收成一个模块且在线会话用Redis登记actuator不外扩.md) | **部分替代** | `/actuator/health` 最小暴露、服务/数据/缓存/定时任务监控与 `perm:cache:*` 前缀不变；在线会话登记退役自研 `login:session:*` / `token:revoked:*`，改由 `TokenSessionService` 读取原生 Sa-Token `SaSession` 与 `StpUtil.kickoutByTokenValue`，`OnlineSessionService` 继续结合 `sys_user` 行状态做读侧过滤。 |

## 后果

- 后端依赖彻底移除 `spring-boot-starter-security` 与 `io.jsonwebtoken:jjwt-*`，密码与令牌能力收敛至 Sa-Token 1.46.0 + Hutool 5.8.48；模块分层 DAG（`ArchitectureTest`）与各域控制器覆盖率合同（`BackofficeRouteAuthorizationContractTest`、`OperLogCoverageTest`）保持无环且全绿。
- 不在本轮交付范围内的保留项：跨系统 OAuth2/SSO、多套 `StpLogic` 异构账号库、全量历史密码洗数与删列 DDL。

Related: #346（主 epic）、#347–#354；[ADR 0029](0029-改密作废该用户全部会话.md)、[ADR 0037](0037-refresh失败按认证家族返回401与208.md)、[ADR 0044](0044-会话核验收成一个module且401写出收进一处.md)、[ADR 0052](0052-权限模型收成页面按钮点与数据范围三层.md)、[ADR 0056](0056-权限底座落地为组织表菜单012与单方法gate.md)、[ADR 0060](0060-系统监控收成一个模块且在线会话用Redis登记actuator不外扩.md)。
