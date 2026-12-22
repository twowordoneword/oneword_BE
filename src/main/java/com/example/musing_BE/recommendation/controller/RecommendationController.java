package com.example.musing_BE.recommendation.controller;

import com.example.musing_BE.common.response.ApiResponse;
import com.example.musing_BE.recommendation.dto.DailyRecommendationResponse;
import com.example.musing_BE.recommendation.dto.RecommendationRequest;
import com.example.musing_BE.recommendation.service.DailyRecommendationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 오늘의 곡. 받은 곡은 서버가 기억하므로 앱을 다시 열어도 같은 곡이 보인다.
 *
 * <p>상태 없이 아무 기분·날씨로나 곡을 주던 예전 {@code GET /recommendations?mood=...}는 없앴다.
 * 남겨 두면 다시 뽑기 횟수 제한을 그 길로 우회할 수 있다.
 */
@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
public class RecommendationController {

    private final DailyRecommendationService dailyRecommendationService;

    /** 3.1 그날 받은 곡 상태 */
    @GetMapping("/{date}")
    public ApiResponse<DailyRecommendationResponse> get(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(dailyRecommendationService.get(date));
    }

    /** 3.2 오늘의 곡 받기. 이미 받았으면 같은 결과를 돌려준다. */
    @PostMapping("/{date}")
    public ApiResponse<DailyRecommendationResponse> issue(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody RecommendationRequest req) {
        return ApiResponse.ok(dailyRecommendationService.issue(date, req));
    }

    /** 3.3 다시 뽑기 (하루 한 번). 이미 뽑았으면 같은 결과를 돌려준다. */
    @PostMapping("/{date}/reroll")
    public ApiResponse<DailyRecommendationResponse> reroll(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody RecommendationRequest req) {
        return ApiResponse.ok(dailyRecommendationService.reroll(date, req));
    }
}
