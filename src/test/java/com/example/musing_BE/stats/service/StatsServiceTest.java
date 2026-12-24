package com.example.musing_BE.stats.service;

import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.stats.dto.StatsResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("StatsService 통계 계산 테스트")
class StatsServiceTest {
    @Mock
    DiaryRepository diaryRepository;
    @Mock
    DiaryTrackRepository diaryTrackRepository;
    @Mock
    CurrentUserProvider currentUserProvider;

    @Test
    @DisplayName("오늘 작성과 연속 작성을 계산한다")
    void 오늘작성_연속작성() {
        Long userId = 1L;
        Clock clock = Clock.fixed(Instant.parse("2026-08-20T19:00:00Z"), ZoneId.of("Asia/Seoul"));
        LocalDate today = LocalDate.now(clock);
        StatsService statsService = new StatsService(diaryRepository, diaryTrackRepository, currentUserProvider, new RecordDateProvider(clock));
        given(currentUserProvider.getCurrentUserId()).willReturn(userId);
        given(diaryRepository.countByUserId(userId)).willReturn(10L);
        given(diaryTrackRepository.countByDiaryUserId(userId)).willReturn(8L);
        given(diaryRepository.existsByUserIdAndDiaryDate(userId, today)).willReturn(true);
        given(diaryRepository.findDiaryDatesByUserIdOrderByDiaryDateDesc(userId))
                .willReturn(List.of(today, today.minusDays(1), today.minusDays(2), today.minusDays(4)));

        StatsResponse res = statsService.getStats();

        assertThat(res.totalDiaries()).isEqualTo(10L);
        assertThat(res.totalMusic()).isEqualTo(8L);
        assertThat(res.todayWritten()).isTrue();
        assertThat(res.currentStreak()).isEqualTo(3L);
    }

    @Test
    @DisplayName("최근 기록이 오래됐으면 streak=0")
    void 오래된기록_스트릭0() {
        Long userId = 2L;
        Clock clock = Clock.fixed(Instant.parse("2026-08-20T19:00:00Z"), ZoneId.of("Asia/Seoul"));
        LocalDate today = LocalDate.now(clock);
        StatsService statsService = new StatsService(diaryRepository, diaryTrackRepository, currentUserProvider, new RecordDateProvider(clock));
        given(currentUserProvider.getCurrentUserId()).willReturn(userId);
        given(diaryRepository.countByUserId(userId)).willReturn(2L);
        given(diaryTrackRepository.countByDiaryUserId(userId)).willReturn(1L);
        given(diaryRepository.existsByUserIdAndDiaryDate(userId, today)).willReturn(false);
        given(diaryRepository.findDiaryDatesByUserIdOrderByDiaryDateDesc(userId))
                .willReturn(List.of(today.minusDays(3), today.minusDays(4)));

        StatsResponse res = statsService.getStats();

        assertThat(res.currentStreak()).isZero();
        assertThat(res.todayWritten()).isFalse();
    }

    @Test
    @DisplayName("연속 작성일은 월 경계를 넘어도 이어서 계산한다")
    void 연속작성_월경계_계산() {
        Long userId = 4L;
        Clock clock = Clock.fixed(Instant.parse("2026-08-31T19:00:00Z"), ZoneId.of("Asia/Seoul")); // 2026-09-01 04:00 KST
        LocalDate today = LocalDate.now(clock);
        StatsService statsService = new StatsService(diaryRepository, diaryTrackRepository, currentUserProvider, new RecordDateProvider(clock));

        given(currentUserProvider.getCurrentUserId()).willReturn(userId);
        given(diaryRepository.countByUserId(userId)).willReturn(3L);
        given(diaryTrackRepository.countByDiaryUserId(userId)).willReturn(0L);
        given(diaryRepository.existsByUserIdAndDiaryDate(userId, today)).willReturn(true);
        given(diaryRepository.findDiaryDatesByUserIdOrderByDiaryDateDesc(userId))
                .willReturn(List.of(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 8, 31), LocalDate.of(2026, 8, 30)));

        StatsResponse res = statsService.getStats();

        assertThat(res.currentStreak()).isEqualTo(3L);
    }

    @Test
    @DisplayName("새벽 1시에는 전날 기록이 오늘 기록이고 연속 기록도 이어진다")
    void 새벽_전날기준() {
        Long userId = 5L;
        Clock clock = Clock.fixed(Instant.parse("2026-08-31T16:00:00Z"), ZoneId.of("Asia/Seoul")); // 2026-09-01 01:00 KST
        LocalDate recordToday = LocalDate.of(2026, 8, 31);
        StatsService statsService = new StatsService(diaryRepository, diaryTrackRepository, currentUserProvider, new RecordDateProvider(clock));

        given(currentUserProvider.getCurrentUserId()).willReturn(userId);
        given(diaryRepository.countByUserId(userId)).willReturn(0L);
        given(diaryTrackRepository.countByDiaryUserId(userId)).willReturn(0L);
        given(diaryRepository.existsByUserIdAndDiaryDate(userId, recordToday)).willReturn(true);
        given(diaryRepository.findDiaryDatesByUserIdOrderByDiaryDateDesc(userId)).willReturn(List.of(recordToday, recordToday.minusDays(1)));

        StatsResponse res = statsService.getStats();

        assertThat(res.todayWritten()).isTrue();
        assertThat(res.currentStreak()).isEqualTo(2L);
        verify(diaryRepository).existsByUserIdAndDiaryDate(userId, recordToday);
    }
}
