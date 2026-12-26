package com.genshin.kb.tokenizer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChineseTokenizerTest {
    private final ChineseTokenizer tokenizer = new ChineseTokenizer(
            "classpath:dict/genshin.dict", "classpath:dict/stop_words.txt");

    @Test
    void domainTermsAreRecognized() {
        assertThat(tokenizer.tokenizeToTokens("芙宁娜的专武是什么"))
                .contains("芙宁娜", "专武")
                .doesNotContain("什么", "是", "的");
        assertThat(tokenizer.tokenizeToTokens("芙宁娜")).contains("芙宁娜");
    }

    @Test
    void keepsTermFrequencyWithoutDistinct() {
        List<String> tokens = tokenizer.tokenizeToTokens("命座 命座 命座 质变");
        assertThat(tokens.stream().filter("命座"::equals).count()).isEqualTo(3);
    }

    @Test
    void queryTokensFeedTextArrayWithoutStringConcatenation() {
        List<String> tokens = tokenizer.tokenizeToTokens("芙宁娜的专武是什么");
        assertThat(tokens).containsExactly("芙宁娜", "专武");
        assertThat(tokenizer.tokenize("芙宁娜的专武是什么")).isEqualTo("芙宁娜 专武");
    }
}
