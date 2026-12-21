package at.fhtw.odemsgr.model;

import java.util.Arrays;
import java.util.Locale;

public class ImageMessage extends Message {
    private static final long serialVersionUID = 1L;
    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    private static final byte[] PNG_MAGIC = {
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final byte[] JPEG_MAGIC = {
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF
    };

    private final String fileName;
    private final byte[] imageBytes;
    private final boolean isGroup;

    public ImageMessage(String sender, String receiver, String fileName, byte[] imageBytes, boolean isGroup) {
        this(sender, receiver, fileName, imageBytes, isGroup, System.currentTimeMillis());
    }

    public ImageMessage(String sender, String receiver, String fileName, byte[] imageBytes, boolean isGroup, long timestamp) {
        super(MessageType.IMAGE, sender, receiver, timestamp);
        this.fileName = sanitizeFileName(fileName);
        this.imageBytes = imageBytes == null ? new byte[0] : Arrays.copyOf(imageBytes, imageBytes.length);
        this.isGroup = isGroup;
    }

    public String getFileName() {
        return fileName;
    }

    public byte[] getImageBytes() {
        return Arrays.copyOf(imageBytes, imageBytes.length);
    }

    public int getImageSize() {
        return imageBytes.length;
    }

    public boolean isGroup() {
        return isGroup;
    }

    @Override
    public String formatForLog() {
        return sender + " -> " + (isGroup ? "[Group:" + receiver + "]" : receiver)
                + ": [Image: " + fileName + " (" + imageBytes.length + " B)]";
    }

    public static String sanitizeFileName(String rawName) {
        if (rawName == null) {
            return "";
        }
        String cleaned = rawName.replace("\r", "").replace("\n", "").replace("\0", "");
        int lastSlash = Math.max(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'));
        if (lastSlash >= 0) {
            cleaned = cleaned.substring(lastSlash + 1);
        }
        return cleaned.trim();
    }

    public static boolean isSupportedExtension(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
    }

    public static boolean hasValidMagicBytes(String fileName, byte[] bytes) {
        if (fileName == null || bytes == null) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return startsWith(bytes, PNG_MAGIC);
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return startsWith(bytes, JPEG_MAGIC);
        }
        return false;
    }

    public static String validatePayload(String fileName, byte[] bytes) {
        String cleanName = sanitizeFileName(fileName);
        if (cleanName.isBlank()) {
            return "Image filename is missing";
        }
        if (!isSupportedExtension(cleanName)) {
            return "Only .png, .jpg, and .jpeg images are supported";
        }
        if (bytes == null || bytes.length == 0) {
            return "Image file is empty";
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            return "Image exceeds maximum size of 5 MB";
        }
        if (!hasValidMagicBytes(cleanName, bytes)) {
            return "File content does not match a valid PNG or JPEG image";
        }
        return null;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
