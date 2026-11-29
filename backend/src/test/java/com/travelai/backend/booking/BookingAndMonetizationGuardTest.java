package com.travelai.backend.booking;

import com.travelai.backend.controller.HotelBookingController;
import com.travelai.backend.controller.TourBookingController;
import com.travelai.backend.entity.TourBooking;
import com.travelai.backend.repository.HotelBookingRepository;
import com.travelai.backend.repository.TourBookingRepository;
import com.travelai.backend.security.SessionService;
import com.travelai.backend.service.NotificationPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;

class BookingAndMonetizationGuardTest {

    @Test
    void bookingAndMonetizationControllersRejectBlankOrOversizedIdempotencyKeys() {
        BookingService bookingService = Mockito.mock(BookingService.class);
        BookingController bookingController = new BookingController(bookingService);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("travelai.actor", new SessionService.Actor(5L, "ADMIN"));

        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> bookingController.review(req, null, "   ")).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> bookingController.pay(req, "rev-1", null, "k".repeat(129))).getStatusCode().value());

        bookingController.cardStatus(req, "card-1", null);
        verify(bookingService).cardStatus(new SessionService.Actor(5L, "ADMIN"), "card-1", null);

        bookingController.correctNoShow(req, "res-1", null, "valid-key");
        verify(bookingService).correctNoShow(new SessionService.Actor(5L, "ADMIN"), "res-1", null, "valid-key");

        MonetizationController monetizationController = new MonetizationController(
                Mockito.mock(MonetizationService.class),
                Mockito.mock(VipItineraryPlannerService.class)
        );
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> monetizationController.purchaseSubscription(req, null, "")).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> monetizationController.purchaseAd(req, null, "x".repeat(129))).getStatusCode().value());
    }

    @Test
    void legacyBookingControllersRejectNullPayloadsAndNegativePrices() {
        TourBookingController tourController = new TourBookingController(
                Mockito.mock(TourBookingRepository.class),
                Mockito.mock(NotificationPublisher.class)
        );
        assertEquals(400, tourController.create(null).getStatusCode().value());

        TourBooking negativeTour = TourBooking.builder()
                .bookingDate(LocalDate.now().plusDays(2).toString())
                .price(-50_000.0)
                .guests(2)
                .build();
        assertEquals(400, tourController.create(negativeTour).getStatusCode().value());

        HotelBookingController hotelController = new HotelBookingController(
                Mockito.mock(HotelBookingRepository.class),
                Mockito.mock(NotificationPublisher.class)
        );
        assertEquals(400, hotelController.create(null).getStatusCode().value());
    }
}
