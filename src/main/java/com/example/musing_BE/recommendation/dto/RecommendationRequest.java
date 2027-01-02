package com.example.musing_BE.recommendation.dto;

import com.example.musing_BE.diary.domain.Mood;
import com.example.musing_BE.diary.domain.Weather;
import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.recommendation.domain.Taste;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 오늘의 곡 받기·다시 뽑기 요청.
 *
 * <p>기분·날씨는 곡을 고르는 데만 쓰고 저장하지 않는다. 쿼리 문자열에 두면 접근 로그에 남으므로 본문으로 받는다.
 *
 * @param myTrack 나의 음악. 없으면 기분·날씨·취향으로만 고른다
 * @param taste   좋아하는 장르·가수. 1.0.1까지의 앱은 보내지 않는다. 기분·날씨처럼 저장하지 않는다
 */
public record RecommendationRequest(
        @NotNull Mood mood,
        @NotNull Weather weather,
        @Valid TrackDto myTrack,
        @Valid TasteDto taste
) {
    public record TasteDto(
            @Size(max = 20) List<@Size(max = 50) String> genres,
            @Size(max = 100) List<@Size(max = 255) String> artists
    ) {}

    public Taste tasteOrNone() {
        return taste == null ? Taste.NONE : Taste.of(taste.genres(), taste.artists());
    }
}
