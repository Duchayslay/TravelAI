package com.travelai.backend.controller;

import com.travelai.backend.entity.Hotel;
import com.travelai.backend.catalog.CatalogDeleteGuard;
import com.travelai.backend.repository.HotelRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/hotels")
public class HotelController {

    private static final Set<String> ALLOWED_STATUSES = Set.of("active", "inactive");

    private final HotelRepository hotelRepository;
    private final CatalogDeleteGuard deleteGuard;
    private final EntityManager entityManager;

    public HotelController(HotelRepository hotelRepository, CatalogDeleteGuard deleteGuard, EntityManager entityManager) {
        this.entityManager = entityManager;
        this.hotelRepository = hotelRepository;
        this.deleteGuard = deleteGuard;
    }

    @GetMapping
    public ResponseEntity<?> getAllHotels() {
        return ResponseEntity.ok(
                hotelRepository.findAllByOrderByIdDesc().stream().filter(item -> "active".equalsIgnoreCase(item.getStatus())).toList()
        );
    }

    private static String validateHotelFields(Hotel request, boolean requireName) {
        if (request == null) return "Dữ liệu khách sạn không hợp lệ";
        if (requireName && (request.getName() == null || request.getName().isBlank())) {
            return "Vui lòng nhập tên khách sạn";
        }
        if (request.getName() != null && (request.getName().isBlank() || request.getName().trim().length() > 200)) {
            return "Tên khách sạn phải từ 1 đến 200 ký tự";
        }
        if (request.getPrice() != null && (Double.isNaN(request.getPrice()) || Double.isInfinite(request.getPrice()) || request.getPrice() < 0)) {
            return "Giá phòng không được âm";
        }
        if (request.getRating() != null && (Double.isNaN(request.getRating()) || Double.isInfinite(request.getRating()) || request.getRating() < 0 || request.getRating() > 5)) {
            return "Điểm đánh giá khách sạn phải từ 0 đến 5";
        }
        if (request.getRooms() != null && (request.getRooms() < 1 || request.getRooms() > 5000)) {
            return "Số lượng phòng phải từ 1 đến 5000";
        }
        if (request.getStatus() != null && !ALLOWED_STATUSES.contains(request.getStatus().trim().toLowerCase(Locale.ROOT))) {
            return "Trạng thái khách sạn không hợp lệ";
        }
        return null;
    }

    @PostMapping
    public ResponseEntity<?> createHotel(@RequestBody(required = false) Hotel request) {
        String error = validateHotelFields(request, true);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("message", error));
        }

        com.travelai.backend.catalog.SceneValidation.validate(request.getScenes());
        Hotel hotel = Hotel.builder()
                .name(request.getName().trim())
                .location(request.getLocation())
                .province(request.getProvince())
                .rating(request.getRating() == null ? 5.0 : request.getRating())
                .rooms(request.getRooms() == null ? 1 : request.getRooms())
                .price(request.getPrice() == null ? 0.0 : request.getPrice())
                .status(request.getStatus() == null ? "active" : request.getStatus().trim().toLowerCase(Locale.ROOT))
                .scenes(request.getScenes() == null ? new java.util.ArrayList<>() : request.getScenes())
                .image(request.getImage())
                .build();

        return ResponseEntity.ok(hotelRepository.save(hotel));
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<?> updateHotel(
            @PathVariable Long id,
            @RequestBody(required = false) Hotel request
    ) {
        String error = validateHotelFields(request, false);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("message", error));
        }
        entityManager.createNativeQuery("insert into booking_barrier(id) values (1) on conflict do nothing").executeUpdate();
        entityManager.createNativeQuery("select id from booking_barrier where id=1 for update").getSingleResult();
        entityManager.clear();
        Hotel hotel = hotelRepository.findById(id).orElse(null);

        if (hotel == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Hotel not found")
            );
        }

        com.travelai.backend.catalog.SceneValidation.validate(request.getScenes());
        if (request.getScenes() != null) hotel.setScenes(request.getScenes());
        if (request.getName() != null) hotel.setName(request.getName().trim());
        if (request.getLocation() != null) hotel.setLocation(request.getLocation());
        if (request.getProvince() != null) hotel.setProvince(request.getProvince());
        if (request.getRating() != null) hotel.setRating(request.getRating());
        if (request.getRooms() != null) hotel.setRooms(request.getRooms());
        if (request.getPrice() != null) hotel.setPrice(request.getPrice());
        if (request.getStatus() != null) hotel.setStatus(request.getStatus().trim().toLowerCase(Locale.ROOT));
        if (request.getImage() != null) hotel.setImage(request.getImage());

        return ResponseEntity.ok(hotelRepository.save(hotel));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteHotel(@PathVariable Long id) {
        Hotel hotel = hotelRepository.findById(id).orElse(null);

        if (hotel == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Hotel not found")
            );
        }

        if (deleteGuard.inUse(hotel)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                    .body(Map.of("message", CatalogDeleteGuard.MESSAGE));
        }

        hotelRepository.delete(hotel);

        return ResponseEntity.ok(
                Map.of("message", "Delete hotel successfully")
        );
    }

    @GetMapping("/{id}")
public ResponseEntity<?> getHotelById(@PathVariable Long id) {
    Hotel hotel = hotelRepository.findById(id).orElse(null);

    if (hotel == null || !"active".equalsIgnoreCase(hotel.getStatus())) {
        return ResponseEntity.badRequest().body(
                Map.of("message", "Hotel not found")
        );
    }

    return ResponseEntity.ok(hotel);
}
}
