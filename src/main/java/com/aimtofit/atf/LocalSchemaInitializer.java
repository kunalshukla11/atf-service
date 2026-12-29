package com.aimtofit.atf;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!oci")
class LocalSchemaInitializer implements BeanPostProcessor {
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource) {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA IF NOT EXISTS atf");
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to initialize the local ATF schema", exception);
            }
        }
        return bean;
    }
}
