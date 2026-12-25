package com.example.musing_BE.track.client;

import com.example.musing_BE.common.http.RestClients;
import com.example.musing_BE.track.client.dto.FreqBlogFeatures;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

/**
 * FreqBlog 음악 특성 API (곡 감정값 소스, RECOMMENDATION_STAGE2 §1).
 *
 * <p>이름+가수로 조회한다 — 곡 ID 매칭이 필요 없다. 카탈로그에 없는 곡은 FreqBlog이
 * iTunes 미리듣기를 받아 분석·등재하므로(약 15초), <b>첫 조회에서 202(분석 중)가 와도 정상</b>이다.
 * 잠시 뒤 다시 물어보면 채워져 있고, 다시 묻는 호출은 할당량에서 빠지지 않는다.
 * 여러 곡을 넣을 때는 기다리지 말고 바로 답을 받으라고 안내하므로 {@code wait=0}으로 부른다.
 *
 * <p>무료 플랜: 월 1,000건, /lookup 동시 6건. 초과 시 429.
 *
 * <p>⚠️ {@code POST /bulk}(50곡 묶음)로 바꾸면 호출 수를 줄일 수 있으나 요청 본문 형식이
 * 공개 문서에 없어, 검증된 {@code GET /lookup}으로 구현했다. 할당량 소모는 동일하다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FreqBlogClient {

    private static final int DEFAULT_RETRY_DAYS = 7;
    private static final int NO_VALUES_RETRY_DAYS = 30;

    private final ObjectMapper objectMapper;

    @Value("${musing.freqblog.api-key:}")
    private String apiKey;

    // 카탈로그에 없는 곡은 분석이 붙어 느릴 수 있어 응답 대기를 길게 잡는다
    private final RestClient restClient = RestClients.create(
            "https://api.freqblog.com", Duration.ofSeconds(3), Duration.ofSeconds(10));

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    /**
     * 곡 감정값 조회.
     *
     * @throws QuotaExceededException 429 — 배치를 즉시 멈춰야 한다
     */
    public Result lookup(String trackName, String artistName) {
        if (!isConfigured()) {
            log.warn("FreqBlog API 키가 없어 조회를 건너뜁니다 (musing.freqblog.api-key)");
            return Result.of(Status.FAILED);
        }
        ResponseEntity<String> response;
        try {
            response = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/lookup")
                            .queryParam("track", "{track}")
                            .queryParam("artist", "{artist}")
                            .queryParam("wait", 0)
                            .build(trackName, artistName))
                    .header("X-Api-Key", apiKey)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        int status = res.getStatusCode().value();
                        if (status == 429) throw new QuotaExceededException();
                        if (status == 404) return;   // 분석할 음원 없음 — 본문에 다시 물어볼 날이 있다
                        throw new IllegalStateException("FreqBlog 응답 " + res.getStatusCode());
                    })
                    .toEntity(String.class);
        } catch (QuotaExceededException e) {
            throw e;   // 배치가 중단 처리하도록 그대로 올린다
        } catch (Exception e) {
            log.debug("FreqBlog 조회 실패 ({} - {}): {}", artistName, trackName, e.getMessage());
            return Result.of(Status.FAILED);
        }
        int status = response.getStatusCode().value();
        if (status == 202) return Result.of(Status.PENDING);
        if (status == 404) return Result.unavailable(retryDays(response));

        String raw = response.getBody();
        if (raw == null || raw.isBlank()) return Result.of(Status.FAILED);
        try {
            FreqBlogFeatures f = objectMapper.readValue(raw, FreqBlogFeatures.class);
            // 곡은 있는데 밝기·활기가 없는 응답도 할당량에서 빠지므로 한동안 다시 묻지 않는다
            return f.usable() ? new Result(Status.FOUND, f, 0) : Result.unavailable(NO_VALUES_RETRY_DAYS);
        } catch (Exception e) {
            log.warn("FreqBlog 응답 파싱 실패 ({} - {}): {}", artistName, trackName, e.getMessage());
            return Result.of(Status.FAILED);
        }
    }

    /** 다시 물어볼 날: 본문의 retry_after_days → Retry-After 헤더(초) → 기본 7일. */
    private int retryDays(ResponseEntity<String> response) {
        try {
            JsonNode days = objectMapper.readTree(response.getBody()).findValue("retry_after_days");
            if (days != null && days.isNumber() && days.asInt() > 0) return days.asInt();
        } catch (Exception e) {
            log.debug("FreqBlog 404 본문을 읽지 못해 헤더로 판단: {}", e.getMessage());
        }
        try {
            long seconds = Long.parseLong(response.getHeaders().getFirst("Retry-After"));
            if (seconds > 0) return (int) Math.ceilDiv(seconds, Duration.ofDays(1).toSeconds());
        } catch (NumberFormatException e) {
            // 헤더가 없거나 날짜 형식이면 기본값을 쓴다
        }
        return DEFAULT_RETRY_DAYS;
    }

    public enum Status {
        /** 감정값을 받았다. */
        FOUND,
        /** FreqBlog이 지금 분석 중이다. 잠시 뒤 다시 물어보면 된다. */
        PENDING,
        /** 분석할 음원이 없다. retryAfterDays가 지난 뒤에만 다시 물어본다. */
        UNAVAILABLE,
        /** 통신 오류 등. 다음 배치에서 다시 시도한다. */
        FAILED
    }

    public record Result(Status status, FreqBlogFeatures features, int retryAfterDays) {
        static Result of(Status status) {
            return new Result(status, null, 0);
        }

        static Result unavailable(int days) {
            return new Result(Status.UNAVAILABLE, null, days);
        }
    }

    /** 월 할당량 또는 동시 요청 한도 초과. 배치를 멈추고 다음 실행을 기다린다. */
    public static class QuotaExceededException extends RuntimeException {
        public QuotaExceededException() {
            super("FreqBlog 할당량 초과(429)");
        }
    }
}
