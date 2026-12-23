package com.example.musing_BE.diary.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.dto.DiaryCreateRequest;
import com.example.musing_BE.diary.dto.DiaryDetailResponse;
import com.example.musing_BE.diary.entity.Diary;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.recommendation.domain.Pick;
import com.example.musing_BE.recommendation.entity.DailyRecommendation;
import com.example.musing_BE.recommendation.repository.DailyRecommendationRepository;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.BeanUtils;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DiaryService 비즈니스 로직 테스트")
class DiaryServiceTest {

    @Mock DiaryRepository diaryRepository;
    @Mock DailyRecommendationRepository dailyRecommendationRepository;
    @Mock TrackRepository trackRepository;
    @Mock TrackResolver trackResolver;
    @Mock UserRepository userRepository;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock RecordDateProvider recordDateProvider;
    @InjectMocks DiaryService diaryService;

    private final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private final LocalDate PAST = LocalDate.of(2020, 1, 1);

    private final Track seed = Track.builder().name("요즘 듣는 노래").artist("내 가수").build();
    private final Track first = Track.builder().name("처음 곡").artist("가수A").build();
    private final Track second = Track.builder().name("다시 뽑은 곡").artist("가수B").build();

    @BeforeEach
    void setUp() {
        given(currentUserProvider.getCurrentUserId()).willReturn(1L);
        given(recordDateProvider.today()).willReturn(TODAY);
        given(userRepository.findById(1L)).willReturn(Optional.of(
                User.create("a@musing.app", "nick", "kakao", "pid")));
        given(diaryRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
    }

    private DailyRecommendation state() {
        return BeanUtils.instantiateClass(DailyRecommendation.class);
    }

    private void givenState(DailyRecommendation state) {
        given(dailyRecommendationRepository.findForUpdate(anyLong(), any())).willReturn(Optional.of(state));
    }

    @Test
    @DisplayName("처음 곡을 고르면 그 곡과 그때의 나의 음악으로 기록한다")
    void 처음곡_저장() {
        DailyRecommendation state = state();
        state.issueFirst(first, seed);
        givenState(state);

        DiaryDetailResponse res = diaryService.create(new DiaryCreateRequest(PAST, Pick.FIRST));

        assertThat(res.todayTrack().name()).isEqualTo("처음 곡");
        assertThat(res.myTrack().name()).isEqualTo("요즘 듣는 노래");
    }

    @Test
    @DisplayName("다시 뽑은 곡을 고르면 그 곡으로 기록하고, 나의 음악이 없었으면 비워 둔다")
    void 다시뽑은곡_저장() {
        DailyRecommendation state = state();
        state.issueFirst(first, seed);
        state.reroll(second, null);
        givenState(state);

        DiaryDetailResponse res = diaryService.create(new DiaryCreateRequest(PAST, Pick.SECOND));

        assertThat(res.todayTrack().name()).isEqualTo("다시 뽑은 곡");
        assertThat(res.myTrack()).isNull();
    }

    @Test
    @DisplayName("추천을 받지 않은 날은 RECOMMENDATION_NOT_ISSUED")
    void 추천없음_차단() {
        given(dailyRecommendationRepository.findForUpdate(anyLong(), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> diaryService.create(new DiaryCreateRequest(PAST, Pick.FIRST)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_NOT_ISSUED));
    }

    @Test
    @DisplayName("다시 뽑지 않았는데 SECOND를 고르면 RECOMMENDATION_NOT_ISSUED")
    void 없는쪽_선택_차단() {
        DailyRecommendation state = state();
        state.issueFirst(first, null);
        givenState(state);

        assertThatThrownBy(() -> diaryService.create(new DiaryCreateRequest(PAST, Pick.SECOND)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RECOMMENDATION_NOT_ISSUED));
    }

    @Test
    @DisplayName("미래 날짜로 작성하면 FUTURE_DATE_NOT_ALLOWED")
    void 미래날짜_작성_차단() {
        assertThatThrownBy(() -> diaryService.create(new DiaryCreateRequest(TODAY.plusDays(1), Pick.FIRST)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FUTURE_DATE_NOT_ALLOWED));
    }

    @Test
    @DisplayName("같은 날짜에 이미 일기가 있으면 DIARY_ALREADY_EXISTS")
    void 같은날짜_중복_차단() {
        DailyRecommendation state = state();
        state.issueFirst(first, null);
        givenState(state);
        given(diaryRepository.existsByUserIdAndDiaryDate(anyLong(), any())).willReturn(true);

        assertThatThrownBy(() -> diaryService.create(new DiaryCreateRequest(PAST, Pick.FIRST)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DIARY_ALREADY_EXISTS));
    }

    @Test
    @DisplayName("기록을 지우면 곡 칸은 비우고 다시 뽑기 사용 여부는 남긴다")
    void 삭제하면_곡칸만_비운다() {
        Diary diary = Diary.create(User.create("a@musing.app", "nick", "kakao", "pid"), PAST);
        given(diaryRepository.findByUserIdAndDiaryDate(anyLong(), any())).willReturn(Optional.of(diary));
        DailyRecommendation state = state();
        state.issueFirst(first, seed);
        state.reroll(second, null);
        givenState(state);

        diaryService.delete(PAST);

        verify(diaryRepository).delete(diary);
        assertThat(state.hasFirst()).isFalse();
        assertThat(state.hasSecond()).isFalse();
        assertThat(state.isRerollUsed()).isTrue();
    }

    @Test
    @DisplayName("없는 날짜 조회하면 DIARY_NOT_FOUND")
    void 없는날짜_조회_404() {
        given(diaryRepository.findByUserIdAndDiaryDate(anyLong(), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> diaryService.getByDate(PAST))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DIARY_NOT_FOUND));
    }
}
