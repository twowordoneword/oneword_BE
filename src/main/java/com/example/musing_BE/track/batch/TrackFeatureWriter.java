package com.example.musing_BE.track.batch;

import com.example.musing_BE.track.repository.TrackRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 감정값을 tracks에 기록한다.
 * <p>수집 서비스와 분리한 이유는 {@link TrackUpsertService}와 같다 —
 * 같은 클래스 안에서 부르면 {@code @Transactional}이 적용되지 않는다.
 */
@Service
@RequiredArgsConstructor
public class TrackFeatureWriter {

    private final TrackRepository trackRepository;

    @Transactional
    public void write(Long trackId, BigDecimal valence, BigDecimal energy,
                      BigDecimal acousticness, BigDecimal tempo, String source) {
        trackRepository.findById(trackId)
                .ifPresent(t -> t.updateFeatures(valence, energy, acousticness, tempo, source));
    }

    /** 분석할 음원이 없는 곡은 정해진 날까지 대상에서 뺀다. */
    @Transactional
    public void postpone(Long trackId, int days) {
        trackRepository.findById(trackId)
                .ifPresent(t -> t.postponeFeatures(LocalDateTime.now().plusDays(days)));
    }
}
