
package com.snapworld.snapworld_server.video;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.UUID;

@Service
public class VideoUploadService {

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "video/mp4",
            "video/webm",
            "video/quicktime"
    );

    @Value("${snapworld.video.upload-dir:${SNAPWORLD_UPLOAD_DIR:uploads/videos}}")
    private String uploadDirectory;

    public String uploadVideo(MultipartFile file) throws IOException {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please select a video.");
        }

        if (!ALLOWED_TYPES.contains(file.getContentType())) {
            throw new IllegalArgumentException(
                    "Only MP4, WEBM and MOV videos are supported."
            );
        }

        String originalName = file.getOriginalFilename();

        String extension = ".mp4";

        if (originalName != null && originalName.lastIndexOf('.') >= 0) {
            extension = originalName.substring(
                    originalName.lastIndexOf('.')
            ).toLowerCase();
        }

        if (!Set.of(".mp4", ".webm", ".mov").contains(extension)) {
            throw new IllegalArgumentException("Invalid video extension.");
        }

        Path directory = Paths.get(uploadDirectory)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(directory);

        String filename = UUID.randomUUID() + extension;

        Path destination = directory.resolve(filename).normalize();

        if (!destination.startsWith(directory)) {
            throw new IOException("Invalid upload destination.");
        }

        file.transferTo(destination);

        return filename;
    }

    public Path getVideoPath(String filename) throws IOException {

        if (filename == null ||
                !filename.matches("[a-fA-F0-9-]+\\.(mp4|webm|mov)")) {
            throw new IllegalArgumentException("Invalid video filename.");
        }

        Path directory = Paths.get(uploadDirectory)
                .toAbsolutePath()
                .normalize();

        Path video = directory.resolve(filename).normalize();

        if (!video.startsWith(directory) || !Files.exists(video)) {
            throw new IOException("Video file not found.");
        }

        return video;
    }
}
