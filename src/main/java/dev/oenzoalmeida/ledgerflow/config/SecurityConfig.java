package dev.oenzoalmeida.ledgerflow.config;

import dev.oenzoalmeida.ledgerflow.auth.OrgAccess;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Seguranca do LedgerFlow: formulario de login, CSRF por token em sessao (sem cookie legivel por JS),
 * sem "manter conectado", cabecalhos restritivos e rotas fechadas por padrao.
 */
@Configuration
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean UserStore userStore(JdbcClient jdbc) { return new UserStore(jdbc); }
    @Bean OrgAccess orgAccess(UserStore users) { return new OrgAccess(users); }
    @Bean LoginAttempts loginAttempts() { return new LoginAttempts(5, Duration.ofMinutes(10)); }

    @Bean SecurityFilterChain security(HttpSecurity http, LoginAttempts attempts) throws Exception {
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
                if ("POST".equals(req.getMethod()) && "/login".equals(req.getServletPath())
                        && attempts.blocked(LoginAttempts.key(req.getRemoteAddr(), req.getParameter("email")))) {
                    res.sendRedirect("/login?limite");
                    return;
                }
                chain.doFilter(req, res);
            }
        }, UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(a -> a
                .requestMatchers("/login", "/redefinir-senha", "/css/**", "/js/**", "/fonts/**", "/img/**", "/favicon.svg", "/error", "/robots.txt").permitAll()
                .requestMatchers("/plataforma/**").hasRole("PLATFORM_ADMIN")
                .anyRequest().authenticated())
            .formLogin(f -> f.loginPage("/login").loginProcessingUrl("/login")
                .usernameParameter("email").passwordParameter("senha")
                .successHandler((req, res, auth) -> {
                    attempts.clear(LoginAttempts.key(req.getRemoteAddr(), req.getParameter("email")));
                    res.sendRedirect("/");
                })
                .failureHandler((req, res, ex) -> {
                    attempts.fail(LoginAttempts.key(req.getRemoteAddr(), req.getParameter("email")));
                    res.sendRedirect("/login?erro");
                }))
            .logout(l -> l.logoutUrl("/logout").logoutSuccessUrl("/login?saiu").invalidateHttpSession(true).deleteCookies("JSESSIONID"))
            .sessionManagement(s -> s.sessionFixation(f -> f.migrateSession()))
            .headers(h -> h
                .contentSecurityPolicy(c -> c.policyDirectives("default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'self'"))
                .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .frameOptions(f -> f.deny()))
            .exceptionHandling(e -> e.accessDeniedPage("/erro-acesso"));
        return http.build();
    }
}
