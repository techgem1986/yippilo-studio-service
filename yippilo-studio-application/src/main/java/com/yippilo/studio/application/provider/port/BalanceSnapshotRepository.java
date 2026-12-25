package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.ProviderBalanceSnapshot;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Append-only provider balance snapshots (FR-AI-011). */
public interface BalanceSnapshotRepository {

  void insert(ProviderBalanceSnapshot snapshot);

  Optional<ProviderBalanceSnapshot> latest(UUID workspaceId, UUID providerId);

  List<ProviderBalanceSnapshot> listByWorkspaceProvider(UUID workspaceId, UUID providerId);
}
