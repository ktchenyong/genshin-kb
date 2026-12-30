package com.genshin.kb.retrieval;

import com.genshin.kb.tokenizer.ChineseTokenizer;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EmbeddingPortTest {

    @Test
    void tokenHashEmbeddingIsDeterministicAndSemanticallyOrdered() {
        var tokenizer = new ChineseTokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt");
        var emb = new TokenHashEmbedding(tokenizer);
        float[] a = emb.embed("芙宁娜气氛值积累与元素爆发机制");
        float[] b = emb.embed("芙宁娜的元素爆发如何积累气氛值");
        float[] c = emb.embed("钟离玉璋护盾厚度与生命值上限挂钩");

        assertThat(a).hasSize(EmbeddingPort.DIMENSIONS);
        assertThat(emb.embed("芙宁娜气氛值积累与元素爆发机制")).isEqualTo(a);
        assertThat(cosine(a, b)).isGreaterThan(cosine(a, c));
    }

    @Test
    void ollamaEmbeddingParsesBatchResponse() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        StringBuilder json = new StringBuilder("{\"embeddings\":[[");
        for (int i = 0; i < EmbeddingPort.DIMENSIONS; i++) {
            json.append(i == 0 ? "0.5" : "0.0").append(i == EmbeddingPort.DIMENSIONS - 1 ? "" : ",");
        }
        json.append("]]}");
        server.expect(requestTo("http://localhost:11434/api/embed"))
                .andRespond(withSuccess(json.toString(), org.springframework.http.MediaType.APPLICATION_JSON));

        var service = new OllamaEmbeddingService("http://localhost:11434/", "bge-m3", builder);
        var vectors = service.embedAll(java.util.List.of("芙宁娜什么元素"));
        assertThat(vectors).hasSize(1);
        assertThat(vectors.get(0)).hasSize(1024);
        assertThat(vectors.get(0)[0]).isEqualTo(0.5f);
        server.verify();
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
