package com.example.musing_BE.track.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 감정값 배치 자동 실행 (기본: 매일 03:30).
 *
 * <p>한 번에 max-per-run곡만 묻고, 이번 달 할당량을 다 쓰면 배치가 스스로 멈춘다.
 * 다음 달에 할당량이 다시 차면 남은 곡부터 이어진다.
 *
 * <p>⚠️ 같은 키를 쓰는 서버가 둘이면 할당량을 나눠 쓰게 된다. 운영 서버 한 대에서만 켠다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FeatureFillScheduler {

    private final FeatureFillService featureFillService;

    /** 자동 실행 스위치. 개발 컴퓨터가 할당량을 쓰지 않도록 기본은 꺼 둔다(수동 트리거는 계속 가능). */
    @Value("${musing.freqblog.enabled:false}")
    private boolean enabled;

    @Scheduled(cron = "${musing.freqblog.cron:0 30 3 * * *}", zone = "Asia/Seoul")
    public void run() {
        if (!enabled) {
            log.debug("감정값 자동 수집이 꺼져 있어 건너뜀 (musing.freqblog.enabled=false)");
            return;
        }
        log.info("감정값 자동 수집 배치 시작");
        try {
            featureFillService.fill();
        } catch (Exception e) {
            log.error("감정값 배치 실패: {}", e.getMessage(), e);
        }
    }
}
