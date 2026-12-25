package com.example.musing_BE.track.domain;

import com.example.musing_BE.track.dto.CollectedTrack;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 후보로 쓸 곡인지 판정 (RECOMMENDATION_STAGE2 §3.5).
 * <p>차트 수집과 설문 수집이 같은 규칙을 써야 해서 한곳에 모았다.
 */
public final class TrackFilter {

    private TrackFilter() {}

    /** 앨범명에 들어가면 제외 — 클럽 믹스 모음집 등. */
    private static final String[] EXCLUDED_ALBUM_KEYWORDS = {"DJ Mix"};

    /**
     * 곡명에 들어가면 제외.
     * <p>원곡이 아닌 파생 버전은 "오늘의 곡"으로 어울리지 않고, 같은 곡이 여러 버전으로
     * 후보에 쌓여 다양성을 갉아먹는다. (실측: 김광석 카탈로그에 Live·Instrumental이 다수)
     */
    private static final String[] EXCLUDED_TRACK_KEYWORDS = {
            "(live", "(inst", "(remix", "(remaster", "(karaoke", "(mr)", "(acoustic ver"
    };

    /**
     * 괄호 안 어디에든 들어가면 제외 — "(250 Remix)", "(2004 Live Version)", "[Mixed]"처럼
     * 앞에 다른 말이 붙은 파생 버전이다. "(feat. DPR LIVE)"의 LIVE는 가수 이름이라 참여자 괄호는 뺀다.
     */
    private static final Pattern DERIVED_VERSION = Pattern.compile(
            "[(\\[](?!feat|with)[^)\\]]*\\b(live|inst|instrumental|remix|karaoke|mr|mixed|sped up|slowed|a ?cappella|demo|japan(ese)? ver(sion)?|world tour)\\b");

    /** 노래가 아닌 짧은 트랙 — 콩트(skit)와 이름이 전주·후주뿐인 곡. */
    private static final Pattern NOT_A_SONG = Pattern.compile("\\bskit\\b|^(intro|outro|interlude)\\.?$");

    /** 가수가 앨범을 설명하는 음성 트랙의 장르. 스토어 언어에 따라 표기가 다르다. */
    private static final Set<String> SPOKEN_GENRES = Set.of("낭송", "Spoken Word");

    /**
     * 후보 자격 판정.
     * <p><b>미리듣기가 없으면 무조건 제외</b> — 감정값 분석도, 앱 내 재생도 불가능하다.
     */
    public static boolean isUsable(CollectedTrack c) {
        if (c == null) return false;
        if (c.name() == null || c.artist() == null) return false;
        if (c.previewUrl() == null || c.previewUrl().isBlank()) return false;

        String album = c.album() == null ? "" : c.album();
        for (String keyword : EXCLUDED_ALBUM_KEYWORDS) {
            if (album.contains(keyword)) return false;
        }

        String name = c.name().toLowerCase();
        for (String keyword : EXCLUDED_TRACK_KEYWORDS) {
            if (name.contains(keyword)) return false;
        }
        if (DERIVED_VERSION.matcher(name).find() || NOT_A_SONG.matcher(name).find()) return false;
        return c.genre() == null || !SPOKEN_GENRES.contains(c.genre());
    }
}
