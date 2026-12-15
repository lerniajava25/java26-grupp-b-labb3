package org.example.java26gruppblabb3;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class TestUserSeeder implements ApplicationRunner {
    static final String USER_USERNAME = "snowuser";
    static final String USER_PASSWORD = "snowuser-demo";
    static final String CLEARER_USERNAME = "snowclearer";
    static final String CLEARER_PASSWORD = "snowclearer-demo";
    static final String ADMIN_USERNAME = "snowadmin";
    static final String ADMIN_PASSWORD = "snowadmin-demo";

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    public TestUserSeeder(JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedUsers();
    }

    void seedUsers() {
        seedUser(USER_USERNAME, USER_PASSWORD, "USER");
        seedUser(CLEARER_USERNAME, CLEARER_PASSWORD, "CLEARER");
        seedUser(ADMIN_USERNAME, ADMIN_PASSWORD, "ADMIN");
    }

    private void seedUser(String username, String password, String role) {
        Integer existingUsers = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE username = ?", Integer.class, username);
        if (existingUsers == null || existingUsers == 0) {
            jdbcTemplate.update("INSERT INTO app_user (username, password_hash, role_name) VALUES (?, ?, ?)",
                    username, passwordEncoder.encode(password), role);
        }
    }
}
