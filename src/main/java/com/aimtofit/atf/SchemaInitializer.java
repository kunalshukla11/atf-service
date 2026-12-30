package com.aimtofit.atf;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

@Component
class SchemaInitializer implements BeanPostProcessor {
    private final String schemaName;

    SchemaInitializer(@Value("${spring.liquibase.default-schema}") String schemaName) {
        this.schemaName = schemaName;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource) {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA IF NOT EXISTS " + statement.enquoteIdentifier(schemaName, true));
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to initialize the atf_service schema", exception);
            }
        }
        return bean;
    }
}
