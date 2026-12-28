package com.carerelay.documents;

import java.util.Arrays;
import java.util.Optional;

/**
 * The files a report may be. The kind is read from the first bytes, never from the name or from what the browser says:
 * both are written by whoever sends the file.
 */
enum FileKind {
    PDF("application/pdf", "pdf", 0x25, 0x50, 0x44, 0x46, 0x2D),
    JPEG("image/jpeg", "jpg", 0xFF, 0xD8, 0xFF),
    PNG("image/png", "png", 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);

    final String contentType;
    final String extension;
    private final int[] magic;

    FileKind(String contentType, String extension, int... magic) {
        this.contentType = contentType;
        this.extension = extension;
        this.magic = magic;
    }

    static Optional<FileKind> of(byte[] content) {
        return Arrays.stream(values()).filter(k -> k.startsWith(content)).findFirst();
    }

    static FileKind byContentType(String type) {
        return Arrays.stream(values()).filter(k -> k.contentType.equals(type)).findFirst().orElseThrow();
    }

    private boolean startsWith(byte[] content) {
        if (content.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) if ((content[i] & 0xFF) != magic[i]) return false;
        return true;
    }
}
