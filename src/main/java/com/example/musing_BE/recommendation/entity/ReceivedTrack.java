package com.example.musing_BE.recommendation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 사용자가 최근에 받은 추천곡. 같은 곡이 금방 또 나오지 않게 하는 데만 쓴다.
 *
 * <p>일기와 따로 둔다. 일기를 지우거나 다시 뽑기에서 고르지 않은 곡도 받은 곡이다.
 * 행은 {@code ReceivedTrackRepository#remember}로만 만든다.
 */
@Entity
@Table(name = "received_tracks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReceivedTrack {

    @EmbeddedId
    private Key key;

    @Column(name = "rec_date", nullable = false)
    private LocalDate recDate;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    @Embeddable
    public record Key(@Column(name = "user_id") Long userId,
                      @Column(name = "track_id") Long trackId) implements Serializable {}
}
