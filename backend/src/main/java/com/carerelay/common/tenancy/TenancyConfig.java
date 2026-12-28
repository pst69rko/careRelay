package com.carerelay.common.tenancy;

import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wraps the auto-configured pool, so every repository, JdbcClient and transaction uses it without knowing. */
@Configuration
class TenancyConfig {
    @Bean
    static BeanPostProcessor tenantDataSourceDecorator() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource ds && !(ds instanceof TenantDataSource) ? new TenantDataSource(ds) : bean;
            }
        };
    }
}
