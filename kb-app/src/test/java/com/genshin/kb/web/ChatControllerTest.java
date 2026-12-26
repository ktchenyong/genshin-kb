package com.genshin.kb.web;

import com.genshin.kb.agent.ChatService;
import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.EntityLookupService;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerTest {
    private MockMvc mockMvc;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        KbProperties properties = new KbProperties("7.3",
                new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                new KbProperties.Retrieval(20, 20, 60, 8),
                new KbProperties.Agent(4, 4096, 15000));
        chatService = new ChatService(properties, new RuleBasedAgentPort(new EntityLookupService()));
        mockMvc = MockMvcBuilders.standaloneSetup(new ChatController(chatService)).build();
    }

    @Test
    void answersElementQuestionWithDefaultVersion() throws Exception {
        var result = mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"芙宁娜什么元素\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("event:meta", "event:delta", "event:citation", "event:done");
        assertThat(body).contains("芙宁娜是水元素", "\"gameVersion\":\"7.3\"");
    }

    @Test
    void rejectsMalformedVersion() throws Exception {
        mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"芙宁娜什么元素\",\"version\":\"7.3.1\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void honorsExplicitVersionForEvalBatch() {
        assertThat(chatService.chat("芙宁娜什么元素", "4.0").gameVersion()).isEqualTo("4.0");
        assertThat(chatService.chat("芙宁娜什么元素", "4.0").gameVersionNum()).isEqualTo(400);
    }
}
