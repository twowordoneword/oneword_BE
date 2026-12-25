package com.example.musing_BE.recommendation.service;

import com.example.musing_BE.diary.domain.Mood;
import com.example.musing_BE.diary.domain.Weather;
import com.example.musing_BE.recommendation.domain.DeterministicPicker;
import com.example.musing_BE.recommendation.domain.EmotionCalibrator;
import com.example.musing_BE.recommendation.domain.EmotionPoint;
import com.example.musing_BE.recommendation.domain.MoodWeatherSeasonMapper;
import com.example.musing_BE.recommendation.domain.ScoringWeights;
import com.example.musing_BE.recommendation.domain.TrackScorer;
import com.example.musing_BE.recommendation.dto.CandidateTrack;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.KoreanArtistResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 오늘의 곡 추천 (RECOMMENDATION_STAGE2 §5).
 *
 * <pre>
 * 1. 목표 감정 좌표 계산        (기분 + 날씨 + 계절 → 실제 분포로 보정)
 * 2. tracks에서 후보 조회        감정값 있는 곡 — 없으면 재생 가능한 곡으로 폴백
 * 3. 최근 추천 곡 제외           14일 이내 (+ 다시 뽑기면 처음 곡)
 * 4. 점수 정렬                   거리 − 취향·한국곡 가산점
 * 5. 상위 30곡 중 고정 시드 선택  같은 조건이면 같은 곡
 * </pre>
 *
 * <p><b>외부 API를 부르지 않는다.</b> 후보 곡과 감정값은 배치가 미리 채워 둔다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendationService {

    private final TrackRepository trackRepository;
    private final MoodWeatherSeasonMapper mapper;
    private final EmotionCalibrator calibrator;
    private final TrackScorer scorer;
    private final ScoringWeights weights;
    private final DeterministicPicker picker;
    private final KoreanArtistResolver koreanArtistResolver;

    /** seed 곡의 언어권(국내/해외)에 후보를 맞출지. 끄면 전체 후보에서 고른다. */
    @Value("${musing.recommendation.match-seed-language:true}")
    private boolean matchSeedLanguage;

    /**
     * 조건에 맞는 곡 하나를 고른다. 상태는 갖지 않는다 — 받은 곡을 기억하는 일은
     * {@link DailyRecommendationService}가 한다.
     *
     * @param excludeIds 반드시 빼야 하는 곡. 다시 뽑기에서 처음 곡을 빼는 데 쓴다.
     *                   최근 추천 제외와 달리, 빼고 나서 후보가 없으면 포기하지 않고 빈 값을 낸다.
     * @param salt       같은 조건이라도 다른 자리를 고르게 하는 값. 처음 받기는 {@code null}
     * @return 고른 곡. 후보가 하나도 없으면 빈 값
     */
    public Optional<CandidateTrack> pick(Long userId, Mood mood, Weather weather, LocalDate date,
                                         String seedName, String seedArtist,
                                         Set<Long> excludeIds, String salt) {
        // 1) 목표 감정 좌표 — 개념 좌표를 실제 곡 분포에 맞춰 보정한다
        EmotionPoint target = calibrator.calibrate(mapper.target(mood, weather, date));

        // 2) 후보 조회 — 감정값이 있으면 랭킹, 없으면(배치 전) 재생 가능한 곡에서 폴백
        List<CandidateTrack> candidates = trackRepository.findScorable();
        boolean rankable = !candidates.isEmpty();
        if (!rankable) {
            candidates = trackRepository.findPlayable();
            log.debug("감정값이 있는 곡이 없어 폴백 — 후보 {}곡", candidates.size());
        }

        // 3) 꼭 빼야 하는 곡 — 다시 뽑기에서 처음 곡이 또 나오지 않도록
        if (!excludeIds.isEmpty()) {
            candidates = candidates.stream().filter(c -> !excludeIds.contains(c.id())).toList();
        }
        if (candidates.isEmpty()) {
            return Optional.empty();   // 배치 전이면 줄 곡이 없다
        }

        // 4) seed와 같은 언어권으로 좁히기 — 한국 곡을 넣으면 한국 곡이 나오도록
        candidates = matchLanguage(candidates, seedArtist);

        // 5) 최근 추천 곡 제외
        candidates = excludeRecent(userId, candidates, date);

        // 6) 점수 정렬 → 상위 K
        List<CandidateTrack> pool = rankable
                ? topByScore(candidates, target, weather, seedArtist, seedName)
                : candidates;

        // 7) 같은 조건이면 같은 곡. salt가 있으면 같은 조건에서도 다른 자리를 고른다
        String seedKey = "%d|%s|%s|%s".formatted(userId, date, mood.name(), weather.name());
        if (salt != null) seedKey += "|" + salt;
        int index = picker.pickIndex(seedKey, pool.size());
        return Optional.of(pool.get(index));
    }

    /**
     * seed 아티스트가 한국 가수면 한국 곡만, 해외 가수면 해외 곡만 후보로 남긴다.
     *
     * <p>언어가 섞이면 듣는 흐름이 끊긴다 — 리도어를 적었는데 드레이크가 나오면 어색하다.
     * 가산점(−0.03)만으로는 감정 거리에 밀려 효과가 없어서 <b>후보 단계에서 좁힌다.</b>
     *
     * <p>판별은 {@link KoreanArtistResolver}가 한다. 좁힌 결과가 비면 포기하고
     * 전체 후보를 쓴다 — 곡은 반드시 줘야 하므로.
     */
    private List<CandidateTrack> matchLanguage(List<CandidateTrack> candidates, String seedArtist) {
        if (!matchSeedLanguage || seedArtist == null || seedArtist.isBlank()) return candidates;

        boolean seedIsKorean = koreanArtistResolver.isKorean(seedArtist);
        List<CandidateTrack> matched = candidates.stream()
                .filter(c -> Boolean.TRUE.equals(c.isKorean()) == seedIsKorean)
                .toList();

        if (matched.isEmpty()) {
            log.debug("seed 언어권({}) 후보가 없어 전체에서 고름", seedIsKorean ? "국내" : "해외");
            return candidates;
        }
        return matched;
    }

    /** 최근 N일 안에 추천된 곡을 뺀다. 다 빠져버리면 제외를 포기한다(곡은 줘야 하므로). */
    private List<CandidateTrack> excludeRecent(Long userId, List<CandidateTrack> candidates, LocalDate date) {
        int days = weights.getExcludeRecentDays();
        if (days <= 0) return candidates;

        Set<Long> recent = new HashSet<>(
                trackRepository.findRecentlyRecommendedTrackIds(userId, date.minusDays(days)));
        if (recent.isEmpty()) return candidates;

        List<CandidateTrack> filtered = candidates.stream()
                .filter(c -> !recent.contains(c.id()))
                .toList();
        return filtered.isEmpty() ? candidates : filtered;
    }

    /**
     * 점수가 낮은(목표에 가까운) 순으로 상위 K곡.
     * <p>비교자 안에서 점수를 계산하면 정렬 중 같은 곡을 여러 번 계산하게 되므로,
     * 곡마다 한 번만 계산해 담아 둔 뒤 정렬한다.
     */
    private List<CandidateTrack> topByScore(List<CandidateTrack> candidates, EmotionPoint target,
                                            Weather weather, String seedArtist, String seedName) {
        String seedGenre = findSeedGenre(seedName, seedArtist);
        return candidates.stream()
                .map(c -> new Scored(c, scorer.score(c, target, weather, seedArtist, seedGenre)))
                .sorted(Comparator.comparingDouble(Scored::score))
                .limit(Math.max(weights.getTopK(), 1))
                .map(Scored::track)
                .toList();
    }

    /** seed 곡이 우리 DB에 있으면 그 장르를 가산점 판정에 쓴다. */
    private String findSeedGenre(String seedName, String seedArtist) {
        if (seedName == null || seedName.isBlank() || seedArtist == null || seedArtist.isBlank()) {
            return null;
        }
        return trackRepository.findByNameAndArtist(seedName, seedArtist)
                .map(t -> t.getGenre())
                .orElse(null);
    }

    private record Scored(CandidateTrack track, double score) {}
}
