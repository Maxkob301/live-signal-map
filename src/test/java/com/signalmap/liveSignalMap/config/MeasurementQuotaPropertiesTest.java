package com.signalmap.liveSignalMap.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

class MeasurementQuotaPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void bindsDefaultsAndOverrides() {
        contextRunner.run(context -> assertThat(context.getBean(MeasurementQuotaProperties.class))
                .isEqualTo(new MeasurementQuotaProperties(120, 20)));
        contextRunner.withPropertyValues("app.measurement-quota.daily-limit=1", "app.measurement-quota.minute-limit=10000")
                .run(context -> assertThat(context.getBean(MeasurementQuotaProperties.class))
                        .isEqualTo(new MeasurementQuotaProperties(1, 10_000)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"daily-limit=0", "daily-limit=10001", "minute-limit=0", "minute-limit=10001"})
    void invalidValuesFailStartup(String property) {
        contextRunner.withPropertyValues("app.measurement-quota." + property)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MeasurementQuotaProperties.class)
    static class TestConfig {
    }
}
