package com.example.musing_BE.track.client;

import com.example.musing_BE.common.http.RestClients;
import com.example.musing_BE.track.client.FreqBlogClient.Result;
import com.example.musing_BE.track.client.FreqBlogClient.Status;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 FreqBlog 대신 로컬 stub 서버로 응답 해석을 확인한다. */
@DisplayName("FreqBlogClient — 응답을 네 가지로 나눈다")
class FreqBlogClientTest {

    private HttpServer server;
    private FreqBlogClient client;
    private int status;
    private String body;
    private String retryAfter;
    private String query;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/lookup", exchange -> {
            query = exchange.getRequestURI().getRawQuery();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (retryAfter != null) exchange.getResponseHeaders().add("Retry-After", retryAfter);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        client = new FreqBlogClient(new ObjectMapper());
        ReflectionTestUtils.setField(client, "apiKey", "test");
        ReflectionTestUtils.setField(client, "restClient",
                RestClients.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private Result respond(int status, String body) {
        this.status = status;
        this.body = body;
        return client.lookup("A&B + C", "가수");
    }

    @Test
    @DisplayName("값이 오면 FOUND, 기다리지 않고 답을 받으며 제목의 &와 +가 깨지지 않는다")
    void found() {
        Result r = respond(200, "{\"valence\":0.4,\"energy\":0.2,\"key\":\"C\"}");

        assertThat(r.status()).isEqualTo(Status.FOUND);
        assertThat(r.features().energy()).isEqualByComparingTo("0.2");
        assertThat(query).contains("wait=0").contains("track=A%26B%20%2B%20C");
    }

    @Test
    @DisplayName("분석 중(202)이면 PENDING")
    void pending() {
        assertThat(respond(202, "{\"status\":\"queued\"}").status()).isEqualTo(Status.PENDING);
    }

    @Test
    @DisplayName("음원이 없으면(404) 알려 준 날짜만큼 미룬다 — 본문 안쪽에 있어도 읽는다")
    void unavailable() {
        assertThat(respond(404, "{\"terminal\":true,\"retry_after_days\":14}"))
                .isEqualTo(new Result(Status.UNAVAILABLE, null, 14));
        assertThat(respond(404, "{\"detail\":{\"retry_after_days\":9}}").retryAfterDays()).isEqualTo(9);
    }

    @Test
    @DisplayName("본문에 날짜가 없으면 헤더, 헤더도 없으면 7일")
    void unavailableFallbacks() {
        retryAfter = "172800";
        assertThat(respond(404, "{}").retryAfterDays()).isEqualTo(2);
        retryAfter = null;
        assertThat(respond(404, "").retryAfterDays()).isEqualTo(7);
    }

    @Test
    @DisplayName("밝기·활기가 빈 응답은 한동안 다시 묻지 않는다")
    void missingValues() {
        assertThat(respond(200, "{\"valence\":null,\"energy\":null,\"bpm\":90}"))
                .isEqualTo(new Result(Status.UNAVAILABLE, null, 30));
    }

    @Test
    @DisplayName("서버 오류는 FAILED, 할당량 초과(429)는 배치를 멈추도록 예외")
    void failures() {
        assertThat(respond(500, "").status()).isEqualTo(Status.FAILED);
        assertThatThrownBy(() -> respond(429, "")).isInstanceOf(FreqBlogClient.QuotaExceededException.class);
    }
}
