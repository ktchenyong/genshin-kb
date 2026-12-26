package com.genshin.kb.agent;

import java.util.List;

/**
 * 业务侧与具体编排实现的隔离层（§2）：W1 用规则占位，W3/W4 接 ChatClient，P1 接 ModelGraphAgent。
 */
public interface AgentPort {
    AgentAnswer answer(String question, int gameVersionNum, String gameVersion);

    record AgentAnswer(String text, List<String> citations) {
        public static AgentAnswer of(String text) {
            return new AgentAnswer(text, List.of());
        }
    }
}
