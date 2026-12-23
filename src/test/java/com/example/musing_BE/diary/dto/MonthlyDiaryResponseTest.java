package com.example.musing_BE.diary.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.musing_BE.diary.entity.Diary;
import com.example.musing_BE.track.entity.Track;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("달력 커버 고르기")
class MonthlyDiaryResponseTest {

    @Test
    @DisplayName("앱 메인의 책 표지처럼 추천곡 커버가 먼저고, 없으면 나의 음악이다")
    void 추천곡_우선() {
        assertThat(coverOf("my.jpg", "today.jpg")).isEqualTo("today.jpg");
        assertThat(coverOf(null, "today.jpg")).isEqualTo("today.jpg");
        assertThat(coverOf("my.jpg", null)).isEqualTo("my.jpg");
        assertThat(coverOf(null, null)).isNull();
    }

    private static String coverOf(String my, String today) {
        Track myTrack = track(my);
        Track todayTrack = track(today);
        Diary diary = mock(Diary.class);
        when(diary.getDiaryDate()).thenReturn(LocalDate.of(2026, 12, 23));
        when(diary.getMyTrack()).thenReturn(myTrack);
        when(diary.getTodayTrack()).thenReturn(todayTrack);
        return MonthlyDiaryResponse.DayItem.from(diary).coverArtworkUrl();
    }

    private static Track track(String url) {
        if (url == null) return null;
        Track track = mock(Track.class);
        when(track.getArtworkUrl()).thenReturn(url);
        return track;
    }
}
