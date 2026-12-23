package com.example.musing_BE.recommendation.dto;

import com.example.musing_BE.diary.domain.Mood;
import com.example.musing_BE.diary.domain.Weather;
import com.example.musing_BE.diary.dto.TrackDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * 오늘의 곡 받기·다시 뽑기 요청.
 *
 * <p>기분·날씨는 곡을 고르는 데만 쓰고 저장하지 않는다. 쿼리 문자열에 두면 접근 로그에 남으므로 본문으로 받는다.
 *
 * @param myTrack 나의 음악. 없으면 취향과 쌓인 기록으로만 고른다
 */
public record RecommendationRequest(
        @NotNull Mood mood,
        @NotNull Weather weather,
        @Valid TrackDto myTrack
) {}
