package com.ats.feedback;

import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.ats.events.EventEnvelope;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * profile.classified → a feedback report for the profile's current resume version: top matches with gaps,
 * the rule checks, written suggestions (facts only, at most FEEDBACK_DAILY_CAP a day) and the change since
 * the previous version's report. One report per resume version: a profile edit is classified too, but finds
 * its version's report already made — so editing never spends LLM calls. The LLM call runs outside any
 * database transaction, and a redelivered event changes nothing (the insert ignores a second report).
 */
@Component
public class ProfileClassifiedConsumer {

    private static final Logger log = LoggerFactory.getLogger(ProfileClassifiedConsumer.class);

    private final ObjectMapper mapper;
    private final ProfileInputs inputs;
    private final FeedbackReports reports;
    private final MatchFeedback matchFeedback;
    private final QualityChecks qualityChecks;
    private final SuggestionWriter writer;
    private final FeedbackProperties props;

    public ProfileClassifiedConsumer(ObjectMapper mapper, ProfileInputs inputs, FeedbackReports reports,
                                     MatchFeedback matchFeedback, QualityChecks qualityChecks, SuggestionWriter writer,
                                     FeedbackProperties props) {
        this.mapper = mapper;
        this.inputs = inputs;
        this.reports = reports;
        this.matchFeedback = matchFeedback;
        this.qualityChecks = qualityChecks;
        this.writer = writer;
        this.props = props;
    }

    @KafkaListener(topics = Topics.PROFILE_CLASSIFIED, groupId = "feedback")
    public void handle(String message) throws Exception {
        EventEnvelope event = mapper.readValue(message, EventEnvelope.class);
        if (event.subjectId() == null) {
            return;
        }
        YearMonth now = YearMonth.now();
        ProfileInputs.Inputs in = inputs.load(event.subjectId(), now).orElse(null);
        if (in == null) {
            log.warn("profile.classified for account {} but no read profile — no report", event.subjectId());
            return;
        }
        if (reports.exists(in.userId(), in.version())) {
            log.info("account {} v{} already has its report — a profile edit makes no new one", in.userId(), in.version());
            return;
        }
        List<MatchFeedback.Match> matches = matchFeedback.top(in.effective(), now);
        List<Check> checks = qualityChecks.run(in.effective(), in.extracted(), in.resumeText(), now);
        SuggestionWriter.Suggestions suggestions = reports.llmSuggestionsToday(in.userId()) >= props.dailyCap()
                ? SuggestionWriter.Suggestions.dailyCap()
                : writer.write(matches, checks, in.roles());
        ReportDelta.Delta delta = ReportDelta.between(reports.previous(in.userId(), in.version()).orElse(null),
                in.roles(), matches, checks);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("resumeVersion", in.version());
        report.put("matches", matches);
        report.put("checks", Map.of(
                "passed", checks.stream().filter(Check::passed).count(),
                "total", checks.size(),
                "items", checks.stream().map(check -> Map.of("id", check.id(), "label", check.label(),
                        "passed", check.passed(), "finding", check.finding())).toList()));
        report.put("roles", in.roles());
        report.put("suggestions", suggestions);
        report.put("delta", delta);
        if (reports.save(in.userId(), in.version(), mapper.writeValueAsString(report))) {
            log.info("feedback report for account {} v{}: {} of {} checks passed, suggestions {}, delta {}",
                    in.userId(), in.version(), checks.stream().filter(Check::passed).count(), checks.size(),
                    suggestions.source(), delta.positive() ? "positive" : delta.previousVersion() == null ? "first report" : "not positive");
        }
    }
}
