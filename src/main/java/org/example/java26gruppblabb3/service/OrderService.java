package org.example.java26gruppblabb3.service;

import org.example.java26gruppblabb3.dto.GeoPoint;
import org.example.java26gruppblabb3.dto.OrderDetails;
import org.example.java26gruppblabb3.dto.OrderSummary;
import org.example.java26gruppblabb3.dto.OrderUpdateRequest;
import org.example.java26gruppblabb3.dto.PhotoDetails;
import org.example.java26gruppblabb3.dto.PhotoUpload;
import org.example.java26gruppblabb3.exception.OrderConflictException;
import org.example.java26gruppblabb3.exception.OrderNotFoundException;
import org.example.java26gruppblabb3.exception.PhotoStorageException;
import org.example.java26gruppblabb3.repository.OrderPhotoRow;
import org.example.java26gruppblabb3.repository.OrderRepository;
import org.example.java26gruppblabb3.repository.OrderRow;
import org.example.java26gruppblabb3.storage.PhotoStorage;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class OrderService {
    private static final int MAX_PHOTOS = 5;
    private static final int MAX_PHOTO_BYTES = 10 * 1024 * 1024;
    private static final long MAX_TOTAL_PHOTO_BYTES = 50L * 1024 * 1024;
    private static final int MAX_IMAGE_DIMENSION = 12_000;
    private static final long MAX_IMAGE_PIXELS = 40_000_000L;
    private static final TypeReference<List<GeoPoint>> BOUNDARY_TYPE = new TypeReference<>() {
    };

    private final OrderRepository repository;
    private final PhotoStorage photoStorage;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;
    private final ImageAnalysisService imageAnalysis;
    private final boolean analysisEnabled;

    public OrderService(OrderRepository repository, PhotoStorage photoStorage, ObjectMapper objectMapper,
                        PlatformTransactionManager transactionManager, ImageAnalysisService imageAnalysis,
                        @Value("${snowclear.image-analysis.enabled:false}") boolean analysisEnabled) {
        this.repository = repository;
        this.photoStorage = photoStorage;
        this.objectMapper = objectMapper;
        this.transactions = new TransactionTemplate(transactionManager);
        this.imageAnalysis = imageAnalysis;
        this.analysisEnabled = analysisEnabled;
    }

    public List<OrderSummary> getOrders(String username, boolean clearer) {
        return clearer ? repository.findOpenOrders() : repository.findOrdersCreatedBy(username);
    }

    public OrderDetails getOrder(UUID id, String username, boolean clearer) {
        return toDetails(findAccessibleOrder(id, username, clearer), username);
    }

    public OrderDetails createOrder(
            String createdBy,
            String customerName,
            String customerContact,
            String address,
            String notes,
            List<GeoPoint> boundary,
            List<PhotoUpload> photos
    ) {
        String normalizedCustomerName = requiredName(customerName, "Customer name");
        String normalizedCustomerContact = requiredContact(customerContact);
        String normalizedAddress = requiredText(address, "Address", 200);
        String normalizedNotes = optionalText(notes, "Notes", 2_000);
        PolygonValidator.validate(boundary);
        List<ValidatedPhoto> validPhotos = validatePhotos(photos);

        if (analysisEnabled) {
            for (ValidatedPhoto photo : validPhotos) {
                ImageAnalysisService.Result result = imageAnalysis.analyze(photo.contentType(), photo.bytes());
                if (result == ImageAnalysisService.Result.SNOW_ABSENT) {
                    throw new IllegalArgumentException("The image does not show snow relevant to snow clearing. Please choose another image.");
                }
                if (result == ImageAnalysisService.Result.UNCERTAIN) {
                    throw new IllegalArgumentException("Snow could not be determined. Please provide a clearer image.");
                }
                if (result != ImageAnalysisService.Result.SNOW_PRESENT) {
                    throw new GeminiService.GeminiException("Image analysis returned an invalid response.");
                }
            }
        }

        String boundaryJson;
        try {
            boundaryJson = objectMapper.writeValueAsString(boundary);
        } catch (JacksonException _) {
            throw new IllegalArgumentException("The selected area could not be saved.");
        }

        UUID orderId = UUID.randomUUID();
        List<String> uploadedKeys = new ArrayList<>();
        try {
            return transactions.execute(status -> {
                for (ValidatedPhoto photo : validPhotos) {
                    String key = "orders/" + orderId + "/" + UUID.randomUUID();
                    try {
                        photoStorage.put(key, photo.contentType(), photo.bytes());
                    } catch (RuntimeException exception) {
                        throw new PhotoStorageException("Photo storage is unavailable. Check Garage settings and bucket.", exception);
                    }
                    uploadedKeys.add(key);
                    photo.objectKey(key);
                }

                repository.insertOrder(orderId, createdBy, normalizedCustomerName, normalizedCustomerContact,
                        normalizedAddress, normalizedNotes, boundaryJson, LocalDateTime.now());
                for (ValidatedPhoto photo : validPhotos) {
                    repository.insertPhoto(photo.id(), orderId, photo.objectKey(), photo.fileName(), photo.contentType());
                }
                return getOrder(orderId, createdBy, false);
            });
        } catch (RuntimeException exception) {
            for (String key : uploadedKeys) {
                try {
                    photoStorage.delete(key);
                } catch (RuntimeException _) {
                    // Keep the original creation failure; the object key is otherwise not exposed.
                }
            }
            throw exception;
        }
    }

    @Transactional
    public OrderDetails claimOrder(UUID orderId, String username, String clearerName, String clearerContact) {
        String normalizedName = requiredName(clearerName, "Clearer name");
        String normalizedContact = requiredContact(clearerContact);
        if (repository.claim(orderId, normalizedName, normalizedContact) == 0) {
            if (repository.findOrder(orderId).isEmpty()) {
                throw new OrderNotFoundException("Order not found.");
            }
            throw new OrderConflictException("This order has already been claimed.");
        }
        return toDetails(findOrder(orderId), username);
    }

    public OrderDetails updateOrder(UUID orderId, String username, OrderUpdateRequest request) {
        requireManageableOrder(orderId, username);
        String customerName = requiredName(request.customerName(), "Customer name");
        String customerContact = requiredContact(request.customerContact());
        String address = requiredText(request.address(), "Address", 200);
        String notes = optionalText(request.notes(), "Notes", 2_000);
        PolygonValidator.validate(request.boundary());
        String boundaryJson;
        try {
            boundaryJson = objectMapper.writeValueAsString(request.boundary());
        } catch (JacksonException _) {
            throw new IllegalArgumentException("The selected area could not be saved.");
        }
        if (repository.updateOrder(orderId, username, customerName, customerContact, address, notes, boundaryJson) == 0) {
            requireManageableOrder(orderId, username);
            throw new OrderConflictException("The job could not be updated. Refresh and try again.");
        }
        return toDetails(findOrder(orderId), username);
    }

    public void deleteOrder(UUID orderId, String username) {
        requireManageableOrder(orderId, username);
        List<OrderPhotoRow> photos = repository.findPhotos(orderId);
        if (repository.deleteOrder(orderId, username) == 0) {
            requireManageableOrder(orderId, username);
            throw new OrderConflictException("The job could not be deleted. Refresh and try again.");
        }
        RuntimeException deletionFailure = null;
        for (OrderPhotoRow photo : photos) {
            try {
                photoStorage.delete(photo.objectKey());
            } catch (RuntimeException exception) {
                if (deletionFailure == null) {
                    deletionFailure = exception;
                } else {
                    deletionFailure.addSuppressed(exception);
                }
            }
        }
        if (deletionFailure != null) {
            throw new PhotoStorageException("The job was deleted, but one or more photos could not be removed from storage.",
                    deletionFailure);
        }
    }

    public byte[] getPhoto(UUID orderId, UUID photoId, String username, boolean clearer) {
        findAccessibleOrder(orderId, username, clearer);
        OrderPhotoRow photo = repository.findPhoto(orderId, photoId)
                .orElseThrow(() -> new OrderNotFoundException("Photo not found."));
        try {
            return photoStorage.get(photo.objectKey());
        } catch (RuntimeException exception) {
            throw new PhotoStorageException("Photo storage is unavailable. Check Garage settings and bucket.", exception);
        }
    }

    public String getPhotoContentType(UUID orderId, UUID photoId, String username, boolean clearer) {
        findAccessibleOrder(orderId, username, clearer);
        return repository.findPhoto(orderId, photoId)
                .orElseThrow(() -> new OrderNotFoundException("Photo not found."))
                .contentType();
    }

    private OrderRow findOrder(UUID id) {
        return repository.findOrder(id).orElseThrow(() -> new OrderNotFoundException("Order not found."));
    }

    private OrderRow findAccessibleOrder(UUID id, String username, boolean clearer) {
        OrderRow order = findOrder(id);
        if (!clearer && !username.equals(order.createdBy())) {
            throw new OrderNotFoundException("Order not found.");
        }
        return order;
    }

    private OrderRow requireManageableOrder(UUID id, String username) {
        OrderRow order = findOrder(id);
        if (!username.equals(order.createdBy())) {
            throw new OrderNotFoundException("Order not found.");
        }
        if (!"OPEN".equals(order.status())) {
            throw new OrderConflictException("Only open, unclaimed jobs can be edited or deleted.");
        }
        return order;
    }

    private OrderDetails toDetails(OrderRow row, String username) {
        List<GeoPoint> boundary;
        try {
            boundary = objectMapper.readValue(row.boundaryJson(), BOUNDARY_TYPE);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Saved area geometry is unreadable.", exception);
        }
        List<PhotoDetails> photos = repository.findPhotos(row.id()).stream()
                .map(photo -> new PhotoDetails(photo.id(), photo.fileName(), photo.contentType(),
                        "/api/orders/" + row.id() + "/photos/" + photo.id()))
                .toList();
        return new OrderDetails(row.id(), row.customerName(), row.customerContact(), row.address(), row.notes(),
                boundary, row.status(), row.clearerName(), row.clearerContact(), row.createdAt(), photos,
                username.equals(row.createdBy()) && "OPEN".equals(row.status()));
    }

    private List<ValidatedPhoto> validatePhotos(List<PhotoUpload> photos) {
        if (photos == null || photos.isEmpty()) {
            return List.of();
        }
        if (photos.size() > MAX_PHOTOS) {
            throw new IllegalArgumentException("Upload no more than five photos.");
        }

        long totalBytes = 0;
        List<ValidatedPhoto> validated = new ArrayList<>();
        for (PhotoUpload photo : photos) {
            if (photo == null || photo.bytes() == null || photo.bytes().length == 0) {
                throw new IllegalArgumentException("Uploaded photos cannot be empty.");
            }
            if (photo.bytes().length > MAX_PHOTO_BYTES) {
                throw new IllegalArgumentException("Each photo must be 10 MB or smaller.");
            }
            totalBytes += photo.bytes().length;
            if (totalBytes > MAX_TOTAL_PHOTO_BYTES) {
                throw new IllegalArgumentException("The combined photo upload must be 50 MB or smaller.");
            }
            String detectedType = detectImageType(photo.bytes());
            String declaredType = photo.contentType() == null ? "" : photo.contentType().toLowerCase(Locale.ROOT);
            if (!detectedType.equals(declaredType)) {
                throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
            }
            validated.add(new ValidatedPhoto(UUID.randomUUID(), safeFileName(photo.fileName()), detectedType, photo.bytes()));
        }
        return validated;
    }

    private String detectImageType(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String contentType = switch (format) {
                    case "jpg", "jpeg" -> "image/jpeg";
                    case "png" -> "image/png";
                    case "gif" -> "image/gif";
                    default -> throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
                };
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
                        || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IllegalArgumentException("Photo dimensions are too large.");
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null) {
                    throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
                }
                return contentType;
            } finally {
                reader.dispose();
            }
        } catch (IOException _) {
            throw new IllegalArgumentException("Photos must be valid JPEG, PNG, or GIF images.");
        }
    }

    private String safeFileName(String fileName) {
        String normalized = fileName == null ? "photo" : fileName.replace('\\', '/');
        int separator = normalized.lastIndexOf('/');
        normalized = normalized.substring(separator + 1).replaceAll("[\\p{Cntrl}]", "_").trim();
        if (normalized.isEmpty()) {
            return "photo";
        }
        return normalized.length() > 200 ? normalized.substring(normalized.length() - 200) : normalized;
    }

    private String requiredName(String value, String label) {
        String normalized = value == null ? "" : value.replaceAll("(?U)^[\\s\\uFEFF]+|[\\s\\uFEFF]+$", "");
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(label + " is required.");
        }
        if (normalized.length() > 100) {
            throw new IllegalArgumentException(label + " must be 100 characters or fewer.");
        }
        if (!normalized.matches("[\\p{L}\\p{M} '’\\-]+") || !normalized.matches("(?s).*\\p{L}.*")) {
            throw new IllegalArgumentException(label + " must contain a letter and use only letters, spaces, hyphens, or apostrophes.");
        }
        return normalized;
    }

    private String requiredContact(String value) {
        String normalized = value == null ? "" : value.replaceAll(
                "^[\\x09-\\x0D\\x20\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+"
                        + "|[\\x09-\\x0D\\x20\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+$", "");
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

    private String requiredText(String value, String label, int maxLength) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(label + " is required.");
        }
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(label + " must be " + maxLength + " characters or fewer.");
        }
        return normalized;
    }

    private String optionalText(String value, String label, int maxLength) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(label + " must be " + maxLength + " characters or fewer.");
        }
        return normalized;
    }

    private static final class ValidatedPhoto {
        private final UUID id;
        private final String fileName;
        private final String contentType;
        private final byte[] bytes;
        private String objectKey;

        private ValidatedPhoto(UUID id, String fileName, String contentType, byte[] bytes) {
            this.id = id;
            this.fileName = fileName;
            this.contentType = contentType;
            this.bytes = bytes;
        }

        private UUID id() {
            return id;
        }

        private String fileName() {
            return fileName;
        }

        private String contentType() {
            return contentType;
        }

        private byte[] bytes() {
            return bytes;
        }

        private String objectKey() {
            return objectKey;
        }

        private void objectKey(String objectKey) {
            this.objectKey = objectKey;
        }
    }
}
