package com.genshin.kb.web;

import com.genshin.kb.agent.AgentPort;
import com.genshin.kb.agent.ChatService;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.ingest.IndexingService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** W4 服务端护栏单测：管理端点令牌、限流与安全响应头（§10 / §9.1）。 */
class ApiGuardFilterTest {

    private MockMvc mvc(String adminToken, int limitPerMinute) {
        IndexingService indexing = mock(IndexingService.class);
        when(indexing.replaceBySourceFile()).thenReturn(
                new IndexingService.IngestResult("OK", 90, java.util.List.of()));
        AgentPort agent = mock(AgentPort.class);
        when(agent.answer(any(), anyInt(), any())).thenReturn(AgentPort.AgentAnswer.of("测试回答"));
        var props = new KbProperties("7.3",
                new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                new KbProperties.Retrieval(20, 20, 60, 8),
                new KbProperties.Agent(4, 4096, 15000));

        return MockMvcBuilders.standaloneSetup(
                        new AdminController(indexing), new ChatController(new ChatService(props, agent)))
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new ApiGuardFilter(adminToken, limitPerMinute))
                .build();
    }

    @Test
    void adminEndpointRequiresConfiguredToken() throws Exception {
        MockMvc mvc = mvc("s3cret", 30);
        var denied = mvc.perform(post("/api/v1/admin/ingest"))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(body(denied)).contains("invalid admin token");

        mvc.perform(post("/api/v1/admin/ingest").header("Authorization", "Bearer wrong"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/admin/ingest").header("Authorization", "Bearer s3cret"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/admin/ingest").header("X-Admin-Token", "s3cret"))
                .andExpect(status().isOk());
    }

    @Test
    void adminEndpointFailsClosedWhenTokenMissing() throws Exception {
        var result = mvc("", 30).perform(post("/api/v1/admin/ingest"))
                .andExpect(status().isServiceUnavailable())
                .andReturn();
        assertThat(body(result)).contains("set KB_ADMIN_TOKEN");
    }

    @Test
    void rateLimitsChatStreamAndSetsSecurityHeaders() throws Exception {
        MockMvc mvc = mvc("s3cret", 2);
        String json = "{\"question\":\"芙宁娜什么元素\"}";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/chat/stream")
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("Cache-Control", "no-store"));
        }
        var limited = mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andReturn();
        assertThat(body(limited)).contains("rate limit exceeded: 2 req/min");
    }

    @Test
    void badJsonAndBlankQuestionReturnReadableBadRequest() throws Exception {
        MockMvc mvc = mvc("s3cret", 30);
        var badJson = mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON).content("{not-json"))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(body(badJson)).contains("malformed JSON request");

        var blank = mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(body(blank)).contains("question must not be blank");

        var tooLong = mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + "a".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(body(tooLong)).contains("question too long");
    }

    @Test
    void unexpectedErrorDoesNotLeakStackTrace() throws Exception {
        AgentPort failing = mock(AgentPort.class);
        when(failing.answer(any(), anyInt(), any())).thenThrow(new IllegalStateException("secret-db-dsn"));
        var props = new KbProperties("7.3",
                new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                new KbProperties.Retrieval(20, 20, 60, 8),
                new KbProperties.Agent(4, 4096, 15000));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ChatController(new ChatService(props, failing)))
                .setControllerAdvice(new ApiExceptionHandler()).build();

        var result = mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"测试\"}"))
                .andExpect(status().isInternalServerError())
                .andReturn();
        assertThat(body(result)).isEqualTo("{\"error\":\"internal server error\"}");
        assertThat(body(result)).doesNotContain("secret-db-dsn");
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
