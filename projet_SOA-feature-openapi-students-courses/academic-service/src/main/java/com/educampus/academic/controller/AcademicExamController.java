package com.educampus.academic.controller;

import com.educampus.academic.dto.AcademicExamRequest;
import com.educampus.academic.dto.AcademicExamResponse;
import com.educampus.academic.dto.PageResponse;
import com.educampus.academic.service.AcademicExamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * CRUD des définitions d'examen. Chemin distinct de /api/v1/exams (Smart Space) :
 * ces examens sont les métadonnées pédagogiques stockées dans academic-service.
 */
@RestController
@RequestMapping("/api/v1/academic/exams")
@Validated
@Tag(name = "Academic Exams", description = "Définitions des examens (métadonnées)")
public class AcademicExamController {

    private final AcademicExamService service;

    public AcademicExamController(AcademicExamService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Lister les examens (paginé)")
    public PageResponse<AcademicExamResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Récupérer un examen")
    public AcademicExamResponse get(@PathVariable @Min(1) Long id) {
        return service.get(id);
    }

    @PostMapping
    @Operation(summary = "Créer un examen")
    public ResponseEntity<AcademicExamResponse> create(@Valid @RequestBody AcademicExamRequest request) {
        AcademicExamResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/academic/exams/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Modifier un examen (remplacement complet)")
    public AcademicExamResponse update(@PathVariable @Min(1) Long id,
                                       @Valid @RequestBody AcademicExamRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Supprimer un examen")
    public ResponseEntity<Void> delete(@PathVariable @Min(1) Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
