package com.example.musing_BE.common.time;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("기록 날짜는 새벽 4시(KST)에 바뀐다")
class RecordDateProviderTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "2026-12-22T23:59:59, 2026-12-22",
            "2026-12-23T00:00:00, 2026-12-22",
            "2026-12-23T03:59:59, 2026-12-22",
            "2026-12-23T04:00:00, 2026-12-23",
            "2026-12-01T02:00:00, 2026-11-30",
            "2027-01-01T02:00:00, 2026-12-31",
    })
    void today(LocalDateTime kst, LocalDate expected) {
        Clock clock = Clock.fixed(kst.atZone(KST).toInstant(), KST);

        assertThat(new RecordDateProvider(clock).today()).isEqualTo(expected);
    }
}
