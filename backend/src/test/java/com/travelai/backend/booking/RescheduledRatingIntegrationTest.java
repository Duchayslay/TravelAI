package com.travelai.backend.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.backend.entity.Tour;
import com.travelai.backend.entity.User;
import com.travelai.backend.repository.TourRepository;
import com.travelai.backend.repository.UserRepository;
import com.travelai.backend.security.PasswordHashes;
import com.travelai.backend.security.SessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.travelai.backend.booking.BookingContracts.Itinerary;
import static com.travelai.backend.booking.BookingContracts.Policy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RescheduledRatingIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired TourRepository tours;
    @Autowired SessionService sessions;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void completedRescheduledReservationCanSubmitRatingOnceAndStripsControlChars() throws Exception {
        User traveler = users.saveAndFlush(User.builder()
                .name("Rescheduled Reviewer")
                .email("reviewer-" + UUID.randomUUID() + "@travelai.test")
                .password(PasswordHashes.encode("ReviewPass#123"))
                .build());
        String bearer = "Bearer " + sessions.login(traveler.getEmail(), "ReviewPass#123").get("token");

        Tour tour = tours.saveAndFlush(Tour.builder()
                .name("Tour Hội An Đèn Lồng")
                .location("Hội An")
                .province("Quảng Nam")
                .price(600000.0)
                .status("active")
                .build());

        String offeringId = "offer-" + UUID.randomUUID();
        jdbc.update(
                "insert into booking_offerings (id, legacy_id, kind, version, active, definition) values (?,?,?,?,?,?)",
                offeringId, tour.getId(), "TOUR", "v1", true, "{}"
        );

        Instant start = Instant.now().minus(5, ChronoUnit.DAYS);
        Instant end = Instant.now().minus(3, ChronoUnit.DAYS);
        Itinerary itinerary = new Itinerary(
                null, "v1", tour.getName(), "TOUR", start, end, "Asia/Ho_Chi_Minh",
                new Policy(24, 24, 30, 10, null), Map.of(), List.of(), 600_000L, 24
        );
        String reservationId = "resched-" + UUID.randomUUID();
        jdbc.update(
                "insert into booking_reservations (id, owner_id, offering_id, status, original_amount, total_paid, revision, created_at, itinerary) values (?,?,?,?,?,?,?,?,?)",
                reservationId, traveler.getId(), offeringId, "RESCHEDULED", 600_000L, 600_000L, 2L,
                Timestamp.from(start.minus(2, ChronoUnit.DAYS)), json.writeValueAsString(itinerary)
        );

        mvc.perform(post("/api/ratings")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "bookingId", reservationId,
                                "stars", 5,
                                "comment", "Trải nghiệm tuyệt vời\u0007 sau đổi lịch!"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stars").value(5))
                .andExpect(jsonPath("$.comment").value("Trải nghiệm tuyệt vời  sau đổi lịch!"));

        mvc.perform(post("/api/ratings")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "bookingId", reservationId,
                                "stars", 4,
                                "comment", "Đánh giá trùng lặp"
                        ))))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/ratings/TOUR/" + tour.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));
    }
}
