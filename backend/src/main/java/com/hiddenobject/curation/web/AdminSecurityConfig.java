package com.hiddenobject.curation.web;

import com.hiddenobject.curation.CurationProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagerFactories;
import org.springframework.security.config.annotation.authorization.EnableMultiFactorAuthentication;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.webauthn.management.JdbcPublicKeyCredentialUserEntityRepository;
import org.springframework.security.web.webauthn.management.JdbcUserCredentialRepository;

import java.time.Duration;

/**
 * Who may curate: one admin, with a password and a passkey. The login and passkey pages are Spring Security's own.
 * The import job runs without a web server, so it has none of this.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableMultiFactorAuthentication(authorities = {}) // a second login adds its factor to the first one's
class AdminSecurityConfig {
    private static final String ADMIN = "ADMIN";
    private static final String PASSKEY_PAGE = "/webauthn/register";
    static final Duration IDLE_LIMIT = Duration.ofHours(12);

    /** Only these paths have a security chain. The game's requests pass by it and work without a login. */
    @Bean
    SecurityFilterChain adminSecurity(HttpSecurity http, CurationProperties curation, JdbcClient jdbc) throws Exception {
        var passwordOnly = AuthorizationManagerFactories.<RequestAuthorizationContext>multiFactor()
                .requireFactors(FactorGrantedAuthority.PASSWORD_AUTHORITY)
                .build().hasRole(ADMIN);
        var bothFactors = AuthorizationManagerFactories.<RequestAuthorizationContext>multiFactor()
                .requireFactors(FactorGrantedAuthority.PASSWORD_AUTHORITY, FactorGrantedAuthority.WEBAUTHN_AUTHORITY)
                .build().hasRole(ADMIN);
        // The first passkey can't ask for a passkey. Every later one does: otherwise a stolen password
        // would be enough to add a passkey of one's own, and the second factor would be worth nothing.
        AuthorizationManager<RequestAuthorizationContext> enrolment = (authentication, request) ->
                (hasNoPasskey(jdbc) ? passwordOnly : bothFactors).authorize(authentication, request);

        http.securityMatcher("/admin/**", "/login/**", "/logout", "/webauthn/**", "/default-ui.css")
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, PASSKEY_PAGE).access(enrolment)
                        .requestMatchers(HttpMethod.POST, PASSKEY_PAGE).access(enrolment)
                        .anyRequest().access(bothFactors))
                .formLogin(login -> login.successHandler(afterPassword(jdbc)))
                .webAuthn(passkeys -> passkeys
                        .rpName("SpotSquad admin")
                        .rpId(curation.admin().rpId())
                        .allowedOrigins(curation.admin().origin()));
        return http.build();
    }

    private static AuthenticationSuccessHandler afterPassword(JdbcClient jdbc) {
        var toRequestedPage = new SavedRequestAwareAuthenticationSuccessHandler();
        toRequestedPage.setDefaultTargetUrl("/admin");
        return (request, response, authentication) -> {
            request.getSession().setMaxInactiveInterval((int) IDLE_LIMIT.toSeconds());
            if (hasNoPasskey(jdbc)) {
                response.sendRedirect(PASSKEY_PAGE);
            } else {
                toRequestedPage.onAuthenticationSuccess(request, response, authentication);
            }
        };
    }

    private static boolean hasNoPasskey(JdbcClient jdbc) {
        return jdbc.sql("select count(*) from user_credentials").query(Long.class).single() == 0;
    }

    @Bean
    UserDetailsService admin(CurationProperties curation) {
        CurationProperties.Admin admin = curation.admin();
        if (admin.username().isBlank() || admin.passwordHash().isBlank()) {
            return new InMemoryUserDetailsManager(); // nobody: a missing secret must not open the door
        }
        return new InMemoryUserDetailsManager(User.withUsername(admin.username())
                .password(admin.passwordHash())
                .roles(ADMIN)
                .build());
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    JdbcPublicKeyCredentialUserEntityRepository passkeyUsers(JdbcOperations jdbc) {
        return new JdbcPublicKeyCredentialUserEntityRepository(jdbc);
    }

    @Bean
    JdbcUserCredentialRepository passkeys(JdbcOperations jdbc) {
        return new JdbcUserCredentialRepository(jdbc);
    }
}
