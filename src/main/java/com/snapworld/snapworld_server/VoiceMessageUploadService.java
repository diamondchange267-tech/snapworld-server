
package com.snapworld.snapworld_server;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class VoiceMessageUploadService {

    private static final long MAX_SIZE = 10L * 1024L * 1024L;

    private static final String FOLDER =
            "snapworld/voice-messages";

    private static final Set<String> EXTENSIONS = Set.of(
            ".webm", ".ogg", ".mp3", ".wav", ".m4a", ".mp4"
    );

    private static final Set<String> TYPES = Set.of(
            "audio/webm",
            "audio/ogg",
            "audio/mpeg",
            "audio/mp3",
            "audio/wav",
            "audio/x-wav",
            "audio/mp4",
            "audio/x-m4a",
            "application/octet-stream"
    );

    private final Cloudinary cloudinary;

    public VoiceMessageUploadService(Cloudinary cloudinary) {
        this.cloudinary = cloudinary;
    }

    public String uploadVoice(MultipartFile file) throws IOException {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(
                    "Please select a voice recording."
            );
        }

        if (file.getSize() > MAX_SIZE) {
            throw new IllegalArgumentException(
                    "Voice recordings cannot exceed 10 MB."
            );
        }

        String filename = file.getOriginalFilename();

        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException(
                    "Audio filename is missing."
            );
        }

        String lowerName = filename.toLowerCase(Locale.ROOT);
        int dot = lowerName.lastIndexOf('.');

        if (dot < 0 ||
                !EXTENSIONS.contains(lowerName.substring(dot))) {
            throw new IllegalArgumentException(
                    "Unsupported audio file extension."
            );
        }

        String contentType = file.getContentType();

        if (contentType != null && !contentType.isBlank()) {
            String type = contentType.split(";")[0]
                    .trim().toLowerCase(Locale.ROOT);

            if (!TYPES.contains(type)) {
                throw new IllegalArgumentException(
                        "Unsupported audio content type."
                );
            }
        }

        try {
            Map<?, ?> result = cloudinary.uploader().upload(
                    file.getBytes(),
                    ObjectUtils.asMap(
                            "resource_type", "video",
                            "folder", FOLDER,
                            "public_id", "voice_" + UUID.randomUUID(),
                            "overwrite", false,
                            "unique_filename", false,
                            "use_filename", false
                    )
            );

            Object secureUrl = result.get("secure_url");

            if (!(secureUrl instanceof String url) ||
                    !url.startsWith("https://res.cloudinary.com/")) {
                throw new IOException(
                        "Cloudinary did not return a valid audio URL."
                );
            }

            return url;

        } catch (IOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IOException(
                    "Voice upload failed. Check Cloudinary configuration.",
                    ex
            );
        }
    }
}
