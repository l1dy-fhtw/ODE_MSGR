package at.fhtw.odemsgr.model;

import java.util.Arrays;
import java.util.Locale;

public class ImageMessage extends Message {
    private static final long serialVersionUID = 1L;
    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_IMAGE_DIMENSION = 4096;
    public static final long MAX_IMAGE_PIXELS = 16_777_216L;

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
        int[] dims = readImageDimensions(cleanName, bytes);
        if (dims == null) {
            return "Could not read valid PNG or JPEG image dimensions";
        }
        if (dims[0] > MAX_IMAGE_DIMENSION || dims[1] > MAX_IMAGE_DIMENSION
                || (long) dims[0] * dims[1] > MAX_IMAGE_PIXELS) {
            return "Image dimensions exceed maximum of " + MAX_IMAGE_DIMENSION + "x" + MAX_IMAGE_DIMENSION + " pixels";
        }
        return null;
    }

    public static int[] readImageDimensions(String fileName, byte[] bytes) {
        if (fileName == null || bytes == null) {
            return null;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            if (bytes.length < 24 || !startsWith(bytes, PNG_MAGIC)) {
                return null;
            }
            if (readIntBE(bytes, 8) != 13
                    || bytes[12] != 'I' || bytes[13] != 'H'
                    || bytes[14] != 'D' || bytes[15] != 'R') {
                return null;
            }
            int width = readIntBE(bytes, 16);
            int height = readIntBE(bytes, 20);
            return width > 0 && height > 0 ? new int[] { width, height } : null;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            if (bytes.length < 4 || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8) {
                return null;
            }
            int i = 2;
            while (i < bytes.length) {
                if ((bytes[i] & 0xFF) != 0xFF) {
                    return null;
                }
                while (i < bytes.length && (bytes[i] & 0xFF) == 0xFF) {
                    i++;
                }
                if (i >= bytes.length) {
                    return null;
                }
                int marker = bytes[i++] & 0xFF;
                if (marker == 0xD9 || marker == 0xDA) {
                    return null;
                }
                if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                    continue;
                }
                if (i + 2 > bytes.length) {
                    return null;
                }
                int segmentLength = readUnsignedShortBE(bytes, i);
                if (segmentLength < 2 || i + segmentLength > bytes.length) {
                    return null;
                }
                if (isJpegSofMarker(marker)) {
                    if (segmentLength < 7 || i + 7 > bytes.length) {
                        return null;
                    }
                    int height = readUnsignedShortBE(bytes, i + 3);
                    int width = readUnsignedShortBE(bytes, i + 5);
                    return width > 0 && height > 0 ? new int[] { width, height } : null;
                }
                i += segmentLength;
            }
        }
        return null;
    }

    private static boolean isJpegSofMarker(int marker) {
        return (marker >= 0xC0 && marker <= 0xC3)
                || (marker >= 0xC5 && marker <= 0xC7)
                || (marker >= 0xC9 && marker <= 0xCB)
                || (marker >= 0xCD && marker <= 0xCF);
    }

    private static int readUnsignedShortBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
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
