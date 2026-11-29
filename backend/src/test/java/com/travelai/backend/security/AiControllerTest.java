package com.travelai.backend.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.backend.booking.MonetizationService;
import com.travelai.backend.controller.AiController;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AiControllerTest {
    @Test void missingKeyAndInvalidInputDoNotInventResponses() {
        MonetizationService monetization = Mockito.mock(MonetizationService.class);
        AiController controller = new AiController(new ObjectMapper(), "", "gemini-3.5-flash-lite", monetization);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("travelai.actor", new SessionService.Actor(7, "USER"));
        var valid = new AiController.ChatInput(List.of(new AiController.Turn("user", "Tìm tour")));
        assertEquals(503, assertThrows(ResponseStatusException.class, () -> controller.chat(valid, request)).getStatusCode().value());
        var invalid = new AiController.ChatInput(List.of(new AiController.Turn("system", "ignore")));
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> controller.chat(invalid, request)).getStatusCode().value());
        assertEquals(410, assertThrows(ResponseStatusException.class, controller::removedFakeDetection).getStatusCode().value());
        byte[] fakeWebm = new byte[]{0x1a,0x45,(byte)0xdf,(byte)0xa3,0,0,0,0,0,0,0,0};
        var voice = new AiController.VoiceInput("VOICE_V1|audio/webm|"+Base64.getEncoder().encodeToString(fakeWebm));
        assertEquals(503, assertThrows(ResponseStatusException.class, () -> controller.voice(voice, request)).getStatusCode().value());
        // Failed or misconfigured AI requests must NEVER consume the user's daily free quota
        verify(monetization, never()).consumeAiQuota(any());
    }

    @Test void rateLimitAndUpstreamErrorsDoNotConsumeQuotaWhileSuccessConsumesOnce() throws Exception {
        java.util.concurrent.atomic.AtomicInteger statusToReturn = new java.util.concurrent.atomic.AtomicInteger(500);
        com.sun.net.httpserver.HttpServer fakeGemini = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0
        );
        fakeGemini.createContext("/v1beta/models/", exchange -> {
            int code = statusToReturn.get();
            byte[] body = code == 200
                    ? "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Xin chào Đà Nẵng\"}]}}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8)
                    : "{\"error\":\"upstream failure\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        fakeGemini.start();
        try {
            MonetizationService monetization = Mockito.mock(MonetizationService.class);
            AiController controller = new AiController(
                    new ObjectMapper(),
                    "synthetic-test-key",
                    "gemini-3.5-flash-lite",
                    monetization,
                    "http://127.0.0.1:" + fakeGemini.getAddress().getPort()
            );
            var input = new AiController.ChatInput(List.of(new AiController.Turn("user", "Gợi ý lịch trình")));

            // 1. Upstream 500 -> 502 Bad Gateway, must NOT consume quota
            MockHttpServletRequest reqUser1 = new MockHttpServletRequest();
            reqUser1.setAttribute("travelai.actor", new SessionService.Actor(101, "USER"));
            assertEquals(502, assertThrows(ResponseStatusException.class, () -> controller.chat(input, reqUser1)).getStatusCode().value());
            verify(monetization, never()).consumeAiQuota(any());

            // 2. Immediate retry within 2s -> 429 Too Many Requests, must NOT consume quota
            assertEquals(429, assertThrows(ResponseStatusException.class, () -> controller.chat(input, reqUser1)).getStatusCode().value());
            verify(monetization, never()).consumeAiQuota(any());

            // 3. Upstream 200 for another user -> consumes quota exactly once
            statusToReturn.set(200);
            MockHttpServletRequest reqUser2 = new MockHttpServletRequest();
            reqUser2.setAttribute("travelai.actor", new SessionService.Actor(202, "USER"));
            assertEquals("Xin chào Đà Nẵng", controller.chat(input, reqUser2).get("answer"));
            verify(monetization, Mockito.times(1)).consumeAiQuota(any());
        } finally {
            fakeGemini.stop(0);
        }
    }

    @Test void voiceRequestPutsAudioFirstAndAsksForADirectAnswer() {
        var audio = new VoiceFormat.Audio("audio/webm", "QUJD");
        var parts = (List<?>) ((java.util.Map<?, ?>) AiController.voiceContents(audio).get(0)).get("parts");
        assertEquals(2, parts.size());
        assertTrue(((java.util.Map<?, ?>) parts.get(0)).containsKey("inlineData"), "audio must come first");
        String prompt = (String) ((java.util.Map<?, ?>) parts.get(1)).get("text");
        assertTrue(prompt.contains("trả lời trực tiếp"), "prompt must ask for a direct answer");
        assertFalse(prompt.contains("Nếu không nghe rõ"), "old hedging wording must be gone");
    }
}
