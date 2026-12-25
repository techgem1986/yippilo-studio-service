package com.yippilo.studio.application.workspace.port;

import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceMember;
import com.yippilo.studio.domain.workspace.WorkspaceMemberView;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository {

  Optional<WorkspaceMember> find(UUID workspaceId, UUID userId);

  List<WorkspaceMemberView> listByWorkspace(UUID workspaceId);

  void upsert(WorkspaceMember member);

  void delete(UUID workspaceId, UUID userId);

  long countByRole(UUID workspaceId, UserRole role);
}
