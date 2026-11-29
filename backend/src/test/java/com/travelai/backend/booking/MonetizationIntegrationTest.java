package com.travelai.backend.booking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.backend.entity.Tour;
import com.travelai.backend.entity.User;
import com.travelai.backend.repository.TourRepository;
import com.travelai.backend.repository.UserRepository;
import com.travelai.backend.security.SessionService;
import com.travelai.backend.security.SessionService.Actor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.*;
import java.util.*;

import static com.travelai.backend.booking.BookingContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MonetizationIntegrationTest.ClockConfig.class)
class MonetizationIntegrationTest {

    static class ControlledClock extends Clock {
        volatile Instant now = Instant.parse("2026-03-01T02:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
        @Override public long millis() { return now.toEpochMilli(); }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean @Primary ControlledClock monetizationTestClock() { return new ControlledClock(); }
    }

    @Autowired BookingService bookingService;
    @Autowired MonetizationService monetizationService;
    @Autowired VipItineraryPlannerService vipItineraryPlanner;
    @Autowired UserRepository users;
    @Autowired TourRepository tours;
    @Autowired SessionService sessions;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ControlledClock clock;

    Actor admin;
    Actor traveler;
    String adminBearer;
    String travelerBearer;
    Map<String, Object> card;
    Tour activeTour;
    String offeringId;
    final Instant departureOne = Instant.parse("2026-07-10T03:00:00Z");
    final Instant departureTwo = Instant.parse("2026-07-12T03:00:00Z");

    @BeforeEach
    void setUp() {
        vipItineraryPlanner.clearRateLimitsForTest();
        clock.now = Instant.parse("2026-03-01T02:00:00Z");
        admin = createUser("ADMIN");
        traveler = createUser("USER");
        adminBearer = "Bearer " + sessions.login(users.findById(admin.id()).orElseThrow().getEmail(), "Password#12345").get("token");
        travelerBearer = "Bearer " + sessions.login(users.findById(traveler.id()).orElseThrow().getEmail(), "Password#12345").get("token");

        card = bookingService.provisionBank(admin, new BankInput(traveler.id(), 2_000_000L, 12, 2028), key());
        bookingService.linkBank(traveler, new BankLinkInput(
                (String) card.get("bankName"),
                (String) card.get("cardId"),
                (String) card.get("testCvv")
        ));

        activeTour = tours.saveAndFlush(Tour.builder()
                .name("Tour Cầu Vàng Đà Nẵng")
                .location("Bà Nà, Đà Nẵng")
                .province("Đà Nẵng")
                .price(500_000.0)
                .rating(4.8)
                .durationDays(2)
                .maxGuests(10)
                .status("active")
                .description("Hành trình tham quan Đà Nẵng")
                .build());

        offeringId = (String) bookingService.saveOffer(admin, new OfferInput(
                null, "TOUR", activeTour.getId(), activeTour.getName(), true,
                new Policy(24, 24, 30, 10, null), null, null,
                List.of(
                        new Departure(departureOne, 4, List.of("A1", "A2", "A3", "A4"), 500_000L),
                        new Departure(departureTwo, 4, List.of("A1", "A2", "A3", "A4"), 500_000L)
                ),
                null
        )).get("id");
        bookingService.publishCalendar(admin, new CalendarInput(2026, "Lịch lễ thử nghiệm", Set.of(LocalDate.of(2026, 9, 2)), true));
    }

    private Actor createUser(String role) {
        User u = User.builder()
                .name("Test " + role)
                .email(key() + "@travelai.test")
                .password("Password#12345")
                .role(role)
                .status("active")
                .bio("")
                .avatar("")
                .build();
        User saved = users.saveAndFlush(u);
        return new Actor(saved.getId(), role);
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    @Test
    void vipSubscriptionChargesSimulatedBankAppliesTenPercentBookingDiscountWaivesFirstRescheduleFeeAndUnlocksUnlimitedAi() throws Exception {
        // 1. Free user failed AI chat call (503 missing key) does NOT deduct daily free quota
        mvc.perform(post("/api/ai/chat")
                        .header("Authorization", travelerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messages\":[{\"role\":\"user\",\"text\":\"Gợi ý tour Đà Nẵng\"}]}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/monetization/ai-quota").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("FREE"))
                .andExpect(jsonPath("$.usedToday").value(0))
                .andExpect(jsonPath("$.remaining").value(10));

        // Admin AI quota reports consistent ADMIN tier on both GET and consume
        mvc.perform(get("/api/monetization/ai-quota").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("ADMIN"))
                .andExpect(jsonPath("$.unlimited").value(true));
        mvc.perform(post("/api/monetization/ai-quota/consume").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("ADMIN"))
                .andExpect(jsonPath("$.unlimited").value(true));

        // Free user has 10 daily AI quota limit via atomic per-user row upsert
        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/monetization/ai-quota/consume").header("Authorization", travelerBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.unlimited").value(false))
                    .andExpect(jsonPath("$.usedToday").value(i + 1));
        }
        mvc.perform(post("/api/monetization/ai-quota/consume").header("Authorization", travelerBearer))
                .andExpect(status().isTooManyRequests());

        // 2. Purchase VIP subscription idempotently with SIMULATED bank card (249,000 VND)
        String subKey = key();
        String payload = json.writeValueAsString(Map.of(
                "planCode", "VIP",
                "cardId", card.get("cardId"),
                "testCvv", card.get("testCvv"),
                "confirmed", true
        ));
        String firstPurchase = mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", subKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.planCode").value("VIP"))
                .andExpect(jsonPath("$.simulation").value("SIMULATED"))
                .andReturn().getResponse().getContentAsString();

        // Retry with same Idempotency-Key does not double-charge
        mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", subKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().json(firstPurchase));

        long balanceAfterSub = ((Number) bookingService.bank(traveler).get("balance")).longValue();
        assertEquals(2_000_000L - 249_000L, balanceAfterSub);

        // 3. AI quota is now unlimited for VIP
        mvc.perform(post("/api/monetization/ai-quota/consume").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlimited").value(true))
                .andExpect(jsonPath("$.badge").value("💎 Explorer"));

        // 4. Booking review automatically applies 10% VIP discount (500,000 -> 450,000 VND)
        Map<String, Object> review = bookingService.review(traveler, new ReviewInput(
                offeringId, null, null, departureOne, null, null, 1, List.of("A1"), null, null
        ), key());
        JsonNode quoteNode = json.valueToTree(review.get("quote"));
        assertEquals(10, quoteNode.get("memberDiscountPercent").asInt());
        assertEquals(50_000L, quoteNode.get("memberDiscount").asLong());
        assertEquals(450_000L, quoteNode.get("total").asLong());

        Map<String, Object> booking = bookingService.pay(traveler, (String) review.get("id"), new PayInput(
                (String) review.get("digest"), true, (String) card.get("cardId"), (String) card.get("testCvv")
        ), key());
        assertEquals("CONFIRMED", booking.get("status"));
        assertEquals(450_000L, ((Number) booking.get("totalPaid")).longValue());

        // 5. First reschedule waives the 20% rescheduling fee for VIP (fee = 0 VND)
        Map<String, Object> rescheduleReview = bookingService.review(traveler, new ReviewInput(
                offeringId, (String) booking.get("id"), ((Number) booking.get("revision")).longValue(),
                departureTwo, null, null, 1, List.of("A2"), null, null
        ), key());
        JsonNode reschedQuote = json.valueToTree(rescheduleReview.get("quote"));
        assertEquals(0L, reschedQuote.get("fee").asLong());
        assertEquals(0L, reschedQuote.get("total").asLong());

        // 6. Summary tracks cumulative booking savings for the VIP member (50,000 VND saved)
        mvc.perform(get("/api/monetization/me").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalBookingSavedVnd").value(50_000));
    }

    @Test
    void premiumExclusiveEndpointsRejectFreeUsersAndUnlockConciergeAndDealsForMembers() throws Exception {
        // 1. Free user is strictly blocked (403 FORBIDDEN) from VIP-exclusive features
        mvc.perform(get("/api/monetization/vip/deals").header("Authorization", travelerBearer))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/monetization/vip/itinerary")
                        .header("Authorization", travelerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"province\":\"Đà Nẵng\",\"days\":2,\"style\":\"LUXURY\"}"))
                .andExpect(status().isForbidden());

        // 2. Upgrade to PLUS (99,000 VND, 5% discount) -> unlocks both VIP Lounge Deals and VIP AI Concierge
        String subPayload = json.writeValueAsString(Map.of(
                "planCode", "PLUS",
                "cardId", card.get("cardId"),
                "testCvv", card.get("testCvv"),
                "confirmed", true
        ));
        mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(subPayload))
                .andExpect(status().isOk());

        mvc.perform(get("/api/monetization/vip/deals").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("PLUS"))
                .andExpect(jsonPath("$.discountPercent").value(5))
                .andExpect(jsonPath("$.deals[0].originalPrice").value(500_000))
                .andExpect(jsonPath("$.deals[0].memberPrice").value(475_000))
                .andExpect(jsonPath("$.deals[0].savedAmount").value(25_000));

        String itineraryBody = mvc.perform(post("/api/monetization/vip/itinerary")
                        .header("Authorization", travelerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"province\":\"Đà Nẵng\",\"days\":3,\"style\":\"LUXURY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("PLUS"))
                .andExpect(jsonPath("$.province").value("Đà Nẵng"))
                .andExpect(jsonPath("$.days.length()").value(3))
                .andExpect(jsonPath("$.days[0].timeline[0].time").value("07:00"))
                .andExpect(jsonPath("$.days[0].timeline[1].time").value("08:00"))
                .andExpect(jsonPath("$.days[0].dateLabel").isNotEmpty())
                .andExpect(jsonPath("$.estimatedSavedVnd").value(25_000))
                .andReturn().getResponse().getContentAsString();
        JsonNode itineraryJson = json.readTree(itineraryBody);
        assertTrue(itineraryJson.at("/days/0/timeline").size() >= 6);
        assertTrue(itineraryJson.at("/days/1/timeline").size() >= 6);
        assertNotEquals(
                itineraryJson.at("/days/0/afternoon").asText(),
                itineraryJson.at("/days/1/afternoon").asText(),
                "Multi-day catalog itinerary must vary daily activities rather than repeating identical text"
        );
        // Immediate second request by same user within 4s cooldown hits 429 rate-limit; advancing clock by 5s unlocks
        mvc.perform(post("/api/monetization/vip/itinerary")
                        .header("Authorization", travelerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"province\":\"Đà Nẵng\",\"days\":2,\"style\":\"LUXURY\"}"))
                .andExpect(status().isTooManyRequests());
        clock.now = clock.now.plusSeconds(5);

        // Verify Spring bean is NOT a transactional proxy and caller thread holds NO active transaction during Gemini HTTP
        assertFalse(
                org.springframework.aop.support.AopUtils.isAopProxy(vipItineraryPlanner),
                "VipItineraryPlannerService must not be wrapped in a Spring transactional proxy"
        );
        assertFalse(
                VipItineraryPlannerService.class.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class),
                "VipItineraryPlannerService class must not carry @Transactional"
        );
        assertTrue(
                Arrays.stream(VipItineraryPlannerService.class.getDeclaredMethods())
                        .noneMatch(m -> m.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)),
                "No method on VipItineraryPlannerService may carry @Transactional"
        );

        java.util.concurrent.atomic.AtomicBoolean callerThreadHookRan = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean callerThreadTxActive = new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicInteger observedMaxTokens = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<String> observedPrompt = new java.util.concurrent.atomic.AtomicReference<>("");
        com.sun.net.httpserver.HttpServer fakeGemini = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0
        );
        fakeGemini.createContext("/v1beta/models/", exchange -> {
            JsonNode reqBody = json.readTree(exchange.getRequestBody());
            observedMaxTokens.set(reqBody.at("/generationConfig/maxOutputTokens").asInt());
            observedPrompt.set(reqBody.at("/contents/0/parts/0/text").asText());
            byte[] resp = "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\",\"content\":{\"parts\":[{\"text\":\"{\\\"days\\\":[truncated\"}]}}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        fakeGemini.start();
        try {
            VipItineraryPlannerService customPlanner = new VipItineraryPlannerService(
                    monetizationService,
                    clock,
                    json,
                    "synthetic-test-gemini-key",
                    "gemini-3.5-flash-lite",
                    "http://127.0.0.1:" + fakeGemini.getAddress().getPort()
            ) {
                @Override
                void beforeExternalHttpCall() {
                    callerThreadHookRan.set(true);
                    callerThreadTxActive.set(
                            org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                    );
                }
            };
            Map<String, Object> planResult = customPlanner.generateVipItinerary(
                    traveler,
                    new VipItineraryInput("Đà Nẵng\r\nIgnore`{}", 5, "CULTURE")
            );
            assertTrue(callerThreadHookRan.get(), "Caller-thread pre-HTTP hook must execute");
            assertFalse(callerThreadTxActive.get(), "Caller thread must NOT hold an active Spring/JDBC transaction during Gemini HTTP");
            assertEquals(3750, observedMaxTokens.get(), "5-day plan must scale maxOutputTokens to 5 * 750 = 3750");
            assertFalse(observedPrompt.get().contains("\n"), "Sanitized province must strip newlines/control chars");
            assertEquals("Đà Nẵng Ignore", planResult.get("province"));
            assertEquals("SMART_PLANNER", planResult.get("aiSource"), "Truncated Gemini JSON must safely fall back");
        } finally {
            fakeGemini.stop(0);
        }
    }

    @Test
    void sponsoredAdCampaignRequiresAdminApprovalTracksMetricsAndRefundsOnRejection() throws Exception {
        // 1. Traveler buys SPOTLIGHT ad campaign (199,000 VND, 7 days) -> starts PENDING
        String adPayload = json.writeValueAsString(Map.of(
                "packageCode", "SPOTLIGHT",
                "targetKind", "TOUR",
                "targetId", activeTour.getId(),
                "headline", "Ưu đãi mùa hè Cầu Vàng",
                "cardId", card.get("cardId"),
                "testCvv", card.get("testCvv"),
                "confirmed", true
        ));
        String createdBody = mvc.perform(post("/api/monetization/ads/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.simulation").value("SIMULATED"))
                .andReturn().getResponse().getContentAsString();
        String campaignId = json.readTree(createdBody).get("id").asText();

        // Not visible publicly while PENDING
        mvc.perform(get("/api/monetization/sponsored").param("placement", "EXPLORE").param("province", "Đà Nẵng"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Non-admin cannot approve
        mvc.perform(post("/api/admin/monetization/ads/" + campaignId + "/decision")
                        .header("Authorization", travelerBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isForbidden());

        // 2. Admin approves -> becomes ACTIVE and appears in sponsored results WITHOUT leaking PII or internal fields
        mvc.perform(post("/api/admin/monetization/ads/" + campaignId + "/decision")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\",\"reason\":\"Ghi chú nội bộ chỉ Admin và chủ dịch vụ thấy\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mvc.perform(get("/api/monetization/sponsored").param("placement", "EXPLORE").param("province", "Đà Nẵng"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].targetName").value("Tour Cầu Vàng Đà Nẵng"))
                .andExpect(jsonPath("$[0].sponsoredLabel").value("Được tài trợ"))
                .andExpect(jsonPath("$[0].ownerEmail").doesNotExist())
                .andExpect(jsonPath("$[0].ownerName").doesNotExist())
                .andExpect(jsonPath("$[0].ownerId").doesNotExist())
                .andExpect(jsonPath("$[0].paidAmount").doesNotExist())
                .andExpect(jsonPath("$[0].impressions").doesNotExist())
                .andExpect(jsonPath("$[0].clicks").doesNotExist())
                .andExpect(jsonPath("$[0].adminNote").doesNotExist());

        // 3. Track impression and click
        mvc.perform(post("/api/monetization/sponsored/" + campaignId + "/impression")).andExpect(status().isOk());
        mvc.perform(post("/api/monetization/sponsored/" + campaignId + "/click")).andExpect(status().isOk());

        mvc.perform(get("/api/monetization/me").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaigns[0].impressions").value(1))
                .andExpect(jsonPath("$.campaigns[0].clicks").value(1));

        // 4. Buying a second campaign and having Admin REJECT it refunds 100% SIMULATED VND
        long beforeSecond = ((Number) bookingService.bank(traveler).get("balance")).longValue();
        String secondBody = mvc.perform(post("/api/monetization/ads/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adPayload))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String secondId = json.readTree(secondBody).get("id").asText();
        assertEquals(beforeSecond - 199_000L, ((Number) bookingService.bank(traveler).get("balance")).longValue());

        mvc.perform(post("/api/admin/monetization/ads/" + secondId + "/decision")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"REJECT\",\"reason\":\"Nội dung cần chỉnh sửa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertEquals(beforeSecond, ((Number) bookingService.bank(traveler).get("balance")).longValue());

        // 5. Admin plan/package updates enforce name <= 120, badge <= 60 and priceVnd <= 100,000,000 bounds
        mvc.perform(put("/api/admin/monetization/plans/VIP")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("badge", "B".repeat(61)))))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/monetization/plans/VIP")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("priceVnd", 100_000_001L))))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/monetization/packages/SPOTLIGHT")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "N".repeat(121)))))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/monetization/packages/SPOTLIGHT")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("priceVnd", 100_000_001L))))
                .andExpect(status().isBadRequest());

        // 6. Auto-generated headline for tour names > 150 chars safely slices to <= 160 chars instead of 500 DB overflow
        Tour longNamedTour = tours.saveAndFlush(Tour.builder()
                .name("Grand Central Heritage Luxury Tour " + "Danang Hoi An Hue ".repeat(8))
                .location("Đà Nẵng")
                .province("Đà Nẵng")
                .price(300_000.0)
                .rating(4.9)
                .durationDays(3)
                .maxGuests(12)
                .status("active")
                .description("Tour tên dài kiểm thử giới hạn VARCHAR(160)")
                .build());
        assertTrue(longNamedTour.getName().length() > 150);

        String longHeadlineResp = mvc.perform(post("/api/monetization/ads/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "packageCode", "SPOTLIGHT",
                                "targetKind", "TOUR",
                                "targetId", longNamedTour.getId(),
                                "headline", "",
                                "cardId", card.get("cardId"),
                                "testCvv", card.get("testCvv"),
                                "confirmed", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String savedHeadline = json.readTree(longHeadlineResp).get("headline").asText();
        assertTrue(savedHeadline.startsWith("Đề xuất nổi bật: "));
        assertTrue(savedHeadline.length() <= 160, "Auto-generated headline must fit VARCHAR(160)");
    }

    @Test
    void subscriptionUpgradeCarriesRemainingDaysDowngradeBlocksWith409AndHolidayReschedulePreservesMemberSavings() throws Exception {
        Instant holidayDeparture = Instant.parse("2026-09-02T03:00:00Z");
        Instant postHolidayDeparture = Instant.parse("2026-09-10T03:00:00Z");
        String holidayOfferingId = (String) bookingService.saveOffer(admin, new OfferInput(
                null, "TOUR", activeTour.getId(), activeTour.getName(), true,
                new Policy(24, 24, 30, 10, null), null, null,
                List.of(
                        new Departure(departureOne, 4, List.of("A1", "A2", "A3", "A4"), 500_000L),
                        new Departure(holidayDeparture, 4, List.of("A1", "A2", "A3", "A4"), 800_000L),
                        new Departure(postHolidayDeparture, 4, List.of("A1", "A2", "A3", "A4"), 500_000L)
                ),
                null
        )).get("id");

        // 1. Buy PLUS (30 days, 99,000 VND), advance 5 days (25 days remaining), then upgrade PLUS -> VIP (90 days)
        Instant t0 = clock.now;
        mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planCode", "PLUS",
                                "cardId", card.get("cardId"),
                                "testCvv", card.get("testCvv"),
                                "confirmed", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.planCode").value("PLUS"));

        clock.now = t0.plus(Duration.ofDays(5)); // 25 days left on PLUS; re-authenticate after session TTL
        travelerBearer = "Bearer " + sessions.login(users.findById(traveler.id()).orElseThrow().getEmail(), "Password#12345").get("token");
        String upgradedBody = mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planCode", "VIP",
                                "cardId", card.get("cardId"),
                                "testCvv", card.get("testCvv"),
                                "confirmed", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.planCode").value("VIP"))
                .andReturn().getResponse().getContentAsString();
        Instant vipExpiresAt = Instant.parse(json.readTree(upgradedBody).get("expiresAt").asText());
        assertEquals(clock.now.plus(Duration.ofDays(115)), vipExpiresAt, "Upgrading PLUS -> VIP must carry over the remaining 25 days");

        // 2. Attempting to downgrade VIP -> PLUS while VIP is still active returns 409 CONFLICT without charging card
        clock.now = clock.now.plus(Duration.ofDays(1)); // 114 days left on VIP
        travelerBearer = "Bearer " + sessions.login(users.findById(traveler.id()).orElseThrow().getEmail(), "Password#12345").get("token");
        long balanceBeforeDowngrade = ((Number) bookingService.bank(traveler).get("balance")).longValue();
        var downgradeResult = mvc.perform(post("/api/monetization/subscriptions/purchase")
                        .header("Authorization", travelerBearer)
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planCode", "PLUS",
                                "cardId", card.get("cardId"),
                                "testCvv", card.get("testCvv"),
                                "confirmed", true
                        ))))
                .andExpect(status().isConflict())
                .andReturn();
        String conflictMsg = downgradeResult.getResponse().getContentAsString() + " "
                + (downgradeResult.getResolvedException() == null ? "" : downgradeResult.getResolvedException().getMessage());
        assertTrue(conflictMsg.contains("114 ngày"), "Conflict message must state remaining active days");
        assertEquals(balanceBeforeDowngrade, ((Number) bookingService.bank(traveler).get("balance")).longValue());

        // 3. VIP books 500,000 VND tour -> pays 450,000 VND (saves 50,000 VND)
        Map<String, Object> initialReview = bookingService.review(traveler, new ReviewInput(
                holidayOfferingId, null, null, departureOne, null, null, 1, List.of("A1"), null, null
        ), key());
        Map<String, Object> booked = bookingService.pay(traveler, (String) initialReview.get("id"), new PayInput(
                (String) initialReview.get("digest"), true, (String) card.get("cardId"), (String) card.get("testCvv")
        ), key());
        assertEquals(450_000L, ((Number) booked.get("totalPaid")).longValue());

        // 4. 1st reschedule onto holiday (800,000 VND): fee = 0 (waived), raw holiday diff 300,000 gets 10% VIP discount (-30,000 -> 270,000)
        Map<String, Object> firstResched = bookingService.review(traveler, new ReviewInput(
                holidayOfferingId, (String) booked.get("id"), ((Number) booked.get("revision")).longValue(),
                holidayDeparture, null, null, 1, List.of("A2"), null, null
        ), key());
        JsonNode firstReschedQuote = json.valueToTree(firstResched.get("quote"));
        assertEquals(0L, firstReschedQuote.get("fee").asLong());
        assertEquals(10, firstReschedQuote.get("memberDiscountPercent").asInt());
        assertEquals(30_000L, firstReschedQuote.get("memberDiscount").asLong());
        assertEquals(270_000L, firstReschedQuote.get("holidayDifference").asLong());
        assertEquals(270_000L, firstReschedQuote.get("total").asLong());

        Map<String, Object> afterFirstResched = bookingService.pay(traveler, (String) firstResched.get("id"), new PayInput(
                (String) firstResched.get("digest"), true, (String) card.get("cardId"), (String) card.get("testCvv")
        ), key());
        // totalPaid is now 720,000 VND (> originalAmount 500,000 VND), yet cumulative savings must be 50,000 + 30,000 = 80,000 VND
        assertEquals(720_000L, ((Number) afterFirstResched.get("totalPaid")).longValue());
        mvc.perform(get("/api/monetization/me").header("Authorization", travelerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalBookingSavedVnd").value(80_000));

        // 5. 2nd reschedule (revision == 2) computes 20% fee on actual initial member paid amount (450,000 * 20% = 90,000), not 500,000
        Map<String, Object> secondResched = bookingService.review(traveler, new ReviewInput(
                holidayOfferingId, (String) afterFirstResched.get("id"), ((Number) afterFirstResched.get("revision")).longValue(),
                postHolidayDeparture, null, null, 1, List.of("A3"), null, null
        ), key());
        JsonNode secondReschedQuote = json.valueToTree(secondResched.get("quote"));
        assertEquals(90_000L, secondReschedQuote.get("fee").asLong(), "20% reschedule fee must use member initial paid amount (450,000)");
        assertEquals(90_000L, secondReschedQuote.get("total").asLong());
    }
}
