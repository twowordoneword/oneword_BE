package com.example.musing_BE.track.batch;

import com.example.musing_BE.common.util.Throttle;
import com.example.musing_BE.track.client.ItunesClient;
import com.example.musing_BE.track.domain.TrackFilter;
import com.example.musing_BE.track.domain.TrackOrigin;
import com.example.musing_BE.track.dto.CatalogCollectRequest.Artist;
import com.example.musing_BE.track.dto.CatalogCollectResult;
import com.example.musing_BE.track.dto.CollectedTrack;
import com.example.musing_BE.track.repository.TrackRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 확인을 마친 가수 목록으로 후보 곡을 모은다.
 *
 * <pre>
 * 미국 스토어에서 가수의 곡 검색(많이 듣는 순) → 가수 번호가 같은 곡만
 *   → 같은 곡 번호를 한국 스토어에서 조회(한글 제목) → 없거나 모자라면 카탈로그로 채움
 *   → 노래가 아닌 것·겹치는 곡을 빼고 가수당 N곡 저장(감정값을 찾을 때 쓸 영어 표기도 함께)
 * </pre>
 *
 * <p>설문 수집({@link SurveyCollectService})은 이름으로 가수를 짐작하지만, 여기는 사람이 확인한
 * 가수 번호를 받는다. 그래서 동명이인이 섞이지 않고, 영어 이름을 쓰는 한국 가수도 맞게 표시된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogCollectService {

    private static final String SEARCH_STORE = "us";
    private static final String TITLE_STORE = "kr";
    /** 겹치는 곡과 파생 버전을 빼고도 남도록 넉넉히 받는다. lookup 한 번에 넣을 수 있는 최대치다. */
    private static final int SEARCH_FETCH = 100;
    /** 애플이 한 번에 주는 최대치. */
    private static final int CATALOG_FETCH = 200;
    private static final int ATTEMPTS = 3;

    private final ItunesClient itunesClient;
    private final TrackCollector trackCollector;
    private final TrackRepository trackRepository;

    @Value("${musing.chart.songs-per-artist:50}")
    private int defaultSongsPerArtist;

    @Value("${musing.chart.request-delay-ms:3000}")
    private long requestDelayMs;

    /** 가수마다 바로 저장하므로 중간에 멈춰도 앞의 결과는 남는다. 다시 돌려도 곡이 겹치지 않는다. */
    public CatalogCollectResult collect(List<Artist> artists, Integer songsPerArtist) {
        Instant start = Instant.now();
        int perArtist = (songsPerArtist == null || songsPerArtist <= 0) ? defaultSongsPerArtist : songsPerArtist;
        int inserted = 0;
        int updated = 0;
        List<String> failed = new ArrayList<>();

        for (Artist artist : artists) {
            List<Song> picked = songsOf(artist, perArtist);
            if (picked.isEmpty()) {
                failed.add(artist.name());
                log.warn("곡을 받지 못한 가수(다시 모아야 함): {} ({})", artist.name(), artist.artistId());
                continue;
            }
            List<CollectedTrack> songs = picked.stream().map(Song::track).toList();
            TrackCollector.Counts counts = trackCollector.upsertAll(songs, TrackOrigin.SURVEY);
            inserted += counts.inserted();
            updated += counts.updated();
            // 전에 모은 곡까지 같은 표기의 가수를 한꺼번에 맞춘다
            trackRepository.updateKorean(
                    songs.stream().map(CollectedTrack::artist).collect(Collectors.toSet()), artist.korean());
            picked.forEach(this::saveEnglish);
        }

        CatalogCollectResult result = new CatalogCollectResult(artists.size(), inserted, updated, failed,
                Duration.between(start, Instant.now()).toSeconds());
        log.info("가수 목록 수집 완료: {}", result);
        return result;
    }

    /** 애플 응답을 받지 못했으면 빈 목록. 순위 없이 아무 곡이나 저장하느니 다음에 다시 모은다. */
    private List<Song> songsOf(Artist artist, int perArtist) {
        List<CollectedTrack> ranked = retryIfEmpty(
                () -> itunesClient.searchArtistSongs(artist.searchName(), SEARCH_FETCH, SEARCH_STORE)).stream()
                .filter(t -> artist.artistId().equals(t.artistId()) && t.trackId() != null)
                .toList();
        if (ranked.isEmpty()) return List.of();

        List<Long> ids = ranked.stream().map(CollectedTrack::trackId).distinct().toList();
        Map<Long, CollectedTrack> byId = retryIfEmpty(() -> itunesClient.lookupByIds(ids, TITLE_STORE)).stream()
                .filter(t -> t.trackId() != null)
                .collect(Collectors.toMap(CollectedTrack::trackId, t -> t, (x, y) -> x));
        if (byId.isEmpty()) return List.of();

        // 제목이 같은 곡은 먼저 나온 것만. 순서가 곧 우선순위다.
        Map<String, Song> picked = new LinkedHashMap<>();
        add(picked, ranked.stream().map(t -> new Song(byId.get(t.trackId()), t)).toList(), artist, perArtist);
        if (byId.size() == ids.size() && picked.size() >= perArtist) return List.copyOf(picked.values());

        // 스토어마다 음반이 따로 등록돼 곡 번호가 다른 곡이 있다. 그런 곡은 제목으로 찾아 제 순위에 넣는다.
        Throttle.pause(requestDelayMs);
        List<Song> catalog = itunesClient.lookupArtistSongs(artist.artistId(), CATALOG_FETCH, TITLE_STORE).stream()
                .map(t -> new Song(t, null))
                .toList();
        Map<String, Song> byTitle = new LinkedHashMap<>();
        add(byTitle, catalog, artist, CATALOG_FETCH);

        picked.clear();
        add(picked, ranked.stream()
                .map(t -> new Song(byId.containsKey(t.trackId()) ? byId.get(t.trackId()) : trackOf(byTitle.get(titleKey(t.name()))), t))
                .toList(), artist, perArtist);
        add(picked, catalog, artist, perArtist);
        return List.copyOf(picked.values());
    }

    /** 배치 경로의 조회는 실패해도 빈 목록이라, 비어 있으면 쉬었다가 다시 불러 본다. */
    private List<CollectedTrack> retryIfEmpty(Supplier<List<CollectedTrack>> call) {
        List<CollectedTrack> result = List.of();
        for (int i = 0; i < ATTEMPTS && result.isEmpty(); i++) {
            Throttle.pause(requestDelayMs * (i + 1));
            result = call.get();
        }
        return result;
    }

    private void add(Map<String, Song> picked, List<Song> songs, Artist artist, int max) {
        for (Song song : songs) {
            if (picked.size() >= max) return;
            CollectedTrack t = song.track();
            if (t != null && artist.artistId().equals(t.artistId()) && TrackFilter.isUsable(t)) {
                picked.putIfAbsent(titleKey(t.name()), song);
            }
        }
    }

    private static CollectedTrack trackOf(Song song) {
        return song == null ? null : song.track();
    }

    /** 두 스토어의 표기가 같으면 다시 물어볼 이유가 없어 적지 않는다. */
    private void saveEnglish(Song song) {
        CollectedTrack t = song.track();
        CollectedTrack us = song.us();
        if (us == null || (us.name().equalsIgnoreCase(t.name()) && us.artist().equalsIgnoreCase(t.artist()))) return;
        trackRepository.updateEnglish(t.name(), t.artist(), us.name(), us.artist());
    }

    /** 저장할 곡과, 같은 곡의 미국 스토어 표기(모르면 null). */
    private record Song(CollectedTrack track, CollectedTrack us) {}

    /** "잔소리 (with 슬옹) [feat. 슬옹]"과 "잔소리"를 같은 곡으로 본다. */
    private String titleKey(String name) {
        String bare = name.replaceAll("[(\\[][^)\\]]*[)\\]]", "").replaceAll("[^\\p{L}\\p{N}]", "");
        return (bare.isEmpty() ? name : bare).toLowerCase(Locale.ROOT);
    }
}
