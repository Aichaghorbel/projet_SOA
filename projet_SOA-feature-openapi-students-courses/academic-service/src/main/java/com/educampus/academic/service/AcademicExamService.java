package com.educampus.academic.service;

import com.educampus.academic.dto.AcademicExamRequest;
import com.educampus.academic.dto.AcademicExamResponse;
import com.educampus.academic.dto.PageResponse;
import com.educampus.academic.entity.Exam;
import com.educampus.academic.exception.ExamNotFoundException;
import com.educampus.academic.repository.ExamRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** CRUD des définitions d'examen (table {@code exams}), sous /api/v1/academic/exams. */
@Service
public class AcademicExamService {

    private final ExamRepository repository;

    public AcademicExamService(ExamRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PageResponse<AcademicExamResponse> list(int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("id"));
        Page<Exam> result = repository.findAll(pageable);
        return PageResponse.from(result, AcademicExamResponse::from);
    }

    @Transactional(readOnly = true)
    public AcademicExamResponse get(Long id) {
        return AcademicExamResponse.from(findOrThrow(id));
    }

    @Transactional
    public AcademicExamResponse create(AcademicExamRequest request) {
        Exam exam = new Exam();
        apply(exam, request);
        return AcademicExamResponse.from(repository.saveAndFlush(exam));
    }

    @Transactional
    public AcademicExamResponse update(Long id, AcademicExamRequest request) {
        Exam exam = findOrThrow(id);
        apply(exam, request);
        return AcademicExamResponse.from(repository.saveAndFlush(exam));
    }

    @Transactional
    public void delete(Long id) {
        Exam exam = findOrThrow(id);
        repository.delete(exam);
        repository.flush();
    }

    private Exam findOrThrow(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ExamNotFoundException(id));
    }

    private void apply(Exam exam, AcademicExamRequest request) {
        exam.setCourseId(request.courseId());
        exam.setTitle(request.title());
        exam.setExamDate(request.examDate().atStartOfDay());
        exam.setDurationMin(request.durationMin());
        exam.setRoomId(request.roomId());
        exam.setMaxGrade(request.maxGrade());
    }
}
