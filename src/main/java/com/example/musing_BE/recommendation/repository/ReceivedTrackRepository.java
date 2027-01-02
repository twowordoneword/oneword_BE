package com.example.musing_BE.recommendation.repository;

import com.example.musing_BE.recommendation.entity.ReceivedTrack;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface ReceivedTrackRepository extends JpaRepository<ReceivedTrack, ReceivedTrack.Key> {

    /** {@code since}부터 이 사용자가 받은 곡 ID. <b>오래전에 받은 곡이 먼저</b>다. */
    @Query("""
            select r.key.trackId from ReceivedTrack r
            where r.key.userId = :userId and r.recDate >= :since
            order by r.recDate asc, r.receivedAt asc
            """)
    List<Long> findTrackIdsSince(@Param("userId") Long userId, @Param("since") LocalDate since);

    /** 받은 곡을 적는다. 전에 받은 곡이면 날짜만 새로 고친다. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO received_tracks (user_id, track_id, rec_date)
            VALUES (:userId, :trackId, :date)
            ON DUPLICATE KEY UPDATE rec_date = :date, received_at = CURRENT_TIMESTAMP(6)
            """, nativeQuery = true)
    void remember(@Param("userId") Long userId, @Param("trackId") Long trackId, @Param("date") LocalDate date);

    /** 제외 기간이 지나 더 쓸 일이 없는 줄을 지운다. */
    @Modifying
    @Query("delete from ReceivedTrack r where r.key.userId = :userId and r.recDate < :before")
    void forgetBefore(@Param("userId") Long userId, @Param("before") LocalDate before);
}
