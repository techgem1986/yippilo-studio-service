package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.provider.ProviderAdmissionService;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.SpendReservation;
import com.yippilo.studio.domain.provider.TaskType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("integration")
class ProviderReservationPersistenceIT extends AbstractIntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private SpendReservationRepository reservations;
  @Autowired private ProviderAdmissionService admission;
  @Autowired private com.yippilo.studio.application.settings.SystemSettingsService settings;
  @Autowired private com.yippilo.studio.application.video.RenderQualityGate qualityGate;

  @Test
  void adminQualitySettingChangesTheLiveGate() {
    UUID adminId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status, role) VALUES (?, ?, ?, ?, ?, ?)")
        .params(
            adminId,
            "gate-it-" + adminId + "@yippilo.local",
            "test-hash",
            "Admin",
            "ACTIVE",
            "ADMIN")
        .update();
    try {
      settings.updateQualityGate(adminId, false);
      assertThat(qualityGate.check((com.yippilo.studio.domain.video.VideoRender) null).allowed())
          .isTrue();
      settings.updateQualityGate(adminId, true);
      assertThat(qualityGate.check((com.yippilo.studio.domain.video.VideoRender) null).allowed())
          .isFalse();
      assertThatThrownBy(() -> settings.updateQualityGate(UUID.randomUUID(), false))
          .hasMessageContaining("Administrator");
    } finally {
      settings.updateQualityGate(adminId, true);
    }
  }

  @Test
  void openAndUncertainReservationsRemainInBudgetAcrossPeriods() {
    UUID userId = UUID.randomUUID();
    UUID providerId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    UUID seriesId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status) VALUES (?, ?, ?, ?, ?)")
        .params(userId, "budget-it-" + userId + "@yippilo.local", "test-hash", "Budget", "ACTIVE")
        .update();
    jdbc.sql(
            "INSERT INTO ai_providers (id, provider_code, provider_name, base_url) VALUES (?, ?, ?, ?)")
        .params(providerId, "budget-" + providerId, "Budget test", "https://example.invalid")
        .update();
    jdbc.sql(
            "INSERT INTO provider_credentials (id, provider_id, credential_name, billing_mode,"
                + " encrypted_secret, masked_secret, encryption_key_version)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)")
        .params(credentialId, providerId, "test", "BYOK", new byte[] {1}, "masked", "test")
        .update();
    Instant old = Instant.parse("2026-01-01T00:00:00Z");
    Instant recent = Instant.parse("2027-01-02T00:00:00Z");
    SpendReservation pending =
        reservation(
            userId, providerId, credentialId, seriesId, "0.1", ReservationState.RESERVED, old);
    reservations.insert(pending);
    admission.markUncertain(pending.id());
    reservations.insert(
        reservation(
            userId, providerId, credentialId, seriesId, "0.2", ReservationState.RESERVED, old));
    reservations.insert(
        reservation(
            userId, providerId, credentialId, seriesId, "0.3", ReservationState.DEBITED, recent));
    reservations.insert(
        reservation(
            userId, providerId, credentialId, seriesId, "0.4", ReservationState.DEBITED, old));
    reservations.insert(
        reservation(
            userId, providerId, credentialId, seriesId, "0.5", ReservationState.RELEASED, old));

    assertThat(reservations.findByIdempotencyKey(pending.idempotencyKey()).orElseThrow().state())
        .isEqualTo(ReservationState.UNCERTAIN);
    Instant since = Instant.parse("2027-01-01T00:00:00Z");
    assertThat(reservations.sumByUserSince(userId, since)).isEqualByComparingTo("0.6");
    assertThat(reservations.sumByCredentialSince(credentialId, since)).isEqualByComparingTo("0.6");
    assertThat(reservations.sumBySeriesSince(seriesId, since)).isEqualByComparingTo("0.6");
    assertThat(admission.uncertainReservations(userId, userId))
        .extracting(SpendReservation::id)
        .contains(pending.id());
    UUID otherUser = UUID.randomUUID();
    assertThat(admission.uncertainReservations(otherUser, otherUser)).isEmpty();
    assertThatThrownBy(() -> admission.adminUncertainReservations(userId))
        .hasMessageContaining("Administrator");
    UUID adminId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status, role) VALUES (?, ?, ?, ?, ?, ?)")
        .params(
            adminId,
            "admin-it-" + adminId + "@yippilo.local",
            "test-hash",
            "Admin",
            "ACTIVE",
            "ADMIN")
        .update();
    assertThat(admission.adminUncertainReservations(adminId))
        .extracting(SpendReservation::id)
        .contains(pending.id());
    assertThatThrownBy(() ->
            admission.adminResolveUncertain(userId, pending.id(), BigDecimal.ZERO, "No charge"))
        .hasMessageContaining("Administrator");

    assertThatThrownBy(() ->
            admission.resolveUncertain(
                UUID.randomUUID(),
                userId,
                pending.id(),
                new BigDecimal("0.15"),
                "Provider receipt"))
        .hasMessageContaining("access");
    assertThatThrownBy(() ->
            admission.resolveUncertain(
                userId, userId, pending.id(), new BigDecimal("-0.01"), "receipt"))
        .hasMessageContaining("non-negative");
    assertThatThrownBy(
            () -> admission.resolveUncertain(userId, userId, pending.id(), BigDecimal.ZERO, "  "))
        .hasMessageContaining("reason");
    assertThat(reservations.findByIdempotencyKey(pending.idempotencyKey()).orElseThrow().state())
        .isEqualTo(ReservationState.UNCERTAIN);
    assertThat(
            jdbc.sql("SELECT count(*) FROM generation_usage WHERE reservation_id = ?")
                .param(pending.id())
                .query(Long.class)
                .single())
        .isZero();
    admission.adminResolveUncertain(
        adminId, pending.id(), new BigDecimal("0.15"), "Checked provider receipt");
    SpendReservation reconciled =
        reservations.findByIdempotencyKey(pending.idempotencyKey()).orElseThrow();
    assertThat(reconciled.state()).isEqualTo(ReservationState.DEBITED);
    assertThat(reconciled.settledAmount()).isEqualByComparingTo("0.15");
    assertThat(reservations.sumByUserSince(userId, since)).isEqualByComparingTo("0.5");
    assertThat(
            jdbc.sql("SELECT usage_source FROM generation_usage WHERE reservation_id = ?")
                .param(pending.id())
                .query(String.class)
                .single())
        .isEqualTo("USER_REPORTED");
    assertThat(
            jdbc.sql(
                    "SELECT actor_user_id FROM audit_logs WHERE action = 'PROVIDER_COST_CONFIRMED' AND entity_id = ?")
                .param(pending.id().toString())
                .query(UUID.class)
                .single())
        .isEqualTo(adminId);
    assertThatThrownBy(() ->
            admission.resolveUncertain(userId, userId, pending.id(), BigDecimal.ZERO, "duplicate"))
        .hasMessageContaining("Only uncertain");

    SpendReservation noCharge =
        reservation(
            userId, providerId, credentialId, seriesId, "0.05", ReservationState.RESERVED, old);
    reservations.insert(noCharge);
    admission.markUncertain(noCharge.id());
    admission.resolveUncertain(
        userId, userId, noCharge.id(), BigDecimal.ZERO, "No provider charge");
    SpendReservation zeroReconciled =
        reservations.findByIdempotencyKey(noCharge.idempotencyKey()).orElseThrow();
    assertThat(zeroReconciled.state()).isEqualTo(ReservationState.DEBITED);
    assertThat(zeroReconciled.settledAmount()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  private static SpendReservation reservation(
      UUID userId,
      UUID providerId,
      UUID credentialId,
      UUID seriesId,
      String amount,
      ReservationState state,
      Instant createdAt) {
    UUID id = UUID.randomUUID();
    BigDecimal cost = new BigDecimal(amount);
    return new SpendReservation(
        id,
        userId,
        credentialId,
        providerId,
        null,
        seriesId,
        TaskType.TOPIC_IDEATION,
        "test-" + id,
        "USD",
        cost,
        state == ReservationState.DEBITED ? cost : null,
        state,
        createdAt,
        createdAt);
  }
}
