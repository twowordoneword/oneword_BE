package com.example.musing_BE.diary.service;

import com.example.musing_BE.common.exception.BusinessException;
import com.example.musing_BE.common.exception.ErrorCode;
import com.example.musing_BE.diary.dto.DiaryCreateRequest;
import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.user.entity.User;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.track.repository.TrackRepository;
import com.example.musing_BE.track.service.TrackResolver;
import com.example.musing_BE.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("DiaryService 비즈니스 로직 테스트")
class DiaryServiceTest {

    @Mock DiaryRepository diaryRepository;
    @Mock TrackRepository trackRepository;
    @Mock UserRepository userRepository;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock TrackResolver trackResolver;
    @InjectMocks DiaryService diaryService;

    private final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));
    private final LocalDate PAST = LocalDate.of(2020, 1, 1);

    private DiaryCreateRequest req(LocalDate date) {
        return new DiaryCreateRequest(date, null, new TrackDto(null, "밤편지", "아이유", null, null, null));
    }

    /**
     * 곡이 이미 있으면 그 곡을 재사용해 일기에 붙인다.
     * (동시 저장 경쟁 재시도는 MariaDB FK 검사와 충돌해 되돌렸다 — TrackResolver 주석 참고)
     */
    @Test
    @DisplayName("이미 있는 곡은 다시 만들지 않고 재사용한다")
    void 기존곡_재사용() {
        given(currentUserProvider.getCurrentUserId()).willReturn(1L);
        given(diaryRepository.existsByUserIdAndDiaryDate(anyLong(), any())).willReturn(false);
        given(userRepository.findById(1L)).willReturn(Optional.of(
                User.create("a@musing.app", "nick", "kakao", "pid")));
        given(trackResolver.resolveId(any(TrackDto.class))).willReturn(42L);
        given(trackRepository.getReferenceById(42L)).willReturn(Track.builder()
                .name("밤편지").artist("아이유").build());
        given(diaryRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        assertThat(diaryService.create(req(PAST))).isNotNull();
        verify(trackResolver, times(1)).resolveId(any(TrackDto.class));
    }

    @Test
    @DisplayName("미래 날짜로 작성하면 FUTURE_DATE_NOT_ALLOWED")
    void 미래날짜_작성_차단() {
        given(currentUserProvider.getCurrentUserId()).willReturn(1L);
        assertThatThrownBy(() -> diaryService.create(req(TODAY.plusDays(1))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FUTURE_DATE_NOT_ALLOWED));
    }

    @Test
    @DisplayName("같은 날짜에 이미 일기가 있으면 DIARY_ALREADY_EXISTS")
    void 같은날짜_중복_차단() {
        given(currentUserProvider.getCurrentUserId()).willReturn(1L);
        given(diaryRepository.existsByUserIdAndDiaryDate(anyLong(), any())).willReturn(true);

        assertThatThrownBy(() -> diaryService.create(req(PAST)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DIARY_ALREADY_EXISTS));
    }

    @Test
    @DisplayName("없는 날짜 조회하면 DIARY_NOT_FOUND")
    void 없는날짜_조회_404() {
        given(currentUserProvider.getCurrentUserId()).willReturn(1L);
        given(diaryRepository.findByUserIdAndDiaryDate(anyLong(), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> diaryService.getByDate(PAST))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DIARY_NOT_FOUND));
    }
}
