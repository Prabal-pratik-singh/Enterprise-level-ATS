package com.ats.classifier;

import java.util.List;

/**
 * How well one profile / application fits one role (0..1), and why.
 * JSON evidence: {"matchedCore":[...],"matchedSupporting":[...],"missingCore":[...],
 *                 "skillCoverage":0.65,"similarity":0.752,"skillsOnly":false}
 */
public record RoleFit(String roleId, double fit, Evidence evidence) {

    /** similarity = the raw cosine (null while there is no resume vector — then the fit is skills only). */
    public record Evidence(List<String> matchedCore, List<String> matchedSupporting, List<String> missingCore,
                           double skillCoverage, Double similarity, boolean skillsOnly) {
    }
}
