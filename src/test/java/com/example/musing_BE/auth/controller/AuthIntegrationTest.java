package com.example.musing_BE.auth.controller;

import com.example.musing_BE.auth.domain.SocialLoginCommand;
import com.example.musing_BE.auth.domain.SocialUserInfo;
import com.example.musing_BE.auth.repository.RefreshTokenRepository;
import com.example.musing_BE.auth.service.AppleTokenRevoker;
import com.example.musing_BE.auth.service.RefreshTokenHasher;
import com.example.musing_BE.auth.service.RefreshTokenStore;
import com.example.musing_BE.auth.service.SocialTokenVerifier;
import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.support.DailyRecommendationFixture;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import org.springframework.transaction.support.TransactionTemplate;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("인증 API 통합 테스트")
class AuthIntegrationTest {

    private static final String INVALID_SOCIAL_TOKEN = "invalid-social-token";

    @Autowired
    MockMvc mvc;
    @Autowired
    UserRepository userRepository;
    @Autowired
    DiaryRepository diaryRepository;
    @Autowired
    DiaryTrackRepository diaryTrackRepository;
    @Autowired
    DailyRecommendationRepository dailyRecommendationRepository;
    @Autowired
    TrackRepository trackRepository;
    @Autowired
    TrackResolver trackResolver;
    @Autowired
    TransactionTemplate transactionTemplate;
    @Autowired
    RefreshTokenRepository refreshTokenRepository;
    @Autowired
    RefreshTokenHasher refreshTokenHasher;
    @MockitoBean
    SocialTokenVerifier socialTokenVerifier;
    @MockitoBean
    AppleTokenRevoker appleTokenRevoker;

    @BeforeEach
    void setUp() {
        given(socialTokenVerifier.verify(any(SocialLoginCommand.class)))
                .willAnswer(invocation -> {
                    SocialLoginCommand command = invocation.getArgument(0, SocialLoginCommand.class);
                    if (INVALID_SOCIAL_TOKEN.equals(command.credential())) {
                        throw new BusinessException(ErrorCode.INVALID_SOCIAL_TOKEN);
                    }
                    String providerId = command.credential().replace("token-", "");
                    // "shared-"로 시작하면 제공자가 달라도 같은 이메일을 돌려준다(계정 분리 검증용).
                    String email = providerId.startsWith("shared-")
                            ? "shared@musing.app"
                            : providerId + "@musing.app";
                    return new SocialUserInfo(
                            command.provider(),
                            providerId,
                            email,
                            "social-" + providerId
                    );
                });
    }

    @AfterEach
    void cleanUp() {
        refreshTokenRepository.deleteAll();
        diaryTrackRepository.deleteAll();
        diaryRepository.deleteAll();
        dailyRecommendationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("인증 없이 보호 API 호출 시 401을 반환한다")
    void unauthorizedWhenNoBearerToken() throws Exception {
        mvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("인증 없이 곡 검색 API 호출 시 401을 반환한다")
    void trackSearchUnauthorizedWhenNoBearerToken() throws Exception {
        mvc.perform(get("/api/v1/tracks/search").param("q", "아이유"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("로그인 성공 후 /auth/me에서 본인 프로필을 조회할 수 있다")
    void loginAndMeSuccess() throws Exception {
        LoginTokens tokens = login("me-user", "door", "kakao");

        mvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", bearer(tokens.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(tokens.userId()))
                .andExpect(jsonPath("$.data.nickname").value("door"))
                .andExpect(jsonPath("$.data.provider").value("kakao"));
    }

    @Test
    @DisplayName("요청 닉네임이 50자를 넘으면 400을 반환한다")
    void loginRejectsTooLongNickname() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"kakao","idToken":"token-long-nick","nickname":"%s"}
                                """.formatted("가".repeat(51))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("소셜 프로필 이름이 50자를 넘으면 잘라서 가입시킨다")
    void socialNicknameIsTruncated() throws Exception {
        // 목 검증기는 "social-" + providerId를 닉네임으로 돌려준다 → 7 + 60 = 67자
        LoginTokens tokens = login("x".repeat(60), null, "kakao");

        mvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", bearer(tokens.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(("social-" + "x".repeat(60)).substring(0, 50)));
    }

    @Test
    @DisplayName("유효하지 않은 소셜 토큰이면 로그인에 실패한다")
    void loginFailsWithInvalidSocialToken() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"kakao","idToken":"%s"}
                                """.formatted(INVALID_SOCIAL_TOKEN)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_SOCIAL_TOKEN"));
    }

    @Test
    @DisplayName("네이버 provider로도 로그인할 수 있다")
    void naverLoginSuccess() throws Exception {
        LoginTokens tokens = login("naver-user", "door", "naver");

        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
    }

    @Test
    @DisplayName("리프레시 토큰은 1회 사용 후 회전되며 재사용이 차단된다")
    void refreshTokenRotatesAndOldTokenIsRejected() throws Exception {
        LoginTokens tokens = login("refresh-user", null, "kakao");

        String firstRefreshResponse = mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(tokens.refreshToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String rotatedRefreshToken = JsonPath.read(firstRefreshResponse, "$.data.refreshToken");
        assertThat(rotatedRefreshToken).isNotEqualTo(tokens.refreshToken());
        assertThat(refreshTokenRepository.findByTokenHash(refreshTokenHasher.hash(tokens.refreshToken()))).isEmpty();

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(tokens.refreshToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("로그아웃 이후 기존 리프레시 토큰으로 재발급할 수 없다")
    void logoutRevokesRefreshTokens() throws Exception {
        LoginTokens tokens = login("logout-user", null, "kakao");

        mvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", bearer(tokens.accessToken())))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(tokens.refreshToken())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("회원 탈퇴 시 사용자 일기, 곡 연결, 추천 상태, 리프레시 토큰이 삭제된다")
    void withdrawDeletesUserData() throws Exception {
        String isolatedSuffix = "withdraw-user-" + System.nanoTime();
        LoginTokens tokens = login(isolatedSuffix, null, "kakao");
        String myTrackName = "My Song-" + isolatedSuffix;
        String recoTrackName = "Reco Song-" + isolatedSuffix;

        LocalDate diaryDate = LocalDate.now().minusDays(1);
        new DailyRecommendationFixture(dailyRecommendationRepository, trackRepository, trackResolver, transactionTemplate)
                .issued(tokens.userId(), diaryDate, recoTrackName, "Reco Artist", myTrackName, "My Artist");
        String createBody = """
                {"date":"%s","pick":"FIRST"}
                """.formatted(diaryDate);
        createDiaryWithRetry(tokens.accessToken(), createBody);

        assertThat(userRepository.findById(tokens.userId())).isPresent();
        assertThat(diaryRepository.countByUserId(tokens.userId())).isEqualTo(1);
        assertThat(diaryTrackRepository.countByDiaryUserId(tokens.userId())).isEqualTo(2);
        assertThat(refreshTokenRepository.countByUserId(tokens.userId())).isEqualTo(1);
        assertThat(dailyRecommendationRepository.findByUserIdAndRecDate(tokens.userId(), diaryDate)).isPresent();

        mvc.perform(delete("/api/v1/auth/withdraw")
                        .header("Authorization", bearer(tokens.accessToken())))
                .andExpect(status().isNoContent());

        assertThat(userRepository.findById(tokens.userId())).isEmpty();
        assertThat(diaryRepository.countByUserId(tokens.userId())).isZero();
        assertThat(diaryTrackRepository.countByDiaryUserId(tokens.userId())).isZero();
        assertThat(refreshTokenRepository.countByUserId(tokens.userId())).isZero();
        assertThat(dailyRecommendationRepository.findByUserIdAndRecDate(tokens.userId(), diaryDate)).isEmpty();
        verifyNoInteractions(appleTokenRevoker);
    }

    @Test
    @DisplayName("애플로 가입한 사람이 탈퇴하면 연결을 끊고, 끊지 못해도 계정은 지운다")
    void withdrawRevokesApple() throws Exception {
        String suffix = "apple-withdraw-" + System.nanoTime();
        LoginTokens tokens = login(suffix, null, "apple");
        given(appleTokenRevoker.revoke(any(), any())).willReturn(false);

        mvc.perform(delete("/api/v1/auth/withdraw")
                        .header("Authorization", bearer(tokens.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appleAuthorizationCode":"code-1"}
                                """))
                .andExpect(status().isNoContent());

        verify(appleTokenRevoker).revoke("code-1", suffix);
        assertThat(userRepository.findById(tokens.userId())).isEmpty();
    }

    @Test
    @DisplayName("프리플라이트(OPTIONS)는 인증 없이 통과하고 CORS 헤더를 돌려준다")
    void preflightPassesWithoutAuthentication() throws Exception {
        mvc.perform(options("/api/v1/diaries")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));
    }

    @Test
    @DisplayName("같은 이메일이라도 제공자가 다르면 별도 계정으로 가입된다")
    void sameEmailOnDifferentProvidersCreatesSeparateAccounts() throws Exception {
        LoginTokens kakao = login("shared-kakao", null, "kakao");
        LoginTokens google = login("shared-google", null, "google");

        assertThat(google.userId()).isNotEqualTo(kakao.userId());
        assertThat(userRepository.findById(kakao.userId())).isPresent();
        assertThat(userRepository.findById(google.userId())).isPresent();
    }

    @Test
    @DisplayName("refreshToken을 지정해 로그아웃하면 그 세션만 끊기고 다른 기기는 유지된다")
    void logoutWithRefreshTokenRevokesOnlyThatSession() throws Exception {
        LoginTokens phone = login("multi-device", null, "kakao");
        LoginTokens tablet = login("multi-device", null, "kakao");
        assertThat(tablet.userId()).isEqualTo(phone.userId());

        mvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", bearer(phone.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(phone.refreshToken())))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(phone.refreshToken())))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(tablet.refreshToken())))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("리프레시 토큰은 사용자당 상한까지만 쌓이고 오래된 것부터 밀려난다")
    void refreshTokensAreCappedPerUser() throws Exception {
        LoginTokens first = login("cap-user", null, "kakao");
        for (int i = 0; i < RefreshTokenStore.MAX_ACTIVE_PER_USER; i++) {
            login("cap-user", null, "kakao");
        }

        assertThat(refreshTokenRepository.countByUserId(first.userId()))
                .isEqualTo(RefreshTokenStore.MAX_ACTIVE_PER_USER);
        // 가장 먼저 발급된 토큰은 밀려나 더 이상 쓸 수 없다.
        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(first.refreshToken())))
                .andExpect(status().isUnauthorized());
    }

    private LoginTokens login(String tokenSuffix, String nickname, String provider) throws Exception {
        String requestBody = nickname == null
                ? """
                {"provider":"%s","idToken":"token-%s"}
                """.formatted(provider, tokenSuffix)
                : """
                {"provider":"%s","idToken":"token-%s","nickname":"%s"}
                """.formatted(provider, tokenSuffix, nickname);

        String content = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();

        Number userIdValue = JsonPath.read(content, "$.data.user.id");
        String accessToken = JsonPath.read(content, "$.data.accessToken");
        String refreshToken = JsonPath.read(content, "$.data.refreshToken");
        return new LoginTokens(userIdValue.longValue(), accessToken, refreshToken);
    }

    private String bearer(String accessToken) {
        return "Bearer " + accessToken;
    }

    private void createDiaryWithRetry(String accessToken, String createBody) throws Exception {
        MvcResult first = mvc.perform(post("/api/v1/diaries")
                        .header("Authorization", bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andReturn();

        if (first.getResponse().getStatus() == 201) {
            return;
        }
        if (first.getResponse().getStatus() == 500
                && first.getResponse().getContentAsString().contains("\"INTERNAL_ERROR\"")) {
            MvcResult second = mvc.perform(post("/api/v1/diaries")
                            .header("Authorization", bearer(accessToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(createBody))
                    .andReturn();
            assertThat(second.getResponse().getStatus())
                    .withFailMessage(
                            "diary create retry failed. first=%s %s, second=%s %s",
                            first.getResponse().getStatus(),
                            first.getResponse().getContentAsString(),
                            second.getResponse().getStatus(),
                            second.getResponse().getContentAsString()
                    )
                    .isEqualTo(201);
            return;
        }
        fail("diary create failed. status=%s body=%s", first.getResponse().getStatus(), first.getResponse().getContentAsString());
    }

    private record LoginTokens(Long userId, String accessToken, String refreshToken) {
    }
}
