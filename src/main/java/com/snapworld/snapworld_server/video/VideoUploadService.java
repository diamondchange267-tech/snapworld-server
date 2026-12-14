
package com.snapworld.snapworld_server.video;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class VideoUploadService {

    private static final long MAX_FILE_SIZE =
            100L * 1024L * 1024L;

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "video/mp4",
            "video/webm",
            "video/quicktime",
            "application/octet-stream"
    );

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".mp4",
            ".webm",
            ".mov"
    );

    private static final String CLOUDINARY_FOLDER =
            "snapworld/videos";

    private final Cloudinary cloudinary;

    // Compatibility with older locally stored videos.
    @Value("${snapworld.video.upload-dir:${SNAPWORLD_UPLOAD_DIR:uploads/videos}}")
    private String uploadDirectory;

    public VideoUploadService(Cloudinary cloudinary) {
        this.cloudinary = cloudinary;
    }

    /**
     * Uploads a video to Cloudinary.
     * Returns its permanent HTTPS URL.
     */
    public String uploadVideo(MultipartFile file) throws IOException {

        validateVideo(file);

        String extension = getExtension(file.getOriginalFilename());

        String publicId = "video_" + UUID.randomUUID();

        try {

            Map<?, ?> result = cloudinary.uploader().upload(
                    file.getBytes(),
                    ObjectUtils.asMap(
                            "resource_type", "video",
                            "folder", CLOUDINARY_FOLDER,
                            "public_id", publicId,
                            "overwrite", false,
                            "unique_filename", false,
                            "use_filename", false
                    )
            );

            Object secureUrl = result.get("secure_url");

            if (!(secureUrl instanceof String)) {
                throw new IOException(
                        "Cloudinary did not return a secure video URL."
                );
            }

            String videoUrl = ((String) secureUrl).trim();

            if (!videoUrl.startsWith(
                    "https://res.cloudinary.com/")) {

                throw new IOException(
                        "Cloudinary returned an invalid video URL."
                );
            }

            return videoUrl;

        } catch (IOException ex) {

            throw ex;

        } catch (RuntimeException ex) {

            throw new IOException(
                    "Cloudinary upload failed. Check your Cloudinary "
                            + "configuration and upload limits.",
                    ex
            );
        }
    }

    /**
     * Validates video size, extension and MIME type.
     *
     * Chrome may identify a valid video as
     * application/octet-stream.
     */
    private void validateVideo(MultipartFile file) {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(
                    "Please select a video."
            );
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException(
                    "Maximum video upload size is 100 MB."
            );
        }

        String extension = getExtension(file.getOriginalFilename());

        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException(
                    "Only MP4, WEBM and MOV videos are supported."
            );
        }

        String contentType = file.getContentType();

        if (contentType != null && !contentType.isBlank()) {

            String normalizedType = contentType
                    .split(";")[0]
                    .trim()
                    .toLowerCase(Locale.ROOT);

            if (!ALLOWED_TYPES.contains(normalizedType)) {
                throw new IllegalArgumentException(
                        "Unsupported video content type: "
                                + normalizedType
                );
            }
        }
    }

    /**
     * Safely extracts the file extension.
     */
    private String getExtension(String originalName) {

        if (originalName == null || originalName.isBlank()) {
            throw new IllegalArgumentException(
                    "The video filename is missing."
            );
        }

        String name = originalName.toLowerCase(Locale.ROOT);

        int dot = name.lastIndexOf('.');

        if (dot < 0) {
            throw new IllegalArgumentException(
                    "The video file must have an extension."
            );
        }

        return name.substring(dot);
    }

    /**
     * Supports older videos stored locally.
     */
    public Path getVideoPath(String filename) throws IOException {

        if (filename == null ||
                !filename.matches(
                        "[a-fA-F0-9-]+\\.(mp4|webm|mov)"
                )) {

            throw new IllegalArgumentException(
                    "Invalid video filename."
            );
        }

        Path directory = Paths.get(uploadDirectory)
                .toAbsolutePath()
                .normalize();

        Path video = directory.resolve(filename).normalize();

        if (!video.startsWith(directory) ||
                !Files.exists(video)) {

            throw new IOException(
                    "Video file not found."
            );
        }

        return video;
    }
}
