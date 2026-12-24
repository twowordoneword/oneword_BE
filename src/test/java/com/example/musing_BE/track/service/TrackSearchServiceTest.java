package com.example.musing_BE.track.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.track.client.ItunesClient;
import com.example.musing_BE.track.dto.CollectedTrack;
import com.example.musing_BE.track.dto.TrackInfoResponse;
import com.example.musing_BE.track.dto.TrackSearchResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TrackSearchService — 캐시/장애 격리")
class TrackSearchServiceTest {

    @Mock
    ItunesClient itunesClient;

    @InjectMocks
    TrackSearchService trackSearchService;

    @Test
    @DisplayName("같은 조건 반복 검색은 TTL 내 캐시를 재사용한다")
    void reusesCacheWithinTtl() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 60L);
        List<TrackInfoResponse> results = List.of(
                new TrackInfoResponse("밤편지", "아이유", "밤편지", "art", "preview")
        );
        given(itunesClient.searchSongs("아이유", 20, "KR")).willReturn(results);

        TrackSearchResponse first = trackSearchService.search("아이유", 20);
        TrackSearchResponse second = trackSearchService.search("아이유", 20);

        assertThat(first.results()).hasSize(1);
        assertThat(second.results()).hasSize(1);
        verify(itunesClient, times(1)).searchSongs("아이유", 20, "KR");
    }

    @Test
    @DisplayName("외부 API 타임아웃 시 stale 캐시를 반환한다")
    void returnsStaleCacheOnTimeout() throws InterruptedException {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 1L);
        List<TrackInfoResponse> results = List.of(
                new TrackInfoResponse("좋은날", "아이유", "Real", "art", "preview")
        );
        given(itunesClient.searchSongs("아이유", 20, "KR"))
                .willReturn(results)
                .willThrow(new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT));

        TrackSearchResponse cached = trackSearchService.search("아이유", 20);
        Thread.sleep(1100L);
        TrackSearchResponse fallback = trackSearchService.search("아이유", 20);

        assertThat(cached.results()).hasSize(1);
        assertThat(fallback.results()).hasSize(1);
        verify(itunesClient, times(2)).searchSongs("아이유", 20, "KR");
    }

    @Test
    @DisplayName("캐시가 없으면 외부 타임아웃 에러를 그대로 반환한다")
    void throwsTimeoutWhenNoCache() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 60L);
        given(itunesClient.searchSongs("new", 20, "KR"))
                .willThrow(new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT));

        assertThatThrownBy(() -> trackSearchService.search("new", 20))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.EXTERNAL_API_TIMEOUT);
    }

    @Test
    @DisplayName("한국 스토어에 결과가 있으면 다른 스토어를 부르지 않는다")
    void doesNotFallBackWhenHomeStoreHasResults() {
        given(itunesClient.searchSongs("아이유", 20, "KR")).willReturn(List.of(
                new TrackInfoResponse("밤편지", "아이유", "밤편지", "art", "preview")));

        trackSearchService.search("아이유", 20);

        verify(itunesClient, never()).searchCatalog(anyString(), anyInt(), anyString());
        verify(itunesClient, never()).lookupByIds(any(), anyString());
    }

    @Test
    @DisplayName("한국 스토어가 비면 미국에서 찾아 한글 표기로 바꾸고, 한국에 없는 곡은 그대로 둔다")
    void fallsBackAndLocalizes() {
        given(itunesClient.searchSongs("아이유 밤편지", 20, "KR")).willReturn(List.of());
        given(itunesClient.searchCatalog("아이유 밤편지", 20, "US")).willReturn(List.of(
                track(1L, "Through the Night", "IU"),
                track(2L, "Yellow", "Coldplay")));
        given(itunesClient.lookupByIds(List.of(1L, 2L), "KR")).willReturn(List.of(track(1L, "밤편지", "아이유")));

        TrackSearchResponse response = trackSearchService.search("아이유 밤편지", 20);

        assertThat(response.results()).extracting(TrackInfoResponse::name, TrackInfoResponse::artist)
                .containsExactly(tuple("밤편지", "아이유"), tuple("Yellow", "Coldplay"));
    }

    @Test
    @DisplayName("한글 표기 조회가 비어도 찾은 곡은 그대로 돌려준다")
    void keepsFallbackResultsWhenLookupIsEmpty() {
        given(itunesClient.searchSongs("아이유", 20, "KR")).willReturn(List.of());
        given(itunesClient.searchCatalog("아이유", 20, "US")).willReturn(List.of(track(1L, "Good Day", "IU")));
        given(itunesClient.lookupByIds(List.of(1L), "KR")).willReturn(List.of());

        assertThat(trackSearchService.search("아이유", 20).results())
                .extracting(TrackInfoResponse::name).containsExactly("Good Day");
    }

    @Test
    @DisplayName("대체 검색에 성공하면 한동안 한국 스토어 검색을 건너뛰고, 시간이 지나면 다시 찾는다")
    void skipsHomeStoreForAWhile() {
        given(itunesClient.searchSongs(anyString(), anyInt(), anyString())).willReturn(List.of());
        given(itunesClient.searchCatalog(anyString(), anyInt(), anyString()))
                .willReturn(List.of(track(1L, "Good Day", "IU")));

        trackSearchService.search("a", 20);
        trackSearchService.search("b", 20);
        verify(itunesClient, times(1)).searchSongs(anyString(), anyInt(), anyString());
        verify(itunesClient, times(2)).searchCatalog(anyString(), anyInt(), anyString());

        ReflectionTestUtils.setField(trackSearchService, "homeStoreSkippedUntil", Instant.now().minusSeconds(1));
        trackSearchService.search("c", 20);
        verify(itunesClient).searchSongs("c", 20, "KR");
    }

    @Test
    @DisplayName("두 스토어 모두 비면 빈 결과를 캐시하고, 한국 스토어를 건너뛰지는 않는다")
    void cachesEmptyResult() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 60L);
        given(itunesClient.searchSongs(anyString(), anyInt(), anyString())).willReturn(List.of());
        given(itunesClient.searchCatalog(anyString(), anyInt(), anyString())).willReturn(List.of());

        assertThat(trackSearchService.search("없는곡", 20).results()).isEmpty();
        assertThat(trackSearchService.search("없는곡", 20).results()).isEmpty();
        verify(itunesClient, times(1)).searchSongs("없는곡", 20, "KR");
        verify(itunesClient, times(1)).searchCatalog("없는곡", 20, "US");
        verify(itunesClient, never()).lookupByIds(any(), anyString());

        trackSearchService.search("다른곡", 20);
        verify(itunesClient).searchSongs("다른곡", 20, "KR");
    }

    @Test
    @DisplayName("미국 스토어 장애는 빈 결과로 캐시하지 않고 오류로 알린다")
    void doesNotCacheFallbackFailure() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 60L);
        given(itunesClient.searchSongs("아이유", 20, "KR")).willReturn(List.of());
        given(itunesClient.searchCatalog("아이유", 20, "US"))
                .willThrow(new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT))
                .willReturn(List.of(track(1L, "Good Day", "IU")));

        assertThatThrownBy(() -> trackSearchService.search("아이유", 20))
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.EXTERNAL_API_TIMEOUT);
        assertThat(trackSearchService.search("아이유", 20).results()).hasSize(1);
    }

    @Test
    @DisplayName("찾은 결과는 오래, 0건과 한글 표기를 못 받은 결과는 짧게 기억한다")
    void remembersOnlyCompleteResultsForLong() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 86_400L);
        ReflectionTestUtils.setField(trackSearchService, "incompleteTtlSeconds", 60L);
        given(itunesClient.searchSongs(anyString(), anyInt(), anyString())).willReturn(List.of());
        given(itunesClient.searchCatalog("찾음", 20, "US")).willReturn(List.of(track(1L, "Good Day", "IU")));
        given(itunesClient.searchCatalog("표기없음", 20, "US")).willReturn(List.of(track(2L, "Lilac", "IU")));
        given(itunesClient.searchCatalog("없음", 20, "US")).willReturn(List.of());
        given(itunesClient.lookupByIds(List.of(1L), "KR")).willReturn(List.of(track(1L, "좋은 날", "아이유")));
        given(itunesClient.lookupByIds(List.of(2L), "KR")).willReturn(List.of());

        // 0건을 먼저 찾아야 한국 스토어 건너뛰기와 무관하게 세 경우를 모두 지난다
        trackSearchService.search("없음", 20);
        trackSearchService.search("찾음", 20);
        trackSearchService.search("표기없음", 20);

        assertThat(secondsToExpiry("찾음")).isBetween(86_000L, 86_400L);
        assertThat(secondsToExpiry("표기없음")).isBetween(1L, 60L);
        assertThat(secondsToExpiry("없음")).isBetween(1L, 60L);
    }

    @Test
    @DisplayName("캐시가 가득 차면 오래된 것부터 버리고 최근 검색은 남긴다")
    void evictsOldestWhenFull() {
        ReflectionTestUtils.setField(trackSearchService, "cacheTtlSeconds", 86_400L);
        given(itunesClient.searchSongs(anyString(), anyInt(), anyString())).willReturn(List.of(
                new TrackInfoResponse("밤편지", "아이유", "밤편지", "art", "preview")));

        for (int i = 0; i <= 2_000; i++) {
            trackSearchService.search("q" + i, 20);
        }
        assertThat(cache()).hasSizeLessThanOrEqualTo(2_000);

        trackSearchService.search("q2000", 20);
        verify(itunesClient, times(1)).searchSongs("q2000", 20, "KR");
        trackSearchService.search("q0", 20);
        verify(itunesClient, times(2)).searchSongs("q0", 20, "KR");
    }

    private Map<?, ?> cache() {
        return (Map<?, ?>) ReflectionTestUtils.getField(trackSearchService, "cache");
    }

    private long secondsToExpiry(String query) {
        Object entry = cache().entrySet().stream()
                .filter(e -> query.equals(ReflectionTestUtils.getField(e.getKey(), "query")))
                .findFirst().orElseThrow().getValue();
        Instant expiresAt = (Instant) ReflectionTestUtils.getField(entry, "expiresAt");
        return Duration.between(Instant.now(), expiresAt).toSeconds();
    }

    private static CollectedTrack track(Long id, String name, String artist) {
        return new CollectedTrack(id, 10L, name, artist, "album", "art", "preview", "K-Pop");
    }
}
