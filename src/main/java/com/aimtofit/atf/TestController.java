package com.aimtofit.atf;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TestController {
    private final JdbcClient jdbc;

    TestController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping(value = "/api/test", produces = MediaType.TEXT_PLAIN_VALUE)
    String test() {
        return jdbc.sql("SELECT 'hello'")
                .query(String.class).single();
    }
}
