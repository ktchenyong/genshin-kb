package com.genshin.kb.agent;

import com.genshin.kb.domain.EntityLookupService;
import org.springframework.stereotype.Component;

/**
 * W1 占位实现：不依赖 LLM 与外部数据库，让 /chat 先能答一句「芙宁娜什么元素」。
 * W3 接入混合检索与引用，W4 接入 ChatClient + SSE 流式输出。
 */
@Component
public class RuleBasedAgentPort implements AgentPort {
    private final EntityLookupService entityLookup;

    public RuleBasedAgentPort(EntityLookupService entityLookup) {
        this.entityLookup = entityLookup;
    }

    @Override
    public AgentAnswer answer(String question, int gameVersionNum, String gameVersion) {
        String q = question == null ? "" : question;
        if (q.contains("芙宁娜") && (q.contains("元素") || q.contains("属性"))) {
            return AgentAnswer.of("芙宁娜是水元素角色（当前版本 " + gameVersion + "）。");
        }
        if (q.contains("钟离") && q.contains("元素")) {
            return AgentAnswer.of("钟离是岩元素角色（当前版本 " + gameVersion + "）。");
        }
        if (q.contains("水神")) {
            String canonical = entityLookup.canonicalName("水神");
            return AgentAnswer.of("「" + canonical + "」是水元素角色（当前版本 " + gameVersion + "）。");
        }
        return AgentAnswer.of("W1 骨架已就绪：当前版本 " + gameVersion
                + "（版本整数 " + gameVersionNum + "）。检索、工具调用与引用将在 W2–W4 接入。");
    }
}
