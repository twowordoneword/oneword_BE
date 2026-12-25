package com.example.musing_BE.track.dto;

import java.util.List;

/**
 * 가수 목록 수집 결과.
 *
 * @param failedArtists 곡을 받지 못한 가수. 이 가수들만 다시 모으면 된다
 */
public record CatalogCollectResult(
        int artists,
        int inserted,
        int updated,
        List<String> failedArtists,
        long elapsedSeconds
) {}
