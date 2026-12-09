package org.example.java26gruppblabb3.repository;

import java.util.UUID;

public record OrderPhotoRow(UUID id, String objectKey, String fileName, String contentType) {
}
