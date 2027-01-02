package com.example.musing_BE.recommendation.service;

import com.example.musing_BE.diary.domain.Mood;
import com.example.musing_BE.diary.domain.Weather;
import com.example.musing_BE.recommendation.domain.DeterministicPicker;
import com.example.musing_BE.recommendation.domain.EmotionCalibrator;
import com.example.musing_BE.recommendation.domain.EmotionPoint;
import com.example.musing_BE.recommendation.domain.MoodWeatherSeasonMapper;
import com.example.musing_BE.recommendation.domain.ScoringWeights;
import com.example.musing_BE.recommendation.domain.Taste;
import com.example.musing_BE.recommendation.domain.TrackScorer;
import com.example.musing_BE.recommendation.dto.CandidateTrack;
import com.example.musing_BE.recommendation.repository.ReceivedTrackRepository;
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
import java.util.stream.Stream;

/**
 * 오늘의 곡 추천 (RECOMMENDATION_STAGE2 §5).
 *
 * <pre>
 * 1. 목표 감정 좌표 계산        (기분 + 날씨 + 계절 → 실제 분포로 보정)
 * 2. tracks에서 후보 조회        감정값 있는 곡 — 없으면 재생 가능한 곡으로 폴백
 * 3. 최근에 받은 곡 제외         14일 이내, 일기를 지웠어도 (+ 다시 뽑기면 처음 곡)
 * 4. 점수 정렬                   거리 − 나의 음악·한국곡 가산점
 * 5. 상위 30곡 중 고정 시드 선택  조건과 받은 곡이 같으면 같은 곡
 *    열 번 중 네 번까지는        상위 120곡 안의 취향 곡에서
 * </pre>
 *
 * <p><b>외부 API를 부르지 않는다.</b> 후보 곡과 감정값은 배치가 미리 채워 둔다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendationService {

    private final TrackRepository trackRepository;
    private final ReceivedTrackRepository receivedTrackRepository;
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
     * @param taste      좋아하는 장르·가수. 안 골랐으면 {@link Taste#NONE}
     * @param excludeIds 반드시 빼야 하는 곡. 다시 뽑기에서 처음 곡을 빼는 데 쓴다.
     *                   최근 추천 제외와 달리, 빼고 나서 후보가 없으면 포기하지 않고 빈 값을 낸다.
     * @param salt       같은 조건이라도 다른 자리를 고르게 하는 값. 처음 받기는 {@code null}
     * @return 고른 곡. 후보가 하나도 없으면 빈 값
     */
    public Optional<CandidateTrack> pick(Long userId, Mood mood, Weather weather, LocalDate date,
                                         String seedName, String seedArtist, Taste taste,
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

        // 5) 최근에 받은 곡 제외
        candidates = excludeRecent(userId, candidates, date);

        // 6) 점수 정렬 → 상위 K
        List<CandidateTrack> ranked = rankable
                ? sortByScore(candidates, target, weather, seedArtist, seedName)
                : candidates;
        List<CandidateTrack> pool = rankable ? head(ranked, weights.getTopK()) : ranked;

        // 7) 같은 조건이면 같은 곡. salt가 있으면 같은 조건에서도 다른 자리를 고른다
        String seedKey = "%d|%s|%s|%s".formatted(userId, date, mood.name(), weather.name());
        if (salt != null) seedKey += "|" + salt;


        // 8) 취향 곡 차례면 기분에서 많이 벗어나지 않은 취향 곡 중에서 고른다
        List<CandidateTrack> liked = likedTracks(head(ranked, weights.getTasteReach()), taste);
        if (picker.pickIndex(seedKey + "|taste", 100) < tastePercent(liked.size())) pool = liked;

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

    /**
     * 기분에 맞는 순으로 늘어선 곡에서 취향 곡을 추린다.
     *
     * <p>가수와 장르의 자리를 따로 둔다. 장르는 맞는 곡이 많아서, 한데 모으면 좋아하는 가수가 묻힌다.
     */
    private List<CandidateTrack> likedTracks(List<CandidateTrack> ranked, Taste taste) {
        List<CandidateTrack> byArtist = head(ranked.stream().filter(taste::likesArtist).toList(),
                weights.getTasteArtistSlots());
        List<CandidateTrack> byGenre = head(ranked.stream()
                .filter(c -> !taste.likesArtist(c) && taste.likesGenre(c)).toList(),
                weights.getTasteGenreSlots());
        return Stream.concat(byArtist.stream(), byGenre.stream()).toList();
    }

    /** 취향 곡에서 고를 확률(%). 맞는 곡이 한두 곡뿐이면 그 곡만 자꾸 나오지 않게 줄인다. */
    private int tastePercent(int likedCount) {
        int enough = Math.max(weights.getTasteArtistSlots(), 1);
        return weights.getTastePercent() * Math.min(likedCount, enough) / enough;
    }

    private static <T> List<T> head(List<T> list, int size) {
        return list.subList(0, Math.min(Math.max(size, 1), list.size()));
    }

    /**
     * 최근 N일 안에 받은 곡을 뺀다. 일기를 지웠거나 다시 뽑기에서 고르지 않은 곡도 받은 곡이다.
     *
     * <p>다 빠져버리면 곡은 줘야 하므로 <b>받은 지 오래된 절반</b>에서 고른다. 해외 곡처럼 후보가 적을 때
     * 방금 받은 곡이 바로 또 나오지 않는다.
     */
    private List<CandidateTrack> excludeRecent(Long userId, List<CandidateTrack> candidates, LocalDate date) {
        int days = weights.getExcludeRecentDays();
        if (days <= 0) return candidates;

        List<Long> recent = receivedTrackRepository.findTrackIdsSince(userId, date.minusDays(days));
        if (recent.isEmpty()) return candidates;

        Set<Long> recentIds = new HashSet<>(recent);
        List<CandidateTrack> filtered = candidates.stream()
                .filter(c -> !recentIds.contains(c.id()))
                .toList();
        if (!filtered.isEmpty()) return filtered;

        List<CandidateTrack> oldestFirst = candidates.stream()
                .sorted(Comparator.comparingInt(c -> recent.indexOf(c.id())))
                .toList();
        return head(oldestFirst, oldestFirst.size() / 2);
    }

    /**
     * 점수가 낮은(목표에 가까운) 순.
     * <p>비교자 안에서 점수를 계산하면 정렬 중 같은 곡을 여러 번 계산하게 되므로,
     * 곡마다 한 번만 계산해 담아 둔 뒤 정렬한다.
     */
    private List<CandidateTrack> sortByScore(List<CandidateTrack> candidates, EmotionPoint target,
                                             Weather weather, String seedArtist, String seedName) {
        String seedGenre = findSeedGenre(seedName, seedArtist);
        return candidates.stream()
                .map(c -> new Scored(c, scorer.score(c, target, weather, seedArtist, seedGenre)))
                .sorted(Comparator.comparingDouble(Scored::score))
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
