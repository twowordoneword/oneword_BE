package com.example.musing_BE.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 탈퇴할 때 애플 연결을 끊는 데 쓰는 값. 애플 개발자 사이트의 Keys에서 만든다.
 *
 * @param teamId     개발자 팀 번호 10자리
 * @param keyId      키 번호 10자리
 * @param privateKey .p8 파일 내용. BEGIN/END 줄은 있어도 되고 없어도 된다(.env에는 한 줄로 넣는다)
 */
@ConfigurationProperties(prefix = "app.auth.apple-revoke")
public record AppleRevokeProperties(String teamId, String keyId, String privateKey) {

    public boolean isConfigured() {
        return hasValue(teamId) && hasValue(keyId) && hasValue(privateKey);
    }

    private static boolean hasValue(String value) {
        return value != null && !value.isBlank();
    }
}
