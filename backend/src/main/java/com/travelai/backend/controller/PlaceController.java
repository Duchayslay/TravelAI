package com.travelai.backend.controller;

import com.travelai.backend.entity.Place;
import com.travelai.backend.catalog.LandmarkCatalog;
import com.travelai.backend.repository.PlaceRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/places")
public class PlaceController {

    private final PlaceRepository repo;
    private final LandmarkCatalog catalog;

    public PlaceController(PlaceRepository repo, LandmarkCatalog catalog) {
        this.repo = repo;
        this.catalog = catalog;
    }

    @GetMapping
    public List<Place> getAll() {
        return repo.findAll();
    }

    @GetMapping("/resolve")
    public Place resolve(@RequestParam String landmarkCode) { return catalog.resolve(landmarkCode); }

    @GetMapping("/{id}/services")
    public java.util.Map<String,Object> relatedServices(@PathVariable Long id) { return catalog.services(id); }

    @GetMapping("/{id}")
    public ResponseEntity<Place> get(@PathVariable Long id) {
        return repo.findById(id).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{id}")
    public ResponseEntity<Place> update(@PathVariable Long id, @RequestBody(required = false) Place request) {
        if (request == null) return ResponseEntity.badRequest().build();
        if (request.getName() != null && (request.getName().isBlank() || request.getName().trim().length() > 200)) {
            throw new IllegalArgumentException("Tên địa điểm phải từ 1 đến 200 ký tự.");
        }
        return repo.findById(id).map(place -> {
            com.travelai.backend.catalog.SceneValidation.validate(request.getScenes());
            if (request.getScenes() != null) place.setScenes(request.getScenes());
            if (request.getName() != null) place.setName(request.getName().trim());
            if (request.getDescription() != null) place.setDescription(request.getDescription());
            if (request.getImageUrl() != null) place.setImageUrl(request.getImageUrl());
            if (request.getProvince() != null) place.setProvince(request.getProvince());
            return ResponseEntity.ok(repo.save(place));
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<Place> add(@RequestBody(required = false) Place place) {
        if (place == null || place.getName() == null || place.getName().isBlank() || place.getName().trim().length() > 200) {
            throw new IllegalArgumentException("Tên địa điểm phải từ 1 đến 200 ký tự.");
        }
        place.setName(place.getName().trim());
        com.travelai.backend.catalog.SceneValidation.validate(place.getScenes());
        return ResponseEntity.ok(repo.save(place));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        if (!repo.existsById(id)) return ResponseEntity.notFound().build();
        repo.deleteById(id);
        return ResponseEntity.ok().build();
    }
}