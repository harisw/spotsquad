package com.hiddenobject.curation.web;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.curation.CurationProperties;
import com.hiddenobject.curation.application.Drafts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.ImmutableCredentialRecord;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCose;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialType;
import org.springframework.security.web.webauthn.management.UserCredentialRepository;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "curation.admin.username=boss")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminSecurityTest {
    private static final String PASSWORD = FactorGrantedAuthority.PASSWORD_AUTHORITY;
    private static final String PASSKEY = FactorGrantedAuthority.WEBAUTHN_AUTHORITY;

    @DynamicPropertySource
    static void password(DynamicPropertyRegistry properties) {
        properties.add("curation.admin.password-hash", () -> new BCryptPasswordEncoder(4).encode("correct horse"));
    }

    @MockitoBean
    Drafts drafts; // the pages read it, and there is no bucket here

    @Autowired
    MockMvc mvc;

    @Autowired
    UserCredentialRepository passkeys;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SessionRepository<?> sessions;

    @AfterEach
    void removePasskeys() {
        jdbc.sql("delete from user_credentials").update();
    }

    @Test
    void adminPagesNeedALogin() throws Exception {
        mvc.perform(get("/admin")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/admin/runs/daily-2026-12-19")).andExpect(redirectedUrl("/login"));
    }

    @Test
    void oneFactorIsNotEnoughWhicheverItIs() throws Exception {
        enrolPasskey();
        mvc.perform(get("/admin").with(admin(PASSWORD))).andExpect(header().string("Location", startsWith("/login")));
        mvc.perform(get("/admin").with(admin(PASSKEY))).andExpect(header().string("Location", startsWith("/login")));
        mvc.perform(get("/admin").with(admin(PASSWORD, PASSKEY))).andExpect(status().isOk());
    }

    @Test
    void thePasswordAloneEnrolsTheFirstPasskeyAndNoOther() throws Exception {
        mvc.perform(get("/webauthn/register").with(admin(PASSWORD))).andExpect(status().isOk());
        // 400: the request got through to the passkey filter, which doesn't like its body.
        mvc.perform(registration().with(admin(PASSWORD))).andExpect(status().isBadRequest());

        enrolPasskey();

        mvc.perform(get("/webauthn/register").with(admin(PASSWORD)))
                .andExpect(header().string("Location", startsWith("/login")));
        mvc.perform(registration().with(admin(PASSWORD))).andExpect(header().string("Location", startsWith("/login")));
        mvc.perform(delete("/webauthn/register/AQ").with(admin(PASSWORD)).with(csrf()))
                .andExpect(header().string("Location", startsWith("/login")));
        assertThat(jdbc.sql("select count(*) from user_credentials").query(Long.class).single()).isEqualTo(1);

        mvc.perform(registration().with(admin(PASSWORD, PASSKEY))).andExpect(status().isBadRequest());
    }

    @Test
    void aPasskeyCanNotBeEnrolledWithoutThePassword() throws Exception {
        mvc.perform(registration()).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/webauthn/register/options").with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(registration().with(admin())).andExpect(header().string("Location", startsWith("/login")));
    }

    @Test
    void thePasswordLeadsToEnrolmentFirstAndThenToThePasskey() throws Exception {
        mvc.perform(login("wrong")).andExpect(redirectedUrl("/login?error"));
        mvc.perform(login("correct horse")).andExpect(redirectedUrl("/webauthn/register"));

        enrolPasskey();
        Cookie session = mvc.perform(login("correct horse")).andExpect(redirectedUrl("/admin"))
                .andReturn().getResponse().getCookies()[0];
        String sessionId = new String(Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
        assertThat(sessions.findById(sessionId).getMaxInactiveInterval()).isEqualTo(AdminSecurityConfig.IDLE_LIMIT);
        mvc.perform(get("/admin").cookie(session)).andExpect(header().string("Location", startsWith("/login")));
    }

    @Test
    void changesNeedACsrfToken() throws Exception {
        mvc.perform(post("/logout").with(admin(PASSWORD, PASSKEY))).andExpect(status().isForbidden());
    }

    @Test
    void theGameStillWorksWithoutALogin() throws Exception {
        mvc.perform(get("/api/dailies")).andExpect(status().isOk());
        mvc.perform(post("/api/session").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\": \"Ann\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void withoutASecretNobodyIsTheAdmin() {
        var nobody = new AdminSecurityConfig().admin(
                new CurationProperties(new CurationProperties.Admin("", "", "localhost", "http://localhost:8080"),
                        new CurationProperties.Daily(false, ZoneOffset.UTC, 3, 2, "", 3), "", "", ""));
        assertThatThrownBy(() -> nobody.loadUserByUsername("")).isInstanceOf(UsernameNotFoundException.class);
    }

    private static MockHttpServletRequestBuilder login(String password) {
        return post("/login").param("username", "boss").param("password", password).with(csrf());
    }

    private static MockHttpServletRequestBuilder registration() {
        return post("/webauthn/register").contentType(MediaType.APPLICATION_JSON).content("{}").with(csrf());
    }

    private static RequestPostProcessor admin(String... factors) {
        List<GrantedAuthority> authorities = new ArrayList<>(List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        for (String factor : factors) authorities.add(FactorGrantedAuthority.fromAuthority(factor));
        return user("boss").authorities(authorities);
    }

    private void enrolPasskey() {
        passkeys.save(ImmutableCredentialRecord.builder()
                .credentialId(new Bytes(new byte[]{1}))
                .userEntityUserId(new Bytes(new byte[]{2}))
                .publicKey(new ImmutablePublicKeyCose(new byte[]{3}))
                .credentialType(PublicKeyCredentialType.PUBLIC_KEY)
                .transports(Set.of())
                .label("phone")
                .build());
    }
}
