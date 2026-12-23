package com.example.musing_BE.diary.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.domain.TrackRole;
import com.example.musing_BE.diary.dto.DiaryDetailResponse;
import com.example.musing_BE.diary.dto.DiaryCreateRequest;
import com.example.musing_BE.diary.dto.MonthlyDiaryResponse;
import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.diary.entity.Diary;
import com.example.musing_BE.diary.domain.ArchiveCursor;
import com.example.musing_BE.diary.dto.DiaryTrackArchiveResponse;
import com.example.musing_BE.diary.entity.DiaryTrack;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.recommendation.entity.DailyRecommendation;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DiaryService {

    private final DiaryRepository diaryRepository;
    private final DiaryTrackRepository diaryTrackRepository;
    private final DailyRecommendationRepository dailyRecommendationRepository;
    private final TrackRepository trackRepository;
    private final TrackResolver trackResolver;
    private final UserRepository userRepository;
    private final CurrentUserProvider currentUserProvider;
    private final RecordDateProvider recordDateProvider;

    /** 월별 기록 조회 (캘린더). month = "YYYY-MM" */
    public MonthlyDiaryResponse getMonthly(String month) {
        Long userId = currentUserProvider.getCurrentUserId();
        YearMonth ym = YearMonth.parse(month); // 형식 오류 시 DateTimeParseException -> 400
        List<Diary> diaries = diaryRepository.findMonthlyWithTracks(
                userId, ym.atDay(1), ym.atEndOfMonth());
        return MonthlyDiaryResponse.of(month, diaries);
    }

    /**
     * 음악 아카이브 — 기록에 담긴 곡을 최신순으로.
     *
     * <p>다음 페이지가 있는지 알려면 요청한 개수보다 <b>하나 더</b> 읽어 본다.
     * 전체 개수를 세는 count 쿼리보다 싸고, 목록이 커져도 비용이 일정하다.
     */
    public DiaryTrackArchiveResponse getTrackArchive(String rawCursor, int limit) {
        Long userId = currentUserProvider.getCurrentUserId();
        ArchiveCursor cursor = ArchiveCursor.parse(rawCursor);
        PageRequest page = PageRequest.of(0, limit + 1);

        List<DiaryTrack> found = cursor == null
                ? diaryTrackRepository.findArchiveFirstPage(userId, page)
                : diaryTrackRepository.findArchiveAfter(userId, cursor.date(), cursor.diaryTrackId(), page);

        boolean hasNext = found.size() > limit;
        List<DiaryTrack> items = hasNext ? found.subList(0, limit) : found;
        String nextCursor = hasNext
                ? new ArchiveCursor(items.getLast().getDiary().getDiaryDate(), items.getLast().getId()).format()
                : null;

        return new DiaryTrackArchiveResponse(
                items.stream().map(DiaryTrackArchiveResponse.Item::from).toList(),
                nextCursor
        );
    }

    /** 특정 날짜 일기 상세 */
    public DiaryDetailResponse getByDate(LocalDate date) {
        Long userId = currentUserProvider.getCurrentUserId();
        Diary diary = diaryRepository.findByUserIdAndDiaryDate(userId, date)
                .orElseThrow(() -> new BusinessException(ErrorCode.DIARY_NOT_FOUND));
        return toDetail(userId, diary);
    }

    /**
     * 기록 저장 — 그날 받은 추천곡 중 고른 쪽을 기록으로 남긴다.
     *
     * <p>오늘인지 검사하지 않는다. 추천 상태가 있다는 것이 곧 그날 받았다는 뜻이라,
     * 03:59에 받고 04:01에 저장해도 그날 기록으로 남는다.
     */
    @Transactional
    public DiaryDetailResponse create(DiaryCreateRequest req) {
        Long userId = currentUserProvider.getCurrentUserId();
        validateNotFuture(req.date());
        // 다시 뽑기와 동시에 들어와도 저장이 그 결과를 보고 고르도록 추천 상태 행을 잠근다.
        DailyRecommendation state = dailyRecommendationRepository.findForUpdate(userId, req.date())
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_NOT_ISSUED));
        if (diaryRepository.existsByUserIdAndDiaryDate(userId, req.date())) {
            throw new BusinessException(ErrorCode.DIARY_ALREADY_EXISTS);
        }
        Track todayTrack = state.trackOf(req.pick());
        if (todayTrack == null) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_NOT_ISSUED);
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        Diary diary = Diary.create(user, req.date());
        Track myTrack = state.seedOf(req.pick());
        if (myTrack != null) {
            diary.attachTrack(myTrack, TrackRole.MY);
        }
        diary.attachTrack(todayTrack, TrackRole.RECOMMENDED);
        return toDetail(userId, diaryRepository.save(diary));
    }

    /**
     * 저장한 뒤 비어 있는 나의 음악을 채운다. 그날에만 되고, 이미 담은 곡은 바꾸지 않는다.
     *
     * <p>오늘의 음악은 그대로 둔다. 나중에 고른 곡으로 추천을 다시 하지 않는다.
     */
    @Transactional
    public DiaryDetailResponse addMyTrack(LocalDate date, TrackDto myTrack) {
        Long userId = currentUserProvider.getCurrentUserId();
        if (!date.equals(recordDateProvider.today())) {
            throw new BusinessException(ErrorCode.MY_TRACK_CLOSED);
        }
        // 두 번 눌러도 늦은 쪽이 먼저 담긴 곡을 보도록, 기록을 읽기 전에 추천 상태 행을 잠근다.
        dailyRecommendationRepository.findForUpdate(userId, date);
        Diary diary = diaryRepository.findByUserIdAndDiaryDate(userId, date)
                .orElseThrow(() -> new BusinessException(ErrorCode.DIARY_NOT_FOUND));
        if (diary.getMyTrack() != null) {
            throw new BusinessException(ErrorCode.MY_TRACK_ALREADY_SET);
        }
        Track track = trackRepository.getReferenceById(trackResolver.resolveId(myTrack));
        diary.attachTrack(track, TrackRole.MY);
        return toDetail(userId, diary);
    }

    /**
     * 기록 삭제. 같은 날 다시 받을 수 있도록 추천 상태의 곡 칸도 비운다.
     * 다시 뽑기 사용 여부는 남겨, 지우고 다시 받는 것으로 횟수를 늘릴 수 없게 한다.
     */
    @Transactional
    public void delete(LocalDate date) {
        Long userId = currentUserProvider.getCurrentUserId();
        Diary diary = diaryRepository.findByUserIdAndDiaryDate(userId, date)
                .orElseThrow(() -> new BusinessException(ErrorCode.DIARY_NOT_FOUND));
        diaryRepository.delete(diary); // diary_tracks는 CASCADE/orphanRemoval로 함께 삭제
        dailyRecommendationRepository.findForUpdate(userId, date)
                .ifPresent(DailyRecommendation::clearPicks);
    }

    // ----- helpers -----

    /** 미래 날짜 일기 작성 차단. 오늘까지만 허용(하루는 새벽 4시에 바뀐다). */
    private void validateNotFuture(LocalDate date) {
        if (date.isAfter(recordDateProvider.today())) {
            throw new BusinessException(ErrorCode.FUTURE_DATE_NOT_ALLOWED);
        }
    }

    /** 작성 순번(seq)을 계산해 상세 응답으로 변환. */
    private DiaryDetailResponse toDetail(Long userId, Diary diary) {
        long seq = diaryRepository.countSeqUpTo(userId, diary.getId());
        return DiaryDetailResponse.from(diary, seq);
    }
}
