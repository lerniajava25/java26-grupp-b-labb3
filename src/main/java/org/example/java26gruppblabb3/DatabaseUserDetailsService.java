package org.example.java26gruppblabb3;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class DatabaseUserDetailsService implements UserDetailsService {
    private final JdbcTemplate jdbcTemplate;

    public DatabaseUserDetailsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT username, password_hash, role_name FROM app_user WHERE username = ?",
                    (resultSet, rowNumber) -> User.withUsername(resultSet.getString("username"))
                            .password(resultSet.getString("password_hash"))
                            .roles(resultSet.getString("role_name"))
                            .build(),
                    username);
        } catch (EmptyResultDataAccessException exception) {
            throw new UsernameNotFoundException("User not found.", exception);
        }
    }
}
