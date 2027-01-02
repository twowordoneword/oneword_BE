package com.example.musing_BE.recommendation.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.recommendation.domain.ScoringWeights;
import com.example.musing_BE.recommendation.dto.CandidateTrack;
import com.example.musing_BE.recommendation.dto.DailyRecommendationResponse;
import com.example.musing_BE.recommendation.dto.RecommendationRequest;
import com.example.musing_BE.recommendation.entity.DailyRecommendation;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.recommendation.repository.ReceivedTrackRepository;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Set;

/**
 * 오늘의 곡 받기 → (다시 뽑기) → 기록 저장 흐름의 상태를 지킨다.
 *
 * <ul>
 *   <li>받기는 하루 한 번. 다시 요청하면 처음 받은 곡을 그대로 돌려준다(앱 재시작·재시도 대비).</li>
 *   <li>다시 뽑기도 하루 한 번. 이미 뽑았으면 그 결과를 그대로 돌려준다.</li>
 *   <li>곡을 고르지 못하면(후보 없음) 아무것도 남기지 않는다. 다시 시도해도 횟수가 줄지 않는다.</li>
 *   <li>기록을 지우면 곡 칸만 비워 다시 받을 수 있게 하고, 다시 뽑기 사용 여부는 남긴다.</li>
 *   <li>받은 곡은 따로 적어 두어, 지우고 다시 받아도 같은 곡이 나오지 않는다.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class DailyRecommendationService {

    /** 다시 뽑기의 고정 시드에 붙이는 값. 같은 기분·날씨로 다시 뽑아도 다른 자리를 고르게 한다. */
    static final String REROLL_SALT = "reroll";

    private final DailyRecommendationRepository dailyRecommendationRepository;
    private final ReceivedTrackRepository receivedTrackRepository;
    private final ScoringWeights weights;
    private final DiaryRepository diaryRepository;
    private final TrackRepository trackRepository;
    private final TrackResolver trackResolver;
    private final RecommendationService recommendationService;
    private final CurrentUserProvider currentUserProvider;
    private final RecordDateProvider recordDateProvider;

    /** 그날 받은 곡 상태. 아직 안 받았으면 빈 목록. */
    @Transactional(readOnly = true)
    public DailyRecommendationResponse get(LocalDate date) {
        Long userId = currentUserProvider.getCurrentUserId();
        boolean recorded = diaryRepository.existsByUserIdAndDiaryDate(userId, date);
        return dailyRecommendationRepository.findByUserIdAndRecDate(userId, date)
                .map(r -> DailyRecommendationResponse.of(r, recorded))
                .orElseGet(() -> DailyRecommendationResponse.empty(date, recorded));
    }

    /** 오늘의 곡 받기. */
    @Transactional
    public DailyRecommendationResponse issue(LocalDate date, RecommendationRequest req) {
        Long userId = currentUserProvider.getCurrentUserId();
        requireToday(date);

        dailyRecommendationRepository.insertIfAbsent(userId, date);
        DailyRecommendation state = lock(userId, date);
        requireNotRecorded(userId, date);
        if (state.hasFirst()) {
            return DailyRecommendationResponse.of(state, false);
        }

        Track seed = resolveSeed(req.myTrack());
        CandidateTrack picked = pickOrThrow(userId, date, req, Set.of(), null);
        state.issueFirst(trackRepository.getReferenceById(picked.id()), seed);
        return DailyRecommendationResponse.of(state, false);
    }

    /** 다시 뽑기. 처음 곡은 그대로 남고, 두 곡 중 하나를 골라 저장한다. */
    @Transactional
    public DailyRecommendationResponse reroll(LocalDate date, RecommendationRequest req) {
        Long userId = currentUserProvider.getCurrentUserId();
        requireToday(date);

        DailyRecommendation state = dailyRecommendationRepository.findForUpdate(userId, date)
                .filter(DailyRecommendation::hasFirst)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_NOT_ISSUED));
        requireNotRecorded(userId, date);
        if (state.hasSecond()) {
            return DailyRecommendationResponse.of(state, false);
        }
        if (state.isRerollUsed()) {
            throw new BusinessException(ErrorCode.REROLL_LIMIT_EXCEEDED);
        }

        Track seed = resolveSeed(req.myTrack());
        CandidateTrack picked = pickOrThrow(userId, date, req, Set.of(state.getFirstTrack().getId()), REROLL_SALT);
        state.reroll(trackRepository.getReferenceById(picked.id()), seed);
        return DailyRecommendationResponse.of(state, false);
    }

    // ----- helpers -----

    /**
     * 받기·다시 뽑기는 오늘만 된다(하루는 새벽 4시에 바뀐다). 지난 날은 채울 수 없고, 미래 날은 아직 오지 않았다.
     * 기록 저장은 이 검사를 하지 않는다 — 03:59에 받고 04:01에 저장해도 그날 받은 곡이 있으면 된다.
     */
    private void requireToday(LocalDate date) {
        if (!date.equals(recordDateProvider.today())) {
            throw new BusinessException(ErrorCode.NOT_TODAY);
        }
    }

    /**
     * 추천 상태 행을 잠근 <b>뒤에</b> 불러야 한다. InnoDB의 REPEATABLE READ는 트랜잭션의 첫 일반 읽기
     * 시점으로 스냅숏을 고정하므로, 잠그기 전에 읽으면 그사이 저장된 기록을 보지 못한다.
     */
    private void requireNotRecorded(Long userId, LocalDate date) {
        if (diaryRepository.existsByUserIdAndDiaryDate(userId, date)) {
            throw new BusinessException(ErrorCode.DIARY_ALREADY_EXISTS);
        }
    }

    private DailyRecommendation lock(Long userId, LocalDate date) {
        return dailyRecommendationRepository.findForUpdate(userId, date)
                .orElseThrow(() -> new IllegalStateException("방금 만든 추천 상태 행이 없습니다"));
    }

    private Track resolveSeed(TrackDto myTrack) {
        return myTrack == null ? null : trackRepository.getReferenceById(trackResolver.resolveId(myTrack));
    }

    private CandidateTrack pickOrThrow(Long userId, LocalDate date, RecommendationRequest req,
                                       Set<Long> excludeIds, String salt) {
        TrackDto seed = req.myTrack();
        CandidateTrack picked = recommendationService.pick(userId, req.mood(), req.weather(), date,
                        seed == null ? null : seed.name(),
                        seed == null ? null : seed.artist(),
                        req.tasteOrNone(), excludeIds, salt)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        // 일기를 지우면 추천 상태의 곡 칸은 비므로, 또 나오지 않게 할 곡은 따로 적어 둔다.
        receivedTrackRepository.remember(userId, picked.id(), date);
        receivedTrackRepository.forgetBefore(userId, date.minusDays(weights.getExcludeRecentDays()));
        return picked;
    }
}
