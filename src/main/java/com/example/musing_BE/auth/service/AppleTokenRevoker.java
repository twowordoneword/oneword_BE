package com.example.musing_BE.auth.service;

import com.example.musing_BE.auth.config.AppleRevokeProperties;
import com.example.musing_BE.auth.config.AuthProperties;
import com.example.musing_BE.common.http.RestClients;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jwt.SignedJWT;
import io.jsonwebtoken.Jwts;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

/**
 * 탈퇴할 때 "Apple로 로그인" 연결을 끊는다.
 *
 * <p>애플 토큰을 로그인 때부터 보관하지 않는다. 탈퇴 직전에 앱이 새로 받은 인가 코드를
 * 토큰으로 바꾸고, 그 자리에서 폐기한다. 그래서 훔칠 토큰이 서버에 남지 않는다.
 *
 * <p><b>실패해도 예외를 던지지 않는다.</b> 애플이 잠깐 응답하지 않는다고 계정 삭제까지
 * 막으면 안 된다. 연결은 사용자가 아이폰 설정에서 직접 끊을 수도 있다.
 */
@Slf4j
@Component
public class AppleTokenRevoker {

    private static final String APPLE = "https://appleid.apple.com";

    private final AppleRevokeProperties properties;
    private final AuthProperties authProperties;
    private final RestClient restClient;

    @Autowired
    public AppleTokenRevoker(AppleRevokeProperties properties, AuthProperties authProperties) {
        // 두 번 부르므로 앱이 기다리는 시간 (10초) 안에 끝나게 짧게 잡는다.
        this(properties, authProperties, RestClients.create(APPLE, Duration.ofSeconds(2), Duration.ofSeconds(2)));
    }

    AppleTokenRevoker(AppleRevokeProperties properties, AuthProperties authProperties, RestClient restClient) {
        this.properties = properties;
        this.authProperties = authProperties;
        this.restClient = restClient;
    }

    /** 키를 잘못 넣은 것을 첫 탈퇴가 아니라 배포 직후에 알아챈다. */
    @PostConstruct
    void logStatus() {
        if (clientId() == null) {
            return;
        }
        if (!properties.isConfigured()) {
            log.warn("애플 로그인은 켜졌지만 탈퇴 때 연결을 끊을 키가 없음: APPLE_TEAM_ID·APPLE_KEY_ID·APPLE_PRIVATE_KEY 확인");
            return;
        }
        try {
            privateKey();
            log.info("애플 연결 끊기 준비됨");
        } catch (Exception e) {
            log.error("APPLE_PRIVATE_KEY를 읽을 수 없음: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * @param providerId 탈퇴하는 계정의 애플 사용자 번호. 코드의 주인과 다르면 끊지 않는다.
     * @return 연결을 끊었으면 true
     */
    public boolean revoke(String authorizationCode, String providerId) {
        if (authorizationCode == null || authorizationCode.isBlank()) {
            log.warn("애플 연결을 끊지 못함: 인가 코드 없음");
            return false;
        }
        String clientId = clientId();
        if (clientId == null || !properties.isConfigured()) {
            log.warn("애플 연결을 끊지 못함: 설정 없음");
            return false;
        }
        try {
            String secret = clientSecret(clientId);

            MultiValueMap<String, String> exchange = form(clientId, secret);
            exchange.add("grant_type", "authorization_code");
            exchange.add("code", authorizationCode);
            TokenResponse token = post("/auth/token", exchange).body(TokenResponse.class);
            if (token == null || token.refreshToken == null || token.idToken == null) {
                log.warn("애플 연결을 끊지 못함: 토큰 응답이 비어 있음");
                return false;
            }
            // 방금 애플에서 TLS로 직접 받은 응답이라 서명을 다시 검증하지 않는다.
            String subject = SignedJWT.parse(token.idToken).getJWTClaimsSet().getSubject();
            if (subject == null || !subject.equals(providerId)) {
                log.warn("애플 연결을 끊지 못함: 탈퇴하는 계정과 다른 애플 계정");
                return false;
            }

            MultiValueMap<String, String> revoke = form(clientId, secret);
            revoke.add("token", token.refreshToken);
            revoke.add("token_type_hint", "refresh_token");
            post("/auth/revoke", revoke).toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            // 본문은 {"error":"invalid_grant"} 같은 오류 이름뿐이다.
            log.warn("애플 연결을 끊지 못함: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
        } catch (Exception e) {
            log.warn("애플 연결을 끊지 못함: {}", e.getClass().getSimpleName());
        }
        return false;
    }

    private RestClient.ResponseSpec post(String path, MultiValueMap<String, String> form) {
        return restClient.post().uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve();
    }

    private static MultiValueMap<String, String> form(String clientId, String secret) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", secret);
        return form;
    }

    /** 앱(번들 ID)에서 받은 코드만 온다. 목록의 첫 값이 iOS 앱이어야 한다. */
    private String clientId() {
        if (authProperties.appleClientId() == null) {
            return null;
        }
        return authProperties.appleClientId().stream()
                .filter(v -> v != null && !v.isBlank()).map(String::trim).findFirst().orElse(null);
    }

    private String clientSecret(String clientId) throws Exception {
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(properties.keyId().trim()).and()
                .issuer(properties.teamId().trim())
                .subject(clientId)
                .claim("aud", APPLE)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(5))))
                .signWith(privateKey(), Jwts.SIG.ES256)
                .compact();
    }

    private PrivateKey privateKey() throws Exception {
        String body = properties.privateKey().replaceAll("-----[A-Z ]+-----", "").replaceAll("\\\\n|\\s", "");
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class TokenResponse {
        @JsonProperty("refresh_token")
        public String refreshToken;
        @JsonProperty("id_token")
        public String idToken;
    }
}
