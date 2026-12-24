package com.example.musing_BE.diary.dto;

import com.example.musing_BE.recommendation.domain.Pick;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/**
 * 기록 저장 요청 — 그날 받은 추천곡 중 하나를 고른다.
 *
 * <p>곡 정보를 직접 받지 않는다. 받으면 클라이언트가 추천받지 않은 곡도 기록할 수 있어
 * 다시 뽑기 제한이 의미 없어진다. 곡과 나의 음악은 서버가 기억한 추천 상태에서 가져온다.
 *
 * @param pick FIRST = 처음 받은 곡, SECOND = 다시 뽑은 곡
 */
public record DiaryCreateRequest(
        @NotNull LocalDate date,
        @NotNull Pick pick
) {}
