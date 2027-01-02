package com.example.musing_BE.recommendation.domain;

import com.example.musing_BE.recommendation.dto.CandidateTrack;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Taste — 고른 장르·가수와 곡 맞추기")
class TasteTest {

    private CandidateTrack track(String artist, String genre, String acousticness) {
        return new CandidateTrack(1L, "곡", artist, null, null, "preview", new BigDecimal("0.5"),
                new BigDecimal("0.5"), acousticness == null ? null : new BigDecimal(acousticness), genre, true);
    }

    @ParameterizedTest
    @CsvSource({
            "인디, 인디 록, true", "인디, 한국 인디, true", "힙합, 힙합/랩, true", "R&B, R&B/소울, true",
            "밴드, 록, true", "밴드, 얼터너티브, true", "OST, TV OST, true", "일렉, 일렉트로니카, true",
            "클래식, 뉴에이지, true", "팝, 팝, true",
            "팝, K-Pop, false", "팝, 한국 포크 팝, false", "발라드, K-Pop, false", "없는 장르, K-Pop, false"
    })
    void genre(String liked, String trackGenre, boolean expected) {
        assertThat(Taste.of(List.of(liked), null).likesGenre(track("가수", trackGenre, null))).isEqualTo(expected);
    }

    @Test
    @DisplayName("어쿠스틱은 장르 이름 대신 분석값으로 본다")
    void acoustic() {
        Taste taste = Taste.of(List.of("어쿠스틱"), null);
        assertThat(taste.likesGenre(track("가수", "K-Pop", "0.80"))).isTrue();
        assertThat(taste.likesGenre(track("가수", "K-Pop", "0.30"))).isFalse();
        assertThat(taste.likesGenre(track("가수", "K-Pop", null))).isFalse();
    }

    @Test
    @DisplayName("함께 부른 곡도 좋아하는 가수의 곡이고, 이름 일부만 같은 가수는 아니다")
    void artist() {
        Taste taste = Taste.of(null, List.of("결", "IU"));
        assertThat(taste.likesArtist(track("결 & TOMO", null, null))).isTrue();
        assertThat(taste.likesArtist(track("iu", null, null))).isTrue();
        assertThat(taste.likesArtist(track("한결", null, null))).isFalse();
    }
}
