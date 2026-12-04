package com.ats.feedback;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ats.taxonomy.SkillTaxonomy;
import com.ats.util.Dates;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * The quality rules — plain code, no LLM, so every finding is a fact anyone can recheck:
 * main sections, links, quantified achievements, length, gaps between roles, skills never shown in a
 * role or project, and skills only on the profile (the candidate's own fixes) but not in the file.
 */
@Component
public class QualityChecks {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern YEAR = Pattern.compile("(19[5-9]\\d|20[0-3]\\d)");
    private static final Pattern LINE_BREAK = Pattern.compile("(?<=[.;!])\\s+|\\n|•|·");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private final FeedbackProperties props;
    private final SkillTaxonomy taxonomy;

    public QualityChecks(FeedbackProperties props, SkillTaxonomy taxonomy) {
        this.props = props;
        this.taxonomy = taxonomy;
    }

    /** effective: the profile with the candidate's fixes; extracted: as read from the file; text: the file's text. */
    public List<Check> run(JsonNode effective, JsonNode extracted, String resumeText, YearMonth now) {
        return List.of(sections(effective), links(resumeText), quantified(effective), length(resumeText),
                gaps(effective, now), unusedSkills(effective), profileOnlySkills(effective, extracted));
    }

    Check sections(JsonNode profile) {
        List<String> missing = new ArrayList<>();
        if (profile.path("experience").isEmpty() && profile.path("projects").isEmpty()) {
            missing.add("experience or projects");
        }
        if (profile.path("education").isEmpty()) {
            missing.add("education");
        }
        if (profile.path("skills").isEmpty()) {
            missing.add("skills");
        }
        List<String> couldAdd = new ArrayList<>();
        if (profile.path("summary").asText("").isBlank()) {
            couldAdd.add("a summary");
        }
        if (profile.path("projects").isEmpty()) {
            couldAdd.add("projects");
        }
        boolean passed = missing.isEmpty();
        String finding = !passed ? "Missing: " + String.join(", ", missing) + "."
                : couldAdd.isEmpty() ? "All the main sections are there."
                : "The main sections are there; consider adding " + String.join(" and ", couldAdd) + ".";
        return new Check("sections", "Main sections", passed, finding, facts("missing", missing, "could_add", couldAdd));
    }

    Check links(String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        Set<String> found = new LinkedHashSet<>();
        if (lower.contains("linkedin.com")) {
            found.add("LinkedIn");
        }
        if (lower.contains("github.com")) {
            found.add("GitHub");
        }
        if (lower.contains("gitlab.com")) {
            found.add("GitLab");
        }
        if (found.isEmpty() && (lower.contains("http://") || lower.contains("https://") || lower.contains("www."))) {
            found.add("a website");
        }
        boolean passed = !found.isEmpty();
        String finding = passed ? "Links found: " + String.join(", ", found) + "."
                : "No LinkedIn, GitHub or portfolio link in your resume.";
        return new Check("links", "Profile links", passed, finding, facts("links_found", found.size()));
    }

    Check quantified(JsonNode profile) {
        List<String> lines = achievementLines(profile);
        long withNumbers = lines.stream().filter(QualityChecks::hasMeasure).count();
        boolean passed = withNumbers >= props.minQuantified();
        String finding = withNumbers + " of " + lines.size() + " achievement lines have a number in them"
                + (passed ? "." : " — aim for " + props.minQuantified() + " or more (%, users, time saved, money).");
        return new Check("quantified", "Numbers in achievements", passed, finding,
                facts("lines", lines.size(), "with_numbers", withNumbers, "aim", props.minQuantified()));
    }

    Check length(String text) {
        int words = text == null || text.isBlank() ? 0 : text.trim().split("\\s+").length;
        boolean passed = words >= props.minWords() && words <= props.maxWords();
        String finding = words < props.minWords()
                ? words + " words — short; aim for " + props.minWords() + "–" + props.maxWords() + " with what you built and its effect."
                : words > props.maxWords()
                ? words + " words — long; aim for " + props.minWords() + "–" + props.maxWords() + " and keep the strongest points."
                : words + " words — a good length.";
        return new Check("length", "Length", passed, finding,
                facts("words", words, "min", props.minWords(), "max", props.maxWords()));
    }

    Check gaps(JsonNode profile, YearMonth now) {
        record Role(YearMonth start, YearMonth end) {
        }
        List<Role> roles = new ArrayList<>();
        for (JsonNode job : profile.path("experience")) {
            YearMonth start = Dates.parseYearMonth(job.path("start_date").asText(null)).orElse(null);
            if (start == null) {
                continue;
            }
            YearMonth end = job.path("current").asBoolean(false) ? now
                    : Dates.parseYearMonth(job.path("end_date").asText(null)).orElse(now);
            roles.add(new Role(start, end.isBefore(start) ? start : end));
        }
        roles.sort(Comparator.comparing(Role::start));
        List<String> found = new ArrayList<>();
        long longest = 0;
        YearMonth coveredUntil = null;
        for (Role role : roles) {
            if (coveredUntil != null) {
                long months = ChronoUnit.MONTHS.between(coveredUntil, role.start()) - 1;   // months with no role
                if (months > props.maxGapMonths()) {
                    found.add(MONTH.format(coveredUntil.plusMonths(1)) + " – " + MONTH.format(role.start().minusMonths(1))
                            + " (" + months + " months)");
                    longest = Math.max(longest, months);
                }
            }
            coveredUntil = coveredUntil == null || role.end().isAfter(coveredUntil) ? role.end() : coveredUntil;
        }
        boolean passed = found.isEmpty();
        String finding = passed ? "No long gaps between roles."
                : (found.size() == 1 ? "A gap" : found.size() + " gaps") + " with no explanation: " + String.join(", ", found)
                + " — one line about it helps.";
        return new Check("gaps", "Gaps between roles", passed, finding,
                facts("gaps", found.size(), "longest_months", longest, "allowed_months", props.maxGapMonths()));
    }

    Check unusedSkills(JsonNode profile) {
        StringBuilder shown = new StringBuilder();
        for (JsonNode job : profile.path("experience")) {
            shown.append(job.path("title").asText("")).append(' ').append(job.path("description").asText("")).append('\n');
        }
        for (JsonNode project : profile.path("projects")) {
            shown.append(project.path("name").asText("")).append(' ').append(project.path("description").asText("")).append('\n');
        }
        String text = shown.toString().toLowerCase(Locale.ROOT);
        Set<String> spelledAnyWay = dictionarySkillsIn(text);   // "Spring Boot", "springboot" → spring-boot
        List<String> unused = skillsOf(profile).stream()
                .filter(skill -> !spelledAnyWay.contains(skill) && !mentioned(text, skill)).toList();
        boolean passed = unused.size() <= props.maxUnusedSkills();
        String finding = unused.isEmpty() ? "Every skill you list shows up in a role or project."
                : unused.size() + " skill(s) listed but never shown in a role or project: "
                + String.join(", ", unused.subList(0, Math.min(8, unused.size())))
                + (passed ? "." : " — show where you used them, or drop them.");
        return new Check("unused_skills", "Skills backed by experience", passed, finding,
                facts("unused", unused.size(), "named", known(unused), "allowed", props.maxUnusedSkills()));
    }

    Check profileOnlySkills(JsonNode effective, JsonNode extracted) {
        Set<String> inFile = new LinkedHashSet<>(skillsOf(extracted));
        List<String> added = skillsOf(effective).stream().filter(skill -> !inFile.contains(skill)).sorted().toList();
        boolean passed = added.isEmpty();
        String finding = passed ? "Your resume file has every skill on your profile."
                : "On your profile but not in your resume file: " + String.join(", ", added)
                + " — recruiters score the file, so add them there.";
        return new Check("profile_only", "Profile edits in the file", passed, finding,
                facts("count", added.size(), "named", known(added)));
    }

    /** Sentences and bullet points of the roles and projects — where achievements are written. */
    static List<String> achievementLines(JsonNode profile) {
        List<String> lines = new ArrayList<>();
        for (String field : List.of("experience", "projects")) {
            for (JsonNode item : profile.path(field)) {
                for (String line : LINE_BREAK.split(item.path("description").asText(""))) {
                    if (line.trim().length() >= 15) {
                        lines.add(line.trim());
                    }
                }
            }
        }
        return lines;
    }

    /** A number that measures something — "40%", "3x", "1,200 users" — not a year like 2021. */
    static boolean hasMeasure(String line) {
        Matcher m = NUMBER.matcher(line);
        while (m.find()) {
            if (!YEAR.matcher(m.group()).matches()) {
                return true;
            }
        }
        return false;
    }

    /** Every dictionary skill named in the text in any spelling it knows — word runs of 1 to 3 words. */
    Set<String> dictionarySkillsIn(String text) {
        List<String> words = new ArrayList<>();
        for (String word : text.split("[\\s,;:()\\[\\]{}|\"'!?]+")) {
            String trimmed = word.endsWith(".") ? word.substring(0, word.length() - 1) : word;   // "Kafka." but "node.js"
            if (!trimmed.isEmpty()) {
                words.add(trimmed);
            }
        }
        Set<String> found = new LinkedHashSet<>();
        for (int i = 0; i < words.size(); i++) {
            for (int n = 1; n <= 3 && i + n <= words.size(); n++) {
                taxonomy.canonical(String.join(" ", words.subList(i, i + n))).ifPresent(found::add);
            }
        }
        return found;
    }

    /** Whole-word match, so "c" does not match every word with a c in it and "c++" is matched literally. */
    static boolean mentioned(String lowerText, String skill) {
        return Pattern.compile("(?<![a-z0-9+#])" + Pattern.quote(skill) + "(?![a-z0-9+#])").matcher(lowerText).find();
    }

    static List<String> skillsOf(JsonNode profile) {
        List<String> skills = new ArrayList<>();
        profile.path("skills").forEach(skill -> {
            String name = skill.asText("").trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty() && !skills.contains(name)) {
                skills.add(name);
            }
        });
        return skills;
    }

    /** Only names our dictionary knows may reach the LLM — free text from a resume never does. */
    List<String> known(List<String> skills) {
        return skills.stream().filter(skill -> taxonomy.canonical(skill).map(skill::equals).orElse(false)).toList();
    }

    private static Map<String, Object> facts(Object... keysAndValues) {
        Map<String, Object> facts = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            facts.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return facts;
    }
}
