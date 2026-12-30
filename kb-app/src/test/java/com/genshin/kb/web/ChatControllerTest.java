package com.genshin.kb.web;

import com.genshin.kb.agent.ChatService;
import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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
        Path dataRoot = Files.isDirectory(Path.of("data/characters")) ? Path.of("data") : Path.of("../data");
        FactCatalog catalog = FactCatalog.load(dataRoot);
        chatService = new ChatService(properties, new RuleBasedAgentPort(
                new EntityLookupService(catalog), new BuildCalculator(catalog), catalog));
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
        assertThat(body.split("event:delta", -1).length - 1).as("delta 应分块推送以呈现流式效果").isGreaterThan(1);
        assertThat(body).contains("芙宁娜是水元素", "\"gameVersion\":\"7.3\"");
    }

    @Test
    void rejectsMalformedVersion() throws Exception {
        var result = mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"芙宁娜什么元素\",\"version\":\"7.3.1\"}"))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("bad version: 7.3.1");
    }

    @Test
    void honorsExplicitVersionForEvalBatch() {
        assertThat(chatService.chat("芙宁娜什么元素", "4.0").gameVersion()).isEqualTo("4.0");
        assertThat(chatService.chat("芙宁娜什么元素", "4.0").gameVersionNum()).isEqualTo(400);
    }

    @Test
    void answersNumericQuestionViaBuildCalculator() {
        var r = chatService.chat("90 级芙宁娜带专武的基础生命值是多少？", "7.3");
        assertThat(r.text()).contains("15307", "build_calculator");
        assertThat(r.citations()).contains("data/characters/FURINA.json",
                "data/weapons/SPLENDOR_OF_TRANQUIL_WATERS.json");

        var full = chatService.chat("水神带专武的基础面板", "7.3");
        assertThat(full.text()).contains("786", "138.2");
    }

    @Test
    void respectsCharacterVersionAvailability() {
        var beforeRelease = chatService.chat("水神什么元素", "4.1");
        assertThat(beforeRelease.text()).doesNotContain("芙宁娜是水元素");
    }
}
