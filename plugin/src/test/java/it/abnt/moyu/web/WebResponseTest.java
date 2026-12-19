package it.abnt.moyu.web;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WebResponseTest {
    @ParameterizedTest
    @ValueSource(ints = {200, 403})
    void pagesPreserveSameOriginForBrowserFormSubmissions(int status) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                WebServer.send(exchange, status, "<form method=post action=/code></form>");
            }
        });
        server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(status, response.statusCode());
            // no-referrer makes browser POSTs carry Origin: null, failing the origin check.
            assertEquals("same-origin", response.headers().firstValue("Referrer-Policy").orElseThrow());
            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        } finally {
            server.stop(0);
        }
    }
}
