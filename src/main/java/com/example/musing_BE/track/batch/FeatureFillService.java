package com.example.musing_BE.track.batch;

import com.example.musing_BE.common.util.Throttle;
import com.example.musing_BE.track.client.FreqBlogClient;
import com.example.musing_BE.track.dto.FeatureFillResult;
import com.example.musing_BE.track.dto.FeatureTarget;
import com.example.musing_BE.track.repository.TrackRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 곡 감정값 채우기 배치 (RECOMMENDATION_STAGE2 §4).
 *
 * <p>대상 규칙은 한 줄이다 — <b>감정값이 없고 미리듣기가 있는 곡</b>.
 * 차트·설문·사용자 곡을 구분하지 않는다. 어디서 들어왔든 처리 방식이 같다.
 *
 * <p>감정값은 변하지 않으므로 곡당 한 번만 조회하고 영구 캐시한다.
 * 무료 플랜(월 1,000건)을 넘지 않도록 실행당 상한을 둔다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeatureFillService {

    private static final String SOURCE = "freqblog";

    private final TrackRepository trackRepository;
    private final FreqBlogClient freqBlogClient;
    private final TrackFeatureWriter featureWriter;

    /** 한 번 실행에서 조회할 최대 곡 수 (무료 월 1,000건 보호). */
    @Value("${musing.freqblog.max-per-run:200}")
    private int maxPerRun;

    /** 호출 간 간격 — 동시 6건 제한이 있어 순차 호출하되 약간 쉰다. */
    @Value("${musing.freqblog.request-delay-ms:200}")
    private long requestDelayMs;

    /** 분석을 맡긴 곡을 다시 물어보기 전에 기다리는 시간. 곡당 약 15초 걸린다. */
    @Value("${musing.freqblog.pending-wait-ms:20000}")
    private long pendingWaitMs;

    public FeatureFillResult fill() {
        Instant start = Instant.now();
        if (!freqBlogClient.isConfigured()) {
            log.warn("FreqBlog API 키가 없어 감정값 배치를 건너뜁니다.");
            return new FeatureFillResult(0, 0, 0, 0, false, 0);
        }

        List<FeatureTarget> targets = trackRepository.findFeaturePending(
                LocalDateTime.now(), Limit.of(Math.max(maxPerRun, 1)));
        Tally tally = new Tally();
        boolean stoppedByQuota = false;
        List<FeatureTarget> pending = List.of();
        try {
            pending = askAll(targets, tally);
            if (!pending.isEmpty()) {
                // 방금 분석을 맡긴 곡은 곧 끝난다. 한 번 더 물어보는 호출은 할당량에서 빠지지 않는다.
                Throttle.pause(pendingWaitMs);
                pending = askAll(pending, tally);
            }
        } catch (FreqBlogClient.QuotaExceededException e) {
            log.warn("할당량 초과로 배치 중단 — 지금까지 {}곡 채움", tally.filled);
            stoppedByQuota = true;
        }

        FeatureFillResult result = new FeatureFillResult(targets.size(), tally.filled, tally.unavailable,
                pending.size(), stoppedByQuota, Duration.between(start, Instant.now()).toSeconds());
        log.info("감정값 배치 완료: {}", result);
        return result;
    }

    /** 차례로 물어보고, 아직 분석 중인 곡을 돌려준다. */
    private List<FeatureTarget> askAll(List<FeatureTarget> tracks, Tally tally) {
        List<FeatureTarget> pending = new ArrayList<>();
        for (FeatureTarget t : tracks) {
            FreqBlogClient.Result r = ask(t);
            switch (r.status()) {
                case FOUND -> {
                    var f = r.features();
                    featureWriter.write(t.id(), f.valence(), f.energy(), f.acousticness(), f.bpm(), SOURCE);
                    tally.filled++;
                }
                case UNAVAILABLE -> {
                    featureWriter.postpone(t.id(), r.retryAfterDays());
                    tally.unavailable++;
                }
                case PENDING -> pending.add(t);
                case FAILED -> { /* 다음 배치에서 다시 시도한다 */ }
            }
            Throttle.pause(requestDelayMs);
        }
        return pending;
    }

    /** 한글 제목으로 없으면 미국 스토어의 표기로 한 번 더 묻는다. 없다는 답은 할당량에서 빠지지 않는다. */
    private FreqBlogClient.Result ask(FeatureTarget t) {
        FreqBlogClient.Result r = freqBlogClient.lookup(t.name(), t.artist());
        if (r.status() != FreqBlogClient.Status.UNAVAILABLE || !t.hasEnglish()) return r;
        Throttle.pause(requestDelayMs);
        return freqBlogClient.lookup(t.englishName(), t.englishArtist());
    }

    private static final class Tally {
        int filled;
        int unavailable;
    }
}
