package com.example.musing_BE.recommendation.controller;

import com.example.musing_BE.auth.service.AppJwtService;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.track.domain.TrackOrigin;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.user.entity.User;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 오늘의 곡 받기 → 다시 뽑기 → 저장 → 삭제 흐름을 실제 DB로 확인한다.
 *
 * <p>{@code @Transactional}을 쓰지 않는다. 행 잠금과 INSERT IGNORE는 실제 커밋이 있어야 의미가 있다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("오늘의 곡 상태 통합 테스트")
class DailyRecommendationIntegrationTest {

    private static final String CALM_WIND = """
            {"mood":"평온","weather":"바람"}
            """;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired TrackRepository trackRepository;
    @Autowired AppJwtService appJwtService;
    @Autowired RecordDateProvider recordDateProvider;

    private LocalDate today;
    private Long userId;
    private String token;

    @BeforeEach
    void setUp() {
        today = recordDateProvider.today();
        // 추천 후보 — 다시 뽑기가 다른 곡을 고를 수 있도록 재생 가능한 곡을 여러 개 둔다
        for (int i = 1; i <= 5; i++) {
            String name = "오늘의곡 후보 " + i;
            if (trackRepository.findByNameAndArtist(name, "후보 가수").isEmpty()) {
                trackRepository.save(Track.builder()
                        .name(name).artist("후보 가수")
                        .previewUrl("https://example.com/preview-" + i + ".m4a")
                        .origin(TrackOrigin.CHART).isKorean(true)
                        .build());
            }
        }
        User user = userRepository.save(User.create(
                "daily-" + UUID.randomUUID() + "@musing.app", "오늘", "local", UUID.randomUUID().toString()));
        userId = user.getId();
        token = "Bearer " + appJwtService.issueTokenPair(userId).accessToken();
    }

    @AfterEach
    void cleanUp() {
        userRepository.deleteById(userId);   // 기록·곡 연결·추천 상태는 FK CASCADE로 함께 지워진다
    }

    @Test
    @DisplayName("받기는 다시 불러도 같은 곡, 다시 뽑기는 다른 곡이고 한 번뿐")
    void issueRerollAndSave() throws Exception {
        // 아직 안 받음
        mvc.perform(get("/api/v1/recommendations/{date}", today).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(0))
                .andExpect(jsonPath("$.data.rerollRemaining").value(1))
                .andExpect(jsonPath("$.data.recorded").value(false));

        // 받기 전에 다시 뽑기 → 409
        postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("RECOMMENDATION_NOT_ISSUED"));

        // 받기 — 나의 음악과 함께
        String issued = postJson("/api/v1/recommendations/{date}", """
                {"mood":"평온","weather":"바람","myTrack":{"name":"요즘 듣는 노래","artist":"내 가수"}}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(1))
                .andExpect(jsonPath("$.data.picks[0].pick").value("FIRST"))
                .andExpect(jsonPath("$.data.picks[0].myTrack.name").value("요즘 듣는 노래"))
                .andExpect(jsonPath("$.data.picks[0].todayTrack.name").exists())
                .andReturn().getResponse().getContentAsString();
        String firstName = JsonPath.read(issued, "$.data.picks[0].todayTrack.name");

        // 다른 기분으로 다시 받아도 처음 곡 그대로 (앱 재시작·재시도)
        postJson("/api/v1/recommendations/{date}", """
                {"mood":"기쁨","weather":"맑음"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(1))
                .andExpect(jsonPath("$.data.picks[0].todayTrack.name").value(firstName));

        // 같은 기분·날씨로 다시 뽑아도 처음 곡과 다르다
        String rerolled = postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(2))
                .andExpect(jsonPath("$.data.picks[1].pick").value("SECOND"))
                .andExpect(jsonPath("$.data.picks[1].myTrack").doesNotExist())
                .andExpect(jsonPath("$.data.rerollRemaining").value(0))
                .andReturn().getResponse().getContentAsString();
        String secondName = JsonPath.read(rerolled, "$.data.picks[1].todayTrack.name");
        assertThat(secondName).isNotEqualTo(firstName);

        // 다시 뽑기를 또 불러도 같은 결과 (응답을 놓친 재시도)
        postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks[1].todayTrack.name").value(secondName));

        // 두 번째 곡으로 저장 — 나의 음악은 그 곡을 받을 때 고른 것(없음)을 따른다
        postJson("/api/v1/diaries", """
                {"date":"%s","pick":"SECOND"}
                """.formatted(today))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.todayTrack.name").value(secondName))
                .andExpect(jsonPath("$.data.myTrack").doesNotExist());

        mvc.perform(get("/api/v1/recommendations/{date}", today).header("Authorization", token))
                .andExpect(jsonPath("$.data.recorded").value(true));

        // 저장한 뒤에는 받기·다시 뽑기 모두 막힌다
        postJson("/api/v1/recommendations/{date}", CALM_WIND)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DIARY_ALREADY_EXISTS"));
    }

    @Test
    @DisplayName("기록을 지우면 다시 받을 수 있지만 다시 뽑기 횟수는 돌아오지 않는다")
    void deleteKeepsRerollUsed() throws Exception {
        postJson("/api/v1/recommendations/{date}", CALM_WIND).andExpect(status().isOk());
        postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND).andExpect(status().isOk());
        postJson("/api/v1/diaries", """
                {"date":"%s","pick":"FIRST"}
                """.formatted(today)).andExpect(status().isCreated());

        mvc.perform(delete("/api/v1/diaries/{date}", today).header("Authorization", token))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/recommendations/{date}", today).header("Authorization", token))
                .andExpect(jsonPath("$.data.picks.length()").value(0))
                .andExpect(jsonPath("$.data.rerollRemaining").value(0))
                .andExpect(jsonPath("$.data.recorded").value(false));

        postJson("/api/v1/recommendations/{date}", CALM_WIND)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(1));

        postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REROLL_LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("지우고 같은 기분·날씨로 다시 받으면 그날 받은 적 없는 곡이 나온다")
    void deletedTrackDoesNotComeBack() throws Exception {
        Set<Object> received = new HashSet<>();
        String issued = issueCalm();
        received.add(JsonPath.read(issued, "$.data.picks[0].todayTrack.name"));
        // 다시 뽑기에서 고르지 않은 곡도 받은 곡이다
        String rerolled = postJson("/api/v1/recommendations/{date}/reroll", CALM_WIND)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        received.add(JsonPath.read(rerolled, "$.data.picks[1].todayTrack.name"));

        for (int i = 0; i < 2; i++) {
            saveFirstAndDelete();
            received.add(JsonPath.read(issueCalm(), "$.data.picks[0].todayTrack.name"));
        }

        assertThat(received).hasSize(4);
    }

    @Test
    @DisplayName("받은 곡은 14일이 지나면 다음에 받을 때 지운다")
    void oldReceivedTracksAreForgotten() throws Exception {
        List<Long> ids = trackRepository.findAll().stream().map(Track::getId).limit(2).toList();
        String insert = "INSERT INTO received_tracks (user_id, track_id, rec_date) VALUES (?, ?, ?)";
        jdbc.update(insert, userId, ids.get(0), today.minusDays(15));
        jdbc.update(insert, userId, ids.get(1), today.minusDays(14));

        issueCalm();

        assertThat(jdbc.queryForObject("SELECT MIN(rec_date) FROM received_tracks WHERE user_id = ?",
                LocalDate.class, userId)).isEqualTo(today.minusDays(14));
    }

    @Test
    @DisplayName("취향은 보내도 되고 안 보내도 되며, 모르는 장르는 무시한다")
    void tasteIsOptional() throws Exception {
        postJson("/api/v1/recommendations/{date}", """
                {"mood":"평온","weather":"바람","taste":{"genres":["인디","없는 장르"],"artists":["후보 가수"]}}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.picks.length()").value(1));
    }

    @Test
    @DisplayName("취향 목록이 너무 길면 400")
    void tasteIsBounded() throws Exception {
        String artists = "\"가수\",".repeat(101).replaceAll(",$", "");
        postJson("/api/v1/recommendations/{date}", """
                {"mood":"평온","weather":"바람","taste":{"artists":[%s]}}
                """.formatted(artists))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    private String issueCalm() throws Exception {
        return postJson("/api/v1/recommendations/{date}", CALM_WIND)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private void saveFirstAndDelete() throws Exception {
        postJson("/api/v1/diaries", """
                {"date":"%s","pick":"FIRST"}
                """.formatted(today)).andExpect(status().isCreated());
        mvc.perform(delete("/api/v1/diaries/{date}", today).header("Authorization", token))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("오늘이 아닌 날은 받을 수 없다")
    void onlyToday() throws Exception {
        mvc.perform(post("/api/v1/recommendations/{date}", today.minusDays(1))
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(CALM_WIND))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("NOT_TODAY"));
    }

    @Test
    @DisplayName("받지 않은 날은 저장할 수 없다")
    void cannotSaveWithoutIssue() throws Exception {
        postJson("/api/v1/diaries", """
                {"date":"%s","pick":"FIRST"}
                """.formatted(today))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("RECOMMENDATION_NOT_ISSUED"));
    }

    @Test
    @DisplayName("기분이 빠지면 400")
    void moodRequired() throws Exception {
        postJson("/api/v1/recommendations/{date}", """
                {"weather":"바람"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("받기를 동시에 눌러도 둘 다 200이고 같은 곡 — 그날 행이 없을 때")
    void concurrentIssueOnNewRow() throws Exception {
        assertConcurrentIssueReturnsSameTrack();
    }

    @Test
    @DisplayName("받기를 동시에 눌러도 둘 다 200이고 같은 곡 — 기록을 지워 행이 이미 있을 때")
    void concurrentIssueOnExistingRow() throws Exception {
        postJson("/api/v1/recommendations/{date}", CALM_WIND).andExpect(status().isOk());
        postJson("/api/v1/diaries", """
                {"date":"%s","pick":"FIRST"}
                """.formatted(today)).andExpect(status().isCreated());
        mvc.perform(delete("/api/v1/diaries/{date}", today).header("Authorization", token))
                .andExpect(status().isNoContent());

        assertConcurrentIssueReturnsSameTrack();
    }

    private void assertConcurrentIssueReturnsSameTrack() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    var res = postJson("/api/v1/recommendations/{date}", CALM_WIND).andReturn().getResponse();
                    return res.getStatus() + " " + res.getContentAsString();
                }));
            }
            start.countDown();

            List<String> names = new ArrayList<>();
            for (Future<String> f : results) {
                String r = f.get();
                assertThat(r).startsWith("200 ");
                names.add(JsonPath.read(r.substring(4), "$.data.picks[0].todayTrack.name"));
            }
            assertThat(names).containsOnly(names.getFirst());
        } finally {
            pool.shutdownNow();
        }
    }

    private ResultActions postJson(String path, String body) throws Exception {
        Object[] vars = path.contains("{date}") ? new Object[]{today} : new Object[0];
        return mvc.perform(post(path, vars)
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
