package com.ats.classifier;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * role_fit = skillWeight × skill coverage + meaningWeight × rescaled similarity.
 * The raw similarity is rescaled from [cosineLow, cosineHigh] to [0, 1]: role descriptions and resumes
 * measured 0.58–0.80 on real data, so unscaled it would add about the same to every role.
 */
@ConfigurationProperties(prefix = "app.classifier")
public record ClassifierProperties(double skillWeight, double meaningWeight, double cosineLow, double cosineHigh,
                                   int coreWeight, int top) {

    public ClassifierProperties {
        if (Math.abs(skillWeight + meaningWeight - 1.0) > 1e-9) {
            throw new IllegalArgumentException("skill-weight + meaning-weight must be 1, got " + (skillWeight + meaningWeight));
        }
        if (cosineHigh <= cosineLow) {
            throw new IllegalArgumentException("cosine-high must be above cosine-low");
        }
        if (coreWeight < 1 || top < 1) {
            throw new IllegalArgumentException("core-weight and top must be at least 1");
        }
    }

    /** The values in application.yml — for tests. */
    static ClassifierProperties defaults() {
        return new ClassifierProperties(0.6, 0.4, 0.55, 0.85, 2, 5);
    }
}
