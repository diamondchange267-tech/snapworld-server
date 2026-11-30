
package com.snapworld.snapworld_server.video;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class VideoStoreService {

    private final VideoRepository videoRepository;

    public VideoStoreService(VideoRepository videoRepository) {
        this.videoRepository = videoRepository;
    }

    @Transactional
    public Video saveVideo(String username, String title, String videoUrl) {

        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username is required.");
        }

        if (videoUrl == null || videoUrl.isBlank()) {
            throw new IllegalArgumentException("Video URL is required.");
        }

        String safeTitle = title == null || title.isBlank()
                ? "Untitled Video"
                : title.trim();

        Video video = new Video(
                username.trim(),
                safeTitle,
                videoUrl.trim()
        );

        return videoRepository.save(video);
    }

    @Transactional(readOnly = true)
    public List<Video> getAllVideos() {
        return videoRepository.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public List<Video> getUserVideos(String username) {
        return videoRepository.findByUsernameOrderByCreatedAtDesc(username);
    }

    @Transactional(readOnly = true)
    public Video getVideo(Long id) {
        return videoRepository.findById(id)
                .orElseThrow(() ->
                        new IllegalArgumentException("Video not found."));
    }
}
