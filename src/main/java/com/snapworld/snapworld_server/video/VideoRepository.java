
package com.snapworld.snapworld_server.video;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VideoRepository extends JpaRepository<Video, Long> {

    // Get all videos, newest first
    List<Video> findAllByOrderByCreatedAtDesc();

    // Get videos uploaded by a specific user
    List<Video> findByUsernameOrderByCreatedAtDesc(String username);
}
