package com.example.musing_BE.track.batch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("FeatureFillScheduler — 감정값 자동 수집")
class FeatureFillSchedulerTest {

    @Mock FeatureFillService featureFillService;
    @InjectMocks FeatureFillScheduler scheduler;

    @Test
    @DisplayName("스위치가 꺼져 있으면 할당량을 쓰지 않는다")
    void skipsWhenDisabled() {
        scheduler.run();

        verify(featureFillService, never()).fill();
    }

    @Test
    @DisplayName("켜져 있으면 배치를 돌리고, 실패해도 다음 날 실행을 막지 않는다")
    void runsAndSwallowsFailure() {
        ReflectionTestUtils.setField(scheduler, "enabled", true);
        given(featureFillService.fill()).willThrow(new IllegalStateException("DB 끊김"));

        assertThatCode(scheduler::run).doesNotThrowAnyException();
        verify(featureFillService).fill();
    }
}
