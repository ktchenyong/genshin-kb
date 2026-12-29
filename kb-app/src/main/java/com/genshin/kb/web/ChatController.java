package com.genshin.kb.web;

import com.genshin.kb.agent.ChatService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SSE 流式问答端点（§9.1 / §9.2）：推送 meta / delta / citation / done 四类事件。
 * W1 由 RuleBasedAgentPort 同步产出文本并一次发完；W4 接流式模型与真正的引用装配。
 */
@RestController
@RequestMapping("/api/v1")
public class ChatController {
    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping(value = "/chat/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter stream(@RequestBody(required = false) ChatRequest request) {
        ChatService.ChatResponse response;
        try {
            response = chatService.chat(request == null ? null : request.question(),
                    request == null ? null : request.version());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }

        String traceId = UUID.randomUUID().toString();
        SseEmitter emitter = new SseEmitter(15_000L);
        try {
            emitter.send(SseEmitter.event().name("meta")
                    .data(Map.of("traceId", traceId, "sessionId", traceId, "gameVersion", response.gameVersion())));
            emitter.send(SseEmitter.event().name("delta")
                    .data(Map.of("text", response.text())));
            emitter.send(SseEmitter.event().name("citation")
                    .data(Map.of("id", 1, "title", "W1 占位回答（无检索）", "version", response.gameVersion())));
            emitter.send(SseEmitter.event().name("done")
                    .data(Map.of("answerId", traceId, "citations", List.of(1), "latencyMs", 0)));
            emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
        return emitter;
    }

    /** Spring Boot 默认隐藏 ResponseStatusException 的 reason，这里显式回传，便于 ApiPost/前端排障 */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
                .body(Map.of("error", e.getReason() == null ? "Bad Request" : e.getReason()));
    }

    public record ChatRequest(String question, String version) {
    }
}
