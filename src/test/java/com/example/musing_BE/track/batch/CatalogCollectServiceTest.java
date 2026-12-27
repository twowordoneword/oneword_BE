package com.example.musing_BE.track.batch;

import com.example.musing_BE.track.client.ItunesClient;
import com.example.musing_BE.track.domain.TrackOrigin;
import com.example.musing_BE.track.dto.CatalogCollectRequest.Artist;
import com.example.musing_BE.track.dto.CatalogCollectResult;
import com.example.musing_BE.track.dto.CollectedTrack;
import com.example.musing_BE.track.repository.TrackRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("CatalogCollectService — 확인한 가수의 곡 모으기")
class CatalogCollectServiceTest {

    private static final Artist IU = new Artist("아이유", "IU", 100L, true);

    @Mock ItunesClient itunes;
    @Mock TrackCollector collector;
    @Mock TrackRepository trackRepository;
    @InjectMocks CatalogCollectService service;
    @Captor ArgumentCaptor<List<CollectedTrack>> saved;

    @BeforeEach
    void setUp() {
        given(collector.upsertAll(any(), any())).willReturn(new TrackCollector.Counts(0, 1, 0));
    }

    private CollectedTrack track(long id, long artistId, String name) {
        return new CollectedTrack(id, artistId, name, "아이유", "앨범", "art", "p", "K-Pop");
    }

    private List<String> savedNames() {
        verify(collector).upsertAll(saved.capture(), eq(TrackOrigin.SURVEY));
        return saved.getValue().stream().map(CollectedTrack::name).toList();
    }

    @Test
    @DisplayName("검색 순서대로, 다른 가수의 곡은 빼고, 한글 제목으로 저장한다")
    void keepsRankAndUsesKoreanTitles() {
        given(itunes.searchArtistSongs("IU", 100, "us")).willReturn(List.of(
                track(3, 100, "Good Day"), track(9, 999, "Cover"), track(1, 100, "Through the Night")));
        given(itunes.lookupByIds(List.of(3L, 1L), "kr")).willReturn(List.of(
                track(1, 100, "밤편지"), track(3, 100, "좋은 날")));

        service.collect(List.of(IU), 2);

        assertThat(savedNames()).containsExactly("좋은 날", "밤편지");
        verify(itunes, never()).lookupArtistSongs(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("같은 곡의 다른 표기와 파생 버전은 곡 수에 넣지 않고, 모자라면 카탈로그로 채운다")
    void dedupesThenTopsUp() {
        given(itunes.searchArtistSongs(anyString(), anyInt(), anyString())).willReturn(List.of(
                track(1, 100, "a"), track(2, 100, "b"), track(3, 100, "c")));
        given(itunes.lookupByIds(any(), anyString())).willReturn(List.of(
                track(1, 100, "잔소리 (with 슬옹) [feat. 슬옹]"), track(2, 100, "잔소리"), track(3, 100, "삐삐 (Live)")));
        given(itunes.lookupArtistSongs(100L, 200, "kr")).willReturn(List.of(
                track(4, 100, "잔소리!"), track(5, 100, "마음"), track(6, 100, "무릎"), track(7, 100, "셋째")));

        service.collect(List.of(IU), 3);

        assertThat(savedNames()).containsExactly("잔소리 (with 슬옹) [feat. 슬옹]", "마음", "무릎");
    }

    @Test
    @DisplayName("스토어마다 곡 번호가 다르면 제목으로 찾아 원래 순위에 넣는다")
    void matchesByTitleWhenIdsDiffer() {
        given(itunes.searchArtistSongs(anyString(), anyInt(), anyString())).willReturn(List.of(
                track(1, 100, "Shut Down"), track(2, 100, "STAY")));
        given(itunes.lookupByIds(any(), anyString())).willReturn(List.of(track(2, 100, "STAY")));
        given(itunes.lookupArtistSongs(anyLong(), anyInt(), anyString())).willReturn(List.of(
                track(8, 100, "수록곡"), track(9, 100, "Shut Down")));

        service.collect(List.of(IU), 2);

        assertThat(savedNames()).containsExactly("Shut Down", "STAY");
    }

    @Test
    @DisplayName("한국 가수 여부는 이름이 아니라 목록의 값으로 맞춘다")
    void appliesKoreanFlag() {
        found();

        service.collect(List.of(new Artist("요루시카", "Yorushika", 100L, false)), 1);

        verify(trackRepository).updateKorean(Set.of("아이유"), false);
    }

    @Test
    @DisplayName("미국 스토어의 표기를 함께 적고, 표기가 같거나 모르는 곡은 적지 않는다")
    void savesEnglishNames() {
        given(itunes.searchArtistSongs(anyString(), anyInt(), anyString())).willReturn(List.of(
                us(1, "Through the Night"), track(2, 100, "Celebrity"), us(3, "Coin")));
        given(itunes.lookupByIds(any(), anyString())).willReturn(List.of(
                track(1, 100, "밤편지"), track(2, 100, "Celebrity")));
        given(itunes.lookupArtistSongs(anyLong(), anyInt(), anyString())).willReturn(List.of(
                track(8, 100, "수록곡"), track(9, 100, "Coin")));

        service.collect(List.of(IU), 4);

        assertThat(savedNames()).containsExactly("밤편지", "Celebrity", "Coin", "수록곡");
        verify(trackRepository).updateEnglish("밤편지", "아이유", "Through the Night", "IU");
        verify(trackRepository).updateEnglish("Coin", "아이유", "Coin", "IU");
        verify(trackRepository, times(2)).updateEnglish(any(), any(), any(), any());
    }

    private CollectedTrack us(long id, String name) {
        return new CollectedTrack(id, 100L, name, "IU", "Album", "art", "p", "K-Pop");
    }

    private void found() {
        given(itunes.searchArtistSongs(any(), anyInt(), anyString())).willReturn(List.of(track(1, 100, "Song")));
        given(itunes.lookupByIds(any(), anyString())).willReturn(List.of(track(1, 100, "곡")));
    }

    @Test
    @DisplayName("조회가 한 번 실패하면 다시 부른다")
    void retriesFailedLookup() {
        found();
        given(itunes.lookupByIds(any(), anyString())).willReturn(List.of(), List.of(track(1, 100, "곡")));

        assertThat(service.collect(List.of(IU), 1).failedArtists()).isEmpty();
        assertThat(savedNames()).containsExactly("곡");
    }

    @Test
    @DisplayName("끝내 실패하면 아무 곡이나 저장하지 않고 이름을 알려 준 뒤 다음 가수로 넘어간다")
    void reportsFailedArtists() {
        found();
        given(itunes.searchArtistSongs(eq("None"), anyInt(), anyString())).willReturn(List.of());
        given(itunes.lookupArtistSongs(anyLong(), anyInt(), anyString())).willReturn(List.of(track(5, 7, "아무 곡")));

        CatalogCollectResult r = service.collect(List.of(new Artist("없음", "None", 7L, true), IU), 1);

        assertThat(r.failedArtists()).containsExactly("없음");
        assertThat(r.inserted()).isEqualTo(1);
        verify(itunes, times(3)).searchArtistSongs(eq("None"), anyInt(), anyString());
    }
}
