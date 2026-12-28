package com.example.musing_BE.auth.dto;

/**
 * @param appleAuthorizationCode 애플로 가입한 사람이 탈퇴 직전에 다시 확인하고 받은 코드.
 *                               애플 연결을 끊는 데 한 번 쓰고 저장하지 않는다.
 */
public record WithdrawRequest(String appleAuthorizationCode) {}
