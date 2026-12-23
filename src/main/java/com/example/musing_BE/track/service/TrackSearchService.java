package com.example.musing_BE.track.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.track.client.ItunesClient;
import com.example.musing_BE.track.dto.CollectedTrack;
import com.example.musing_BE.track.dto.TrackInfoResponse;
import com.example.musing_BE.track.dto.TrackSearchResponse;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 곡 검색. 한국 스토어를 먼저 찾고, 비어 있으면 미국 스토어에서 찾아 한글 표기로 바꾼다.
 *
 * <p>2026-12에 iTunes 한국 스토어의 <b>곡 검색</b>이 어떤 검색어에도 0건을 돌려줬다.
 * ID 조회(lookup)는 한국 스토어에서도 정상이라, 미국에서 찾은 트랙 ID로 한글 제목·가수를 받아 온다.
 * 표기를 그대로 두면 "아이유"가 "IU"가 되어 추천이 해외 곡으로 기운다(가수명의 한글 여부로 언어권을 가른다).
 * 일본 스토어는 가수명이 가타카나로 나와 쓰지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrackSearchService {

    private static final int MAX_CACHE_ENTRIES = 2_000;
    private static final String HOME_STORE = "KR";
    private static final String FALLBACK_STORE = "US";

    /**
     * 한국 스토어가 비고 미국 스토어에는 있었다면, 이 시간 동안 한국 검색을 건너뛴다.
     * iTunes는 분당 약 20콜만 받으므로 비어 있을 게 뻔한 호출을 검색마다 반복하지 않는다.
     */
    private static final Duration HOME_STORE_SKIP = Duration.ofMinutes(10);

    private final ItunesClient itunesClient;
    private final Map<CacheKey, CacheEntry> cache = new ConcurrentHashMap<>();

    @Value("${musing.track-search.cache.ttl-seconds:30}")
    private long cacheTtlSeconds;

    private volatile Instant homeStoreSkippedUntil = Instant.EPOCH;

    public TrackSearchResponse search(String query, int limit) {
        String normalizedQuery = query == null ? "" : query.trim();
        CacheKey key = new CacheKey(normalizedQuery, limit);
        Instant now = Instant.now();

        CacheEntry cached = cache.get(key);
        if (cached != null && !cached.isExpired(now)) {
            return cached.response();
        }

        try {
            List<TrackInfoResponse> results = searchStores(normalizedQuery, limit, now);
            TrackSearchResponse response = new TrackSearchResponse(normalizedQuery, results);
            cache.put(key, new CacheEntry(response, now.plusSeconds(Math.max(cacheTtlSeconds, 1))));
            cleanupIfNeeded(now);
            return response;
        } catch (BusinessException e) {
            if (cached != null && isExternalFailure(e.getErrorCode())) {
                log.warn("iTunes 검색 장애로 stale cache 반환 (query='{}', limit={})", normalizedQuery, limit);
                return cached.response();
            }
            throw e;
        }
    }

    /**
     * 넘어가는 조건은 "정상 응답인데 0건"뿐이다. 장애는 예외로 올라가 기존 캐시·오류 처리를 탄다.
     * 외부 호출은 검색 한 번에 많아야 3번, 한국 검색을 건너뛰는 동안은 2번이다(재시도 제외).
     */
    private List<TrackInfoResponse> searchStores(String query, int limit, Instant now) {
        if (!homeStoreSkippedUntil.isAfter(now)) {
            List<TrackInfoResponse> home = itunesClient.searchSongs(query, limit, HOME_STORE);
            if (!home.isEmpty()) {
                return home;
            }
        }

        List<CollectedTrack> found = itunesClient.searchCatalog(query, limit, FALLBACK_STORE);
        if (found.isEmpty()) {
            return List.of();
        }
        if (!homeStoreSkippedUntil.isAfter(now)) {
            homeStoreSkippedUntil = now.plus(HOME_STORE_SKIP);
            log.warn("iTunes {} 스토어 검색이 비어 {} 스토어로 대체 ({}분간 {} 검색 생략)",
                    HOME_STORE, FALLBACK_STORE, HOME_STORE_SKIP.toMinutes(), HOME_STORE);
        }
        return localize(found);
    }

    /** 한국 스토어 표기로 바꾼다. 한국 스토어에 없거나 조회에 실패한 곡은 원래 표기를 그대로 둔다. */
    private List<TrackInfoResponse> localize(List<CollectedTrack> found) {
        List<Long> trackIds = found.stream().map(CollectedTrack::trackId).filter(Objects::nonNull).toList();
        Map<Long, CollectedTrack> homeById = itunesClient.lookupByIds(trackIds, HOME_STORE).stream()
                .filter(track -> track.trackId() != null)
                .collect(Collectors.toMap(CollectedTrack::trackId, Function.identity(), (a, b) -> a));

        return found.stream()
                .map(track -> track.trackId() == null ? track : homeById.getOrDefault(track.trackId(), track))
                .map(CollectedTrack::toTrackInfo)
                .distinct()
                .toList();
    }

    private boolean isExternalFailure(ErrorCode errorCode) {
        return errorCode == ErrorCode.EXTERNAL_API_ERROR
                || errorCode == ErrorCode.EXTERNAL_API_TIMEOUT
                || errorCode == ErrorCode.EXTERNAL_API_UNAVAILABLE;
    }

    private void cleanupIfNeeded(Instant now) {
        if (cache.size() <= MAX_CACHE_ENTRIES) {
            return;
        }
        cache.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
    }

    private record CacheKey(String query, int limit) {}

    private record CacheEntry(TrackSearchResponse response, Instant expiresAt) {
        boolean isExpired(Instant now) {
            return !expiresAt.isAfter(now);
        }
    }
}
