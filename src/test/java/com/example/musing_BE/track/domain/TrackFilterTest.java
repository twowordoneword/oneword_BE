package com.example.musing_BE.track.domain;

import com.example.musing_BE.track.dto.CollectedTrack;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TrackFilter — 후보로 쓸 곡 고르기")
class TrackFilterTest {

    private CollectedTrack track(String name, String album, String preview) {
        return new CollectedTrack(1L, 2L, name, "아티스트", album, "art", preview, "K-Pop");
    }

    @Test
    @DisplayName("미리듣기가 없으면 제외한다")
    void requiresPreview() {
        assertThat(TrackFilter.isUsable(track("정상곡", "앨범", "preview"))).isTrue();
        assertThat(TrackFilter.isUsable(track("정상곡", "앨범", null))).isFalse();
        assertThat(TrackFilter.isUsable(track("정상곡", "앨범", "   "))).isFalse();
    }

    @Test
    @DisplayName("Live·Instrumental 등 파생 버전은 제외한다")
    void excludesDerivedVersions() {
        assertThat(TrackFilter.isUsable(track("외사랑 (Live)", "앨범", "p"))).isFalse();
        assertThat(TrackFilter.isUsable(track("자장가 II (Instrumental)", "앨범", "p"))).isFalse();
        assertThat(TrackFilter.isUsable(track("좋은 날 (Remix)", "앨범", "p"))).isFalse();
        assertThat(TrackFilter.isUsable(track("밤편지 (Remastered 2020)", "앨범", "p"))).isFalse();
        assertThat(TrackFilter.isUsable(track("사랑이라는 이유로 (Inst.)", "앨범", "p"))).isFalse();
    }

    @Test
    @DisplayName("원곡은 통과한다")
    void keepsOriginals() {
        assertThat(TrackFilter.isUsable(track("밤편지", "앨범", "p"))).isTrue();
        assertThat(TrackFilter.isUsable(track("서른 즈음에", "앨범", "p"))).isTrue();
        assertThat(TrackFilter.isUsable(track("어느 60대 노부부 이야기", "앨범", "p"))).isTrue();
    }

    @Test
    @DisplayName("DJ Mix 모음집은 제외한다")
    void excludesDjMixAlbum() {
        assertThat(TrackFilter.isUsable(track("FaSHioN (Mixed)", "INS LAND: DJ Mix", "p"))).isFalse();
    }

    @Test
    @DisplayName("이름이나 아티스트가 없으면 제외한다")
    void requiresNameAndArtist() {
        assertThat(TrackFilter.isUsable(new CollectedTrack(1L, 2L, null, "가수", "앨범", "a", "p", "Pop"))).isFalse();
        assertThat(TrackFilter.isUsable(new CollectedTrack(1L, 2L, "곡", null, "앨범", "a", "p", "Pop"))).isFalse();
        assertThat(TrackFilter.isUsable(null)).isFalse();
    }

    @Test
    @DisplayName("괄호 안에 다른 말이 앞서 붙은 파생 버전도 제외한다")
    void excludesPrefixedDerivedVersions() {
        for (String name : new String[]{"Ditto (250 Remix)", "처음처럼 (2004 Live Version)", "ETA (Mixed)",
                "봄이 온다면 (Drama Ver.) [Inst.]", "나무 (Db 여자키) [MR]", "Mood (Sped Up Version)", "202 (DEMO)",
                "Lovesick Girls (Japan Version)", "Really (BLACKPINK 2019-2020 WORLD TOUR)"}) {
            assertThat(TrackFilter.isUsable(track(name, "앨범", "p"))).as(name).isFalse();
        }
    }

    @Test
    @DisplayName("참여 가수 이름이나 평범한 제목은 파생 버전으로 오해하지 않는다")
    void keepsLookalikes() {
        for (String name : new String[]{"티격태격 (feat. DPR LIVE)", "Live Forever", "Intro : JANE with FKJ",
                "Interlude : Shadow", "잔소리 (with 슬옹) [feat. 슬옹]", "안녕 (yours)", "All I Wanna Do (Alive)"}) {
            assertThat(TrackFilter.isUsable(track(name, "앨범", "p"))).as(name).isTrue();
        }
    }

    @Test
    @DisplayName("노래가 아닌 트랙은 제외한다 — 앨범 설명·콩트·전주만 있는 곡")
    void excludesNonSongs() {
        assertThat(TrackFilter.isUsable(new CollectedTrack(1L, 2L, "JENNIE on with the IE", "제니",
                "앨범", "art", "p", "낭송"))).isFalse();
        for (String name : new String[]{"Skit: Expectation!", "여름밤 (skit)", "Intro.", "OUTRO"}) {
            assertThat(TrackFilter.isUsable(track(name, "앨범", "p"))).as(name).isFalse();
        }
    }
}
