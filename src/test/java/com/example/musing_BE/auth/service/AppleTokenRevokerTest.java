package com.example.musing_BE.auth.service;

import com.example.musing_BE.auth.config.AppleRevokeProperties;
import com.example.musing_BE.auth.config.AuthProperties;
import com.example.musing_BE.common.http.RestClients;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("탈퇴할 때 애플 연결 끊기")
class AppleTokenRevokerTest {

    private static final String APP_ID = "com.example.app";

    private final KeyPair keys = Jwts.SIG.ES256.keyPair().build();
    /** 애플 대신 응답하는 서버가 받은 요청. 경로 → 폼 값 */
    private final Map<String, Map<String, String>> received = new ConcurrentHashMap<>();
    private HttpServer apple;
    private int tokenStatus = 200;
    private int revokeStatus = 200;

    @BeforeEach
    void startApple() throws Exception {
        apple = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String idToken = Jwts.builder().subject("apple-user").signWith(keys.getPrivate()).compact();
        reply("/auth/token", """
                {"access_token":"a","refresh_token":"r-1","id_token":"%s"}""".formatted(idToken));
        reply("/auth/revoke", "");
        apple.start();
    }

    @AfterEach
    void stopApple() {
        apple.stop(0);
    }

    @Test
    @DisplayName("코드를 토큰으로 바꾼 뒤 그 토큰을 폐기한다")
    void revokes() {
        assertThat(revoker(pem()).revoke("code-1", "apple-user")).isTrue();

        assertThat(received.get("/auth/token"))
                .containsEntry("grant_type", "authorization_code")
                .containsEntry("code", "code-1")
                .containsEntry("client_id", APP_ID);
        assertThat(received.get("/auth/revoke"))
                .containsEntry("token", "r-1")
                .containsEntry("token_type_hint", "refresh_token");
    }

    @Test
    @DisplayName("client_secret은 애플이 요구하는 모양으로 서명한다")
    void clientSecret() {
        revoker(oneLine()).revoke("code-1", "apple-user");

        String secret = received.get("/auth/token").get("client_secret");
        Jws<Claims> jws = Jwts.parser().verifyWith(keys.getPublic()).build().parseSignedClaims(secret);
        assertThat(jws.getHeader().getAlgorithm()).isEqualTo("ES256");
        assertThat(jws.getHeader().getKeyId()).isEqualTo("KEY1234567");
        assertThat(jws.getPayload().getIssuer()).isEqualTo("TEAM123456");
        assertThat(jws.getPayload().getSubject()).isEqualTo(APP_ID);
        String payload = new String(Base64.getUrlDecoder().decode(secret.split("\\.")[1]), StandardCharsets.UTF_8);
        // 애플은 aud를 배열이 아니라 문자열로 받는다.
        assertThat(payload).contains("\"aud\":\"https://appleid.apple.com\"");
    }

    @Test
    @DisplayName("다른 애플 계정의 코드면 끊지 않는다")
    void otherAccount() {
        assertThat(revoker(pem()).revoke("code-1", "someone-else")).isFalse();
        assertThat(received).doesNotContainKey("/auth/revoke");
    }

    @Test
    @DisplayName("애플이 거절하거나 키가 잘못돼도 예외를 던지지 않는다")
    void neverThrows() {
        assertThat(revoker("not-a-key").revoke("code-1", "apple-user")).isFalse();
        revokeStatus = 400;
        assertThat(revoker(pem()).revoke("code-1", "apple-user")).isFalse();
        tokenStatus = 400;
        assertThat(revoker(pem()).revoke("code-1", "apple-user")).isFalse();
    }

    @Test
    @DisplayName("코드나 키가 없으면 애플을 부르지 않는다")
    void skipsWithoutCodeOrKey() {
        assertThat(revoker(pem()).revoke(null, "apple-user")).isFalse();
        assertThat(revoker("").revoke("code-1", "apple-user")).isFalse();
        assertThat(received).isEmpty();
    }

    private AppleTokenRevoker revoker(String privateKey) {
        return new AppleTokenRevoker(
                new AppleRevokeProperties("TEAM123456", "KEY1234567", privateKey),
                new AuthProperties("s", 1, 1, List.of(), List.of(APP_ID), List.of(), null, null),
                RestClients.create("http://127.0.0.1:" + apple.getAddress().getPort()));
    }

    private String oneLine() {
        return Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
    }

    private String pem() {
        return "-----BEGIN PRIVATE KEY-----\n" + oneLine() + "\n-----END PRIVATE KEY-----\n";
    }

    private void reply(String path, String body) {
        apple.createContext(path, exchange -> {
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.put(path, Arrays.stream(form.split("&")).map(p -> p.split("=", 2)).collect(Collectors.toMap(
                    p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8))));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(path.endsWith("token") ? tokenStatus : revokeStatus,
                    bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }
}
