package com.ats.feedback;

/** One of the profile's top roles from the classifier (C3): {"roleId":"backend","role":"Backend Engineer","fitPercent":42}. */
public record RoleFact(String roleId, String role, int fitPercent) {
}
