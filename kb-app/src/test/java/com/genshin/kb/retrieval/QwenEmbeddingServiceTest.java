package com.genshin.kb.retrieval;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class QwenEmbeddingServiceTest {

    private static final String ENDPOINT = "https://dashscope.aliyuncs.com/compatible-mode/v1";

    @Test
    void sendsBearerKeyAndParses1024Dimensions() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(ENDPOINT + "/embeddings"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer sk-test-key"))
                .andExpect(jsonPath("$.model").value("text-embedding-v4"))
                .andExpect(jsonPath("$.dimensions").value(1024))
                .andExpect(jsonPath("$.input.length()").value(1))
                .andRespond(withSuccess(embeddingResponse(1, 0.25f), MediaType.APPLICATION_JSON));

        var service = new QwenEmbeddingService(ENDPOINT, "text-embedding-v4", "sk-test-key", 10, builder);
        var vectors = service.embedAll(List.of("芙宁娜什么元素"));

        assertThat(vectors).hasSize(1);
        assertThat(vectors.get(0)).hasSize(EmbeddingPort.DIMENSIONS);
        assertThat(vectors.get(0)[0]).isEqualTo(0.25f);
        server.verify();
    }

    @Test
    void splitsRequestIntoBatchesOfTen() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(ENDPOINT + "/embeddings"))
                .andExpect(jsonPath("$.input.length()").value(10))
                .andRespond(withSuccess(embeddingResponse(10, 0.1f), MediaType.APPLICATION_JSON));
        server.expect(requestTo(ENDPOINT + "/embeddings"))
                .andExpect(jsonPath("$.input.length()").value(2))
                .andRespond(withSuccess(embeddingResponse(2, 0.2f), MediaType.APPLICATION_JSON));

        List<String> inputs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            inputs.add("chunk-" + i);
        }
        var service = new QwenEmbeddingService(ENDPOINT, "text-embedding-v4", "sk-test-key", 10, builder);
        var vectors = service.embedAll(inputs);

        assertThat(vectors).hasSize(12);
        assertThat(vectors.get(0)[0]).isEqualTo(0.1f);
        assertThat(vectors.get(11)[0]).isEqualTo(0.2f);
        server.verify();
    }

    @Test
    void failsFastWhenKeyMissing() {
        assertThatThrownBy(() -> QwenEmbeddingService.requireApiKey("  ", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QWEN-EMBEDING-KEY");
        assertThat(QwenEmbeddingService.requireApiKey(null, " sk-from-env ")).isEqualTo("sk-from-env");
    }

    private static String embeddingResponse(int count, float firstValue) {
        StringBuilder json = new StringBuilder("{\"data\":[");
        for (int i = 0; i < count; i++) {
            json.append("{\"index\":").append(i).append(",\"embedding\":[");
            for (int d = 0; d < EmbeddingPort.DIMENSIONS; d++) {
                json.append(d == 0 ? firstValue : 0.0f).append(d == EmbeddingPort.DIMENSIONS - 1 ? "" : ",");
            }
            json.append("]}").append(i == count - 1 ? "" : ",");
        }
        return json.append("]}").toString();
    }
}
