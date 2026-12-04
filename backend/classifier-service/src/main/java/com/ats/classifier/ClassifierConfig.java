package com.ats.classifier;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ClassifierProperties.class)
public class ClassifierConfig {
}
