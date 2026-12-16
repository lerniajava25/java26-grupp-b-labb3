package org.example.java26gruppblabb3.controller;

import org.example.java26gruppblabb3.dto.VerificationApplication;
import org.example.java26gruppblabb3.dto.VerificationStatus;
import org.example.java26gruppblabb3.dto.VerificationSubmission;
import org.example.java26gruppblabb3.service.VerificationService;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class VerificationController {
    private final VerificationService verificationService;

    public VerificationController(VerificationService verificationService) {
        this.verificationService = verificationService;
    }

    @GetMapping("/api/clearer/verification")
    public VerificationStatus getOwnVerification(Authentication authentication) {
        return verificationService.getStatus(authentication.getName());
    }

    @PostMapping("/api/clearer/verification")
    @ResponseStatus(HttpStatus.CREATED)
    public VerificationStatus submitApplication(@RequestBody VerificationSubmission submission,
                                                Authentication authentication) {
        return verificationService.submit(authentication.getName(), submission);
    }

    @GetMapping("/api/admin/verification-applications")
    public List<VerificationApplication> getApplications() {
        return verificationService.getApplications();
    }

    @PostMapping("/api/admin/verification-applications/{username}/approve")
    public VerificationApplication approveApplication(@PathVariable String username, Authentication authentication) {
        return verificationService.approve(username, authentication.getName());
    }
}