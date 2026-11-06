package com.example.musing_BE.diary.controller;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.diary.dto.DiaryDetailResponse;
import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.diary.service.DiaryService;
import com.example.musing_BE.security.JwtAuthenticationFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DiaryController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("DiaryController HTTP 계약 테스트")
class DiaryControllerTest {

    @Autowired MockMvc mvc;
    @MockitoBean DiaryService diaryService;
    @MockitoBean JwtAuthenticationFilter jwtAuthenticationFilter;

    @Test
    @DisplayName("곡 이름이 DB 컬럼 한도를 넘으면 400 + VALIDATION_ERROR")
    void 곡이름_길이초과_400() throws Exception {
        String body = """
                {"date":"2026-07-21","todayTrack":{"name":"%s","artist":"아이유"}}
                """.formatted("가".repeat(256));

        mvc.perform(post("/api/v1/diaries").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("정상 작성 → 201, 응답에 곡만 있고 기분·날씨·본문은 없다")
    void 작성_성공_201() throws Exception {
        TrackDto today = new TrackDto(null, "밤편지", "아이유", null, null, null);
        DiaryDetailResponse resp = new DiaryDetailResponse(
                1L, 1L, LocalDate.of(2026, 7, 21), null, today,
                LocalDateTime.now(), LocalDateTime.now());
        given(diaryService.create(any())).willReturn(resp);

        String body = """
                {"date":"2026-07-21","todayTrack":{"name":"밤편지","artist":"아이유"}}
                """;

        mvc.perform(post("/api/v1/diaries")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.seq").value(1))
                .andExpect(jsonPath("$.data.todayTrack.name").value("밤편지"))
                .andExpect(jsonPath("$.data.mood").doesNotExist())
                .andExpect(jsonPath("$.data.weather").doesNotExist())
                .andExpect(jsonPath("$.data.title").doesNotExist())
                .andExpect(jsonPath("$.data.body").doesNotExist());
    }

    @Test
    @DisplayName("오늘의 곡이 없으면 400 VALIDATION_ERROR — 기록은 추천곡을 받아야 생긴다")
    void 오늘의곡_누락_400() throws Exception {
        String body = """
                {"date":"2026-07-21","myTrack":{"name":"밤편지","artist":"아이유"}}
                """;

        mvc.perform(post("/api/v1/diaries")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("없어진 수정 API를 호출하면 500이 아니라 405")
    void 수정_API_제거_405() throws Exception {
        mvc.perform(put("/api/v1/diaries/2026-07-21")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("없는 일기 조회 → 404 DIARY_NOT_FOUND")
    void 없는_일기_404() throws Exception {
        given(diaryService.getByDate(any()))
                .willThrow(new BusinessException(ErrorCode.DIARY_NOT_FOUND));

        mvc.perform(get("/api/v1/diaries/2026-07-21"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DIARY_NOT_FOUND"));
    }
}
