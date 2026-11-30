package com.educampus.smartspace.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "exam_sessions", indexes = {
    @Index(name = "idx_exam_sessions_student", columnList = "student_id"),
    @Index(name = "idx_exam_sessions_exam", columnList = "exam_id"),
    @Index(name = "idx_exam_sessions_status", columnList = "status")
})
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ExamSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "exam_id", nullable = false)
    private Long examId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "room_id")
    private Long roomId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    /** Durée maximale autorisée, en minutes, fixée par l'enseignant. */
    @Column(name = "duration_min")
    private Integer durationMin;

    /**
     * Échéance serveur calculée à l'ouverture (startedAt + durationMin).
     * Tant qu'elle est nulle, la session n'est pas ouverte aux étudiants.
     */
    @Column(name = "ends_at")
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private ExamStatus status = ExamStatus.NOT_STARTED;

    @Column(name = "max_score", nullable = false)
    private Double maxScore;

    @Column(name = "total_score")
    private Double totalScore;

    @JsonIgnore
    @OneToMany(mappedBy = "examSession", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    private List<StudentAnswer> studentAnswers = new ArrayList<>();

    @PrePersist
    protected void onCreate() {
        if (this.status == null) this.status = ExamStatus.NOT_STARTED;
        if (this.startedAt == null) this.startedAt = Instant.now();
    }
}
