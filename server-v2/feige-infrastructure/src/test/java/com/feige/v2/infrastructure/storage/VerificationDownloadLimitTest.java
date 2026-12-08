package com.feige.v2.infrastructure.storage;

import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.http.JdkHttpTransport;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VerificationDownloadLimitTest {
    @Test void httpResponseLimitHandlesDeclaredChunkedExactAndTruncatedBodies() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            int length = switch (path) { case "/chunked" -> 0; case "/declared" -> 8192; default -> 64; };
            exchange.sendResponseHeaders(200, length);
            try (exchange; var stream = exchange.getResponseBody()) {
                stream.write(new byte[path.equals("/truncated") ? 32 : path.equals("/exact") ? 64 : 8192]);
            } catch (IOException cancelled) { /* client cancellation closes the stream */ }
        });
        server.start();
        try {
            var client = new JdkHttpTransport(Duration.ofSeconds(2), false);
            java.util.function.Function<String,HttpTransport.Request> request = path -> new HttpTransport.Request("GET",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/" + path, Map.of(), null,
                    Duration.ofSeconds(2), Duration.ofSeconds(3)).withMaxResponseBytes(64);
            assertThat(client.send(request.apply("exact")).body()).hasSize(64);
            assertThatThrownBy(() -> client.send(request.apply("declared"))).isInstanceOf(HttpTransport.ResponseLimitExceeded.class);
            assertThatThrownBy(() -> client.send(request.apply("chunked"))).isInstanceOf(HttpTransport.ResponseLimitExceeded.class);
            assertThatThrownBy(() -> client.send(request.apply("truncated"))).isInstanceOf(IOException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test void inspectValidatesCompleteImageAndBoundsBeforeDecode() throws Exception {
        var image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var encoded = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", encoded);
        byte[] png = encoded.toByteArray();
        assertThat(VerificationImage.inspect(png)).isEqualTo("image/png");
        for (byte[] rejected : java.util.List.of(new byte[0], new byte[]{1, 2, 3}, java.util.Arrays.copyOf(png, png.length - 2))) {
            assertThatThrownBy(() -> VerificationImage.inspect(rejected)).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        }
        java.nio.ByteBuffer.wrap(png).putInt(16, 32000);
        assertThatThrownBy(() -> VerificationImage.inspect(png)).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }
}
