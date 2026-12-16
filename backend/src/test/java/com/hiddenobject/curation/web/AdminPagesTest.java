package com.hiddenobject.curation.web;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.curation.application.DraftManifest;
import com.hiddenobject.curation.application.Drafts;
import com.hiddenobject.curation.application.Drafts.SavedRun;
import com.hiddenobject.curation.application.Pipeline;
import com.hiddenobject.curation.application.Run;
import com.hiddenobject.curation.application.StartRunResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The pages with a scripted pipeline and drafts bucket. */
@SpringBootTest(properties = "curation.trace-url=https://grafana.example/trace/{traceId}")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminPagesTest {
    private static final String ID = "daily-2026-12-19";
    private static final String LEVEL = ID + "-001";

    @Autowired MockMvc mvc;
    @MockitoBean Pipeline pipeline;
    @MockitoBean Drafts drafts;

    @BeforeEach
    void oneRunningRunWithADraft() {
        var saved = new SavedRun(run(Run.Status.RUNNING), Set.of(LEVEL));
        when(drafts.runs()).thenReturn(List.of(saved));
        when(drafts.run(ID)).thenReturn(Optional.of(saved));
        when(pipeline.themes()).thenReturn(List.of("market", "park"));
        when(pipeline.styles()).thenReturn(List.of("ghibli", "pixar"));
    }

    @Test
    void listsTheRunsAndOffersTheThemes() throws Exception {
        mvc.perform(get("/admin").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/runs/" + ID)))
                .andExpect(content().string(containsString("2026-12-19</td>")))
                .andExpect(content().string(containsString("<option value=\"park\">")))
                .andExpect(content().string(containsString("<option value=\"pixar\">")))
                .andExpect(content().string(containsString("market, random styles, difficulty 2")))
                .andExpect(content().string(containsString("No daily approved for 20"))); // nothing is, in this database
    }

    @Test
    void stillListsTheRunsWhenThePipelineIsDown() throws Exception {
        when(pipeline.themes()).thenThrow(new Pipeline.PipelineUnavailableException(new RuntimeException()));
        mvc.perform(get("/admin").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("doesn't answer")))
                .andExpect(content().string(containsString(ID)));
    }

    @Test
    void startsARunOrSaysWhyNot() throws Exception {
        when(pipeline.start(any())).thenReturn(new StartRunResult.Started(run(Run.Status.QUEUED)));
        mvc.perform(start()).andExpect(redirectedUrl("/admin/runs/" + ID));
        verify(pipeline).start(argThat(request -> request.theme().equals("market") && request.style().equals("pixar")));
        when(pipeline.start(any())).thenReturn(new StartRunResult.Busy());
        mvc.perform(start()).andExpect(redirectedUrl("/admin"))
                .andExpect(flash().attribute("problem", startsWith("Another run")));
    }

    @Test
    void showsWhoAnsweredAndLinksTheTrace() throws Exception {
        mvc.perform(get("/admin/runs/" + ID).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("https://grafana.example/trace/abc")))
                .andExpect(content().string(containsString("image: flux (cloudflare, 3 s)")))
                .andExpect(content().string(containsString("/levels/" + LEVEL + "\">Review</a>")))
                .andExpect(content().string(containsString("/admin/run.js")));
        mvc.perform(get("/admin/runs/manual-1").with(admin())).andExpect(status().isNotFound());
    }

    @Test
    void aFinishedRunIsNotWatched() throws Exception {
        when(drafts.run(ID)).thenReturn(Optional.of(new SavedRun(run(Run.Status.SUCCEEDED), Set.of())));
        mvc.perform(get("/admin/runs/" + ID).with(admin())).andExpect(content().string(not(containsString("/admin/run.js"))));
    }

    @Test
    void forwardsProgressToTheBrowserUntilTheEnd() throws Exception {
        var subscription = mock(Pipeline.Subscription.class);
        when(pipeline.watch(eq(ID), any())).thenAnswer(call -> {
            Pipeline.RunListener listener = call.getArgument(1);
            listener.changed(run(Run.Status.RUNNING));
            listener.ended();
            return subscription;
        });
        String events = mvc.perform(get("/admin/runs/" + ID + "/events").with(admin()))
                .andReturn().getResponse().getContentAsString();
        assertThat(events).contains("event:status", "Review</a>", "event:end").doesNotContain("event:unavailable");
        assertThat(events.lines().filter(line -> line.startsWith("data:")).findFirst()).hasValueSatisfying(
                line -> assertThat(line).contains("<strong>RUNNING</strong>", "</table>")); // the whole table in one line
    }

    @Test
    void theReviewPageShowsTheObjectsThePromptsAndTheDay() throws Exception {
        var step = new DraftManifest.Step("a1-scene.png", "cloudflare", "flux", "A <busy> market", 1, 3000);
        when(drafts.manifest(ID, LEVEL)).thenReturn(Optional.of(new DraftManifest(LEVEL, "market",
                List.of(new DraftManifest.HiddenObject("broom", "a straw broom", Map.of("en", "Broom"))),
                new DraftManifest.Provenance(BigInteger.valueOf(7), "levelgen 0.1.0", null, List.of(step)))));
        mvc.perform(get("/admin/runs/" + ID + "/levels/" + LEVEL).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Broom (a straw broom)")))
                .andExpect(content().string(containsString("A &lt;busy&gt; market")))
                .andExpect(content().string(containsString("the daily puzzle of 2026-12-19")))
                .andExpect(content().string(containsString("Theme market, style ghibli, difficulty 2")))
                .andExpect(content().string(containsString("commit unknown")));
    }

    @Test
    void rejectingNeedsTheButtonNotJustALink() throws Exception {
        String url = "/admin/runs/" + ID + "/levels/" + LEVEL + "/reject";
        mvc.perform(get(url).with(admin())).andExpect(status().is4xxClientError());
        mvc.perform(post(url).with(admin())).andExpect(status().isForbidden()); // no CSRF token
        mvc.perform(post(url).with(admin()).with(csrf())).andExpect(redirectedUrlPattern("/admin/runs/*"));
        verify(drafts).delete(ID, LEVEL);
    }

    private static MockHttpServletRequestBuilder start() {
        return post("/admin/runs").with(admin()).with(csrf())
                .param("theme", "market").param("style", "pixar").param("levels", "3").param("difficulty", "2").param("seed", "7");
    }

    private static Run run(Run.Status status) {
        var call = new Run.ModelCall("image", "cloudflare", "flux", Duration.ofSeconds(3));
        return new Run(ID, status, "market", "", 2, 7,
                List.of(new Run.Level(LEVEL, "ghibli", Run.LevelStatus.BUILT, "", List.of(call))), "", "abc",
                Instant.parse("2026-12-16T03:00:00Z"));
    }

    private static RequestPostProcessor admin() {
        return user("boss").authorities(new SimpleGrantedAuthority("ROLE_ADMIN"),
                FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.PASSWORD_AUTHORITY),
                FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.WEBAUTHN_AUTHORITY));
    }
}
