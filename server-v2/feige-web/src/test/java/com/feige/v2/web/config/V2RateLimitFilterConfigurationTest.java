package com.feige.v2.web.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.web.security.V2RateLimitFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

class V2RateLimitFilterConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(V2RateLimitFilterConfiguration.class);

    @Test
    void disabledRateLimitDoesNotRequireStoreOrRegisterFilter() {
        runner.withPropertyValues("feige.v2.ratelimit.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(FilterRegistrationBean.class);
            assertThat(context).doesNotHaveBean(V2RateLimitFilter.class);
        });
    }
}
