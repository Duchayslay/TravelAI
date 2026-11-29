package com.travelai.backend.controller;

import com.travelai.backend.catalog.CatalogDeleteGuard;
import com.travelai.backend.entity.Tour;
import com.travelai.backend.repository.TourRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/tours")
public class TourController {

    private static final Set<String> ALLOWED_STATUSES = Set.of("active", "inactive");

    private final TourRepository tourRepository;
    private final CatalogDeleteGuard deleteGuard;
    private final EntityManager entityManager;

    public TourController(TourRepository tourRepository, CatalogDeleteGuard deleteGuard, EntityManager entityManager) {
        this.entityManager = entityManager;
        this.tourRepository = tourRepository;
        this.deleteGuard = deleteGuard;
    }

    @GetMapping
    public ResponseEntity<?> getAllTours() {
        return ResponseEntity.ok(
                tourRepository.findAllByOrderByIdDesc().stream().filter(item -> "active".equalsIgnoreCase(item.getStatus())).toList()
        );
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getTourById(@PathVariable Long id) {
        Tour tour = tourRepository.findById(id).orElse(null);

        if (tour == null || !"active".equalsIgnoreCase(tour.getStatus())) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Tour not found")
            );
        }

        return ResponseEntity.ok(tour);
    }

    private static String validateTourFields(Tour request, boolean requireName) {
        if (request == null) return "Dữ liệu tour không hợp lệ";
        if (requireName && (request.getName() == null || request.getName().isBlank())) {
            return "Vui lòng nhập tên tour";
        }
        if (request.getName() != null && (request.getName().isBlank() || request.getName().trim().length() > 200)) {
            return "Tên tour phải từ 1 đến 200 ký tự";
        }
        if (request.getPrice() != null && (Double.isNaN(request.getPrice()) || Double.isInfinite(request.getPrice()) || request.getPrice() < 0)) {
            return "Giá tour không được âm";
        }
        if (request.getRating() != null && (Double.isNaN(request.getRating()) || Double.isInfinite(request.getRating()) || request.getRating() < 0 || request.getRating() > 5)) {
            return "Điểm đánh giá tour phải từ 0 đến 5";
        }
        if (request.getDurationDays() != null && (request.getDurationDays() < 1 || request.getDurationDays() > 365)) {
            return "Thời lượng tour phải từ 1 đến 365 ngày";
        }
        if (request.getMaxGuests() != null && (request.getMaxGuests() < 1 || request.getMaxGuests() > 1000)) {
            return "Số khách tối đa phải từ 1 đến 1000";
        }
        if (request.getStatus() != null && !ALLOWED_STATUSES.contains(request.getStatus().trim().toLowerCase(Locale.ROOT))) {
            return "Trạng thái tour không hợp lệ";
        }
        return null;
    }

    @PostMapping
    public ResponseEntity<?> createTour(@RequestBody(required = false) Tour request) {
        String error = validateTourFields(request, true);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("message", error));
        }

        Tour tour = Tour.builder()
                .name(request.getName().trim())
                .location(request.getLocation())
                .province(request.getProvince())
                .rating(request.getRating() == null ? 5.0 : request.getRating())
                .price(request.getPrice() == null ? 0.0 : request.getPrice())
                .durationDays(request.getDurationDays() == null ? 1 : request.getDurationDays())
                .maxGuests(request.getMaxGuests() == null ? 1 : request.getMaxGuests())
                .status(request.getStatus() == null ? "active" : request.getStatus().trim().toLowerCase(Locale.ROOT))
                .description(request.getDescription())
                .image(request.getImage())
                .build();

        return ResponseEntity.ok(tourRepository.save(tour));
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<?> updateTour(
            @PathVariable Long id,
            @RequestBody(required = false) Tour request
    ) {
        String error = validateTourFields(request, false);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("message", error));
        }
        entityManager.createNativeQuery("insert into booking_barrier(id) values (1) on conflict do nothing").executeUpdate();
        entityManager.createNativeQuery("select id from booking_barrier where id=1 for update").getSingleResult();
        entityManager.clear();
        Tour tour = tourRepository.findById(id).orElse(null);

        if (tour == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Tour not found")
            );
        }

        if (request.getName() != null) tour.setName(request.getName().trim());
        if (request.getLocation() != null) tour.setLocation(request.getLocation());
        if (request.getProvince() != null) tour.setProvince(request.getProvince());
        if (request.getRating() != null) tour.setRating(request.getRating());
        if (request.getPrice() != null) tour.setPrice(request.getPrice());
        if (request.getDurationDays() != null) tour.setDurationDays(request.getDurationDays());
        if (request.getMaxGuests() != null) tour.setMaxGuests(request.getMaxGuests());
        if (request.getStatus() != null) tour.setStatus(request.getStatus().trim().toLowerCase(Locale.ROOT));
        if (request.getDescription() != null) tour.setDescription(request.getDescription());
        if (request.getImage() != null) tour.setImage(request.getImage());

        return ResponseEntity.ok(tourRepository.save(tour));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteTour(@PathVariable Long id) {
        Tour tour = tourRepository.findById(id).orElse(null);

        if (tour == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Tour not found")
            );
        }

        if (deleteGuard.inUse(tour)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                    .body(Map.of("message", CatalogDeleteGuard.MESSAGE));
        }

        tourRepository.delete(tour);

        return ResponseEntity.ok(
                Map.of("message", "Delete tour successfully")
        );
    }
}