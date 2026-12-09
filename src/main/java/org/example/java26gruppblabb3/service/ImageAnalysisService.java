package org.example.java26gruppblabb3.service;

public interface ImageAnalysisService {
    enum Result { SNOW_PRESENT, SNOW_ABSENT, UNCERTAIN }

    Result analyze(String contentType, byte[] bytes);
}