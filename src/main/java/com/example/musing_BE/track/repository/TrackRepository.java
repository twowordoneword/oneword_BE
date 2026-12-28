package com.example.musing_BE.track.repository;

import com.example.musing_BE.recommendation.dto.CandidateTrack;
import com.example.musing_BE.track.dto.FeatureTarget;
import com.example.musing_BE.track.entity.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Limit;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TrackRepository extends JpaRepository<Track, Long> {

    Optional<Track> findByNameAndArtist(String name, String artist);

    /**
     * 감정 거리 랭킹이 가능한 후보 — valence·energy가 채워진 곡.
     * 감정값 배치(§4)가 돌기 전에는 비어 있고, 그때는 {@link #findPlayable()}로 폴백한다.
     */
    @Query("""
            select new com.example.musing_BE.recommendation.dto.CandidateTrack(
                t.id, t.name, t.artist, t.album, t.artworkUrl, t.previewUrl,
                t.valence, t.energy, t.acousticness, t.genre, t.isKorean)
            from Track t
            where t.valence is not null and t.energy is not null
              and t.previewUrl is not null
            """)
    List<CandidateTrack> findScorable();

    /** 폴백용 — 감정값은 없지만 재생 가능한 곡. */
    @Query("""
            select new com.example.musing_BE.recommendation.dto.CandidateTrack(
                t.id, t.name, t.artist, t.album, t.artworkUrl, t.previewUrl,
                t.valence, t.energy, t.acousticness, t.genre, t.isKorean)
            from Track t
            where t.previewUrl is not null
            """)
    List<CandidateTrack> findPlayable();

    /**
     * 감정값 배치 대상 (§4) — <b>감정값이 없고 미리듣기가 있는 곡</b>.
     * 차트·설문·사용자 곡을 구분하지 않는다. 무료 할당량 보호를 위해 건수를 제한해 가져온다.
     *
     * <p>해외 곡이 먼저다. seed가 해외 가수면 해외 곡만 후보가 되는데, 채워진 해외 곡이 적어
     * 같은 곡만 추천되기 때문이다. 한국 가수인지 모르는 곡은 한국 곡과 같은 차례에 둔다.
     */
    @Query("""
            select new com.example.musing_BE.track.dto.FeatureTarget(
                t.id, t.name, t.artist, t.englishName, t.englishArtist)
            from Track t
            where t.valence is null and t.previewUrl is not null
              and (t.featuresRetryAfter is null or t.featuresRetryAfter <= :now)
            order by case when t.isKorean = false then 0 else 1 end, t.id asc
            """)
    List<FeatureTarget> findFeaturePending(@Param("now") LocalDateTime now, Limit limit);

    /**
     * 수집 배치가 알아낸 이 가수의 한국 가수 여부. 모르면 빈 목록.
     * 사용자가 붙인 곡(USER)은 가수명만 보고 짐작한 값이라 근거로 쓰지 않는다.
     */
    @Query("""
            select t.isKorean from Track t
            where t.artist = :artist and t.isKorean is not null
              and t.origin <> com.example.musing_BE.track.domain.TrackOrigin.USER
            order by t.id asc
            """)
    List<Boolean> findKnownKorean(@Param("artist") String artist, Limit limit);

    /** 가수 표기가 일치하는 곡 전부의 한국 가수 여부를 맞춘다. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Track t set t.isKorean = :korean
            where t.artist in :artists and (t.isKorean is null or t.isKorean <> :korean)
            """)
    int updateKorean(@Param("artists") Collection<String> artists, @Param("korean") boolean korean);

    /**
     * 미국 스토어의 표기를 처음 알게 된 곡에 적는다.
     * 한글 제목으로 못 찾아 미뤄 둔 곡은 바로 다시 물어볼 수 있게 대기열로 돌려놓는다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Track t set t.englishName = :englishName, t.englishArtist = :englishArtist,
                               t.featuresRetryAfter = null
            where t.name = :name and t.artist = :artist and t.englishName is null
            """)
    int updateEnglish(@Param("name") String name, @Param("artist") String artist,
                      @Param("englishName") String englishName, @Param("englishArtist") String englishArtist);

    /**
     * 최근 N일 안에 이 사용자에게 추천된 곡 ID (§5.2).
     * 판정 기준은 일기에 저장된 추천곡(role=RECOMMENDED)이다.
     */
    @Query("""
            select dt.track.id from DiaryTrack dt
            where dt.diary.user.id = :userId
              and dt.role = com.example.musing_BE.diary.domain.TrackRole.RECOMMENDED
              and dt.diary.diaryDate >= :since
            """)
    List<Long> findRecentlyRecommendedTrackIds(@Param("userId") Long userId,
                                               @Param("since") LocalDate since);
}
