package com.ats.classifier;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * The fit math — pure, no I/O:
 *   skill coverage = (coreWeight × core skills present + supporting skills present)
 *                    / (coreWeight × core skills + supporting skills)
 *   role_fit       = skillWeight × coverage + meaningWeight × rescale(similarity)
 * Without a resume vector (its embedding failed) the fit is the skill coverage alone, marked skillsOnly.
 */
@Component
public class RoleClassifier {

    private final ClassifierProperties props;

    public RoleClassifier(ClassifierProperties props) {
        this.props = props;
    }

    /** cosines: role id → raw similarity, or null when the subject has no vector yet. Best first. */
    public List<RoleFit> topFits(List<Archetype> roles, Set<String> skills, Map<String, Double> cosines) {
        return roles.stream()
                .map(role -> fit(role, skills, cosines == null ? null : cosines.get(role.id())))
                .sorted(Comparator.comparingDouble(RoleFit::fit).reversed().thenComparing(RoleFit::roleId))
                .limit(props.top())
                .toList();
    }

    RoleFit fit(Archetype role, Set<String> skills, Double cosine) {
        List<String> matchedCore = role.core().stream().filter(skills::contains).toList();
        List<String> matchedSupporting = role.supporting().stream().filter(skills::contains).toList();
        List<String> missingCore = role.core().stream().filter(skill -> !skills.contains(skill)).toList();
        double coverage = (double) (props.coreWeight() * matchedCore.size() + matchedSupporting.size())
                / (props.coreWeight() * role.core().size() + role.supporting().size());
        double fit = cosine == null
                ? coverage
                : props.skillWeight() * coverage + props.meaningWeight() * rescale(cosine);
        return new RoleFit(role.id(), round(fit), new RoleFit.Evidence(matchedCore, matchedSupporting, missingCore,
                round(coverage), cosine == null ? null : round(cosine), cosine == null));
    }

    /** [cosineLow, cosineHigh] → [0, 1], clamped. */
    double rescale(double cosine) {
        return Math.max(0, Math.min(1, (cosine - props.cosineLow()) / (props.cosineHigh() - props.cosineLow())));
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
