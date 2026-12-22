package com.litetube.tv.model;

import java.io.Serializable;

/**
 * Represents a YouTube video item displayed in grids and related lists.
 */
public class VideoItem implements Serializable {
    public String id;
    public String title;
    public String author;
    public String thumbnailUrl;
    public long durationSeconds;
    public String viewsText;
    public String publishedText;

    public VideoItem() {
    }

    public VideoItem(String id, String title, String author, String thumbnailUrl,
                     long durationSeconds, String viewsText, String publishedText) {
        this.id = id;
        this.title = title;
        this.author = author;
        this.thumbnailUrl = thumbnailUrl;
        this.durationSeconds = durationSeconds;
        this.viewsText = viewsText;
        this.publishedText = publishedText;
    }

    public String getFormattedDuration() {
        if (durationSeconds <= 0) {
            return "LIVE";
        }
        long hours = durationSeconds / 3600;
        long minutes = (durationSeconds % 3600) / 60;
        long seconds = durationSeconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%d:%02d", minutes, seconds);
    }
}
