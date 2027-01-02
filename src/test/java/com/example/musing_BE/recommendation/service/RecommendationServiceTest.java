package com.example.musing_BE.recommendation.service;

import com.example.musing_BE.diary.domain.Mood;
import com.example.musing_BE.diary.domain.Weather;
import com.example.musing_BE.recommendation.domain.DeterministicPicker;
import com.example.musing_BE.recommendation.domain.EmotionCalibrator;
import com.example.musing_BE.recommendation.domain.MoodWeatherSeasonMapper;
import com.example.musing_BE.recommendation.domain.ScoringWeights;
import com.example.musing_BE.recommendation.domain.Taste;
import com.example.musing_BE.recommendation.domain.TrackScorer;
import com.example.musing_BE.recommendation.dto.CandidateTrack;
import com.example.musing_BE.recommendation.repository.ReceivedTrackRepository;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.KoreanArtistResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("RecommendationService — DB 후보에서 곡 한 곡 고르기")
class RecommendationServiceTest {

    @Mock TrackRepository trackRepository;
    @Mock ReceivedTrackRepository receivedTrackRepository;

    RecommendationService service;

    private final LocalDate DATE = LocalDate.of(2026, 8, 5);

    @BeforeEach
    void setUp() {
        ScoringWeights weights = new ScoringWeights();
        ReflectionTestUtils.setField(weights, "weightValence", 1.0);
        ReflectionTestUtils.setField(weights, "weightArousal", 1.0);
        ReflectionTestUtils.setField(weights, "weightAcousticRain", 0.5);
        ReflectionTestUtils.setField(weights, "bonusSameArtist", 0.15);
        ReflectionTestUtils.setField(weights, "bonusSameGenre", 0.05);
        ReflectionTestUtils.setField(weights, "bonusKorean", 0.03);
        ReflectionTestUtils.setField(weights, "topK", 30);
        ReflectionTestUtils.setField(weights, "excludeRecentDays", 14);
        ReflectionTestUtils.setField(weights, "tastePercent", 40);
        ReflectionTestUtils.setField(weights, "tasteReach", 120);
        ReflectionTestUtils.setField(weights, "tasteArtistSlots", 5);
        ReflectionTestUtils.setField(weights, "tasteGenreSlots", 10);

        service = new RecommendationService(
                trackRepository,
                receivedTrackRepository,
                new MoodWeatherSeasonMapper(),
                new EmotionCalibrator(),
                new TrackScorer(weights),
                weights,
                new DeterministicPicker(),
                new KoreanArtistResolver(trackRepository));
        ReflectionTestUtils.setField(service, "matchSeedLanguage", true);
    }

    private CandidateTrack scored(long id, String name, double valence, double energy) {
        return new CandidateTrack(id, name, "가수" + id, "앨범", null, "preview",
                BigDecimal.valueOf(valence), BigDecimal.valueOf(energy),
                null, "Pop", false);
    }

    private CandidateTrack scored(long id, String name, String artist, double valence, double energy, boolean korean) {
        return new CandidateTrack(id, name, artist, "앨범", null, "preview",
                BigDecimal.valueOf(valence), BigDecimal.valueOf(energy),
                null, "Pop", korean);
    }

    private CandidateTrack unscored(long id, String name) {
        return new CandidateTrack(id, name, "가수" + id, "앨범", null, "preview",
                null, null, null, "Pop", false);
    }

    /** 처음 받기와 같은 조건 — 꼭 뺄 곡도 salt도 없다. 후보가 없으면 null. */
    private CandidateTrack pick(Mood mood, Weather weather, String seedName, String seedArtist) {
        return service.pick(1L, mood, weather, DATE, seedName, seedArtist, Taste.NONE, Set.of(), null).orElse(null);
    }

    @Test
    @DisplayName("다시 뽑기: 꼭 뺄 곡은 같은 기분·날씨여도 다시 나오지 않는다")
    void excludeIdsAreNeverPicked() {
        List<CandidateTrack> pool = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> scored(i, "곡" + i, 0.70, 0.35)).toList();
        given(trackRepository.findScorable()).willReturn(pool);
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack first = pick(Mood.CALM, Weather.WIND, null, null);
        CandidateTrack second = service.pick(1L, Mood.CALM, Weather.WIND, DATE, null, null, Taste.NONE,
                Set.of(first.id()), "reroll").orElseThrow();

        assertThat(second.id()).isNotEqualTo(first.id());
    }

    @Test
    @DisplayName("꼭 뺄 곡을 빼고 나서 후보가 없으면 포기하지 않고 빈 값")
    void excludeIdsAreStrict() {
        given(trackRepository.findScorable()).willReturn(List.of(scored(1L, "유일한 곡", 0.70, 0.35)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        assertThat(service.pick(1L, Mood.CALM, Weather.WIND, DATE, null, null, Taste.NONE, Set.of(1L), "reroll"))
                .isEmpty();
    }

    @Test
    @DisplayName("후보가 아예 없으면 빈 값")
    void emptyPoolReturnsNull() {
        given(trackRepository.findScorable()).willReturn(List.of());
        given(trackRepository.findPlayable()).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res).isNull();
    }

    @Test
    @DisplayName("감정값 있는 곡이 없으면 재생 가능한 곡으로 폴백한다")
    void fallsBackToPlayable() {
        given(trackRepository.findScorable()).willReturn(List.of());
        given(trackRepository.findPlayable()).willReturn(List.of(unscored(1L, "폴백곡")));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res).isNotNull();
        assertThat(res.name()).isEqualTo("폴백곡");
    }

    @Test
    @DisplayName("같은 조건으로 여러 번 요청해도 같은 곡")
    void sameConditionsSameTrack() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "곡A", 0.70, 0.35),
                scored(2L, "곡B", 0.68, 0.33),
                scored(3L, "곡C", 0.72, 0.37)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        String first = pick(Mood.CALM, Weather.WIND, null, null).name();

        for (int i = 0; i < 20; i++) {
            assertThat(pick(Mood.CALM, Weather.WIND, null, null).name())
                    .isEqualTo(first);
        }
    }

    @Test
    @DisplayName("최근 추천된 곡은 후보에서 빠진다")
    void excludesRecentlyRecommended() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "최근에 나온 곡", 0.70, 0.35),
                scored(2L, "새 곡", 0.70, 0.35)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of(1L));

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res.name()).isEqualTo("새 곡");
    }

    @Test
    @DisplayName("전부 최근에 추천된 곡이면 제외를 포기하고 그중에서 고른다")
    void keepsGoingWhenEverythingExcluded() {
        given(trackRepository.findScorable()).willReturn(List.of(scored(1L, "유일한 곡", 0.70, 0.35)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of(1L));

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res).isNotNull();   // 곡은 반드시 준다
        assertThat(res.name()).isEqualTo("유일한 곡");
    }

    @Test
    @DisplayName("목표 좌표에서 아주 먼 곡은 상위 K 밖으로 밀려 뽑히지 않는다")
    void farTrackIsNotPicked() {
        ScoringWeights weights = (ScoringWeights) ReflectionTestUtils.getField(service, "weights");
        ReflectionTestUtils.setField(weights, "topK", 1);   // 최상위 1곡만 후보로

        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "딱 맞는 곡", 0.70, 0.35),
                scored(2L, "정반대 곡", 0.05, 0.95)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res.name()).isEqualTo("딱 맞는 곡");
    }

    @Test
    @DisplayName("seed가 한국 가수면 한국 곡만 후보가 된다")
    void koreanSeedPicksKoreanTrack() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "Drake 곡", "Drake", 0.70, 0.35, false),   // 좌표가 더 가깝지만
                scored(2L, "리도어 곡", "리도어", 0.50, 0.50, true)));   // 한국 곡이라 이쪽
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, "영원은 그렇듯", "리도어");

        assertThat(res.artist()).isEqualTo("리도어");
    }

    @Test
    @DisplayName("seed가 해외 가수면 해외 곡만 후보가 된다")
    void foreignSeedPicksForeignTrack() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "Drake 곡", "Drake", 0.50, 0.50, false),
                scored(2L, "리도어 곡", "리도어", 0.70, 0.35, true)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, "God's Plan", "Drake");

        assertThat(res.artist()).isEqualTo("Drake");
    }

    @Test
    @DisplayName("같은 언어권 후보가 없으면 전체에서 고른다 (곡은 반드시 준다)")
    void fallsBackWhenNoLanguageMatch() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "Drake 곡", "Drake", 0.70, 0.35, false)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, "영원은 그렇듯", "리도어");

        assertThat(res).isNotNull();
        assertThat(res.artist()).isEqualTo("Drake");
    }

    @Test
    @DisplayName("seed가 없으면 언어를 가리지 않는다")
    void noSeedNoLanguageFilter() {
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1L, "Drake 곡", "Drake", 0.70, 0.35, false)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        CandidateTrack res = pick(Mood.CALM, Weather.WIND, null, null);

        assertThat(res).isNotNull();
    }

    @Test
    @DisplayName("기분에 따라 감정적으로 맞는 곡이 뽑힌다")
    void moodAffectsResult() {
        // 상위 1곡만 후보로 좁혀야 '점수 1등이 뽑히는지'를 단정할 수 있다.
        // (K가 크면 고정 시드가 상위권 중 어느 것이든 고를 수 있어 결과가 하나로 정해지지 않는다)
        ScoringWeights weights = (ScoringWeights) ReflectionTestUtils.getField(service, "weights");
        ReflectionTestUtils.setField(weights, "topK", 1);

        List<CandidateTrack> pool = List.of(
                scored(1L, "밝고 신나는 곡", 0.90, 0.80),
                scored(2L, "어둡고 잔잔한 곡", 0.15, 0.20));
        given(trackRepository.findScorable()).willReturn(pool);
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        String joy = pick(Mood.JOY, Weather.SUNNY, null, null).name();
        String sad = pick(Mood.SAD, Weather.RAIN, null, null).name();

        assertThat(joy).isEqualTo("밝고 신나는 곡");
        assertThat(sad).isEqualTo("어둡고 잔잔한 곡");
    }

    @Test
    @DisplayName("영어 이름의 한국 가수를 고르면 한국 곡에서 뽑는다")
    void englishNamedKoreanSeedStaysKorean() {
        given(trackRepository.findKnownKorean(eq("BLACKPINK"), any())).willReturn(List.of(true));
        given(trackRepository.findScorable()).willReturn(List.of(
                scored(1, "뚜두뚜두", "BLACKPINK", 0.5, 0.5, true),
                scored(2, "Hello", "Adele", 0.5, 0.5, false)));
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any())).willReturn(List.of());

        assertThat(pick(Mood.values()[0], Weather.values()[0], "Lovesick Girls", "BLACKPINK").id()).isEqualTo(1L);
    }

    @Test
    @DisplayName("전부 최근에 받았으면 받은 지 오래된 절반에서 고른다 — 방금 받은 곡은 안 나온다")
    void allRecentPicksFromOldestHalf() {
        given(trackRepository.findScorable()).willReturn(IntStream.rangeClosed(1, 6)
                .mapToObj(i -> scored(i, "곡" + i, 0.70, 0.35)).toList());
        given(receivedTrackRepository.findTrackIdsSince(anyLong(), any()))
                .willReturn(List.of(4L, 2L, 6L, 1L, 3L, 5L));   // 오래된 순

        for (long user = 1; user <= 50; user++) {
            assertThat(pickFor(user, Taste.NONE).id()).isIn(4L, 2L, 6L);
        }
    }

    @Test
    @DisplayName("좋아하는 가수의 곡이 열 번에 네 번쯤 나온다")
    void likedArtistComesUpMoreOften() {
        given(trackRepository.findScorable()).willReturn(poolWithLiked(5, 0.60));

        assertThat(countLiked(Taste.NONE)).isZero();   // 상위 30곡 밖이라 취향이 없으면 안 나온다
        assertThat(countLiked(Taste.of(null, List.of(" 적재 ")))).isBetween(340L, 460L);
    }

    @Test
    @DisplayName("맞는 취향 곡이 한 곡뿐이면 그 곡만 자꾸 나오지 않게 비율이 줄어든다")
    void fewLikedTracksComeUpLess() {
        given(trackRepository.findScorable()).willReturn(poolWithLiked(1, 0.60));

        assertThat(countLiked(Taste.of(null, List.of("적재")))).isBetween(50L, 115L);
    }

    @Test
    @DisplayName("좋아하는 가수라도 기분에서 많이 벗어난 곡은 나오지 않는다")
    void likedButFarFromMoodIsNotPicked() {
        given(trackRepository.findScorable()).willReturn(poolWithLiked(5, 1.0));

        assertThat(countLiked(Taste.of(null, List.of("적재")))).isZero();
    }

    private CandidateTrack pickFor(long userId, Taste taste) {
        return service.pick(userId, Mood.CALM, Weather.WIND, DATE, null, null, taste, Set.of(), null).orElseThrow();
    }

    private long countLiked(Taste taste) {
        return LongStream.rangeClosed(1, 1000)
                .filter(user -> pickFor(user, taste).artist().equals("적재")).count();
    }

    /** 기분에 가까운 40곡, 적재의 곡, 조금 먼 100곡. 적재의 곡이 얼마나 먼지는 활기로 정한다. */
    private List<CandidateTrack> poolWithLiked(int liked, double likedEnergy) {
        return Stream.of(
                IntStream.range(0, 40).mapToObj(i -> scored(100 + i, "가까운 곡" + i, 0.57, 0.38)),
                IntStream.range(0, liked).mapToObj(i -> scored(1 + i, "적재 곡" + i, "적재", 0.57, likedEnergy, true)),
                IntStream.range(0, 100).mapToObj(i -> scored(200 + i, "먼 곡" + i, 0.57, 0.80))
        ).flatMap(s -> s).toList();
    }
}
