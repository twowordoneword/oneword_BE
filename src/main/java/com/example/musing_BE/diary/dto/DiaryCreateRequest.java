package com.example.musing_BE.diary.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/**
 * 기록 저장 요청.
 *
 * <p>기록은 추천곡을 받을 때 생기므로 {@code todayTrack}은 필수고, 직접 고른 {@code myTrack}은 선택이다.
 */
public record DiaryCreateRequest(
        @NotNull LocalDate date,
        @Valid TrackDto myTrack,
        @NotNull @Valid TrackDto todayTrack
) {}
