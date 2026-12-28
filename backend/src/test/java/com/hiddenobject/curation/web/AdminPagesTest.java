package com.hiddenobject.curation.web;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.catalog.importer.BundleFiles;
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
import org.springframework.jdbc.core.simple.JdbcClient;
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
    @Autowired JdbcClient jdbc;
    @MockitoBean Pipeline pipeline;
    @MockitoBean Drafts drafts;

    @BeforeEach
    void oneRunningRunWithADraft() {
        jdbc.sql("delete from levels").update();
        var saved = new SavedRun(run(Run.Status.RUNNING), Set.of(LEVEL), Map.of());
        when(drafts.findRuns()).thenReturn(List.of(saved));
        when(drafts.findRun(ID)).thenReturn(Optional.of(saved));
        when(pipeline.getThemes()).thenReturn(List.of("market", "park"));
        when(pipeline.getStyles()).thenReturn(List.of("painted-anime", "animated-3d"));
    }

    @Test
    void listsTheRunsAndOffersTheThemes() throws Exception {
        mvc.perform(get("/admin").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/runs/" + ID)))
                .andExpect(content().string(containsString("2026-12-19</td>")))
                .andExpect(content().string(containsString("<option value=\"park\">")))
                .andExpect(content().string(containsString("<option value=\"animated-3d\">")))
                .andExpect(content().string(containsString("market, random styles, difficulty 2")))
                .andExpect(content().string(containsString("No daily approved for 20"))); // nothing is, in this database
    }

    @Test
    void stillListsTheRunsWhenThePipelineIsDown() throws Exception {
        when(pipeline.getThemes()).thenThrow(new Pipeline.PipelineUnavailableException(new RuntimeException()));
        mvc.perform(get("/admin").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("doesn't answer")))
                .andExpect(content().string(containsString(ID)));
    }

    @Test
    void saysHowManyRunsAreInTheQueue() throws Exception {
        mvc.perform(get("/admin").with(admin())).andExpect(content().string(containsString("1 waiting or running")));
        when(drafts.findRuns()).thenReturn(List.of(new SavedRun(run(Run.Status.SUCCEEDED), Set.of(), Map.of())));
        mvc.perform(get("/admin").with(admin())).andExpect(content().string(not(containsString("waiting or running"))));
    }

    @Test
    void aRunThatStoppedEarlyCanContinue() throws Exception {
        mvc.perform(get("/admin/runs/" + ID).with(admin())).andExpect(content().string(not(containsString("/continue"))));
        var missing = new Run.Level(LEVEL, "painted-anime", Run.LevelStatus.PENDING, "", List.of());
        var stopped = new Run(ID, Run.Status.FAILED, "market", "", 2, 7, List.of(missing), "no credits", "", Instant.EPOCH);
        when(drafts.findRun(ID)).thenReturn(Optional.of(new SavedRun(stopped, Set.of(), Map.of())));
        when(pipeline.start(any())).thenReturn(new StartRunResult.Started(run(Run.Status.QUEUED)));
        mvc.perform(get("/admin/runs/" + ID).with(admin())).andExpect(content().string(containsString("/continue")));
        mvc.perform(post("/admin/runs/" + ID + "/continue").with(admin()).with(csrf()))
                .andExpect(redirectedUrl("/admin/runs/" + ID));
        verify(pipeline).start(new Pipeline.RunRequest(ID, "market", "", 1, 7, 2));
    }

    @Test
    void showsDraftsAndPublishedLevelsWithTheirAnswers() throws Exception {
        jdbc.sql("""
                insert into levels (slug, image_url, width, height, difficulty, featured_on)
                values ('old-market', 'https://scenes.example/old.png', 1000, 500, 3, '2026-12-01')""").update();
        jdbc.sql("insert into objects (slug, prompt_label) values ('test-broom', 'a broom'), ('test-coin', 'a coin')").update();
        jdbc.sql("insert into object_names (object_id, locale, name) select id, 'en', 'Broom' from objects where slug = 'test-broom'").update();
        jdbc.sql("""
                insert into level_objects (level_id, object_id, shape, x, y, w, h)
                select l.id, o.id, case o.slug when 'test-broom' then 'RECT' else 'ELLIPSE' end, 0.5, 0.5, 0.1, 0.2
                from levels l, objects o where l.slug = 'old-market' and o.slug like 'test-%'""").update();
        jdbc.sql("insert into level_reports (level_id, player_id, reason) select id, 'ann', 'two <brooms>' from levels").update();

        mvc.perform(get("/admin/levels").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("/levels/" + LEVEL + "/preview.png")))
                .andExpect(content().string(containsString("https://scenes.example/old.png")))
                .andExpect(content().string(containsString("difficulty 3, daily of 2026-12-01")))
                .andExpect(content().string(containsString("Reports: 1")))
                .andExpect(content().string(not(containsString("<text"))));
        mvc.perform(get("/admin/levels/old-market").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("viewBox=\"0 0 1000 500\"")))
                .andExpect(content().string(containsString("<rect x=\"500.0\" y=\"250.0\" width=\"100.0\" height=\"100.0\">")))
                .andExpect(content().string(containsString("<ellipse cx=\"550.0\" cy=\"300.0\" rx=\"50.0\" ry=\"50.0\">")))
                .andExpect(content().string(containsString(">Broom</text>")))
                .andExpect(content().string(containsString("two &lt;brooms&gt;")))
                .andExpect(content().string(containsString(">test-coin</text>"))); // it has no English name
        mvc.perform(get("/admin/levels/nowhere").with(admin())).andExpect(status().isNotFound());
        mvc.perform(get("/admin/levels")).andExpect(status().is3xxRedirection()); // to the login
    }

    @Test
    void listsEveryReportWithItsLevel() throws Exception {
        mvc.perform(get("/admin/reports").with(admin())).andExpect(content().string(containsString("No player has reported")));
        jdbc.sql("""
                insert into levels (slug, image_url, width, height)
                values ('dark-park', '/dark.png', 1, 1), ('fine-park', '/fine.png', 1, 1)""").update();
        jdbc.sql("""
                insert into level_reports (level_id, player_id, reason)
                select id, player, 'too <dark> for ' || player from levels, (values ('ann'), ('bob')) players (player)
                where slug = 'dark-park'""").update();

        mvc.perform(get("/admin/reports").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/admin/levels/dark-park\"")))
                .andExpect(content().string(containsString("too &lt;dark&gt; for ann")))
                .andExpect(content().string(containsString("too &lt;dark&gt; for bob")))
                .andExpect(content().string(not(containsString("fine-park"))));
        mvc.perform(get("/admin/reports")).andExpect(status().is3xxRedirection()); // to the login
    }

    @Test
    void addsAndChangesAMeaning() throws Exception {
        jdbc.sql("insert into objects (slug, prompt_label) values ('rare-spoon', 'a rare spoon')").update();
        mvc.perform(get("/admin/meanings").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"rare-spoon\"")))
                .andExpect(content().string(containsString("used for counting before calculators"))); // no level has an abacus

        for (String meaning : List.of("A spoon.", "A very rare spoon.")) {
            mvc.perform(saveMeaning("rare-spoon", " " + meaning + " ")).andExpect(redirectedUrl("/admin/meanings#rare-spoon"));
            assertThat(jdbc.sql("select meaning from object_meanings where slug = 'rare-spoon'").query(String.class).single())
                    .isEqualTo(meaning);
        }
        mvc.perform(saveMeaning("rare-spoon", " ")).andExpect(status().isBadRequest());
        mvc.perform(saveMeaning("rare-spoon", "x".repeat(501))).andExpect(status().isBadRequest());
        mvc.perform(saveMeaning("nowhere", "Nothing.")).andExpect(status().isNotFound());
    }

    @Test
    void deletesTheSelectedLevels() throws Exception {
        jdbc.sql("""
                insert into levels (slug, image_url, width, height)
                values ('one', '/1.png', 1, 1), ('two', '/2.png', 1, 1), ('three', '/3.png', 1, 1)""").update();
        mvc.perform(post("/admin/levels/delete").with(admin()).with(csrf()).param("level", "one", "two"))
                .andExpect(redirectedUrl("/admin/levels"))
                .andExpect(flash().attribute("done", startsWith("Deleted ")));
        assertThat(jdbc.sql("select slug from levels").query(String.class).list()).containsExactly("three");

        mvc.perform(post("/admin/levels/delete").with(admin()).with(csrf()))
                .andExpect(flash().attribute("problem", startsWith("Nothing deleted")));
        assertThat(jdbc.sql("select slug from levels").query(String.class).list()).containsExactly("three");
    }

    @Test
    void offersToImportApprovedLevelsThatAreNotInTheGame() throws Exception {
        mvc.perform(get("/admin/levels").with(admin())).andExpect(content().string(not(containsString("/levels/import"))));
        when(drafts.findApproved()).thenReturn(Set.of("park-001"));
        when(drafts.findApprovedBundle("park-001")).thenReturn(Optional.of(new BundleFiles(
                """
                {"schemaVersion": 1, "level": "park-002", "objects": []}""".getBytes(), new byte[0], new byte[0])));
        mvc.perform(get("/admin/levels").with(admin()))
                .andExpect(content().string(containsString("value=\"park-001\" checked")));
        mvc.perform(post("/admin/levels/import").with(admin()).with(csrf()).param("level", "park-001"))
                .andExpect(redirectedUrl("/admin/levels"))
                .andExpect(flash().attribute("problem", "Not imported: park-001: the manifest is for park-002"));
        mvc.perform(post("/admin/levels/import").with(admin()).with(csrf())).andExpect(redirectedUrl("/admin/levels"));
    }

    @Test
    void startsARunOrSaysWhyNot() throws Exception {
        when(pipeline.start(any())).thenReturn(new StartRunResult.Started(run(Run.Status.QUEUED)));
        mvc.perform(start()).andExpect(redirectedUrl("/admin")).andExpect(flash().attribute("done", containsString(ID)));
        verify(pipeline).start(argThat(request -> request.theme().equals("market") && request.style().equals("animated-3d")));
        when(pipeline.start(any())).thenReturn(new StartRunResult.QueueFull("10 runs are waiting or running"));
        mvc.perform(start()).andExpect(redirectedUrl("/admin"))
                .andExpect(flash().attribute("problem", startsWith("The queue is full: 10 runs")));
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
    void showsThePicturesOfALevelThePipelineRejected() throws Exception {
        var rejected = new Run.Level(LEVEL, "painted-anime", Run.LevelStatus.REJECTED, "kite: too \"big\"", List.of());
        var run = new Run(ID, Run.Status.FAILED, "market", "", 2, 7, List.of(rejected), "", "", Instant.EPOCH);
        when(drafts.findRun(ID)).thenReturn(Optional.of(new SavedRun(run, Set.of(), Map.of(LEVEL, 2))));
        when(drafts.findRejectedPicture(ID, LEVEL, 2)).thenReturn(Optional.of(new byte[]{1}));
        String picture = "/admin/runs/" + ID + "/levels/" + LEVEL + "/rejected-";

        mvc.perform(get("/admin/runs/" + ID).with(admin()))
                .andExpect(content().string(containsString("href=\"" + picture + "1.png\"")))
                .andExpect(content().string(containsString("href=\"" + picture + "2.png\"")))
                .andExpect(content().string(containsString("data-reasons=\"An earlier try.")))
                .andExpect(content().string(containsString("data-reasons=\"kite: too &quot;big&quot;\"")));
        mvc.perform(get(picture + "2.png").with(admin())).andExpect(content().bytes(new byte[]{1}));
        mvc.perform(get(picture + "3.png").with(admin())).andExpect(status().isNotFound());
        mvc.perform(get(picture + "2.png")).andExpect(status().is3xxRedirection()); // to the login
    }

    @Test
    void aFinishedRunIsNotWatched() throws Exception {
        when(drafts.findRun(ID)).thenReturn(Optional.of(new SavedRun(run(Run.Status.SUCCEEDED), Set.of(), Map.of())));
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
        when(drafts.findManifest(ID, LEVEL)).thenReturn(Optional.of(new DraftManifest(LEVEL, "market",
                List.of(new DraftManifest.HiddenObject("broom", "a straw broom", Map.of("en", "Broom"))),
                new DraftManifest.Provenance(BigInteger.valueOf(7), "levelgen 0.1.0", null, List.of(step)))));
        mvc.perform(get("/admin/runs/" + ID + "/levels/" + LEVEL).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Broom (a straw broom)")))
                .andExpect(content().string(containsString("A &lt;busy&gt; market")))
                .andExpect(content().string(containsString("the daily puzzle of 2026-12-19")))
                .andExpect(content().string(containsString("Theme market, style painted-anime, difficulty 2")))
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
                .param("theme", "market").param("style", "animated-3d").param("levels", "3").param("difficulty", "2").param("seed", "7");
    }

    private static MockHttpServletRequestBuilder saveMeaning(String slug, String meaning) {
        return post("/admin/meanings/" + slug).with(admin()).with(csrf()).param("meaning", meaning);
    }

    private static Run run(Run.Status status) {
        var call = new Run.ModelCall("image", "cloudflare", "flux", Duration.ofSeconds(3));
        return new Run(ID, status, "market", "", 2, 7,
                List.of(new Run.Level(LEVEL, "painted-anime", Run.LevelStatus.BUILT, "", List.of(call))), "", "abc",
                Instant.parse("2026-12-16T03:00:00Z"));
    }

    private static RequestPostProcessor admin() {
        return user("boss").authorities(new SimpleGrantedAuthority("ROLE_ADMIN"),
                FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.PASSWORD_AUTHORITY),
                FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.WEBAUTHN_AUTHORITY));
    }
}
