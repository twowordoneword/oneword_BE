package com.example.musing_BE.diary.entity;

import com.example.musing_BE.diary.domain.TrackRole;
import com.example.musing_BE.track.entity.Track;
import com.example.musing_BE.user.entity.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 어느 날 받은 곡의 기록.
 *
 * <p>기분·날씨·한마디는 기기에만 저장하는 정책이라 여기에 없다. 서버는 곡 기록만 보관한다.
 */
@Entity
@Table(name = "diaries",
        uniqueConstraints = @UniqueConstraint(name = "uq_diaries_user_date", columnNames = {"user_id", "diary_date"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Diary {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "diary_date", nullable = false)
    private LocalDate diaryDate;

    @OneToMany(mappedBy = "diary", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DiaryTrack> diaryTracks = new ArrayList<>();

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() { this.createdAt = this.updatedAt = LocalDateTime.now(); }

    @PreUpdate
    void onUpdate() { this.updatedAt = LocalDateTime.now(); }

    private Diary(User user, LocalDate diaryDate) {
        this.user = user;
        this.diaryDate = diaryDate;
    }

    public static Diary create(User user, LocalDate diaryDate) {
        return new Diary(user, diaryDate);
    }

    public void attachTrack(Track track, TrackRole role) {
        this.diaryTracks.add(DiaryTrack.of(this, track, role));
    }

    /** 나의 음악을 담는다. 이미 있으면 그 자리의 곡만 바꾼다(역할마다 한 줄이라 지우고 새로 넣지 않는다). */
    public void putMyTrack(Track track) {
        diaryTracks.stream()
                .filter(dt -> dt.getRole() == TrackRole.MY)
                .findFirst()
                .ifPresentOrElse(dt -> dt.changeTrack(track), () -> attachTrack(track, TrackRole.MY));
    }

    public Track findTrackByRole(TrackRole role) {
        return diaryTracks.stream()
                .filter(dt -> dt.getRole() == role)
                .map(DiaryTrack::getTrack)
                .findFirst()
                .orElse(null);
    }

    public Track getMyTrack() { return findTrackByRole(TrackRole.MY); }
    public Track getTodayTrack() { return findTrackByRole(TrackRole.RECOMMENDED); }
    /** '음악 기록' 여부 = 사용자가 직접 고른 곡(MY)이 있는지. 추천곡(RECOMMENDED)은 제외. */
    public boolean hasMusic() { return getMyTrack() != null; }
}
