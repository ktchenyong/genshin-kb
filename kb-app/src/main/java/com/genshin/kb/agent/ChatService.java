package com.genshin.kb.agent;

import com.genshin.kb.config.KbProperties;
import com.genshin.kb.util.VersionCodec;
import org.springframework.stereotype.Service;

import java.util.List;

/** 统一校验请求版本并调用 AgentPort（§9.1 / §11.3） */
@Service
public class ChatService {
    private final KbProperties properties;
    private final AgentPort agentPort;

    public ChatService(KbProperties properties, AgentPort agentPort) {
        this.properties = properties;
        this.agentPort = agentPort;
    }

    public static final int MAX_QUESTION_LENGTH = 500;

    public ChatResponse chat(String question, String version) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        if (question.length() > MAX_QUESTION_LENGTH) {
            throw new IllegalArgumentException("question too long: max " + MAX_QUESTION_LENGTH + " chars");
        }
        String effective = (version == null || version.isBlank())
                ? properties.currentGameVersion() : version.trim();
        int q = VersionCodec.toNum(effective); // 非法版本直接 400，评测批跑靠它覆盖历史版本
        AgentPort.AgentAnswer answer = agentPort.answer(question, q, effective);
        return new ChatResponse(effective, q, answer.text(), answer.citations(), answer.sources());
    }

    public record ChatResponse(String gameVersion, int gameVersionNum, String text, List<String> citations,
                               List<AgentPort.AgentAnswer.Citation> sources) {
    }
}
