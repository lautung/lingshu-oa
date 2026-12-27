package com.lautung.lingshu.oa.security.config;

import com.lautung.lingshu.oa.security.address.ClientAddressResolver;
import com.lautung.lingshu.oa.security.address.TrustedProxyClientAddressResolver;
import com.lautung.lingshu.oa.security.filter.SaTokenAuthFilter;
import com.lautung.lingshu.oa.security.login.LoginAttemptLimiter;
import com.lautung.lingshu.oa.security.login.LoginAttemptPolicy;
import com.lautung.lingshu.oa.security.login.LoginAudit;
import com.lautung.lingshu.oa.security.login.RedisLoginAttemptLimiter;
import com.lautung.lingshu.oa.security.login.Slf4jLoginAudit;
import com.lautung.lingshu.oa.security.password.HutoolBcryptPasswordCodec;
import com.lautung.lingshu.oa.security.password.PasswordCodec;
import com.lautung.lingshu.oa.security.session.SaTokenSessionListener;
import com.lautung.lingshu.oa.security.session.TokenSessionService;
import com.lautung.lingshu.oa.security.session.UserSessionStateProvider;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Optional;

@Configuration
public class SaTokenSecurityConfig {

    /**
     * 来源地址的唯一解析（#262）：默认空配置 = 不信任任何转发头，只信 socket 对端；
     * 只有直接对端落在 {@code lingshu.oa.security.trusted-proxies} 的 CIDR 内才读头。
     */
    @Bean
    public ClientAddressResolver clientAddressResolver(
            @Value("${lingshu.oa.security.trusted-proxies:}") String trustedProxies
    ) {
        return new TrustedProxyClientAddressResolver(trustedProxies);
    }

    @Bean
    public PasswordCodec passwordCodec() {
        return new HutoolBcryptPasswordCodec();
    }

    @Bean
    public TokenSessionService tokenSessionService(RedisTemplate<String, String> redisTemplate) {
        return new TokenSessionService(redisTemplate);
    }

    @Bean
    public SaTokenSessionListener saTokenSessionListener() {
        return new SaTokenSessionListener();
    }

    @Bean
    public FilterRegistrationBean<SaTokenAuthFilter> saTokenAuthFilter(
            TokenSessionService tokenSessionService,
            ObjectProvider<UserSessionStateProvider> userSessionStateProvider
    ) {
        FilterRegistrationBean<SaTokenAuthFilter> registration =
                new FilterRegistrationBean<>(new SaTokenAuthFilter(
                        tokenSessionService,
                        userSessionStateProvider.getIfAvailable(() -> userId -> Optional.empty())));
        registration.addUrlPatterns("/*");
        registration.setOrder(0);
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST));
        return registration;
    }

    @Bean
    public Clock loginAttemptClock() {
        return Clock.systemUTC();
    }

    @Bean
    public LoginAttemptLimiter loginAttemptLimiter(
            RedisTemplate<String, String> redisTemplate,
            Clock loginAttemptClock,
            ObjectProvider<LoginAudit> loginAudit
    ) {
        return new RedisLoginAttemptLimiter(
                redisTemplate,
                LoginAttemptPolicy.account(),
                LoginAttemptPolicy.source(),
                auditOrFallback(loginAudit),
                loginAttemptClock);
    }

    private static LoginAudit auditOrFallback(ObjectProvider<LoginAudit> loginAudit) {
        return loginAudit.getIfAvailable(Slf4jLoginAudit::new);
    }
}
