package com.ats.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "jobs")
public class Job {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String title;

    private String description;

    /** Structured requirements: must_have[], nice_to_have[], min_exp_months, fresher_friendly, weights. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private String requirements;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private String status;     // OPEN | CLOSED (V14) — candidates only ever see OPEN jobs

    private String location;   // e.g. "Bengaluru", "Remote" (V14); optional

    /** A recruiter-created job. requirements = the JSON the matcher reads (must_have, nice_to_have, ...). */
    public Job(String title, String description, String requirementsJson) {
        this(title, description, requirementsJson, null);
    }

    public Job(String title, String description, String requirementsJson, String location) {
        this.id = UUID.randomUUID();
        this.title = title;
        this.description = description;
        this.requirements = requirementsJson;
        this.location = location;
        this.status = "OPEN";   // JPA writes every column on insert — never leave it null
        this.createdAt = Instant.now();
    }

    public boolean isOpen() {
        return "OPEN".equals(status);
    }

    public String getStatus() {
        return status;
    }

    public String getLocation() {
        return location;
    }

    protected Job() {
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getRequirements() {
        return requirements;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
