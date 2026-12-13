package com.zija.ledger.internal;

import com.zija.ZijaPrincipal;
import com.zija.household.RequireMember;
import com.zija.shared.ZijaProblems;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

@RestController
class LedgerSpeechController {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final String url;
    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final Semaphore worker = new Semaphore(1);
    private final Map<UUID, Integer> requests = new HashMap<>();
    private long windowStart = System.nanoTime();

    LedgerSpeechController(@Value("${ZIJA_LEDGER_SPEECH_URL:}") String url) {
        this.url = url;
    }

    @PreDestroy
    void close() {
        client.close();
    }

    record Recording(String audio) {}
    record Transcript(String text) {}

    @RequireMember
    @PostMapping("/api/v1/ledger/transcribe")
    ResponseEntity<?> transcribe(@AuthenticationPrincipal ZijaPrincipal principal,
                                 @RequestBody Recording recording, HttpServletRequest request) {
        if (recording.audio() == null || recording.audio().isBlank()) {
            return error(request, HttpStatus.BAD_REQUEST, "请先录音");
        }
        if (recording.audio().length() > ((MAX_BYTES + 2) / 3) * 4) {
            return error(request, HttpStatus.PAYLOAD_TOO_LARGE, "录音不能超过 2 MiB");
        }
        if (!allow(principal.getAccountId()) || !worker.tryAcquire()) {
            return error(request, HttpStatus.TOO_MANY_REQUESTS, "转写繁忙，请稍后再试");
        }
        try {
            byte[] audio;
            try {
                audio = Base64.getDecoder().decode(recording.audio());
            } catch (IllegalArgumentException e) {
                return error(request, HttpStatus.BAD_REQUEST, "录音格式无效");
            }
            if (audio.length > MAX_BYTES) {
                return error(request, HttpStatus.PAYLOAD_TOO_LARGE, "录音不能超过 2 MiB");
            }
            var post = HttpRequest.newBuilder(LedgerInterpreter.localEndpoint(url))
                    .timeout(Duration.ofSeconds(45)).header("Content-Type", "application/octet-stream")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(audio)).build();
            var response = client.send(post, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 400 || response.statusCode() == 413) {
                return error(request, HttpStatus.BAD_REQUEST, "请录制 60 秒以内的有效语音");
            }
            if (response.statusCode() == 200) {
                String text = response.body().strip();
                if (text.isEmpty() || text.length() > 2000) {
                    return error(request, HttpStatus.BAD_REQUEST, "没听清，请重新录音");
                }
                return ResponseEntity.ok(new Transcript(text));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException ignored) {
            // A missing or unreachable local service is expected when speech is disabled.
        } finally {
            worker.release();
        }
        return error(request, HttpStatus.SERVICE_UNAVAILABLE, "本地语音服务不可用，可使用输入法听写或手动记账");
    }

    private synchronized boolean allow(UUID accountId) {
        long now = System.nanoTime();
        if (now - windowStart >= Duration.ofMinutes(1).toNanos()) {
            windowStart = now;
            requests.clear();
        }
        return requests.merge(accountId, 1, Integer::sum) <= 10;
    }

    private ResponseEntity<?> error(HttpServletRequest request, HttpStatus status, String message) {
        return ResponseEntity.status(status).body(ZijaProblems.of(request, status, message,
                "LEDGER_SPEECH_" + status.name()));
    }
}
