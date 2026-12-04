package com.ats.feedback;

import java.util.Map;

/**
 * One rule check (no LLM). finding: the sentence the candidate reads. facts: what the LLM may see about it —
 * numbers and skill names from our dictionary only, never text copied from the resume.
 */
public record Check(String id, String label, boolean passed, String finding, Map<String, Object> facts) {
}
