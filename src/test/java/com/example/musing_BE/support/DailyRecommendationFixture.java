package com.example.musing_BE.support;

import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.recommendation.entity.DailyRecommendation;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;

/**
 * 지난 날짜의 기록을 만들기 위한 테스트 도우미.
 *
 * <p>기록은 그날 받은 추천곡에서만 만들 수 있고, 추천은 오늘만 받을 수 있다. 그래서 여러 날짜의
 * 기록이 필요한 테스트는 API 대신 이 도우미로 그날 받은 곡을 미리 넣어 둔 뒤 {@code POST /diaries}를 부른다.
 */
public final class DailyRecommendationFixture {

    private final DailyRecommendationRepository dailyRecommendationRepository;
    private final TrackRepository trackRepository;
    private final TrackResolver trackResolver;
    private final TransactionTemplate tx;

    public DailyRecommendationFixture(DailyRecommendationRepository dailyRecommendationRepository,
                                      TrackRepository trackRepository,
                                      TrackResolver trackResolver,
                                      TransactionTemplate tx) {
        this.dailyRecommendationRepository = dailyRecommendationRepository;
        this.trackRepository = trackRepository;
        this.trackResolver = trackResolver;
        this.tx = tx;
    }

    /** 그날 처음 곡으로 {@code todayTrack}을, 나의 음악으로 {@code myTrack}(없으면 null)을 받은 상태로 만든다. */
    public void issued(Long userId, LocalDate date, String todayName, String todayArtist,
                       String myName, String myArtist) {
        tx.executeWithoutResult(status -> {
            dailyRecommendationRepository.insertIfAbsent(userId, date);
            DailyRecommendation state = dailyRecommendationRepository.findForUpdate(userId, date).orElseThrow();
            Track my = myName == null ? null : track(myName, myArtist);
            state.issueFirst(track(todayName, todayArtist), my);
        });
    }

    public void issued(Long userId, LocalDate date, String todayName, String todayArtist) {
        issued(userId, date, todayName, todayArtist, null, null);
    }

    private Track track(String name, String artist) {
        Long id = trackResolver.resolveId(new TrackDto(null, name, artist, null, null, null));
        return trackRepository.getReferenceById(id);
    }
}
