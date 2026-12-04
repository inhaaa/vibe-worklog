package kr.tna.common.config;

import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import kr.tna.common.auth.AuthStore;
import kr.tna.common.auth.CompanyAuthenticationDetails;
import kr.tna.common.auth.CompanyAuthenticationProvider;
import kr.tna.common.auth.LocalDemoLogin;
import kr.tna.common.auth.PasswordPolicy;
import kr.tna.common.auth.SessionValidationFilter;
import kr.tna.common.auth.TnaPrincipal;
import kr.tna.common.web.ReactPageResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() { return PasswordPolicy.passwordEncoder(); }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CompanyAuthenticationProvider provider,
                                          AuthStore authStore, Clock clock, LocalDemoLogin localDemo,
                                          JsonMapper json) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var payrollApi = new OrRequestMatcher(
                paths.matcher(HttpMethod.POST, "/admin/payroll/handoffs"),
                paths.matcher(HttpMethod.POST, "/payroll/handoffs/{id}/ack"),
                paths.matcher(HttpMethod.GET, "/payroll/handoffs/{id}/export"));
        AuthenticationEntryPoint entryPoint = (request, response, exception) -> {
            response.setHeader("Cache-Control", "no-store");
            if (ReactPageResponse.problem(request, response, 401, "로그인이 필요합니다. 다시 로그인해 주세요.")) return;
            if ("true".equalsIgnoreCase(request.getHeader("HX-Request"))) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setHeader("HX-Redirect", request.getContextPath() + "/login");
            } else {
                response.sendRedirect(request.getContextPath() + "/login");
            }
        };
        // A parent-less manager prevents a rejected attempt invoking the same provider twice.
        http.authenticationManager(new ProviderManager(provider))
                .authorizeHttpRequests(authorize -> {
                    if (localDemo.publicDemo()) {
                        authorize.requestMatchers("/admin/payroll/**", "/payroll/**",
                                "/admin/access/roles/PAYROLL_REVIEWER/**").denyAll();
                        authorize.requestMatchers(HttpMethod.POST, "/admin/employees/onboarding",
                                "/admin/employees/onboarding/**", "/admin/employees/appointments/new",
                                "/admin/employees/appointments/new/cancel",
                                "/admin/employees/appointment-types", "/admin/employees/appointment-types/**", "/admin/employees/import/save", "/admin/holidays/save", "/admin/accounts/create", "/admin/accounts/reset", "/admin/employees/exports", "/admin/employees/*/account-reset",
                                "/admin/employees/*/personnel/tabs/*/export",
                                "/admin/leave-balances/annual-cycle/policy", "/admin/leave-balances/annual-cycle/apply",
                                "/admin/leave-balances/annual-cycle/monthly-apply",
                                "/admin/leave-balances/employment/**", "/admin/attendance/monthly", "/admin/attendance/monthly/preview").denyAll();
                        authorize.requestMatchers(HttpMethod.POST, "/first-login").denyAll();
                        for (var employeeId : LocalDemoLogin.SHARED_EMPLOYEE_IDS) {
                            String identity = "/admin/employees/" + employeeId;
                            authorize.requestMatchers(new RegexRequestMatcher(identity
                                    + "/(changes|roles|account-reset|personnel|personal-details|personal-entries)(?:\\?.*)?", "POST", true)).denyAll();
                        }
                    }
                    if (localDemo.enabled()) {
                        authorize.requestMatchers(HttpMethod.GET, "/", "/demo").permitAll();
                    }
                    authorize.requestMatchers(HttpMethod.GET, "/login", "/app.css", "/react/**",
                                "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/invite", "/invite/*", "/password-reset", "/first-login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/invite/accept", "/invite/*/accept", "/password-reset/request",
                                "/password-reset/complete", "/first-login").permitAll()
                        .requestMatchers("/operator/**", "/actuator/**").denyAll()
                        .requestMatchers("/admin/payroll/handoffs", "/admin/payroll/handoffs/**").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers("/payroll/handoffs", "/payroll/handoffs/**").hasRole("PAYROLL_REVIEWER")
                        .requestMatchers(HttpMethod.POST, "/admin/access/roles/*/members/bulk", "/admin/attendance/follow-ups",
                                "/admin/calculations/month-end", "/admin/calculations/month-end/preview",
                                "/admin/attendance/monthly", "/admin/attendance/monthly/preview",
                                "/admin/attendance/month-close", "/admin/attendance/month-close/check").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/admin/attendance/daily", "/admin/attendance/month-close", "/admin/attendance/month-close/blockers",
                                "/admin/attendance/month-close/selective-settlements").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/worktime/selective-settlements").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.GET, "/admin/attendance/month-close/export-options",
                                "/admin/attendance/month-close/export").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/me/attendance/follow-ups", "/me/leave-ledger").hasRole("EMPLOYEE")
                        .requestMatchers("/admin/organizations", "/admin/organizations/**", "/admin/accounts", "/admin/accounts/**",
                                "/admin/legal-entity", "/admin/jobs", "/admin/jobs/**", "/admin/approval-units", "/admin/organization-chart", "/admin/organization-chart/**",
                                "/admin/employees", "/admin/employees/**", "/admin/access",
                                "/admin/organization-heads", "/admin/organization-heads/**",
                                "/admin/approval-routes", "/admin/approval-routes/**",
                                "/admin/request-forms", "/admin/request-forms/**",
                                "/admin/approval-route-assignments", "/admin/approval-route-assignments/**",
                                "/admin/common-code-groups/**", "/admin/common-codes", "/admin/common-codes/**",
                                "/admin/attendance-types", "/admin/attendance-types/**",
                                "/admin/overtime", "/admin/approver-assignments", "/admin/schedules", "/admin/schedules/**", "/admin/networks", "/admin/networks/**", "/admin/calendar", "/admin/holidays", "/admin/holidays/**", "/admin/requests", "/admin/requests/**", "/admin/leave-balances", "/admin/leave-balances/**", "/admin/attendance", "/admin/calculations", "/admin/work-policies", "/admin/work-assessments", "/admin/reports/**", "/admin/audit", "/admin/audit/**").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/admin/access/roles/*/candidates").hasRole("ATTENDANCE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/company/attendance", "/company/requests", "/company/organizations")
                            .hasAnyRole("ATTENDANCE_ADMIN", "COMPANY_REPRESENTATIVE")
                        .requestMatchers("/approvals", "/approvals/completed").hasRole("APPROVER")
                        .requestMatchers("/me/overtime", "/me/overtime/**").hasRole("EMPLOYEE")
                        .requestMatchers("/me/outside-work", "/me/outside-work/**").hasRole("EMPLOYEE")
                        .requestMatchers("/requests/**", "/me/requests", "/me/requests/**", "/worktime/results/*").authenticated()
                        .requestMatchers(HttpMethod.GET, "/me/home", "/me/schedule", "/me/profile", "/me/profile/photo").authenticated()
                        .requestMatchers("/", "/me/today", "/me/today/status", "/me/attendance", "/me/attendance/events", "/me/work-confirmations", "/me/worktime").authenticated()
                        .requestMatchers("/me/notifications", "/me/notifications/read-all").authenticated()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll();
                })
                .formLogin(form -> form.loginPage("/login").usernameParameter("email")
                        .authenticationDetailsSource(CompanyAuthenticationDetails::new)
                        .successHandler((request, response, authentication) -> {
                            boolean approverPersona = localDemo.enabled()
                                    && authentication.getPrincipal() instanceof TnaPrincipal principal
                                    && LocalDemoLogin.TENANT_ID.equals(principal.tenantId())
                                    && LocalDemoLogin.APPROVER_ACCOUNT_ID.equals(principal.accountId());
                            response.sendRedirect(request.getContextPath() + (approverPersona ? "/approvals" : "/me/home"));
                        })
                        .failureHandler((request, response, exception) -> {
                            response.setHeader("Cache-Control", "no-store");
                            if (exception instanceof CompanyAuthenticationProvider.LoginRateLimitedException) {
                                if (ReactPageResponse.problem(request, response, 429, "로그인 요청이 많습니다. 잠시 후 다시 시도해 주세요.")) {
                                    response.setHeader("Retry-After", "300"); return;
                                }
                                response.setStatus(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS.value());
                                response.setHeader("Retry-After", "300");
                                response.setContentType("text/plain;charset=UTF-8");
                                response.getWriter().write("로그인 요청이 많습니다. 잠시 후 다시 시도해 주세요.");
                            } else if (exception instanceof AuthenticationServiceException) {
                                if (ReactPageResponse.problem(request, response, 503, "일시적으로 로그인할 수 없습니다. 잠시 후 다시 시도해 주세요.")) return;
                                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                                response.setContentType("text/plain;charset=UTF-8");
                                response.getWriter().write("일시적으로 로그인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
                            } else {
                                String login = request.getParameter("email"), typed = request.getParameter("password"),
                                        company = request.getParameter("companyCode");
                                // Input-only decision (never DB state) with bounded values, so nothing leaks and the session flash stays small.
                                if (!localDemo.enabled() && login != null && typed != null && !login.isBlank() && !login.contains("@")
                                        && login.strip().length() <= 40 && login.strip().equals(typed)
                                        && company != null && !company.isBlank() && company.strip().length() <= 80) {
                                    var flash = new org.springframework.web.servlet.FlashMap();
                                    flash.put("companyCode", company.strip());
                                    flash.put("employeeNo", login.strip());
                                    flash.setTargetRequestPath(request.getContextPath() + "/first-login");
                                    new org.springframework.web.servlet.support.SessionFlashMapManager()
                                            .saveOutputFlashMap(flash, request, response);
                                    response.sendRedirect(request.getContextPath() + "/first-login");
                                    return;
                                }
                                if (ReactPageResponse.problem(request, response, 401, "로그인 정보를 확인해 주세요.")) return;
                                response.sendRedirect(request.getContextPath() + "/login?error");
                            }
                        }).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout").deleteCookies("JSESSIONID"))
                .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
                .requestCache(cache -> cache.disable())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler((request, response, exception) -> {
                            String message = "요청을 처리할 권한이 없습니다. 화면을 새로 고침한 뒤 다시 시도해 주세요.";
                            boolean payrollRequest = payrollApi.matches(request);
                            if (!payrollRequest && ReactPageResponse.problem(request, response, 403, message)) return;
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setHeader("Cache-Control", "no-store");
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(payrollRequest ? MediaType.APPLICATION_JSON_VALUE : MediaType.TEXT_PLAIN_VALUE);
                            response.getWriter().write(payrollRequest ? json.writeValueAsString(Map.of("message", message)) : message);
                        }))
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; "
                                + "object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .addFilterAfter(new SessionValidationFilter(authStore, clock, entryPoint),
                        SecurityContextHolderFilter.class);
        // CSRF remains enabled, including login and logout. No remember-me or HTTP Basic.
        return http.build();
    }
}
