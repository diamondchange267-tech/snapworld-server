
package com.snapworld.snapworld_server.video;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/videos")
public class VideoController {

    private final VideoUploadService uploadService;
    private final VideoStoreService storeService;

    public VideoController(
            VideoUploadService uploadService,
            VideoStoreService storeService) {

        this.uploadService = uploadService;
        this.storeService = storeService;
    }

    // UPLOAD VIDEO TO CLOUDINARY
    @PostMapping(
            value = "/upload",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<?> uploadVideo(
            @RequestParam("video") MultipartFile file,
            @RequestParam(value = "title",
                    defaultValue = "My Video") String title,
            Authentication authentication) {

        try {

            if (authentication == null ||
                    !authentication.isAuthenticated()) {
                return ResponseEntity.status(
                        HttpStatus.UNAUTHORIZED
                ).body(Map.of(
                        "success", false,
                        "message", "Please log in first."
                ));
            }

            String username = authentication.getName();

            // Upload actual video to Cloudinary.
            String cloudinaryUrl =
                    uploadService.uploadVideo(file);

            // Save permanent cloud URL in PostgreSQL.
            Video savedVideo = storeService.saveVideo(
                    username,
                    title,
                    cloudinaryUrl
            );

            return ResponseEntity.status(
                    HttpStatus.CREATED
            ).body(Map.of(
                    "success", true,
                    "message", "Video uploaded to Cloudinary.",
                    "id", savedVideo.getId(),
                    "username", savedVideo.getUsername(),
                    "title", savedVideo.getTitle(),
                    "videoUrl", savedVideo.getVideoUrl(),
                    "createdAt", savedVideo.getCreatedAt()
            ));

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().body(
                    Map.of(
                            "success", false,
                            "message", ex.getMessage()
                    )
            );

        } catch (IOException ex) {

            return ResponseEntity.status(
                    HttpStatus.BAD_GATEWAY
            ).body(Map.of(
                    "success", false,
                    "message", "Cloud video upload failed."
            ));

        } catch (Exception ex) {

            return ResponseEntity.status(
                    HttpStatus.BAD_GATEWAY
            ).body(Map.of(
                    "success", false,
                    "message", "Video could not be uploaded or saved."
            ));
        }
    }

    // ALL VIDEOS - ONLINE FEED
    @GetMapping
    public ResponseEntity<List<VideoResponse>> getVideos() {

        List<VideoResponse> videos =
                storeService.getAllVideos()
                        .stream()
                        .map(this::toResponse)
                        .toList();

        return ResponseEntity.ok(videos);
    }

    // PERSONAL VIDEO STORE
    @GetMapping("/my-videos")
    public ResponseEntity<List<VideoResponse>> getMyVideos(
            Authentication authentication) {

        String username = authentication.getName();

        List<VideoResponse> videos =
                storeService.getUserVideos(username)
                        .stream()
                        .map(this::toResponse)
                        .toList();

        return ResponseEntity.ok(videos);
    }

    // SINGLE VIDEO
    @GetMapping("/{id}")
    public ResponseEntity<?> getVideo(
            @PathVariable Long id) {

        try {
            return ResponseEntity.ok(
                    toResponse(storeService.getVideo(id))
            );

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.status(
                    HttpStatus.NOT_FOUND
            ).body(Map.of("message", ex.getMessage()));
        }
    }

    // STREAM CLOUDINARY VIDEO OR READ OLD LOCAL VIDEO
    @GetMapping("/{id}/stream")
    public ResponseEntity<?> streamVideo(
            @PathVariable Long id) {

        try {

            Video video = storeService.getVideo(id);

            String videoUrl = video.getVideoUrl();

            if (videoUrl != null &&
                    videoUrl.startsWith(
                            "https://res.cloudinary.com/")) {

                return ResponseEntity.status(
                        HttpStatus.FOUND
                ).location(URI.create(videoUrl)).build();
            }

            // Backward compatibility for old local videos.
            Path path = uploadService.getVideoPath(videoUrl);

            Resource resource = new FileSystemResource(path);

            String contentType = Files.probeContentType(path);

            MediaType mediaType = contentType == null
                    ? MediaType.APPLICATION_OCTET_STREAM
                    : MediaType.parseMediaType(contentType);

            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .header(
                            HttpHeaders.CONTENT_DISPOSITION,
                            "inline; filename=\"" +
                                    path.getFileName() + "\""
                    )
                    .body(resource);

        } catch (Exception ex) {

            return ResponseEntity.notFound().build();
        }
    }

    private VideoResponse toResponse(Video video) {

        String videoUrl = video.getVideoUrl();

        // Return the actual Cloudinary URL for new videos.
        // Old local videos continue using the stream endpoint.
        if (videoUrl == null ||
                !videoUrl.startsWith(
                        "https://res.cloudinary.com/")) {

            videoUrl = "/api/videos/" +
                    video.getId() + "/stream";
        }

        return new VideoResponse(
                video.getId(),
                video.getUsername(),
                video.getTitle(),
                videoUrl,
                video.getCreatedAt()
        );
    }

    public record VideoResponse(
            Long id,
            String username,
            String title,
            String videoUrl,
            LocalDateTime createdAt
    ) {}
}
