package com.zija.ledger.internal;

import com.sun.net.httpserver.HttpServer;
import com.zija.ZijaPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class LedgerSpeechControllerTest {
    private final ZijaPrincipal member = new ZijaPrincipal(UUID.randomUUID(), "member", "成员", "", true);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void postsRawBytesAndReturnsOnlyTranscript() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<byte[]>();
        server.createContext("/transcribe", exchange -> {
            received.set(exchange.getRequestBody().readAllBytes());
            byte[] reply = "  午餐25元  ".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        var controller = new LedgerSpeechController("http://127.0.0.1:" + server.getAddress().getPort() + "/transcribe");
        try {
            var response = controller.transcribe(member, new LedgerSpeechController.Recording("AQID"), request);
            assertThat(response.getBody()).isEqualTo(new LedgerSpeechController.Transcript("午餐25元"));
            assertThat(received.get()).containsExactly(1, 2, 3);
        } finally {
            controller.close();
            server.stop(0);
        }
    }

    @Test
    void boundsAudioAndLimitsCallsEvenWhenUnavailable() {
        var controller = new LedgerSpeechController("");
        try {
            var tooBig = new LedgerSpeechController.Recording("a".repeat(3_000_000));
            assertThat(controller.transcribe(member, tooBig, request).getStatusCode().value()).isEqualTo(413);
            var invalid = new LedgerSpeechController.Recording("!");
            assertThat(controller.transcribe(member, invalid, request).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            var audio = new LedgerSpeechController.Recording("AQID");
            for (int i = 0; i < 9; i++) {
                assertThat(controller.transcribe(member, audio, request).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            }
            assertThat(controller.transcribe(member, audio, request).getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        } finally {
            controller.close();
        }
    }
}
