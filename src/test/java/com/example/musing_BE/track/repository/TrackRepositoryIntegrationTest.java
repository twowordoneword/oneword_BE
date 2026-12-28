package com.example.musing_BE.track.repository;

import com.example.musing_BE.track.domain.TrackOrigin;
import com.example.musing_BE.track.dto.FeatureTarget;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.service.KoreanArtistResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@DisplayName("TrackRepository — 감정값 대기열과 한국 가수 표시")
class TrackRepositoryIntegrationTest {

    @Autowired TrackRepository tracks;
    @Autowired KoreanArtistResolver resolver;

    private final String tag = UUID.randomUUID().toString().substring(0, 8);

    private Track save(String name, String artist, TrackOrigin origin, Boolean korean) {
        return tracks.saveAndFlush(Track.builder().name(name + tag).artist(artist + tag)
                .previewUrl("p").origin(origin).isKorean(korean).build());
    }

    private List<Long> pendingIds(LocalDateTime now) {
        return tracks.findFeaturePending(now, Limit.of(10_000)).stream().map(FeatureTarget::id).toList();
    }

    @Test
    @DisplayName("미뤄 둔 곡은 그날이 지나야 다시 대기열에 나온다")
    void postponedTracksLeaveTheQueue() {
        Track ready = save("a", "x", TrackOrigin.SURVEY, true);
        Track waiting = save("b", "x", TrackOrigin.SURVEY, true);
        LocalDateTime now = LocalDateTime.now();
        waiting.postponeFeatures(now.plusDays(7));
        tracks.saveAndFlush(waiting);

        assertThat(pendingIds(now)).contains(ready.getId()).doesNotContain(waiting.getId());
        assertThat(pendingIds(now.plusDays(8))).contains(ready.getId(), waiting.getId());
    }

    @Test
    @DisplayName("해외 곡이 먼저 나오고, 같은 차례 안에서는 먼저 들어온 곡부터 나온다")
    void foreignTracksComeFirst() {
        Long korean = save("a", "x", TrackOrigin.SURVEY, true).getId();
        Long unknown = save("b", "y", TrackOrigin.SURVEY, null).getId();
        Long foreign1 = save("c", "z", TrackOrigin.SURVEY, false).getId();
        Long foreign2 = save("d", "z", TrackOrigin.SURVEY, false).getId();

        assertThat(pendingIds(LocalDateTime.now()))
                .containsSubsequence(foreign1, foreign2, korean, unknown);
    }

    @Test
    @DisplayName("영어 표기를 처음 알게 되면 미뤄 둔 곡도 바로 다시 묻고, 두 번째부터는 그대로 둔다")
    void englishNameRequeuesOnce() {
        Track t = save("야생화", "박효신", TrackOrigin.SURVEY, true);
        LocalDateTime now = LocalDateTime.now();
        t.postponeFeatures(now.plusDays(7));
        tracks.saveAndFlush(t);

        assertThat(tracks.updateEnglish(t.getName(), t.getArtist(), "Wild Flower", "Park Hyo Shin")).isEqualTo(1);
        assertThat(pendingIds(now)).contains(t.getId());

        Track again = tracks.findById(t.getId()).orElseThrow();
        assertThat(again.getEnglishName()).isEqualTo("Wild Flower");
        again.postponeFeatures(now.plusDays(7));
        tracks.saveAndFlush(again);
        assertThat(tracks.updateEnglish(t.getName(), t.getArtist(), "Wild Flower", "Park Hyo Shin")).isZero();
        assertThat(pendingIds(now)).doesNotContain(t.getId());
    }

    @Test
    @DisplayName("배치가 표시한 값이 한글 여부보다 우선하고, 사용자가 붙인 곡은 근거로 쓰지 않는다")
    void batchFlagWins() {
        save("a", "PINK", TrackOrigin.USER, true);
        assertThat(resolver.isKorean("PINK" + tag)).isFalse();
        assertThat(resolver.isKorean("요루시카" + tag)).isTrue();   // 처음 보는 가수는 한글 여부로 짐작

        save("b", "PINK", TrackOrigin.SURVEY, false);
        Track jp = save("c", "요루시카", TrackOrigin.SURVEY, true);
        tracks.updateKorean(List.of("PINK" + tag), true);
        tracks.updateKorean(List.of("요루시카" + tag), false);

        assertThat(resolver.isKorean("PINK" + tag)).isTrue();
        assertThat(resolver.isKorean("요루시카" + tag)).isFalse();
        assertThat(tracks.findById(jp.getId()).orElseThrow().getIsKorean()).isFalse();
    }
}
