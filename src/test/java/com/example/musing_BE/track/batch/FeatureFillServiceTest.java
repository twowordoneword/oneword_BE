package com.example.musing_BE.track.batch;

import com.example.musing_BE.track.client.FreqBlogClient;
import com.example.musing_BE.track.client.FreqBlogClient.Result;
import com.example.musing_BE.track.client.FreqBlogClient.Status;
import com.example.musing_BE.track.client.dto.FreqBlogFeatures;
import com.example.musing_BE.track.dto.FeatureFillResult;
import com.example.musing_BE.track.dto.FeatureTarget;
import com.example.musing_BE.track.repository.TrackRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("FeatureFillService — 감정값 채우기")
class FeatureFillServiceTest {

    private static final Result FOUND = new Result(Status.FOUND, new FreqBlogFeatures("t", "a",
            BigDecimal.valueOf(0.4), BigDecimal.valueOf(0.2), null, null), 0);
    private static final Result PENDING = new Result(Status.PENDING, null, 0);

    @Mock TrackRepository trackRepository;
    @Mock FreqBlogClient freqBlogClient;
    @Mock TrackFeatureWriter featureWriter;
    @InjectMocks FeatureFillService service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "maxPerRun", 200);
        given(freqBlogClient.isConfigured()).willReturn(true);
    }

    private FeatureTarget track(long id) {
        return new FeatureTarget(id, "곡" + id, "가수", null, null);
    }

    @Test
    @DisplayName("분석 중이던 곡은 같은 배치에서 한 번 더 물어 채운다")
    void collectsPendingInSamePass() {
        given(trackRepository.findFeaturePending(any(), any())).willReturn(List.of(track(1), track(2)));
        given(freqBlogClient.lookup("곡1", "가수")).willReturn(FOUND);
        given(freqBlogClient.lookup("곡2", "가수")).willReturn(PENDING, FOUND);

        FeatureFillResult r = service.fill();

        assertThat(r.filled()).isEqualTo(2);
        assertThat(r.pending()).isZero();
        verify(freqBlogClient, times(1)).lookup("곡1", "가수");
    }

    @Test
    @DisplayName("음원이 없는 곡은 미루고, 통신 오류는 미루지 않는다")
    void postponesOnlyUnavailable() {
        given(trackRepository.findFeaturePending(any(), any())).willReturn(List.of(track(1), track(2)));
        given(freqBlogClient.lookup("곡1", "가수")).willReturn(new Result(Status.UNAVAILABLE, null, 7));
        given(freqBlogClient.lookup("곡2", "가수")).willReturn(new Result(Status.FAILED, null, 0));

        FeatureFillResult r = service.fill();

        assertThat(r.unavailable()).isEqualTo(1);
        verify(featureWriter).postpone(1L, 7);
        verify(featureWriter, never()).postpone(eq(2L), any(Integer.class));
    }

    private static final Result NONE = new Result(Status.UNAVAILABLE, null, 7);

    private void givenTrackWithEnglish() {
        given(trackRepository.findFeaturePending(any(), any())).willReturn(
                List.of(new FeatureTarget(1L, "야생화", "박효신", "Wild Flower", "Park Hyo Shin")));
    }

    @Test
    @DisplayName("한글 제목으로 없으면 영어 표기로 다시 물어 채운다")
    void fallsBackToEnglish() {
        givenTrackWithEnglish();
        given(freqBlogClient.lookup("야생화", "박효신")).willReturn(NONE);
        given(freqBlogClient.lookup("Wild Flower", "Park Hyo Shin")).willReturn(PENDING, FOUND);

        FeatureFillResult r = service.fill();

        assertThat(r.filled()).isEqualTo(1);
        verify(featureWriter, never()).postpone(any(), any(Integer.class));
    }

    @Test
    @DisplayName("한글 제목으로 찾으면 영어로는 묻지 않는다")
    void skipsEnglishWhenFound() {
        givenTrackWithEnglish();
        given(freqBlogClient.lookup("야생화", "박효신")).willReturn(FOUND);

        assertThat(service.fill().filled()).isEqualTo(1);
        verify(freqBlogClient, never()).lookup(eq("Wild Flower"), anyString());
    }

    @Test
    @DisplayName("두 표기 모두 없으면 미루고, 영어 조회가 통신 오류면 미루지 않는다")
    void postponesOnlyWhenBothMissing() {
        givenTrackWithEnglish();
        given(freqBlogClient.lookup("야생화", "박효신")).willReturn(NONE);
        given(freqBlogClient.lookup("Wild Flower", "Park Hyo Shin"))
                .willReturn(new Result(Status.FAILED, null, 0), NONE);

        assertThat(service.fill().unavailable()).isZero();
        verify(featureWriter, never()).postpone(any(), any(Integer.class));
        assertThat(service.fill().unavailable()).isEqualTo(1);
        verify(featureWriter).postpone(1L, 7);
    }

    @Test
    @DisplayName("할당량을 넘으면 바로 멈추고 그때까지 채운 수를 알린다")
    void stopsOnQuota() {
        given(trackRepository.findFeaturePending(any(), any())).willReturn(List.of(track(1), track(2), track(3)));
        given(freqBlogClient.lookup(anyString(), anyString()))
                .willReturn(FOUND).willThrow(new FreqBlogClient.QuotaExceededException());

        FeatureFillResult r = service.fill();

        assertThat(r.stoppedByQuota()).isTrue();
        assertThat(r.filled()).isEqualTo(1);
        verify(freqBlogClient, never()).lookup("곡3", "가수");
    }
}
