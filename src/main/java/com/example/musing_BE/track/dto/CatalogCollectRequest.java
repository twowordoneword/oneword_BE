package com.example.musing_BE.track.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 확인을 마친 가수 목록으로 곡을 모으는 요청. 목록은 {@code docs/catalog_artists.json}에 있다.
 *
 * <p><b>앞에 적은 가수부터</b> 저장되고 감정값도 그 순서로 채워지므로, 급한 가수를 앞에 둔다.
 */
public record CatalogCollectRequest(
        @NotEmpty(message = "가수 목록이 비어 있습니다.")
        List<@Valid @NotNull Artist> artists,

        /** 가수당 곡 수. 미지정 시 설정값. */
        Integer songsPerArtist
) {
    /**
     * @param name       사람이 읽을 이름
     * @param searchName 미국 스토어의 가수명. 한국 스토어는 검색 결과를 주지 않아 이 이름으로 찾는다
     * @param artistId   애플 가수 번호. 이름이 같은 다른 가수를 거른다
     * @param korean     한국 가수인지
     */
    public record Artist(
            @NotBlank String name,
            @NotBlank String searchName,
            @NotNull Long artistId,
            @NotNull Boolean korean
    ) {}
}
