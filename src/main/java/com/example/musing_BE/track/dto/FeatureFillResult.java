package com.example.musing_BE.track.dto;

/**
 * 감정값 배치 결과.
 *
 * @param targeted    이번에 물어본 곡
 * @param filled      감정값을 채운 곡
 * @param unavailable 분석할 음원이 없어 나중으로 미룬 곡
 * @param pending     아직 분석 중이라 다음 배치에서 받을 곡
 */
public record FeatureFillResult(
        int targeted,
        int filled,
        int unavailable,
        int pending,
        boolean stoppedByQuota,
        long elapsedSeconds
) {}
