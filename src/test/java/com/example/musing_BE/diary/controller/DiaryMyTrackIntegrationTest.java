package com.example.musing_BE.diary.controller;

import com.example.musing_BE.auth.service.AppJwtService;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.support.DailyRecommendationFixture;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청마다 트랜잭션이 끊기는 실제 흐름을 보려고 {@code @Transactional}을 쓰지 않는다. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("저장한 뒤 나의 음악 담기·바꾸기 통합 테스트")
class DiaryMyTrackIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired DiaryRepository diaryRepository;
    @Autowired DiaryTrackRepository diaryTrackRepository;
    @Autowired AppJwtService appJwtService;
    @Autowired DailyRecommendationRepository dailyRecommendationRepository;
    @Autowired TrackRepository trackRepository;
    @Autowired TrackResolver trackResolver;
    @Autowired TransactionTemplate transactionTemplate;
    @Autowired RecordDateProvider recordDateProvider;

    private DailyRecommendationFixture fixture;
    private Long userId;
    private String token;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        User user = userRepository.save(User.create(
                "mytrack-" + UUID.randomUUID() + "@musing.app", "채우기", "local", UUID.randomUUID().toString()));
        userId = user.getId();
        token = "Bearer " + appJwtService.issueTokenPair(userId).accessToken();
        today = recordDateProvider.today();
        fixture = new DailyRecommendationFixture(
                dailyRecommendationRepository, trackRepository, trackResolver, transactionTemplate);
    }

    @AfterEach
    void cleanUp() {
        diaryTrackRepository.deleteAll();
        diaryRepository.deleteAll();
        dailyRecommendationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("오늘 빈 나의 음악을 채우면 저장되고, 오늘의 음악은 그대로다")
    void 빈칸_채우기() throws Exception {
        fixture.issued(userId, today, "추천곡", "추천가수");
        save(today);

        fill(today, "고른 곡")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.myTrack.name").value("고른 곡"))
                .andExpect(jsonPath("$.data.todayTrack.name").value("추천곡"));

        mvc.perform(get("/api/v1/diaries/{date}", today).header("Authorization", token))
                .andExpect(jsonPath("$.data.myTrack.name").value("고른 곡"))
                .andExpect(jsonPath("$.data.todayTrack.name").value("추천곡"));
        mvc.perform(get("/api/v1/diaries/tracks").header("Authorization", token))
                .andExpect(jsonPath("$.data.items.length()").value(2));
    }

    @Test
    @DisplayName("이미 있는 나의 음악은 새 곡으로 바뀌고, 오늘의 음악과 곡 수는 그대로다")
    void 이미_있으면_바꾸기() throws Exception {
        fixture.issued(userId, today, "추천곡", "추천가수", "처음 고른 곡", "가수");
        save(today);

        fill(today, "다른 곡")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.myTrack.name").value("다른 곡"));
        mvc.perform(get("/api/v1/diaries/{date}", today).header("Authorization", token))
                .andExpect(jsonPath("$.data.myTrack.name").value("다른 곡"))
                .andExpect(jsonPath("$.data.todayTrack.name").value("추천곡"));
        mvc.perform(get("/api/v1/diaries/tracks").header("Authorization", token))
                .andExpect(jsonPath("$.data.items.length()").value(2));
    }

    @Test
    @DisplayName("지난 날은 담거나 바꿀 수 없다")
    void 지난날_400() throws Exception {
        LocalDate yesterday = today.minusDays(1);
        fixture.issued(userId, yesterday, "추천곡", "추천가수", "처음 고른 곡", "가수");
        save(yesterday);

        fill(yesterday, "고른 곡")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MY_TRACK_CLOSED"));
    }

    @Test
    @DisplayName("저장하지 않은 날은 404, 곡 이름이 없으면 400")
    void 기록없음_404_곡없음_400() throws Exception {
        fill(today, "고른 곡")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DIARY_NOT_FOUND"));
        fill(today, "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("동시에 두 곡을 담아도 오류 없이 한 곡만 남는다")
    void 동시에_채우기() throws Exception {
        fixture.issued(userId, today, "추천곡", "추천가수");
        save(today);
        // 곡 저장 경쟁이 아니라 기록의 경쟁만 보려고 곡은 미리 넣어 둔다.
        fixture.issued(userId, today.minusDays(1), "곡0", "내 가수", "곡1", "내 가수");

        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String name = "곡" + i;
            calls.add(() -> fill(today, name).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (Future<Integer> f : pool.invokeAll(calls)) statuses.add(f.get());
        }
        assertThat(statuses).containsExactly(201, 201);
        mvc.perform(get("/api/v1/diaries/tracks").header("Authorization", token))
                .andExpect(jsonPath("$.data.items.length()").value(2));
    }

    private void save(LocalDate date) throws Exception {
        mvc.perform(post("/api/v1/diaries").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"%s\",\"pick\":\"FIRST\"}".formatted(date)))
                .andExpect(status().isCreated());
    }

    private ResultActions fill(LocalDate date, String name) throws Exception {
        return mvc.perform(post("/api/v1/diaries/{date}/my-track", date).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"%s\",\"artist\":\"내 가수\"}".formatted(name)));
    }
}
