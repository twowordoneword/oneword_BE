package com.example.musing_BE.recommendation.entity;

import com.example.musing_BE.recommendation.domain.Pick;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 어느 날 받은 추천곡의 상태.
 *
 * <p>행은 {@code DailyRecommendationRepository#insertIfAbsent}로만 만든다. 같은 날 받기가 동시에
 * 들어와도 행이 하나만 생기게 하려는 것이라, 엔티티를 직접 persist하지 않는다.
 *
 * <p>기분·날씨는 갖지 않는다. 기기에만 두는 값이라 추천을 고르는 데만 쓰고 버린다.
 */
@Entity
@Table(name = "daily_recommendations",
        uniqueConstraints = @UniqueConstraint(name = "uq_daily_rec_user_date", columnNames = {"user_id", "rec_date"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DailyRecommendation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "rec_date", nullable = false)
    private LocalDate recDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "first_track_id")
    private Track firstTrack;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "first_seed_track_id")
    private Track firstSeedTrack;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "second_track_id")
    private Track secondTrack;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "second_seed_track_id")
    private Track secondSeedTrack;

    @Column(name = "reroll_used", nullable = false)
    private boolean rerollUsed;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PreUpdate
    void onUpdate() { this.updatedAt = LocalDateTime.now(); }

    public boolean hasFirst() { return firstTrack != null; }
    public boolean hasSecond() { return secondTrack != null; }

    public void issueFirst(Track track, Track seed) {
        this.firstTrack = track;
        this.firstSeedTrack = seed;
    }

    /** 다시 뽑기. 기록을 지워도 되돌리지 않도록 사용 표시를 함께 남긴다. */
    public void reroll(Track track, Track seed) {
        this.secondTrack = track;
        this.secondSeedTrack = seed;
        this.rerollUsed = true;
    }

    /** 기록을 지웠을 때 — 다시 받을 수 있게 곡 칸만 비운다. 다시 뽑기 사용 여부는 남긴다. */
    public void clearPicks() {
        this.firstTrack = null;
        this.firstSeedTrack = null;
        this.secondTrack = null;
        this.secondSeedTrack = null;
    }

    public Track trackOf(Pick pick) {
        return pick == Pick.FIRST ? firstTrack : secondTrack;
    }

    public Track seedOf(Pick pick) {
        return pick == Pick.FIRST ? firstSeedTrack : secondSeedTrack;
    }
}
