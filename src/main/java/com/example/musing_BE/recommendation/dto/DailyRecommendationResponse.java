package com.example.musing_BE.recommendation.dto;

import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.recommendation.domain.Pick;
import com.example.musing_BE.recommendation.entity.DailyRecommendation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 그날 받은 추천곡 상태. 앱을 다시 열었을 때 이 값으로 화면을 되살린다.
 *
 * @param picks           받은 곡. 아직 안 받았으면 빈 목록, 다시 뽑았으면 두 개
 * @param rerollRemaining 남은 다시 뽑기 횟수 (0 또는 1)
 * @param recorded        이 날 기록을 이미 저장했는지
 */
public record DailyRecommendationResponse(
        LocalDate date,
        List<PickItem> picks,
        int rerollRemaining,
        boolean recorded
) {
    /**
     * @param myTrack    그 곡을 받을 때 고른 나의 음악. 없으면 {@code null}
     * @param todayTrack 추천받은 곡
     */
    public record PickItem(Pick pick, TrackDto myTrack, TrackDto todayTrack) {}

    public static DailyRecommendationResponse empty(LocalDate date, boolean recorded) {
        return new DailyRecommendationResponse(date, List.of(), 1, recorded);
    }

    public static DailyRecommendationResponse of(DailyRecommendation r, boolean recorded) {
        List<PickItem> picks = new ArrayList<>(2);
        for (Pick pick : Pick.values()) {
            if (r.trackOf(pick) != null) {
                picks.add(new PickItem(pick, TrackDto.from(r.seedOf(pick)), TrackDto.from(r.trackOf(pick))));
            }
        }
        return new DailyRecommendationResponse(r.getRecDate(), picks, r.isRerollUsed() ? 0 : 1, recorded);
    }
}
