package com.travelai.backend.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.backend.entity.User;
import com.travelai.backend.repository.UserRepository;
import com.travelai.backend.security.PasswordHashes;
import com.travelai.backend.security.SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogValidationIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired SessionService sessions;
    @Autowired ObjectMapper json;

    String adminBearer;

    @BeforeEach
    void setUp() {
        User admin = users.saveAndFlush(User.builder()
                .name("Catalog Admin")
                .email("catalog-admin-" + UUID.randomUUID() + "@travelai.test")
                .password(PasswordHashes.encode("CatalogPass#123"))
                .role("ADMIN")
                .build());
        adminBearer = "Bearer " + sessions.login(admin.getEmail(), "CatalogPass#123").get("token");
    }

    @Test
    void tourPartialUpdatePreservesExistingFieldsAndRejectsInvalidBounds() throws Exception {
        String created = mvc.perform(post("/api/tours")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Tour Huế Cổ Kính",
                                "location", "Huế",
                                "province", "Thừa Thiên Huế",
                                "price", 850000,
                                "rating", 4.7,
                                "durationDays", 3,
                                "maxGuests", 12,
                                "status", "active"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long tourId = json.readTree(created).get("id").asLong();

        mvc.perform(put("/api/tours/" + tourId)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Tour Huế Di Sản"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Tour Huế Di Sản"))
                .andExpect(jsonPath("$.status").value("active"))
                .andExpect(jsonPath("$.price").value(850000.0))
                .andExpect(jsonPath("$.rating").value(4.7))
                .andExpect(jsonPath("$.durationDays").value(3))
                .andExpect(jsonPath("$.maxGuests").value(12));

        mvc.perform(put("/api/tours/" + tourId)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("price", -100))))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/tours/" + tourId)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("rating", 6.5))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void hotelAndPlaceValidationPreserveFieldsAndRejectInvalidInputs() throws Exception {
        String createdHotel = mvc.perform(post("/api/hotels")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Khách sạn Sông Hàn",
                                "location", "Đà Nẵng",
                                "province", "Đà Nẵng",
                                "price", 1200000,
                                "rooms", 8,
                                "status", "active"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long hotelId = json.readTree(createdHotel).get("id").asLong();

        mvc.perform(put("/api/hotels/" + hotelId)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Khách sạn Sông Hàn Riverside"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("active"))
                .andExpect(jsonPath("$.price").value(1200000.0))
                .andExpect(jsonPath("$.rooms").value(8));

        mvc.perform(put("/api/hotels/" + hotelId)
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("rooms", 0))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/places")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "   "))))
                .andExpect(status().isBadRequest());

        mvc.perform(delete("/api/places/999999999").header("Authorization", adminBearer))
                .andExpect(status().isNotFound());
    }
}
