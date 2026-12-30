package com.genshin.kb.agent;

import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.HybridSearchService.Hit;
import com.genshin.kb.retrieval.HybridSearchService.SearchResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * W4 无 LLM 集成测试（§12）：P0 无生成模型，以真实 FactCatalog + 确定性工具 + Mock 检索
 * 驱动 AgentPort，验证工具调用序列、强制引用与拒答分支；P1 接入 ChatClient 后
 * 可替换为 ScriptedChatModel 驱动同一组断言。
 */
class AgentPortIntegrationTest {

    private final KbProperties props = new KbProperties("7.3",
            new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
            new KbProperties.Retrieval(20, 20, 60, 8),
            new KbProperties.Agent(4, 4096, 15000));

    private ChatService chatWith(HybridSearchService search) {
        Path dataRoot = Files.isDirectory(Path.of("data/characters")) ? Path.of("data") : Path.of("../data");
        FactCatalog catalog = FactCatalog.load(dataRoot);
        var agent = new RuleBasedAgentPort(
                new EntityLookupService(catalog), new BuildCalculator(catalog), catalog, search);
        return new ChatService(props, agent);
    }

    @Test
    void simpleFactUsesEntityLookupWithoutRetrieval() {
        HybridSearchService search = mock(HybridSearchService.class);
        var response = chatWith(search).chat("芙宁娜什么元素？", "7.3");
        assertThat(response.text()).contains("芙宁娜是水元素", "entity_lookup");
        assertThat(response.citations()).contains("data/characters/FURINA.json");
        verifyNoInteractions(search);
    }

    @Test
    void numericQuestionUsesBuildCalculatorWithoutRetrieval() {
        HybridSearchService search = mock(HybridSearchService.class);
        var response = chatWith(search).chat("90 级芙宁娜带专武的基础生命值是多少？", "7.3");
        assertThat(response.text()).contains("15307", "build_calculator");
        assertThat(response.citations()).contains("data/characters/FURINA.json",
                "data/weapons/SPLENDOR_OF_TRANQUIL_WATERS.json");
        verifyNoInteractions(search);
    }

    @Test
    void mechanismQuestionGoesThroughHybridSearchWithCitation() {
        HybridSearchService search = mock(HybridSearchService.class);
        var hit = new Hit(1L, "芙宁娜 2 命是生命值提升与伤害加成的关键节点。",
                "G001 / 芙宁娜命座", "4.2", null, List.of("4.2", "7.3"),
                "G001_furina_constellations.md", "芙宁娜命座", 0.032);
        when(search.search(eq("芙宁娜几命质变？"), eq(703), isNull(), eq(8)))
                .thenReturn(new SearchResult(List.of(hit), List.of(1L), List.of(1L)));

        var response = chatWith(search).chat("芙宁娜几命质变？", "7.3");
        assertThat(response.text()).contains("G001 / 芙宁娜命座", "2 命");
        assertThat(response.citations()).containsExactly("G001_furina_constellations.md");
        assertThat(response.sources()).hasSize(1);
        assertThat(response.sources().get(0).title()).isEqualTo("G001 / 芙宁娜命座");
        verify(search).search(eq("芙宁娜几命质变？"), eq(703), isNull(), eq(8));
    }

    @Test
    void outOfScopeQuestionRefusesWithoutRetrieval() {
        HybridSearchService search = mock(HybridSearchService.class);
        var response = chatWith(search).chat("下个版本会出的新角色强度怎么样？", "7.3");
        assertThat(response.text()).contains("不予回答");
        assertThat(response.citations()).isEmpty();
        verifyNoInteractions(search);
    }

    @Test
    void invalidVersionFailsFastWithBadRequestReason() {
        HybridSearchService search = mock(HybridSearchService.class);
        assertThatThrownBy(() -> chatWith(search).chat("芙宁娜什么元素？", "7.3.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bad version: 7.3.1");
        verifyNoInteractions(search);
    }
}
