package org.example.java26gruppblabb3.service;

import org.example.java26gruppblabb3.dto.VerificationApplication;
import org.example.java26gruppblabb3.dto.VerificationStatus;
import org.example.java26gruppblabb3.dto.VerificationSubmission;
import org.example.java26gruppblabb3.exception.OrderConflictException;
import org.example.java26gruppblabb3.exception.OrderNotFoundException;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
public class VerificationService {
    private final JdbcTemplate jdbcTemplate;

    public VerificationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public VerificationStatus getStatus(String username) {
        Optional<VerificationApplication> application = findApplication(username);
        return new VerificationStatus(application.map(item -> item.status().equals("APPROVED")).orElse(false),
                application.orElse(null));
    }

    @Transactional
    public VerificationStatus submit(String username, VerificationSubmission submission) {
        if (submission == null) {
            throw new IllegalArgumentException("Application details are required.");
        }
        String applicantName = requiredName(submission.applicantName());
        String contact = requiredContact(submission.contact());
        String experience = requiredExperience(submission.experience());
        try {
            jdbcTemplate.update("INSERT INTO snow_clearer_verification "
                            + "(username, applicant_name, contact, experience, status, submitted_at) "
                            + "VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    username, applicantName, contact, experience, Timestamp.valueOf(LocalDateTime.now()));
        } catch (DuplicateKeyException exception) {
            throw new OrderConflictException("A verification application has already been submitted.");
        }
        return getStatus(username);
    }

    public List<VerificationApplication> getApplications() {
        return jdbcTemplate.query("SELECT username, applicant_name, contact, experience, status, submitted_at, "
                        + "reviewed_by, reviewed_at FROM snow_clearer_verification ORDER BY submitted_at",
                (resultSet, rowNumber) -> mapApplication(resultSet));
    }

    @Transactional
    public VerificationApplication approve(String username, String reviewer) {
        int updated = jdbcTemplate.update("UPDATE snow_clearer_verification SET status = 'APPROVED', "
                        + "reviewed_by = ?, reviewed_at = ? WHERE username = ? AND status = 'PENDING'",
                reviewer, Timestamp.valueOf(LocalDateTime.now()), username);
        if (updated == 0) {
            if (findApplication(username).isEmpty()) {
                throw new OrderNotFoundException("Verification application not found.");
            }
            throw new OrderConflictException("This verification application has already been reviewed.");
        }
        return findApplication(username).orElseThrow();
    }

    public void requireVerifiedClearer(String username) {
        Integer verified = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM app_user u "
                + "JOIN snow_clearer_verification v ON v.username = u.username "
                + "WHERE u.username = ? AND u.role_name = 'CLEARER' AND v.status = 'APPROVED'",
                Integer.class, username);
        if (verified == null || verified == 0) {
            throw new AccessDeniedException("Only verified snow clearers can claim jobs.");
        }
    }

    private Optional<VerificationApplication> findApplication(String username) {
        List<VerificationApplication> applications = jdbcTemplate.query("SELECT username, applicant_name, contact, "
                        + "experience, status, submitted_at, reviewed_by, reviewed_at "
                        + "FROM snow_clearer_verification WHERE username = ?",
                (resultSet, rowNumber) -> mapApplication(resultSet), username);
        return applications.stream().findFirst();
    }

    private VerificationApplication mapApplication(java.sql.ResultSet resultSet) throws java.sql.SQLException {
        Timestamp reviewedAt = resultSet.getTimestamp("reviewed_at");
        return new VerificationApplication(resultSet.getString("username"), resultSet.getString("applicant_name"),
                resultSet.getString("contact"), resultSet.getString("experience"), resultSet.getString("status"),
                resultSet.getTimestamp("submitted_at").toLocalDateTime(), resultSet.getString("reviewed_by"),
                reviewedAt == null ? null : reviewedAt.toLocalDateTime());
    }

    private String requiredName(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException("Applicant name is required.");
        if (normalized.length() > 100) throw new IllegalArgumentException("Applicant name must be 100 characters or fewer.");
        if (!normalized.matches("[\\p{L}\\p{M} '’\\-]+") || !normalized.matches("(?s).*\\p{L}.*")) {
            throw new IllegalArgumentException("Applicant name must contain a letter and use only letters, spaces, hyphens, or apostrophes.");
        }
        return normalized;
    }

    private String requiredContact(String value) {
        String normalized = value == null ? "" : value.trim();
        String emailPattern = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*@"
                + "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}";
        boolean email = normalized.matches(emailPattern) && normalized.indexOf('@') <= 64;
        boolean phone = normalized.matches("\\+?(?:[0-9]|\\([0-9]+\\))(?:[0-9 -]|\\([0-9]+\\))*")
                && normalized.matches(".*[0-9)]")
                && normalized.replaceAll("[^0-9]", "").length() >= 7
                && normalized.replaceAll("[^0-9]", "").length() <= 15;
        if (normalized.length() > 200 || (!email && !phone)) {
            throw new IllegalArgumentException("Enter a valid email address or phone number (200 characters or fewer).");
        }
        return normalized;
    }

    private String requiredExperience(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException("Describe your snow-clearing experience.");
        if (normalized.length() > 2_000) throw new IllegalArgumentException("Experience details must be 2,000 characters or fewer.");
        return normalized;
    }
}