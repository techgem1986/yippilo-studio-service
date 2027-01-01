package com.yippilo.studio.application.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import com.yippilo.studio.application.identity.port.EmailTokenRepository;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.*;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.identity.UserStatus;
import java.time.*;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FirebaseIdentityTest {
  private final UserRepository users = mock(UserRepository.class);
  private final IdGenerator ids = mock(IdGenerator.class);
  private final Instant now = Instant.parse("2027-01-01T00:00:00Z");
  private IdentityService service;

  @BeforeEach
  void setUp() {
    TransactionRunner tx = new TransactionRunner() {
      @Override public <T> T inTransaction(Supplier<T> work) { return work.get(); }
    };
    service = new IdentityService(users, mock(EmailTokenRepository.class), mock(PasswordHasher.class),
        mock(MailPort.class), mock(AuditPort.class), mock(AuthSessionRevoker.class), tx, ids,
        Clock.fixed(now, ZoneOffset.UTC),
        new IdentityPolicy(false, 5, Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofHours(1)));
  }

  @Test
  void provisionsMemberByUidEvenWhenLocalRegistrationIsDisabled() {
    UUID id = UUID.randomUUID();
    when(ids.nextId()).thenReturn(id);
    UserAccount user = service.findOrCreateFromFirebase("firebase-uid", "USER@example.com", "User");
    assertThat(user.role()).isEqualTo(UserRole.MEMBER);
    assertThat(user.email()).isEqualTo("user@example.com");
    verify(users).insertFirebaseIdentity(id, "firebase-uid");
  }

  @Test
  void refusesToLinkAnExistingAccountByEmail() {
    when(users.existsByEmail("user@example.com")).thenReturn(true);
    assertThatThrownBy(() -> service.findOrCreateFromFirebase("different-uid", "user@example.com", "User"))
        .isInstanceOfSatisfying(ApplicationException.class, ex -> assertThat(ex.code()).isEqualTo("EMAIL_ALREADY_EXISTS"));
    verify(users, never()).insert(any());
  }

  @Test
  void disabledFirebaseAccountCannotSignIn() {
    UUID id = UUID.randomUUID();
    UserAccount account = new UserAccount(id, "user@example.com", "[firebase]", "User",
        UserRole.ADMIN, UserStatus.DISABLED, true, java.util.Map.of(), 0, null, now, now);
    when(users.findByFirebaseUid("firebase-uid")).thenReturn(Optional.of(account));
    assertThatThrownBy(() -> service.findOrCreateFromFirebase("firebase-uid", "user@example.com", "User"))
        .isInstanceOfSatisfying(ApplicationException.class, ex -> assertThat(ex.code()).isEqualTo("ACCOUNT_DISABLED"));
    verify(users, never()).update(any());
  }
}
