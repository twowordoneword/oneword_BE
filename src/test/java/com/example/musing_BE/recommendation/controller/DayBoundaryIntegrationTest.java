package com.example.musing_BE.recommendation.controller;

import com.example.musing_BE.auth.service.AppJwtService;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.track.domain.TrackOrigin;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 12/23 01:00(KST)에 받기·저장·통계가 모두 12/22를 오늘로 보는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("새벽 4시 하루 경계 통합 테스트")
class DayBoundaryIntegrationTest {

    private static final String CALM_WIND = """
            {"mood":"평온","weather":"바람"}
            """;

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired TrackRepository trackRepository;
    @Autowired AppJwtService appJwtService;

    /** 토큰 만료는 실제 시각을 써야 하므로 kstClock이 아니라 기록 날짜만 고정한다. */
    @TestBean RecordDateProvider recordDateProvider;

    static RecordDateProvider recordDateProvider() {
        return new RecordDateProvider(
                Clock.fixed(Instant.parse("2026-12-22T16:00:00Z"), ZoneId.of("Asia/Seoul")));
    }

    private String token;

    @BeforeEach
    void setUp() {
        trackRepository.save(Track.builder()
                .name("경계 " + UUID.randomUUID()).artist("경계 가수")
                .previewUrl("https://example.com/boundary.m4a")
                .origin(TrackOrigin.CHART).isKorean(true)
                .build());
        User user = userRepository.saveAndFlush(User.create(
                "boundary-" + UUID.randomUUID() + "@musing.app", "새벽", "local", UUID.randomUUID().toString()));
        token = "Bearer " + appJwtService.issueTokenPair(user.getId()).accessToken();
    }

    @Test
    @DisplayName("전날 날짜로 받고 저장하면 오늘 기록이 된다")
    void yesterdayIsStillToday() throws Exception {
        postJson("/api/v1/recommendations/2026-12-22", CALM_WIND).andExpect(status().isOk());
        postJson("/api/v1/diaries", """
                {"date":"2026-12-22","pick":"FIRST"}
                """).andExpect(status().isCreated());

        mvc.perform(get("/api/v1/stats").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.todayWritten").value(true))
                .andExpect(jsonPath("$.data.currentStreak").value(1));
    }

    @Test
    @DisplayName("달력상 오늘 날짜로는 아직 받거나 저장할 수 없다")
    void calendarTodayHasNotStarted() throws Exception {
        postJson("/api/v1/recommendations/2026-12-23", CALM_WIND)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("NOT_TODAY"));
        postJson("/api/v1/diaries", """
                {"date":"2026-12-23","pick":"FIRST"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("FUTURE_DATE_NOT_ALLOWED"));
    }

    private ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(post(path)
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
