package com.example.musing_BE.diary.controller;

import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.support.DailyRecommendationFixture;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.musing_BE.auth.service.AppJwtService;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * <b>{@code @Transactional}을 쓰지 않는다.</b> 테스트 전체를 한 트랜잭션으로 감싸면 실제 요청과
 * 트랜잭션 경계가 달라진다. 요청마다 트랜잭션이 끊기는 실제 흐름을 그대로 검증하기 위해서다.
 * 그래서 데이터가 커밋되며, 정리는 아래 {@code @AfterEach}에서 직접 한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("음악 아카이브 통합 테스트")
class DiaryArchiveIntegrationTest {

    private static final LocalDate DAY1 = LocalDate.of(2026, 8, 1);
    private static final LocalDate DAY2 = LocalDate.of(2026, 8, 2);
    private static final LocalDate DAY3 = LocalDate.of(2026, 8, 3);

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired DiaryRepository diaryRepository;
    @Autowired DiaryTrackRepository diaryTrackRepository;
    @Autowired AppJwtService appJwtService;
    @Autowired DailyRecommendationRepository dailyRecommendationRepository;
    @Autowired TrackRepository trackRepository;
    @Autowired TrackResolver trackResolver;
    @Autowired TransactionTemplate transactionTemplate;

    private String token;

    @BeforeEach
    void setUp() throws Exception {
        User user = userRepository.save(User.create(
                "archive-" + UUID.randomUUID() + "@musing.app", "아카이브", "local", UUID.randomUUID().toString()));
        token = "Bearer " + appJwtService.issueTokenPair(user.getId()).accessToken();

        // DAY2에만 곡 두 개 — 같은 날짜가 두 번 나오는 경우를 만든다
        DailyRecommendationFixture fixture = new DailyRecommendationFixture(dailyRecommendationRepository, trackRepository, trackResolver, transactionTemplate);
        fixture.issued(user.getId(), DAY1, "곡A", "가수A");
        fixture.issued(user.getId(), DAY2, "곡C", "가수C", "곡B", "가수B");
        fixture.issued(user.getId(), DAY3, "곡D", "가수D");
        createDiary(DAY1);
        createDiary(DAY2);
        createDiary(DAY3);
    }

    @AfterEach
    void cleanUp() {
        diaryTrackRepository.deleteAll();
        diaryRepository.deleteAll();
        dailyRecommendationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("최신순으로 모든 곡을 돌려주고, 곡이 둘인 날짜는 두 번 나온다")
    void returnsAllTracksNewestFirst() throws Exception {
        mvc.perform(get("/api/v1/diaries/tracks").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(4))
                .andExpect(jsonPath("$.data.items[0].date").value("2026-08-03"))
                .andExpect(jsonPath("$.data.items[1].date").value("2026-08-02"))
                .andExpect(jsonPath("$.data.items[2].date").value("2026-08-02"))
                .andExpect(jsonPath("$.data.items[3].date").value("2026-08-01"))
                .andExpect(jsonPath("$.data.items[0].name").value("곡D"))
                .andExpect(jsonPath("$.data.items[0].mood").doesNotExist())
                .andExpect(jsonPath("$.data.nextCursor").doesNotExist());
    }

    /** 커서가 날짜만 담으면 곡이 둘인 날짜에서 한 곡이 누락되거나 중복된다. */
    @Test
    @DisplayName("커서로 이어 읽으면 같은 날짜가 겹치거나 빠지지 않는다")
    void paginatesWithoutGapOrDuplicate() throws Exception {
        String first = mvc.perform(get("/api/v1/diaries/tracks")
                        .header("Authorization", token)
                        .queryParam("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].date").value("2026-08-03"))
                .andExpect(jsonPath("$.data.items[1].date").value("2026-08-02"))
                .andReturn().getResponse().getContentAsString();

        String cursor = JsonPath.read(first, "$.data.nextCursor");
        assertThat(cursor).isNotBlank();
        String firstPageSecondItem = JsonPath.read(first, "$.data.items[1].name");

        String second = mvc.perform(get("/api/v1/diaries/tracks")
                        .header("Authorization", token)
                        .queryParam("limit", "2")
                        .queryParam("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].date").value("2026-08-02"))
                .andExpect(jsonPath("$.data.items[1].date").value("2026-08-01"))
                .andExpect(jsonPath("$.data.nextCursor").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        // 08-02에 곡이 둘이므로 페이지 경계가 그 날짜 한가운데를 지난다 — 중복되면 안 된다
        String secondPageFirstItem = JsonPath.read(second, "$.data.items[0].name");
        assertThat(secondPageFirstItem).isNotEqualTo(firstPageSecondItem);
    }

    @Test
    @DisplayName("통계의 totalMusic이 아카이브 개수와 일치한다")
    void totalMusicMatchesArchiveSize() throws Exception {
        mvc.perform(get("/api/v1/stats").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMusic").value(4));
    }

    @Test
    @DisplayName("형식이 깨진 커서는 400")
    void rejectsMalformedCursor() throws Exception {
        mvc.perform(get("/api/v1/diaries/tracks")
                        .header("Authorization", token)
                        .queryParam("cursor", "무슨값"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    /**
     * 회귀 테스트. 곡 마스터에 없던 곡은 TrackResolver가 별도 트랜잭션으로 넣고 커밋하는데,
     * REPEATABLE READ에서는 바깥 일기 트랜잭션이 그 행을 못 봐서 500이 났다.
     * 곡 이름을 매번 새로 만들어 DB 상태와 무관하게 "처음 저장되는 곡" 경로를 탄다.
     */
    @Test
    @DisplayName("처음 저장되는 곡으로 일기를 써도 201")
    void createsDiaryWithBrandNewTrack() throws Exception {
        String name = "새곡-" + UUID.randomUUID();
        mvc.perform(post("/api/v1/diaries")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"2026-08-04","title":"제목","body":"본문","mood":"평온","weather":"맑음",
                                 "myTrack":{"name":"%s","artist":"새가수"}}
                                """.formatted(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.myTrack.name").value(name));
    }

    @Test
    @DisplayName("limit 범위를 벗어나면 400")
    void rejectsOutOfRangeLimit() throws Exception {
        mvc.perform(get("/api/v1/diaries/tracks")
                        .header("Authorization", token)
                        .queryParam("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    private void createDiary(LocalDate date) throws Exception {
        mvc.perform(post("/api/v1/diaries")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"%s","pick":"FIRST"}
                                """.formatted(date)))
                .andExpect(status().isCreated());
    }
}
