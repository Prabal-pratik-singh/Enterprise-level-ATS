package com.ats.api;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Registry of open SSE connections, grouped by job. A job page opens one long-lived HTTP response for
 * its job; the All candidates page opens ONE for every job (a browser allows only 6 connections to a
 * site, so a stream per job — 12 jobs — starved the page's own requests). We push a "candidate" event
 * whenever the matcher scores someone. Dead connections are dropped on failed sends; a heartbeat
 * comment every 25s keeps proxies from closing idle streams.
 */
@Component
public class SseHub {

    private static final Logger log = LoggerFactory.getLogger(SseHub.class);

    /** What the all-jobs stream sends: the same row a job page gets, plus which job it belongs to. */
    public record JobCandidate(UUID jobId, Object candidate) {
    }

    private final Map<UUID, List<SseEmitter>> emittersByJob = new ConcurrentHashMap<>();
    private final List<SseEmitter> allJobs = new CopyOnWriteArrayList<>();

    public SseEmitter register(UUID jobId) {
        return track(emittersByJob.computeIfAbsent(jobId, k -> new CopyOnWriteArrayList<>()));
    }

    /** One stream for the candidates of every job (the All candidates page). */
    public SseEmitter registerAllJobs() {
        return track(allJobs);
    }

    private static SseEmitter track(List<SseEmitter> list) {
        SseEmitter emitter = new SseEmitter(0L); // 0 = no server-side timeout; client reconnects anyway
        list.add(emitter);
        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(e -> list.remove(emitter));
        return emitter;
    }

    /** Push one scored candidate to everyone watching this job; returns how many streams got it. */
    public int push(UUID jobId, Object payload) {
        List<SseEmitter> list = emittersByJob.getOrDefault(jobId, List.of());
        int sent = send(list, payload) + send(allJobs, new JobCandidate(jobId, payload));
        if (sent > 0) {
            log.info("pushed SSE update to {} watcher(s) of job {}", sent, jobId);
        }
        return sent;
    }

    private static int send(List<SseEmitter> list, Object data) {
        int sent = 0;
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("candidate").data(data));
                sent++;
            } catch (IOException | IllegalStateException e) {
                list.remove(emitter); // browser tab closed — forget it
            }
        }
        return sent;
    }

    /** Comment line (not an event) — keeps idle connections alive through proxies. */
    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        emittersByJob.values().forEach(SseHub::beat);
        beat(allJobs);
    }

    private static void beat(List<SseEmitter> list) {
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException e) {
                list.remove(emitter);
            }
        }
    }
}
