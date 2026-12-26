package com.yippilo.studio.boot.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** FFmpeg renderer settings: executable paths, concurrency bound, work directory and timeout. */
@ConfigurationProperties(prefix = "yippilo.rendering")
public class RenderingProperties {

  private String ffmpegPath = "ffmpeg";
  private String ffprobePath = "ffprobe";
  private int maxConcurrent = 2;
  private Duration timeout = Duration.ofMinutes(10);

  /** Per-render scratch directory root; empty uses the JVM temp directory. */
  private String workDir = "";

  public String getFfmpegPath() {
    return ffmpegPath;
  }

  public void setFfmpegPath(String ffmpegPath) {
    this.ffmpegPath = ffmpegPath;
  }

  public String getFfprobePath() {
    return ffprobePath;
  }

  public void setFfprobePath(String ffprobePath) {
    this.ffprobePath = ffprobePath;
  }

  public int getMaxConcurrent() {
    return maxConcurrent;
  }

  public void setMaxConcurrent(int maxConcurrent) {
    this.maxConcurrent = maxConcurrent;
  }

  public Duration getTimeout() {
    return timeout;
  }

  public void setTimeout(Duration timeout) {
    this.timeout = timeout;
  }

  public String getWorkDir() {
    return workDir;
  }

  public void setWorkDir(String workDir) {
    this.workDir = workDir;
  }
}
