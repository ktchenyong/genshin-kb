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
 * 当前无生成 LLM：确定性答案一次算出后按块推送 delta（打字机观感，总耗时受上限保护）；
 * 后续接流式生成模型时改为逐 token 转发，前端协议不变。
 */
@RestController
@RequestMapping("/api/v1")
public class ChatController {
    /** 每次 delta 推送的字符数与间隔；超长答案自动放大块长，保证事件数 ≤ MAX_DELTA_EVENTS */
    private static final int DELTA_CHUNK_CHARS = 8;
    private static final int DELTA_CHUNK_DELAY_MS = 18;
    private static final int MAX_DELTA_EVENTS = 120;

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

        long started = System.currentTimeMillis();
        String traceId = UUID.randomUUID().toString();
        SseEmitter emitter = new SseEmitter(15_000L);
        String text = response.text() == null ? "" : response.text();
        int chunkSize = Math.max(DELTA_CHUNK_CHARS,
                (text.length() + MAX_DELTA_EVENTS - 1) / MAX_DELTA_EVENTS);
        try {
            emitter.send(SseEmitter.event().name("meta")
                    .data(Map.of("traceId", traceId, "sessionId", traceId, "gameVersion", response.gameVersion())));
            for (int i = 0; i < text.length(); i += chunkSize) {
                emitter.send(SseEmitter.event().name("delta")
                        .data(Map.of("text", text.substring(i, Math.min(i + chunkSize, text.length())))));
                if (i + chunkSize < text.length()) {
                    Thread.sleep(DELTA_CHUNK_DELAY_MS);
                }
            }
            List<Integer> citationIds = new java.util.ArrayList<>();
            if (response.sources().isEmpty()) {
                emitter.send(SseEmitter.event().name("citation")
                        .data(Map.of("id", 1, "title", "确定性工具结果（无检索片段）", "version", response.gameVersion())));
                citationIds.add(1);
            } else {
                for (var c : response.sources()) {
                    emitter.send(SseEmitter.event().name("citation")
                            .data(Map.of("id", c.id(), "title", c.title(), "version", c.version(),
                                    "sourceFile", c.sourceFile())));
                    citationIds.add(c.id());
                }
            }
            emitter.send(SseEmitter.event().name("done")
                    .data(Map.of("answerId", traceId, "citations", citationIds,
                            "latencyMs", System.currentTimeMillis() - started)));
            emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
