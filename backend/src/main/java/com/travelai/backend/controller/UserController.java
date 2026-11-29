package com.travelai.backend.controller;

import com.travelai.backend.entity.User;
import com.travelai.backend.security.SessionService;
import org.springframework.transaction.annotation.Transactional;
import com.travelai.backend.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private static final Set<String> ALLOWED_ROLES = Set.of("USER", "ADMIN");
    private static final Set<String> ALLOWED_STATUSES = Set.of("active", "blocked");

    private final UserRepository userRepository;
    private final SessionService sessions;

    public UserController(UserRepository userRepository, SessionService sessions) {
        this.sessions = sessions;
        this.userRepository = userRepository;
    }

    @GetMapping
    public ResponseEntity<?> getAllUsers() {
        com.travelai.backend.security.ApiSecurity.currentActor().requireAdmin();
        List<User> users = userRepository.findAll();
        return ResponseEntity.ok(users);
    }

    @Transactional
    @PutMapping("/{id}/toggle-status")
    public ResponseEntity<?> toggleStatus(@PathVariable Long id) {
        var actor = com.travelai.backend.security.ApiSecurity.currentActor();
        actor.requireAdmin();
        if (id != null && actor.id() == id) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Không thể tự khóa tài khoản quản trị đang đăng nhập")
            );
        }

        User user = userRepository.findById(id).orElse(null);

        if (user == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "User not found")
            );
        }

        String status =
                user.getStatus() == null
                        ? "active"
                        : user.getStatus();

        user.setStatus(
                status.equalsIgnoreCase("active")
                        ? "blocked"
                        : "active"
        );

        User saved = userRepository.save(user);
        if ("blocked".equals(saved.getStatus())) sessions.revokeUser(id);
        return ResponseEntity.ok(saved);
    }

    @Transactional
    @PutMapping("/{id}/make-admin")
    public ResponseEntity<?> makeAdmin(
            @PathVariable Long id
    ) {
        var actor = com.travelai.backend.security.ApiSecurity.currentActor();
        actor.requireAdmin();

        User user = userRepository.findById(id).orElse(null);

        if (user == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "User not found")
            );
        }

        boolean changed = !"ADMIN".equals(user.getRole());
        user.setRole("ADMIN");
        User saved = userRepository.save(user);
        if (changed && actor.id() != id) sessions.revokeUser(id);
        return ResponseEntity.ok(saved);
    }

    @Transactional
    @PutMapping("/{id}/remove-admin")
    public ResponseEntity<?> removeAdmin(
            @PathVariable Long id
    ) {
        var actor = com.travelai.backend.security.ApiSecurity.currentActor();
        actor.requireAdmin();
        if (id != null && actor.id() == id) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Không thể tự hạ quyền tài khoản quản trị đang đăng nhập")
            );
        }

        User user = userRepository.findById(id).orElse(null);

        if (user == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "User not found")
            );
        }

        boolean changed = !"USER".equals(user.getRole());
        user.setRole("USER");
        User saved = userRepository.save(user);
        if (changed) sessions.revokeUser(id);
        return ResponseEntity.ok(saved);
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteUser(
            @PathVariable Long id
    ) {
        var actor = com.travelai.backend.security.ApiSecurity.currentActor();
        actor.requireAdmin();
        if (id != null && actor.id() == id) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Không thể tự xóa tài khoản quản trị đang đăng nhập")
            );
        }

        User user = userRepository.findById(id).orElse(null);

        if (user == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "User not found")
            );
        }

        sessions.revokeUser(id);
        userRepository.delete(user);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "Delete user successfully"
                )
        );
    }

    @PostMapping
    public ResponseEntity<?> createUser(@RequestBody(required = false) User request) {
        com.travelai.backend.security.ApiSecurity.currentActor().requireAdmin();
        if (request == null || request.getEmail() == null || request.getEmail().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid email"));
        }
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        if (!email.contains("@") || email.length() > 254) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid email"));
        }
        if (userRepository.findByEmail(email).isPresent()) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Email already exists")
            );
        }
        String role = request.getRole() == null ? "USER" : request.getRole().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ROLES.contains(role)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid role"));
        }
        String status = request.getStatus() == null ? "active" : request.getStatus().trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_STATUSES.contains(status)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid status"));
        }

        User user = User.builder()
                .name(request.getName() == null ? "" : request.getName().trim())
                .email(email)
                .password(com.travelai.backend.security.PasswordHashes.encode(request.getPassword()))
                .role(role)
                .status(status)
                .bio(request.getBio() == null ? "" : request.getBio())
                .avatar(request.getAvatar() == null ? "" : request.getAvatar())
                .build();

        return ResponseEntity.ok(userRepository.save(user));
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<?> updateUser(
            @PathVariable Long id,
            @RequestBody(required = false) User request
    ) {
        var actor = com.travelai.backend.security.ApiSecurity.currentActor();
        actor.requireAdmin();
        if (request == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid request"));
        }
        User user = userRepository.findById(id).orElse(null);

        if (user == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "User not found")
            );
        }

        String nextRole = request.getRole() == null ? user.getRole() : request.getRole().trim().toUpperCase(Locale.ROOT);
        if (nextRole != null && !ALLOWED_ROLES.contains(nextRole)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid role"));
        }
        String nextStatus = request.getStatus() == null ? user.getStatus() : request.getStatus().trim().toLowerCase(Locale.ROOT);
        if (nextStatus != null && !ALLOWED_STATUSES.contains(nextStatus)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid status"));
        }
        if (actor.id() == id && (!"ADMIN".equals(nextRole) || "blocked".equals(nextStatus))) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Không thể tự khóa hoặc hạ quyền tài khoản quản trị đang đăng nhập")
            );
        }

        boolean revoke = !java.util.Objects.equals(user.getRole(), nextRole)
                || "blocked".equalsIgnoreCase(nextStatus);
        if (request.getName() != null) user.setName(request.getName().trim());
        if (nextRole != null) user.setRole(nextRole);
        if (nextStatus != null) user.setStatus(nextStatus);
        if (request.getBio() != null) user.setBio(request.getBio());
        if (request.getAvatar() != null) user.setAvatar(request.getAvatar());

        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            user.setPassword(com.travelai.backend.security.PasswordHashes.encode(request.getPassword()));
            revoke = true;
        }

        User saved = userRepository.save(user);
        if (revoke) sessions.revokeUser(id);
        return ResponseEntity.ok(saved);
    }
}