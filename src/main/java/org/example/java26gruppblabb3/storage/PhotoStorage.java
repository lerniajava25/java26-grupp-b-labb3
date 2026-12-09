package org.example.java26gruppblabb3.storage;

public interface PhotoStorage {
    void put(String key, String contentType, byte[] bytes);

    byte[] get(String key);

    void delete(String key);
}
