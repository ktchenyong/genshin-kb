package com.genshin.kb.agent;

import java.util.List;

/**
 * 业务侧与具体编排实现的隔离层（§2）：W1-W3 用规则占位 + 确定性工具 + 混合检索，
 * W4 接 ChatClient，P1 接 ModelGraphAgent。
 */
public interface AgentPort {
    AgentAnswer answer(String question, int gameVersionNum, String gameVersion);

    record AgentAnswer(String text, List<String> citations, List<Citation> sources) {
        public static AgentAnswer of(String text) {
            return new AgentAnswer(text, List.of(), List.of());
        }

        public static AgentAnswer of(String text, List<String> citations) {
            return new AgentAnswer(text, citations, List.of());
        }

        public record Citation(int id, String title, String version, String sourceFile) {
        }
    }
}
