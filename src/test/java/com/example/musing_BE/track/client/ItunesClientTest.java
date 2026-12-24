package com.example.musing_BE.track.client;

import com.example.musing_BE.common.http.RestClients;
import com.example.musing_BE.track.dto.CollectedTrack;
import com.example.musing_BE.track.dto.TrackInfoResponse;
import com.example.musing_BE.track.service.TrackSearchService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** 실제 iTunes 대신 로컬 stub 서버로 요청 경로와 응답 해석을 확인한다. */
@DisplayName("ItunesClient — 스토어별 검색과 ID 조회")
class ItunesClientTest {

    private static final String EMPTY = "{\"resultCount\":0,\"results\":[]}";

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int lookupStatus = 200;
    private HttpServer server;
    private ItunesClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            boolean korea = exchange.getRequestURI().getQuery().contains("country=KR");
            requests.add(path + (korea ? " KR" : " US"));
            boolean lookup = path.equals("/lookup");
            String json = lookup ? song("밤편지", "아이유") : korea ? EMPTY : song("Through the Night", "IU");
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/javascript; charset=utf-8");
            exchange.sendResponseHeaders(lookup ? lookupStatus : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        client = new ItunesClient(new ObjectMapper());
        ReflectionTestUtils.setField(client, "maxConcurrentCalls", 5);
        ReflectionTestUtils.setField(client, "circuitFailureThreshold", 5);
        ReflectionTestUtils.setField(client, "restClient",
                RestClients.create("http://127.0.0.1:" + server.getAddress().getPort()));
        client.initBulkhead();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("searchCatalog는 트랙 ID를 함께 돌려준다")
    void searchCatalogKeepsTrackId() {
        assertThat(client.searchCatalog("아이유 밤편지", 20, "US"))
                .extracting(CollectedTrack::trackId, CollectedTrack::name)
                .containsExactly(tuple(77L, "Through the Night"));
    }

    @Test
    @DisplayName("KR 검색 0건 → US 검색 → KR ID 조회로 한글 곡 정보를 만든다")
    void fallsBackEndToEnd() {
        assertThat(new TrackSearchService(client).search("아이유 밤편지", 20).results())
                .containsExactly(new TrackInfoResponse(
                        "밤편지", "아이유", "앨범", "https://img/600x600bb.jpg", "https://preview"));
        assertThat(requests).containsExactly("/search KR", "/search US", "/lookup KR");
    }

    @Test
    @DisplayName("한글 표기 조회가 실패해도 미국 스토어 결과를 돌려준다")
    void survivesLookupFailure() {
        lookupStatus = 503;

        assertThat(new TrackSearchService(client).search("아이유 밤편지", 20).results())
                .extracting(TrackInfoResponse::artist).containsExactly("IU");
    }

    private static String song(String name, String artist) {
        return """
                {"resultCount":1,"results":[{"wrapperType":"track","trackId":77,"artistId":5,
                 "trackName":"%s","artistName":"%s","collectionName":"앨범",
                 "artworkUrl100":"https://img/100x100bb.jpg","previewUrl":"https://preview"}]}
                """.formatted(name, artist);
    }
}
