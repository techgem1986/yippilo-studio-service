package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.TestContainersSupport;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 6 gate: video projects, timeline manifest editing, RabbitMQ render dispatch, real FFmpeg
 * rendering in the worker consumer, ffprobe validation, preview/download/thumbnail streaming,
 * immutable render history, retry of failed renders and abandoned-render reconciliation. Uses real
 * PostgreSQL 19, RabbitMQ 4.4.2 (listener enabled for this context), SeaweedFS 4.59 and the host
 * FFmpeg/ffprobe binaries; no paid provider is called.
 */
@Tag("integration")
@Tag("phase-6")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.rabbitmq.listener.simple.auto-startup=true",
      "yippilo.rendering.timeout=120s"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class VideoRenderIT extends TestContainersSupport {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String SCRIPT_BODY =
      """
      [HOOK]
      Watch this before you buy.

      [SCENE 1]
      First scene narration line for the launch video.

      [SCENE 2]
      Second scene narration line with more detail.

      [CTA]
      Follow for the next brief.
      """;

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private JobService jobService;
  @Autowired private VideoRenderService videoRenderService;

  private UUID adminUserId;

  @BeforeEach
  void setUp() {
    adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
  }

  private record Csrf(String cookie, String token) {}

  private record Auth(String sessionCookie, Csrf csrf) {}

  private record ScriptFixture(UUID scriptId, UUID seriesId) {}

  private Auth loginAdmin() throws Exception {
    MvcResult session =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode sessionBody = json.readTree(session.getResponse().getContentAsString());
    Cookie xsrf = session.getResponse().getCookie("XSRF-TOKEN");
    assertThat(xsrf).isNotNull();
    Csrf csrf = new Csrf(xsrf.getValue(), sessionBody.get("csrfToken").asText());
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content(
                        "{\"email\":\""
                            + ADMIN_EMAIL
                            + "\",\"password\":\""
                            + ADMIN_PASSWORD
                            + "\"}"))
            .andReturn();
    assertThat(result.getResponse().getStatus())
        .as("login: %s", result.getResponse().getContentAsString())
        .isEqualTo(200);
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(sessionCookie).isNotNull();
    return new Auth(sessionCookie.getValue(), csrf);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe, UUID workspaceId) {
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .header("X-Workspace-Id", workspaceId.toString());
    if (unsafe) {
      builder
          .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
          .header("X-XSRF-TOKEN", auth.csrf().token());
    }
    return builder;
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  private String problemCode(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("code").asText();
  }

  private UUID createWorkspace() {
    return workspaceService
        .create(adminUserId, "Video Studio " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
        .id();
  }

  private UUID defaultProject(UUID workspaceId) {
    return workspaceService.listProjects(workspaceId, adminUserId).get(0).id();
  }

  private ScriptFixture createScript(
      UUID workspaceId, UUID projectId, String title, String status, String aspectRatio) {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    UUID seriesId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO content_series (id, workspace_id, project_id, name, language, tone,"
                + " audience, target_duration_seconds, aspect_ratio, visual_style, narration_voice,"
                + " automation_enabled, approval_mode, schedule, budget, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'English', 'Conversational', 'Test audience', 60, ?,"
                + " 'Cinematic', 'Serena', false, 'REVIEW_BEFORE_PUBLISH', '{}'::jsonb,"
                + " '{}'::jsonb, ?, ?)")
        .params(
            seriesId, workspaceId, projectId, "Series " + UUID.randomUUID(), aspectRatio, now, now)
        .update();
    UUID topicId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO topics (id, workspace_id, series_id, title, angle, score, status,"
                + " created_at) VALUES (?, ?, ?, ?, 'Data story', 90, 'USED', ?)")
        .params(topicId, workspaceId, seriesId, "Topic " + UUID.randomUUID(), now)
        .update();
    UUID scriptId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO scripts (id, workspace_id, series_id, topic_id, title, body, version,"
                + " status, word_count, estimated_duration_seconds, platform_metadata, created_at,"
                + " updated_at) VALUES (?, ?, ?, ?, ?, ?, 1, ?, 40, 16, '{}'::jsonb, ?, ?)")
        .params(scriptId, workspaceId, seriesId, topicId, title, SCRIPT_BODY, status, now, now)
        .update();
    return new ScriptFixture(scriptId, seriesId);
  }

  private UUID uploadAsset(
      Auth auth, UUID workspaceId, byte[] content, String fileName, String contentType, String kind)
      throws Exception {
    var builder =
        multipart("/api/v1/media/upload")
            .file(new MockMultipartFile("file", fileName, contentType, content));
    if (kind != null) {
      builder.param("kind", kind);
    }
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
        .header("X-XSRF-TOKEN", auth.csrf().token())
        .header("X-Workspace-Id", workspaceId.toString());
    MvcResult result = mockMvc.perform(builder).andReturn();
    assertThat(result.getResponse().getStatus())
        .as("upload %s: %s", fileName, result.getResponse().getContentAsString())
        .isEqualTo(201);
    return UUID.fromString(body(result).get("id").asText());
  }

  private static byte[] pngBytes(String label) throws Exception {
    BufferedImage image = new BufferedImage(96, 96, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = image.createGraphics();
    try {
      graphics.setColor(new Color(30 + Math.abs(label.hashCode() % 200), 90, 160));
      graphics.fillRect(0, 0, 96, 96);
      graphics.setColor(Color.WHITE);
      graphics.drawString(label, 8, 52);
    } finally {
      graphics.dispose();
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(image, "png", out);
    return out.toByteArray();
  }

  /** Valid PNG magic bytes followed by undecodable garbage to force an FFmpeg failure. */
  private static byte[] corruptPngBytes() {
    byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    byte[] garbage = "not-a-real-png-payload".getBytes(StandardCharsets.UTF_8);
    byte[] bytes = new byte[signature.length + garbage.length];
    System.arraycopy(signature, 0, bytes, 0, signature.length);
    System.arraycopy(garbage, 0, bytes, signature.length, garbage.length);
    return bytes;
  }

  /** Minimal 8 kHz mono 16-bit PCM WAV (silence) of the requested duration. */
  private static byte[] wavBytes(int seconds) {
    int sampleRate = 8000;
    int dataBytes = sampleRate * 2 * seconds;
    ByteBuffer buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
    buffer.put("RIFF".getBytes(StandardCharsets.ISO_8859_1));
    buffer.putInt(36 + dataBytes);
    buffer.put("WAVE".getBytes(StandardCharsets.ISO_8859_1));
    buffer.put("fmt ".getBytes(StandardCharsets.ISO_8859_1));
    buffer.putInt(16);
    buffer.putShort((short) 1);
    buffer.putShort((short) 1);
    buffer.putInt(sampleRate);
    buffer.putInt(sampleRate * 2);
    buffer.putShort((short) 2);
    buffer.putShort((short) 16);
    buffer.put("data".getBytes(StandardCharsets.ISO_8859_1));
    buffer.putInt(dataBytes);
    return buffer.array();
  }

  /** Generates a small MP4 test clip with the host FFmpeg (mixed-media scene fixture). */
  private static byte[] clipBytes() throws Exception {
    Path clip = Files.createTempFile("video-it-clip-", ".mp4");
    try {
      Process process =
          new ProcessBuilder(
                  "ffmpeg",
                  "-y",
                  "-nostdin",
                  "-hide_banner",
                  "-loglevel",
                  "error",
                  "-f",
                  "lavfi",
                  "-i",
                  "testsrc=size=320x240:rate=24:duration=2",
                  "-pix_fmt",
                  "yuv420p",
                  clip.toString())
              .redirectErrorStream(true)
              .start();
      String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertThat(process.waitFor())
          .as("host FFmpeg is required for phase-6 integration tests: %s", output)
          .isZero();
      return Files.readAllBytes(clip);
    } finally {
      Files.deleteIfExists(clip);
    }
  }

  private JsonNode pollJob(Auth auth, UUID workspaceId, UUID jobId, int timeoutSeconds)
      throws Exception {
    long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
    while (System.currentTimeMillis() < deadline) {
      MvcResult result =
          mockMvc
              .perform(authed(get("/api/v1/jobs/" + jobId), auth, false, workspaceId))
              .andExpect(status().isOk())
              .andReturn();
      JsonNode job = body(result);
      String state = job.get("status").asText();
      if ("SUCCEEDED".equals(state) || "FAILED".equals(state)) {
        return job;
      }
      Thread.sleep(300);
    }
    throw new AssertionError("Job " + jobId + " did not finish within " + timeoutSeconds + "s");
  }

  private JsonNode ffprobe(byte[] mp4) throws Exception {
    Path file = Files.createTempFile("video-it-probe-", ".mp4");
    try {
      Files.write(file, mp4);
      Process process =
          new ProcessBuilder(
                  "ffprobe",
                  "-v",
                  "error",
                  "-print_format",
                  "json",
                  "-show_format",
                  "-show_streams",
                  file.toString())
              .redirectErrorStream(true)
              .start();
      String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertThat(process.waitFor()).isZero();
      return json.readTree(output);
    } finally {
      Files.deleteIfExists(file);
    }
  }

  @Test
  void createsProjectFromApprovedScriptAndEditsManifestWithRevisionConcurrency() throws Exception {
    Auth auth = loginAdmin();
    UUID workspaceId = createWorkspace();
    UUID projectId = defaultProject(workspaceId);
    ScriptFixture approved =
        createScript(workspaceId, projectId, "Launch Video", "APPROVED", "16:9");
    ScriptFixture draft = createScript(workspaceId, projectId, "Draft Video", "DRAFT", "9:16");

    MvcResult notApproved =
        mockMvc
            .perform(
                authed(post("/api/v1/videos"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"scriptId\":\"" + draft.scriptId() + "\"}"))
            .andReturn();
    assertThat(notApproved.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(notApproved)).isEqualTo("SCRIPT_NOT_APPROVED");

    JsonNode project = createVideo(auth, workspaceId, approved.scriptId());
    UUID videoId = UUID.fromString(project.get("id").asText());
    assertThat(project.get("title").asText()).isEqualTo("Launch Video");
    assertThat(project.get("productionStatus").asText()).isEqualTo("DRAFT");
    assertThat(project.get("aspectRatio").asText()).isEqualTo("16:9");
    assertThat(project.get("manifestRevision").asInt()).isEqualTo(1);
    assertThat(project.get("scenes").size()).isEqualTo(2);
    assertThat(project.get("scenes").get(0).get("narration").asText())
        .contains("First scene narration");
    UUID scene1Id = UUID.fromString(project.get("scenes").get(0).get("id").asText());
    UUID scene2Id = UUID.fromString(project.get("scenes").get(1).get("id").asText());

    MvcResult missingAsset =
        mockMvc
            .perform(
                authed(post("/api/v1/videos/" + videoId + "/render"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"quality\":\"DRAFT\"}"))
            .andReturn();
    assertThat(missingAsset.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(missingAsset)).isEqualTo("SCENE_ASSET_REQUIRED");

    UUID imageAsset =
        uploadAsset(auth, workspaceId, pngBytes("scene-one"), "scene-one.png", "image/png", null);
    UUID clipAsset = uploadAsset(auth, workspaceId, clipBytes(), "clip.mp4", "video/mp4", null);
    UUID audioAsset =
        uploadAsset(auth, workspaceId, wavBytes(2), "narration.wav", "audio/wav", "AUDIO");
    UUID foreignAsset =
        uploadAsset(auth, createWorkspace(), pngBytes("foreign"), "foreign.png", "image/png", null);
    MvcResult foreignScene =
        mockMvc
            .perform(
                authed(
                        patch("/api/v1/videos/" + videoId + "/scenes/" + scene1Id),
                        auth,
                        true,
                        workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"assetId\":\"" + foreignAsset + "\"}"))
            .andReturn();
    assertThat(foreignScene.getResponse().getStatus()).isEqualTo(404);
    assertThat(problemCode(foreignScene)).isEqualTo("MEDIA_ASSET_NOT_FOUND");

    MvcResult settings =
        mockMvc
            .perform(
                authed(put("/api/v1/videos/" + videoId), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"resolution\":\"720p\",\"fps\":24,\"brandWatermark\":true,"
                            + "\"musicTrackId\":\""
                            + audioAsset
                            + "\",\"subtitleStyle\":\"CAPTION_BLOCK\"}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(settings).get("manifestRevision").asInt()).isEqualTo(2);
    assertThat(body(settings).get("resolution").asText()).isEqualTo("720p");
    assertThat(body(settings).get("fps").asInt()).isEqualTo(24);
    assertThat(body(settings).get("brandWatermark").asBoolean()).isTrue();
    assertThat(body(settings).get("musicTrackId").asText()).isEqualTo(audioAsset.toString());

    MvcResult scene1 =
        mockMvc
            .perform(
                authed(
                        patch("/api/v1/videos/" + videoId + "/scenes/" + scene1Id),
                        auth,
                        true,
                        workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"assetId\":\""
                            + imageAsset
                            + "\",\"durationSeconds\":2,\"motionEffect\":\"SLOW_ZOOM_IN\","
                            + "\"transition\":\"FADE\",\"subtitle\":\"Scene one subtitle\"}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(scene1).get("manifestRevision").asInt()).isEqualTo(3);
    assertThat(body(scene1).get("scenes").get(0).get("visualType").asText()).isEqualTo("IMAGE");

    MvcResult scene2 =
        mockMvc
            .perform(
                authed(
                        patch("/api/v1/videos/" + videoId + "/scenes/" + scene2Id),
                        auth,
                        true,
                        workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"assetId\":\""
                            + clipAsset
                            + "\",\"durationSeconds\":2,\"transition\":\"CUT\","
                            + "\"subtitle\":\"Scene two subtitle\"}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(scene2).get("manifestRevision").asInt()).isEqualTo(4);
    assertThat(body(scene2).get("scenes").get(1).get("visualType").asText()).isEqualTo("VIDEO");

    MvcResult added =
        mockMvc
            .perform(
                authed(post("/api/v1/videos/" + videoId + "/scenes"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"assetId\":\""
                            + imageAsset
                            + "\",\"durationSeconds\":1.5,"
                            + "\"subtitle\":\"Extra scene\"}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode addedProject = body(added);
    assertThat(addedProject.get("manifestRevision").asInt()).isEqualTo(5);
    assertThat(addedProject.get("scenes").size()).isEqualTo(3);
    UUID extraSceneId = UUID.fromString(addedProject.get("scenes").get(2).get("id").asText());

    MvcResult reordered =
        mockMvc
            .perform(
                authed(
                        post("/api/v1/videos/" + videoId + "/scenes/reorder"),
                        auth,
                        true,
                        workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"sceneIds\":[\""
                            + extraSceneId
                            + "\",\""
                            + scene1Id
                            + "\",\""
                            + scene2Id
                            + "\"]}"))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode reorderedProject = body(reordered);
    assertThat(reorderedProject.get("manifestRevision").asInt()).isEqualTo(6);
    assertThat(reorderedProject.get("scenes").get(0).get("id").asText())
        .isEqualTo(extraSceneId.toString());
    assertThat(reorderedProject.get("scenes").get(0).get("sceneNumber").asInt()).isEqualTo(1);
    assertThat(reorderedProject.get("scenes").get(2).get("sceneNumber").asInt()).isEqualTo(3);

    MvcResult removed =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/videos/" + videoId + "/scenes/" + extraSceneId),
                    auth,
                    true,
                    workspaceId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode removedProject = body(removed);
    assertThat(removedProject.get("manifestRevision").asInt()).isEqualTo(7);
    assertThat(removedProject.get("scenes").size()).isEqualTo(2);
    assertThat(removedProject.get("scenes").get(0).get("id").asText())
        .isEqualTo(scene1Id.toString());
    assertThat(removedProject.get("scenes").get(1).get("sceneNumber").asInt()).isEqualTo(2);

    MvcResult staleManifest =
        mockMvc
            .perform(
                authed(put("/api/v1/videos/" + videoId + "/manifest"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"revision\":1,\"scenes\":[{\"id\":\""
                            + scene1Id
                            + "\",\"durationSeconds\":2}]}"))
            .andReturn();
    assertThat(staleManifest.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(staleManifest)).isEqualTo("MANIFEST_REVISION_CONFLICT");

    MvcResult invalidOrder =
        mockMvc
            .perform(
                authed(
                        post("/api/v1/videos/" + videoId + "/scenes/reorder"),
                        auth,
                        true,
                        workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"sceneIds\":[\"" + scene1Id + "\"]}"))
            .andReturn();
    assertThat(invalidOrder.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(invalidOrder)).isEqualTo("INVALID_SCENE_ORDER");

    MvcResult manifestAborted =
        mockMvc
            .perform(
                authed(put("/api/v1/videos/" + videoId + "/manifest"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"revision\":7,\"resolution\":\"720p\",\"scenes\":["
                            + "{\"id\":\""
                            + scene1Id
                            + "\",\"durationSeconds\":2.5,\"subtitle\":\"Updated manifest subtitle\"},"
                            + "{\"id\":\""
                            + scene2Id
                            + "\"}]}"))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode manifestProject = body(manifestAborted);
    assertThat(manifestProject.get("manifestRevision").asInt()).isEqualTo(8);
    assertThat(manifestProject.get("scenes").get(0).get("durationSeconds").decimalValue())
        .isEqualByComparingTo("2.5");
    assertThat(manifestProject.get("scenes").get(0).get("subtitle").asText())
        .isEqualTo("Updated manifest subtitle");
  }

  private JsonNode createVideo(Auth auth, UUID workspaceId, UUID scriptId) throws Exception {
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/videos"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"scriptId\":\"" + scriptId + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
    return body(created);
  }

  @Test
  void rendersMixedMediaProjectThroughTheWorkerAndServesProtectedOutput() throws Exception {
    Auth auth = loginAdmin();
    UUID workspaceId = createWorkspace();
    ScriptFixture script =
        createScript(workspaceId, defaultProject(workspaceId), "Mixed Trailer", "APPROVED", "16:9");
    JsonNode created = createVideo(auth, workspaceId, script.scriptId());
    UUID videoId = UUID.fromString(created.get("id").asText());
    UUID scene1Id = UUID.fromString(created.get("scenes").get(0).get("id").asText());
    UUID scene2Id = UUID.fromString(created.get("scenes").get(1).get("id").asText());

    UUID imageAsset =
        uploadAsset(auth, workspaceId, pngBytes("scene-one"), "scene-one.png", "image/png", null);
    UUID clipAsset = uploadAsset(auth, workspaceId, clipBytes(), "clip.mp4", "video/mp4", null);
    UUID narrationAsset =
        uploadAsset(auth, workspaceId, wavBytes(2), "narration.wav", "audio/wav", "AUDIO");
    UUID musicAsset =
        uploadAsset(auth, workspaceId, wavBytes(2), "music.wav", "audio/wav", "MUSIC");

    mockMvc
        .perform(
            authed(put("/api/v1/videos/" + videoId), auth, true, workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"resolution\":\"720p\",\"fps\":24,\"brandWatermark\":true,"
                        + "\"musicTrackId\":\""
                        + musicAsset
                        + "\",\"narrationTrackId\":\""
                        + narrationAsset
                        + "\",\"subtitleStyle\":\"CAPTION_BLOCK\"}"))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            authed(
                    patch("/api/v1/videos/" + videoId + "/scenes/" + scene1Id),
                    auth,
                    true,
                    workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"assetId\":\""
                        + imageAsset
                        + "\",\"durationSeconds\":2,\"motionEffect\":\"SLOW_ZOOM_IN\","
                        + "\"transition\":\"FADE\",\"subtitle\":\"Scene one subtitle\"}"))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            authed(
                    patch("/api/v1/videos/" + videoId + "/scenes/" + scene2Id),
                    auth,
                    true,
                    workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"assetId\":\""
                        + clipAsset
                        + "\",\"durationSeconds\":2,\"transition\":\"CUT\","
                        + "\"subtitle\":\"Scene two subtitle\"}"))
        .andExpect(status().isOk());

    MvcResult queued =
        mockMvc
            .perform(
                authed(post("/api/v1/videos/" + videoId + "/render"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"quality\":\"DRAFT\",\"idempotencyKey\":\"render-it-1\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    JsonNode queuedJob = body(queued);
    UUID jobId = UUID.fromString(queuedJob.get("id").asText());
    assertThat(queuedJob.get("jobType").asText()).isEqualTo("VIDEO_RENDER");
    assertThat(queuedJob.get("entityId").asText()).isNotEmpty();

    JsonNode finished = pollJob(auth, workspaceId, jobId, 90);
    assertThat(finished.get("status").asText())
        .as("render job: %s", finished)
        .isEqualTo("SUCCEEDED");
    assertThat(finished.get("progress").asInt()).isEqualTo(100);

    MvcResult projectResult =
        mockMvc
            .perform(authed(get("/api/v1/videos/" + videoId), auth, false, workspaceId))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode project = body(projectResult);
    assertThat(project.get("productionStatus").asText()).isEqualTo("READY");
    assertThat(project.get("renders").size()).isEqualTo(1);
    JsonNode render = project.get("renders").get(0);
    assertThat(render.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(render.get("version").asInt()).isEqualTo(1);
    assertThat(render.get("quality").asText()).isEqualTo("DRAFT");
    assertThat(render.get("resolution").asText()).isEqualTo("720p");
    assertThat(render.get("aspectRatio").asText()).isEqualTo("16:9");
    assertThat(render.get("fps").asInt()).isEqualTo(24);
    assertThat(render.get("renderer").asText()).isEqualTo("FFMPEG");
    assertThat(render.get("format").asText()).isEqualTo("mp4");
    assertThat(render.get("outputAvailable").asBoolean()).isTrue();
    assertThat(render.get("thumbnailAvailable").asBoolean()).isTrue();
    assertThat(render.get("failedReason").isNull()).isTrue();
    // 2s image + 2s clip - 0.5s fade overlap = 3.5s
    assertThat(render.get("durationSeconds").asDouble()).isBetween(2.8, 4.2);
    assertThat(render.get("sizeBytes").asLong()).isGreaterThan(5000L);
    assertThat(render.get("sizeMb").asDouble()).isGreaterThan(0.0);

    MvcResult replay =
        mockMvc
            .perform(
                authed(post("/api/v1/videos/" + videoId + "/render"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"quality\":\"DRAFT\",\"idempotencyKey\":\"render-it-1\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    assertThat(body(replay).get("id").asText()).isEqualTo(jobId.toString());
    JsonNode afterReplay =
        body(
            mockMvc
                .perform(authed(get("/api/v1/videos/" + videoId), auth, false, workspaceId))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(afterReplay.get("renders").size()).isEqualTo(1);

    MvcResult preview =
        mockMvc
            .perform(
                authed(get("/api/v1/videos/" + videoId + "/preview"), auth, false, workspaceId))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(preview.getResponse().getContentType()).contains("video/mp4");
    assertThat(preview.getResponse().getHeader("Content-Disposition")).contains("inline");
    byte[] mp4 = preview.getResponse().getContentAsByteArray();
    assertThat(mp4.length).isGreaterThan(5000);
    assertThat(new String(mp4, 4, 4, StandardCharsets.ISO_8859_1)).isEqualTo("ftyp");
    JsonNode probed = ffprobe(mp4);
    JsonNode videoStream = null;
    JsonNode audioStream = null;
    for (JsonNode stream : probed.get("streams")) {
      String type = stream.get("codec_type").asText();
      if ("video".equals(type)) {
        videoStream = stream;
      } else if ("audio".equals(type)) {
        audioStream = stream;
      }
    }
    assertThat(videoStream).isNotNull();
    assertThat(videoStream.get("codec_name").asText()).isEqualTo("h264");
    assertThat(videoStream.get("width").asInt()).isEqualTo(1280);
    assertThat(videoStream.get("height").asInt()).isEqualTo(720);
    assertThat(audioStream).isNotNull();
    assertThat(audioStream.get("codec_name").asText()).isEqualTo("aac");
    BigDecimal probedDuration = new BigDecimal(probed.get("format").get("duration").asText());
    assertThat(probedDuration).isBetween(new BigDecimal("2.8"), new BigDecimal("4.2"));

    MvcResult download =
        mockMvc
            .perform(
                authed(get("/api/v1/videos/" + videoId + "/download"), auth, false, workspaceId))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(download.getResponse().getHeader("Content-Disposition"))
        .contains("attachment")
        .contains(".mp4");
    assertThat(download.getResponse().getContentAsByteArray()).isEqualTo(mp4);

    MvcResult thumbnail =
        mockMvc
            .perform(
                authed(get("/api/v1/videos/" + videoId + "/thumbnail"), auth, false, workspaceId))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(thumbnail.getResponse().getContentType()).isEqualTo("image/jpeg");
    byte[] thumbBytes = thumbnail.getResponse().getContentAsByteArray();
    assertThat(thumbBytes.length).isGreaterThan(100);
    assertThat(thumbBytes[0] & 0xFF).isEqualTo(0xFF);
    assertThat(thumbBytes[1] & 0xFF).isEqualTo(0xD8);

    UUID otherWorkspace = createWorkspace();
    mockMvc
        .perform(authed(get("/api/v1/videos/" + videoId), auth, false, otherWorkspace))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(authed(get("/api/v1/videos/" + videoId + "/preview"), auth, false, otherWorkspace))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(
            authed(get("/api/v1/videos/" + videoId + "/download"), auth, false, otherWorkspace))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(
            authed(get("/api/v1/videos/" + videoId + "/thumbnail"), auth, false, otherWorkspace))
        .andExpect(status().isNotFound());
    MvcResult retryAcrossWorkspaces =
        mockMvc
            .perform(
                authed(
                    post(
                        "/api/v1/videos/"
                            + videoId
                            + "/renders/"
                            + render.get("id").asText()
                            + "/retry"),
                    auth,
                    true,
                    otherWorkspace))
            .andReturn();
    assertThat(retryAcrossWorkspaces.getResponse().getStatus()).isEqualTo(404);
  }

  @Test
  void failsCorruptRenderAndRetriesAsANewImmutableAttempt() throws Exception {
    Auth auth = loginAdmin();
    UUID workspaceId = createWorkspace();
    ScriptFixture script =
        createScript(workspaceId, defaultProject(workspaceId), "Retry Video", "APPROVED", "9:16");
    JsonNode created = createVideo(auth, workspaceId, script.scriptId());
    UUID videoId = UUID.fromString(created.get("id").asText());
    UUID scene1Id = UUID.fromString(created.get("scenes").get(0).get("id").asText());
    UUID scene2Id = UUID.fromString(created.get("scenes").get(1).get("id").asText());
    UUID corruptAsset =
        uploadAsset(auth, workspaceId, corruptPngBytes(), "corrupt.png", "image/png", null);
    UUID validAsset =
        uploadAsset(auth, workspaceId, pngBytes("valid"), "valid.png", "image/png", null);

    mockMvc
        .perform(
            authed(
                delete("/api/v1/videos/" + videoId + "/scenes/" + scene2Id),
                auth,
                true,
                workspaceId))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            authed(
                    patch("/api/v1/videos/" + videoId + "/scenes/" + scene1Id),
                    auth,
                    true,
                    workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assetId\":\"" + corruptAsset + "\",\"durationSeconds\":1.5}"))
        .andExpect(status().isOk());

    MvcResult queued =
        mockMvc
            .perform(
                authed(post("/api/v1/videos/" + videoId + "/render"), auth, true, workspaceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"quality\":\"DRAFT\",\"idempotencyKey\":\"fail-1\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    UUID jobId = UUID.fromString(body(queued).get("id").asText());
    JsonNode failedJob = pollJob(auth, workspaceId, jobId, 60);
    assertThat(failedJob.get("status").asText())
        .as("failed job: %s", failedJob)
        .isEqualTo("FAILED");

    JsonNode failedProject =
        body(
            mockMvc
                .perform(authed(get("/api/v1/videos/" + videoId), auth, false, workspaceId))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(failedProject.get("productionStatus").asText()).isEqualTo("FAILED");
    assertThat(failedProject.get("renders").size()).isEqualTo(1);
    UUID failedRenderId = UUID.fromString(failedProject.get("renders").get(0).get("id").asText());
    assertThat(failedProject.get("renders").get(0).get("status").asText()).isEqualTo("FAILED");
    assertThat(failedProject.get("renders").get(0).get("failedReason").asText())
        .contains("FFMPEG_FAILED");
    assertThat(failedProject.get("renders").get(0).get("outputAvailable").asBoolean()).isFalse();
    mockMvc
        .perform(authed(get("/api/v1/videos/" + videoId + "/preview"), auth, false, workspaceId))
        .andExpect(status().isNotFound());

    mockMvc
        .perform(
            authed(
                    patch("/api/v1/videos/" + videoId + "/scenes/" + scene1Id),
                    auth,
                    true,
                    workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assetId\":\"" + validAsset + "\"}"))
        .andExpect(status().isOk());
    MvcResult retried =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/videos/" + videoId + "/renders/" + failedRenderId + "/retry"),
                    auth,
                    true,
                    workspaceId))
            .andExpect(status().isAccepted())
            .andReturn();
    UUID retryJobId = UUID.fromString(body(retried).get("id").asText());
    JsonNode retryJob = pollJob(auth, workspaceId, retryJobId, 90);
    assertThat(retryJob.get("status").asText())
        .as("retry job: %s", retryJob)
        .isEqualTo("SUCCEEDED");

    JsonNode readyProject =
        body(
            mockMvc
                .perform(authed(get("/api/v1/videos/" + videoId), auth, false, workspaceId))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(readyProject.get("productionStatus").asText()).isEqualTo("READY");
    assertThat(readyProject.get("renders").size()).isEqualTo(2);
    assertThat(readyProject.get("renders").get(0).get("version").asInt()).isEqualTo(2);
    assertThat(readyProject.get("renders").get(0).get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(readyProject.get("renders").get(0).get("retriedFromRenderId").asText())
        .isEqualTo(failedRenderId.toString());
    assertThat(readyProject.get("renders").get(1).get("version").asInt()).isEqualTo(1);
    assertThat(readyProject.get("renders").get(1).get("status").asText()).isEqualTo("FAILED");

    // Retry replay returns the same job; retrying a succeeded render is rejected.
    MvcResult retryReplay =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/videos/" + videoId + "/renders/" + failedRenderId + "/retry"),
                    auth,
                    true,
                    workspaceId))
            .andExpect(status().isAccepted())
            .andReturn();
    assertThat(body(retryReplay).get("id").asText()).isEqualTo(retryJobId.toString());
    MvcResult retrySucceeded =
        mockMvc
            .perform(
                authed(
                    post(
                        "/api/v1/videos/"
                            + videoId
                            + "/renders/"
                            + readyProject.get("renders").get(0).get("id").asText()
                            + "/retry"),
                    auth,
                    true,
                    workspaceId))
            .andReturn();
    assertThat(retrySucceeded.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(retrySucceeded)).isEqualTo("RENDER_NOT_RETRYABLE");
  }

  @Test
  void reconcilesAbandonedRenderAttemptsAgainstDurableJobs() throws Exception {
    Auth auth = loginAdmin();
    UUID workspaceId = createWorkspace();
    ScriptFixture script =
        createScript(
            workspaceId, defaultProject(workspaceId), "Abandoned Video", "APPROVED", "9:16");
    JsonNode created = createVideo(auth, workspaceId, script.scriptId());
    UUID videoId = UUID.fromString(created.get("id").asText());

    UUID renderId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    OffsetDateTime old = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
    jdbc.sql(
            "INSERT INTO background_jobs (id, workspace_id, job_type, queue, status, progress,"
                + " entity_id, idempotency_key, message, error_detail, attempts, created_at,"
                + " updated_at) VALUES (?, ?, 'VIDEO_RENDER', 'video-render', 'RUNNING', 35, ?,"
                + " ?, NULL, NULL, 1, ?, ?)")
        .params(
            jobId, workspaceId, renderId, "VIDEO_RENDER:" + workspaceId + ":abandoned-1", old, old)
        .update();
    jdbc.sql(
            "INSERT INTO video_renders (id, project_id, workspace_id, version, status,"
                + " manifest_revision, quality, aspect_ratio, resolution, fps, renderer, job_id,"
                + " created_at) VALUES (?, ?, ?, 1, 'RUNNING', 1, 'DRAFT', '9:16', '720p', 24,"
                + " 'FFMPEG', ?, ?)")
        .params(renderId, videoId, workspaceId, jobId, old)
        .update();
    jdbc.sql("UPDATE video_projects SET production_status = 'RENDERING' WHERE id = ?")
        .param(videoId)
        .update();

    int recovered = jobService.recoverStaleRunning(Instant.now().minusSeconds(3600), null);
    assertThat(recovered).isGreaterThanOrEqualTo(1);
    int reconciled = videoRenderService.reconcileUnfinishedRenders();
    assertThat(reconciled).isGreaterThanOrEqualTo(1);

    JsonNode project =
        body(
            mockMvc
                .perform(authed(get("/api/v1/videos/" + videoId), auth, false, workspaceId))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(project.get("productionStatus").asText()).isEqualTo("FAILED");
    assertThat(project.get("renders").size()).isEqualTo(1);
    assertThat(project.get("renders").get(0).get("status").asText()).isEqualTo("FAILED");
    assertThat(project.get("renders").get(0).get("failedReason").asText())
        .isEqualTo("JOB_ABANDONED");
  }
}
