package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public class ImageIOHelper {
    public static byte[] readAndValidateImage(Path source) throws IOException {
        if (source == null || !Files.isRegularFile(source)) {
            throw new IOException("Selected image file does not exist");
        }
        String fileName = source.getFileName().toString();
        if (!ImageMessage.isSupportedExtension(fileName)) {
            throw new IllegalArgumentException("Only .png, .jpg, and .jpeg images are supported");
        }
        long size = Files.size(source);
        if (size <= 0) {
            throw new IllegalArgumentException("Image file is empty");
        }
        if (size > ImageMessage.MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("Image exceeds maximum size of 5 MB");
        }
        byte[] bytes = Files.readAllBytes(source);
        String error = ImageMessage.validatePayload(fileName, bytes);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        return bytes;
    }

    public static void saveImage(Path target, byte[] imageBytes) throws IOException {
        if (target == null) {
            throw new IOException("No target file selected");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IOException("Image data is empty");
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(target, imageBytes);
    }

    public static String formatFileSize(int byteCount) {
        if (byteCount < 1024) {
            return byteCount + " B";
        }
        if (byteCount < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", byteCount / 1024.0);
        }
        return String.format(Locale.US, "%.2f MB", byteCount / (1024.0 * 1024.0));
    }
}
