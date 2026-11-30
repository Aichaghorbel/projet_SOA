package com.educampus.academic.service;

import com.educampus.academic.dto.PageResponse;
import com.educampus.academic.dto.StudentRequest;
import com.educampus.academic.dto.StudentResponse;
import com.educampus.academic.entity.Student;
import com.educampus.academic.exception.DuplicateResourceException;
import com.educampus.academic.exception.ResourceNotFoundException;
import com.educampus.academic.repository.StudentRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Logique métier des étudiants : règles de doublon (409) et ressource absente (404). */
@Service
public class StudentService {

    private static final Logger log = LoggerFactory.getLogger(StudentService.class);

    private final StudentRepository repository;
    private KafkaTemplate<String, Object> kafkaTemplate;

    public StudentService(StudentRepository repository) {
        this.repository = repository;
    }

    @Autowired(required = false)
    public void setKafkaTemplate(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    @Transactional(readOnly = true)
    public PageResponse<StudentResponse> list(int page, int size, String q) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("id"));
        Page<Student> result = (q == null || q.isBlank())
                ? repository.findAll(pageable)
                : repository.search(q.trim(), pageable);
        return PageResponse.from(result, StudentResponse::from);
    }

    @Transactional(readOnly = true)
    public StudentResponse get(Long id) {
        return StudentResponse.from(findOrThrow(id));
    }

    /**
     * Profil de l'étudiant connecté. La gateway injecte X-Student-Number (claim JWT)
     * et X-User (sub) après avoir supprimé toute valeur fournie par le client.
     * Un compte auto-inscrit sans dossier reçoit un profil minimal à la première visite :
     * il peut ainsi s'inscrire à un cours et passer un examen sans attendre la scolarité.
     */
    @Transactional
    public StudentResponse me(String studentNumber, String username) {
        String key = (studentNumber == null || studentNumber.isBlank()) ? username : studentNumber;
        if (key == null || key.isBlank()) {
            throw new ResourceNotFoundException("Profil étudiant introuvable : identité JWT absente");
        }
        Optional<Student> found = repository.findByStudentNumber(key.trim())
                .or(() -> repository.findByEmailIgnoreCase(key.trim()));
        Student student = found.orElseGet(() -> provisionProfile(key.trim()));
        return StudentResponse.from(student);
    }

    private Student provisionProfile(String key) {
        String rawNumber = key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
        final String number = rawNumber.length() > 20 ? rawNumber.substring(0, 20) : rawNumber;
        return repository.findByStudentNumber(number).orElseGet(() -> {
            Student student = new Student();
            student.setStudentNumber(number);
            student.setFirstName("Étudiant");
            student.setLastName(key);
            student.setEmail(number.toLowerCase(Locale.ROOT) + "@educampus.tn");
            student.setLevel(1);
            student.setProgram("Génie Logiciel");
            log.info("Profil étudiant auto-créé pour le compte JWT '{}' ({})", key, number);
            return repository.saveAndFlush(student);
        });
    }

    @Transactional
    public StudentResponse create(StudentRequest request) {
        if (repository.existsByEmail(request.email())) {
            throw new DuplicateResourceException("Email déjà utilisé : " + request.email());
        }
        if (repository.existsByStudentNumber(request.studentNumber())) {
            throw new DuplicateResourceException(
                    "Numéro étudiant déjà utilisé : " + request.studentNumber());
        }
        Student student = new Student();
        apply(student, request);
        Student saved = repository.saveAndFlush(student);
        publishStudentCreated(saved);
        return StudentResponse.from(saved);
    }

    private void publishStudentCreated(Student saved) {
        if (kafkaTemplate == null) return;
        try {
            Map<String, Object> payload = Map.of(
                    "id", saved.getId(),
                    "studentNumber", saved.getStudentNumber(),
                    "firstName", saved.getFirstName(),
                    "lastName", saved.getLastName(),
                    "email", saved.getEmail(),
                    "level", saved.getLevel() != null ? saved.getLevel() : 1,
                    "program", saved.getProgram() != null ? saved.getProgram() : "",
                    "createdAt", Instant.now().toString()
            );
            kafkaTemplate.send("student.created", saved.getStudentNumber(), payload);
        } catch (Exception e) {
            log.warn("Kafka publish student.created failed for {}: {}", saved.getStudentNumber(), e.getMessage());
        }
    }

    @Transactional
    public StudentResponse update(Long id, StudentRequest request) {
        Student student = findOrThrow(id);
        if (repository.existsByEmailAndIdNot(request.email(), id)) {
            throw new DuplicateResourceException("Email déjà utilisé : " + request.email());
        }
        if (repository.existsByStudentNumberAndIdNot(request.studentNumber(), id)) {
            throw new DuplicateResourceException(
                    "Numéro étudiant déjà utilisé : " + request.studentNumber());
        }
        apply(student, request);
        return StudentResponse.from(repository.saveAndFlush(student));
    }

    @Transactional
    public void delete(Long id) {
        Student student = findOrThrow(id);
        repository.delete(student);
        // flush immédiat : une contrainte de clé étrangère violée est détectée ici (-> 409)
        repository.flush();
    }

    private Student findOrThrow(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Étudiant", id));
    }

    private void apply(Student student, StudentRequest request) {
        student.setStudentNumber(request.studentNumber());
        student.setFirstName(request.firstName());
        student.setLastName(request.lastName());
        student.setEmail(request.email());
        student.setDateOfBirth(request.dateOfBirth());
        student.setPhone(request.phone());
        student.setProgram(request.program());
        student.setLevel(request.level());
    }
}
