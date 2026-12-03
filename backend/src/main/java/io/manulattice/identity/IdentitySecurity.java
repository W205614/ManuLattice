package io.manulattice.identity;

import io.manulattice.http.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration
class IdentitySecurity {
    private static final Logger log = LoggerFactory.getLogger(IdentitySecurity.class);
    private static final String LOGIN = "/api/v1/session/login";

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    DaoAuthenticationProvider accountAuthentication(IdentityRepository repository, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(username -> repository.findAccount(username)
                .map(account -> User.withUsername(account.id().toString()).password(account.hash())
                        .disabled(!account.active()).authorities("SESSION_USER").build())
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account")));
        provider.setPasswordEncoder(passwords);
        return provider;
    }

    @Bean
    SecurityFilterChain browserSecurity(HttpSecurity http, DaoAuthenticationProvider provider, ObjectMapper json)
            throws Exception {
        return http
                .authenticationProvider(provider)
                .requestCache(AbstractHttpConfigurer::disable)
                .addFilterBefore(new RequestIdFilter(), SecurityContextHolderFilter.class)
                .addFilterBefore(new LoginLimitFilter(json), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(HttpMethod.GET, "/internal/ready", "/api/v1/session/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, LOGIN).permitAll()
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, error) -> ApiError.write(
                                req, res, json, HttpStatus.UNAUTHORIZED, "SESSION_REQUIRED", "请重新登录。"))
                        .accessDeniedHandler((req, res, error) -> {
                            boolean csrf = error instanceof CsrfException;
                            log.info("request_denied requestId={} csrf={}", ApiError.requestId(req), csrf);
                            ApiError.write(req, res, json, HttpStatus.FORBIDDEN,
                                    csrf ? "CSRF_INVALID" : "ACTION_FORBIDDEN",
                                    csrf ? "请求令牌已失效，请刷新后再试。" : "当前账号没有此操作权限。");
                        }))
                .formLogin(login -> login.loginProcessingUrl(LOGIN)
                        .successHandler((req, res, authentication) -> res.setStatus(204))
                        .failureHandler((req, res, error) -> {
                            if (error instanceof AuthenticationServiceException) {
                                log.warn("login_service_unavailable requestId={}", ApiError.requestId(req));
                                ApiError.write(req, res, json, HttpStatus.SERVICE_UNAVAILABLE,
                                        "IDENTITY_UNAVAILABLE", "登录服务暂时不可用。");
                                return;
                            }
                            log.info("login_failed requestId={}", ApiError.requestId(req));
                            ApiError.write(req, res, json, HttpStatus.UNAUTHORIZED,
                                    "INVALID_CREDENTIALS", "用户名或口令不正确。");
                        }))
                .logout(logout -> logout.logoutUrl("/api/v1/session/logout")
                        .logoutSuccessHandler((req, res, authentication) -> res.setStatus(204)))
                .build();
    }

    private static final class RequestIdFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            var id = UUID.randomUUID();
            req.setAttribute("requestId", id);
            res.setHeader("X-Request-Id", id.toString());
            chain.doFilter(req, res);
        }
    }

    private static final class LoginLimitFilter extends OncePerRequestFilter {
        private static final Duration WINDOW = Duration.ofMinutes(1);
        private final Cache<String, Attempts> addresses = Caffeine.newBuilder()
                .expireAfterWrite(WINDOW).maximumSize(10_000).build();
        private final Cache<String, Attempts> accounts = Caffeine.newBuilder()
                .expireAfterWrite(WINDOW).maximumSize(10_000).build();
        private final ObjectMapper json;

        private LoginLimitFilter(ObjectMapper json) {
            this.json = json;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !"POST".equals(request.getMethod()) || !LOGIN.equals(request.getServletPath());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            if (!allow(addresses, req.getRemoteAddr(), 30)) {
                throttled(req, res);
                return;
            }
            String username = req.getParameter("username");
            String password = req.getParameter("password");
            if (username == null || !IdentityTypes.USERNAME.matcher(username).matches()
                    || password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
                log.info("login_failed requestId={}", ApiError.requestId(req));
                ApiError.write(req, res, json, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或口令不正确。");
                return;
            }
            if (!allow(accounts, username, 10)) {
                throttled(req, res);
                return;
            }
            chain.doFilter(req, res);
        }

        private static boolean allow(Cache<String, Attempts> attempts, String key, int limit) {
            var count = attempts.asMap().compute(key, (ignored, previous) -> {
                long now = System.nanoTime();
                if (previous == null || now - previous.startedAt() >= WINDOW.toNanos()) {
                    return new Attempts(now, 1);
                }
                return new Attempts(previous.startedAt(), Math.min(previous.count() + 1, limit + 1));
            });
            return count.count() <= limit;
        }

        private void throttled(HttpServletRequest req, HttpServletResponse res) throws IOException {
            log.info("login_throttled requestId={}", ApiError.requestId(req));
            res.setHeader("Retry-After", Long.toString(WINDOW.toSeconds()));
            ApiError.write(req, res, json, HttpStatus.TOO_MANY_REQUESTS, "LOGIN_THROTTLED", "尝试次数过多，请稍后再试。");
        }

        private record Attempts(long startedAt, int count) {}
    }
}
