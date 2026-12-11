package com.signalmap.liveSignalMap.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLimitsPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    void defaultsAreBound() {
        contextRunner.run(context -> assertThat(context.getBean(RequestLimitsProperties.class))
                .isEqualTo(new RequestLimitsProperties(8192, 4, 5)));
    }

    @Test
    void configuredValuesReplaceDefaults() {
        contextRunner.withPropertyValues(
                "app.request-limits.measurement-max-body-bytes=1048576",
                "app.request-limits.heatmap-max-concurrent=1",
                "app.request-limits.heatmap-retry-after-seconds=3600"
        ).run(context -> assertThat(context.getBean(RequestLimitsProperties.class))
                .isEqualTo(new RequestLimitsProperties(1_048_576, 1, 3_600)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "measurement-max-body-bytes=0", "measurement-max-body-bytes=1048577",
            "heatmap-max-concurrent=0", "heatmap-max-concurrent=257",
            "heatmap-retry-after-seconds=0", "heatmap-retry-after-seconds=3601"
    })
    void invalidValuesFailStartup(String property) {
        contextRunner.withPropertyValues("app.request-limits." + property)
                .run(context -> assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RequestLimitsProperties.class)
    static class TestConfig {
    }
}
