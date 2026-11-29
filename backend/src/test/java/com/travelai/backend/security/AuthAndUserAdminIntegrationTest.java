package com.travelai.backend.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.backend.entity.User;
import com.travelai.backend.repository.UserRepository;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndUserAdminIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired SessionService sessions;
    @Autowired ObjectMapper json;

    long adminId;
    String adminBearer;

    @BeforeEach
    void setUp() {
        User admin = User.builder()
                .name("Admin Guard")
                .email("admin-" + UUID.randomUUID() + "@travelai.test")
                .password(PasswordHashes.encode("AdminPass#12345"))
                .role("ADMIN")
                .build();
        admin = users.saveAndFlush(admin);
        adminId = admin.getId();
        adminBearer = "Bearer " + sessions.login(admin.getEmail(), "AdminPass#12345").get("token");
    }

    @Test
    void userBuilderPreservesDefaultRoleAndStatus() {
        User built = User.builder().email("builder@travelai.test").build();
        assertEquals("USER", built.getRole());
        assertEquals("active", built.getStatus());
    }

    @Test
    void profileUpdateEnforcesBoundsAndPreservesOmittedFields() throws Exception {
        User member = users.saveAndFlush(User.builder()
                .name("Initial Name")
                .email("member-" + UUID.randomUUID() + "@travelai.test")
                .password(PasswordHashes.encode("MemberPass#12345"))
                .bio("Existing bio")
                .build());
        String memberBearer = "Bearer " + sessions.login(member.getEmail(), "MemberPass#12345").get("token");

        mvc.perform(put("/api/auth/profile/" + member.getId())
                        .header("Authorization", memberBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "   "))))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/auth/profile/" + member.getId())
                        .header("Authorization", memberBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("bio", "B".repeat(1001)))))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/auth/profile/" + member.getId())
                        .header("Authorization", memberBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Updated Name"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.name").value("Updated Name"))
                .andExpect(jsonPath("$.user.bio").value("Existing bio"));
    }

    @Test
    void adminCannotSelfLockoutAndUserCrudNormalizesEmailAndRevokesSessions() throws Exception {
        mvc.perform(put("/api/users/" + adminId + "/toggle-status").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/users/" + adminId + "/remove-admin").header("Authorization", adminBearer))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/users/" + adminId).header("Authorization", adminBearer))
                .andExpect(status().isBadRequest());

        String mixedEmail = "MixedCase-" + UUID.randomUUID() + "@TravelAI.Test";
        String createdBody = mvc.perform(post("/api/users")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Managed Traveler",
                                "email", mixedEmail,
                                "password", "TravelerPass#123"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long targetId = json.readTree(createdBody).get("id").asLong();

        String targetToken = "Bearer " + sessions.login(mixedEmail, "TravelerPass#123").get("token");
        mvc.perform(get("/api/auth/me").header("Authorization", targetToken))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/users/" + targetId).header("Authorization", adminBearer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").header("Authorization", targetToken))
                .andExpect(status().isUnauthorized());
    }
}
