package com.educampus.notification.service;

import com.educampus.notification.model.ExamGradedEvent;
import com.educampus.notification.model.ExamSessionOpenedEvent;
import com.educampus.notification.model.Notification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * In-memory notification store.
 *
 * <p>Keeps up to {@link #MAX_SIZE} most recent notifications (rolling window).
 * Thread-safe: backed by {@link ConcurrentLinkedDeque}.</p>
 */
@Service
@Slf4j
public class NotificationService {

    /** Maximum number of notifications retained in memory. */
    static final int MAX_SIZE = 500;

    private final ConcurrentLinkedDeque<Notification> store = new ConcurrentLinkedDeque<>();
    private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    /**
     * Register a real-time SSE subscriber for incoming notifications.
     */
    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L); // No timeout; managed by client/proxy
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        // Flush initial bytes: sans cela, ni la gateway ni le navigateur ne
        // reçoivent les en-têtes 200 et la connexion reste « pending » (puis
        // peut être fermée par un proxy → erreur EventSource en console).
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (Exception e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    /** Keeps idle SSE connections alive through the gateway/proxy. */
    @Scheduled(fixedRate = 15000)
    public void heartbeat() {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }

    /**
     * Persist a new notification derived from a Kafka event and broadcast via SSE.
     */
    public Notification addFromEvent(ExamGradedEvent event) {
        Notification notification = Notification.from(event);
        store.addFirst(notification);

        // Trim oldest entries when we exceed MAX_SIZE
        while (store.size() > MAX_SIZE) {
            store.pollLast();
        }

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("notification").data(notification));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter);
            }
        }

        log.debug("Stored notification id={} for student={} grade={}", 
                  notification.id(), notification.studentId(), notification.grade());
        return notification;
    }

    /** Persists and broadcasts a "session opened" notification. */
    public Notification addFromSessionOpened(ExamSessionOpenedEvent event) {
        Notification notification = Notification.from(event);
        store.addFirst(notification);
        while (store.size() > MAX_SIZE) {
            store.pollLast();
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("notification").data(notification));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter);
            }
        }
        log.info("Stored SESSION_OPENED notification id={} for student={} session={}",
                notification.id(), notification.studentId(), notification.examSessionId());
        return notification;
    }

    /**
     * Returns the last {@code limit} notifications (newest first).
     */
    public List<Notification> getLatest(int limit) {
        return store.stream()
                .limit(Math.max(1, limit))
                .collect(Collectors.toList());
    }

    /**
     * Returns all notifications for a specific student (newest first).
     */
    public List<Notification> getByStudentId(Long studentId) {
        return store.stream()
                .filter(n -> studentId.equals(n.studentId()))
                .collect(Collectors.toList());
    }

    /**
     * Returns the total number of notifications currently stored.
     */
    public int getCount() {
        return store.size();
    }
}
