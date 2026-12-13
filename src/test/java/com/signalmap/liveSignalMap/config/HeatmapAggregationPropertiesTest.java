package com.signalmap.liveSignalMap.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

class HeatmapAggregationPropertiesTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void bindsDefaultAndOverride() {
        contextRunner.run(context -> assertThat(context.getBean(HeatmapAggregationProperties.class)
                .maxInstallationWeight()).isEqualByComparingTo("2"));
        contextRunner.withPropertyValues("app.heatmap.max-installation-weight=1.5")
                .run(context -> assertThat(context.getBean(HeatmapAggregationProperties.class)
                        .maxInstallationWeight()).isEqualByComparingTo("1.5"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0.99"})
    void rejectsCapsBelowOne(String cap) {
        contextRunner.withPropertyValues("app.heatmap.max-installation-weight=" + cap)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(HeatmapAggregationProperties.class)
    static class TestConfig {
    }
}
