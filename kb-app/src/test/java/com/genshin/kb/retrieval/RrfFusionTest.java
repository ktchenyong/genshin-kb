package com.genshin.kb.retrieval;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RrfFusionTest {

    @Test
    void missingLegContributesZeroAndDualHitRanksFirst() {
        var scores = RrfFusion.scores(List.of(1L, 2L), List.of(2L, 3L), 60);
        assertThat(scores).containsOnlyKeys(1L, 2L, 3L);
        assertThat(scores.get(1L)).isEqualTo(1.0 / 61);
        assertThat(scores.get(2L)).isEqualTo(1.0 / 61 + 1.0 / 62);
        assertThat(scores.get(3L)).isEqualTo(1.0 / 62);
        assertThat(RrfFusion.idsInOrder(scores, 3)).containsExactly(2L, 1L, 3L);
    }

    @Test
    void rankUsesReturnedArrayIndexNotDatabaseRowNumber() {
        assertThat(RrfFusion.fuse(List.of(10L, 11L), List.of(), 60, 5))
                .containsExactly(10L, 11L);
        assertThat(RrfFusion.fuse(List.of(), List.of(), 60, 5)).isEmpty();
    }
}
