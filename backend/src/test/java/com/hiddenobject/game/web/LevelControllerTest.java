package com.hiddenobject.game.web;

import com.hiddenobject.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LevelControllerTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aPlayerReportsALevelWithAReason() throws Exception {
        long levelId = jdbc.sql("""
                insert into levels (slug, image_url, width, height) values ('reported', '/x.png', 1, 1)
                returning id""").query(Long.class).single();
        try {
            Cookie[] player = chooseNickname();
            mvc.perform(report(levelId, "Two brooms")).andExpect(status().isUnauthorized());
            mvc.perform(report(levelId, " ").cookie(player)).andExpect(status().isBadRequest());
            mvc.perform(report(levelId, "x".repeat(501)).cookie(player)).andExpect(status().isBadRequest());
            mvc.perform(report(-1, "Two brooms").cookie(player)).andExpect(status().isNotFound());
            mvc.perform(report(levelId, "Two brooms").cookie(player)).andExpect(status().isNoContent());

            assertThat(jdbc.sql("select reason from level_reports").query(String.class).list()).containsExactly("Two brooms");
        } finally {
            jdbc.sql("delete from levels where slug = 'reported'").update();
        }
    }

    private Cookie[] chooseNickname() throws Exception {
        return mvc.perform(post("/api/session").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\": \"Ann\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookies();
    }

    private static MockHttpServletRequestBuilder report(long levelId, String reason) {
        return post("/api/levels/" + levelId + "/reports").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"" + reason + "\"}");
    }
}
