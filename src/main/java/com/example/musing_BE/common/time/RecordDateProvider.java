package com.example.musing_BE.common.time;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 기록의 "오늘"을 정한다. 하루는 새벽 4시(KST)에 바뀐다.
 *
 * <p>자기 전에 쓰다 자정을 넘겨도 그날 기록으로 남기기 위해서다. 04:00부터 다음 날 03:59:59까지가 하루다.
 * 앱도 같은 규칙으로 날짜를 보내므로 한쪽만 바꾸면 새벽에 {@code NOT_TODAY}가 난다.
 *
 * <p>{@code kstClock} 자체를 늦추지 않는다. 토큰 만료가 같은 시계를 쓴다.
 */
@Component
@RequiredArgsConstructor
public class RecordDateProvider {

    private static final Duration DAY_START = Duration.ofHours(4);

    private final Clock kstClock;

    public LocalDate today() {
        return LocalDateTime.now(kstClock).minus(DAY_START).toLocalDate();
    }
}
