package com.example.musing_BE.recommendation.domain;

import com.example.musing_BE.recommendation.dto.CandidateTrack;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 사용자가 고른 좋아하는 장르·가수. 곡을 고르는 데만 쓰고 저장하지 않는다.
 *
 * <p>앱의 장르 이름과 곡의 장르(iTunes)는 이름이 달라 여기서 잇는다.
 *
 * <p>⚠️ <b>발라드는 맞출 수 없고 댄스는 몇 곡뿐이다.</b> iTunes가 대부분을 'K-Pop' 하나로 묶기 때문이다.
 * 활기로 짐작하면 기분 좌표를 두 번 쓰는 셈이라 하지 않는다. 모르는 이름은 조용히 무시한다.
 */
public record Taste(Set<String> genres, Set<String> artists) {

    public static final Taste NONE = new Taste(Set.of(), Set.of());

    /** 이보다 어쿠스틱하면 '어쿠스틱'으로 본다. */
    private static final BigDecimal ACOUSTIC = new BigDecimal("0.7");

    /** 앱의 장르 → 곡의 장르에 들어 있으면 맞는 말 */
    private static final Map<String, List<String>> GENRE_WORDS = Map.of(
            "인디", List.of("인디"),
            "힙합", List.of("힙합"),
            "댄스", List.of("댄스"),
            "R&B", List.of("r&b"),
            "밴드", List.of("록", "얼터너티브", "메탈"),
            "재즈", List.of("재즈"),
            "OST", List.of("ost", "사운드트랙"),
            "일렉", List.of("일렉트로"),
            "클래식", List.of("클래식", "뉴에이지"));

    public static Taste of(Collection<String> genres, Collection<String> artists) {
        return new Taste(clean(genres, false), clean(artists, true));
    }

    public boolean likesArtist(CandidateTrack track) {
        if (artists.isEmpty() || track.artist() == null) return false;
        if (artists.contains(normalize(track.artist()))) return true;
        // "결 & TOMO"처럼 함께 부른 곡도 그 가수의 곡으로 본다
        return Arrays.stream(track.artist().split("[&,]")).map(Taste::normalize).anyMatch(artists::contains);
    }

    public boolean likesGenre(CandidateTrack track) {
        return genres.stream().anyMatch(genre -> matches(genre, track));
    }

    private static boolean matches(String genre, CandidateTrack track) {
        if ("어쿠스틱".equals(genre)) {
            return track.acousticness() != null && track.acousticness().compareTo(ACOUSTIC) >= 0;
        }
        if (track.genre() == null) return false;
        String trackGenre = normalize(track.genre());
        // K-Pop·J-Pop·한국 포크 팝까지 걸리지 않도록 '팝'은 똑같을 때만
        if ("팝".equals(genre)) return trackGenre.equals("팝");
        return GENRE_WORDS.getOrDefault(genre, List.of()).stream().anyMatch(trackGenre::contains);
    }

    private static Set<String> clean(Collection<String> values, boolean normalize) {
        if (values == null) return Set.of();
        return values.stream()
                .filter(Objects::nonNull)
                .map(v -> normalize ? normalize(v) : v.trim())
                .filter(v -> !v.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String normalize(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
