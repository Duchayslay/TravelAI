package com.travelai.backend.controller;

import com.travelai.backend.repository.HotelBookingRepository;
import com.travelai.backend.repository.HotelRepository;
import com.travelai.backend.repository.TourRepository;
import com.travelai.backend.repository.PlaceRepository;
import com.travelai.backend.repository.PostRepository;
import com.travelai.backend.repository.TourBookingRepository;
import com.travelai.backend.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import jakarta.persistence.EntityManager;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final EntityManager em;
    private final UserRepository userRepository;
    private final PostRepository postRepository;
    private final TourBookingRepository tourBookingRepository;
    private final HotelBookingRepository hotelBookingRepository;
    private final PlaceRepository placeRepository;
    private final TourRepository tours;
    private final HotelRepository hotels;
    private final com.travelai.backend.admin.AnalyticsAggregation analytics;
    private final Clock clock;

    public AdminController(
            EntityManager em,
            UserRepository userRepository,
            PostRepository postRepository,
            TourBookingRepository tourBookingRepository,
            HotelBookingRepository hotelBookingRepository,
            PlaceRepository placeRepository,
            TourRepository tours,
            HotelRepository hotels,
            com.travelai.backend.admin.AnalyticsAggregation analytics,
            Clock clock
    ) {
        this.em = em;
        this.userRepository = userRepository;
        this.postRepository = postRepository;
        this.tourBookingRepository = tourBookingRepository;
        this.hotelBookingRepository = hotelBookingRepository;
        this.placeRepository = placeRepository;
        this.tours = tours;
        this.hotels = hotels;
        this.analytics = analytics;
        this.clock = clock;
    }

    @GetMapping("/stats")
    public ResponseEntity<?> getStats() {
        com.travelai.backend.security.ApiSecurity.currentActor().requireAdmin();
        long users = userRepository.count();
        long posts = postRepository.count();
        // Canonical-only: legacy TourBooking/HotelBooking tables never counted (spec D12).
        long canonicalBookings = canonicalCountAll();
        long tourBookings = canonicalCount("TOUR");
        long hotelBookings = canonicalCount("HOTEL");
        long places = placeRepository.count();
        java.sql.Timestamp nowTs = java.sql.Timestamp.from(clock.instant());
        long activeSubscribers = countSafe("select count(distinct user_id) from user_subscriptions where status='ACTIVE' and expires_at > :now", nowTs);
        long activeCampaigns = countSafe("select count(*) from ad_campaigns where status='ACTIVE' and ends_at > :now", nowTs);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("users", users);
        stats.put("posts", posts);
        stats.put("canonicalBookings", canonicalBookings);
        stats.put("totalBookings", canonicalBookings);
        stats.put("tourBookings", tourBookings);
        stats.put("hotelBookings", hotelBookings);
        stats.put("places", places);
        stats.put("activeSubscribers", activeSubscribers);
        stats.put("activeCampaigns", activeCampaigns);
        return ResponseEntity.ok(stats);
    }

    private long countSafe(String sql, java.sql.Timestamp nowTs) {
        try {
            return ((Number) em.createNativeQuery(sql).setParameter("now", nowTs).getSingleResult()).longValue();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** Confirmed canonical reservations of one kind; same filter as the total so the split adds up. */
    private long canonicalCount(String kind) {
        return ((Number)em.createNativeQuery("select count(*) from booking_reservations where status='CONFIRMED' and cast(itinerary as jsonb)->>'kind'=:kind")
                .setParameter("kind", kind).getSingleResult()).longValue();
    }

    private long canonicalCountAll() {
        return ((Number)em.createNativeQuery("select count(*) from booking_reservations where status='CONFIRMED'")
                .getSingleResult()).longValue();
    }

    @GetMapping("/analytics")
    public ResponseEntity<?> analytics() {
        com.travelai.backend.security.ApiSecurity.currentActor().requireAdmin();
        LocalDate now = LocalDate.ofInstant(clock.instant(), com.travelai.backend.admin.AnalyticsAggregation.BUSINESS_ZONE);
        LocalDate from = now.minusMonths(12).plusDays(1);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stats", analytics.getStats(from, now));
        result.put("revenueSeries", analytics.revenueSeries(from, now));
        result.put("topServices", analytics.topServices(10));
        return ResponseEntity.ok(result);
    }

    @GetMapping("/users")
    public ResponseEntity<?> getAllUsers() {
        com.travelai.backend.security.ApiSecurity.currentActor().requireAdmin();
        return ResponseEntity.ok(userRepository.findAll());
    }

    /** Full catalog including inactive rows; ApiSecurity restricts /api/admin to ADMIN. */
    @GetMapping("/catalog/tours")
    public Object catalogTours() { return tours.findAllByOrderByIdDesc(); }

    @GetMapping("/catalog/hotels")
    public Object catalogHotels() { return hotels.findAllByOrderByIdDesc(); }
}