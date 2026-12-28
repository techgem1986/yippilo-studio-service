package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/** Shared workspace authorisation and ownership lookups for social/publishing use cases. */
final class SocialAccess {

  private SocialAccess() {}

  static WorkspaceView requireMember(
      WorkspaceService workspaceService, UUID workspaceId, UUID actorUserId) {
    return workspaceService.get(workspaceId, actorUserId);
  }

  static WorkspaceView requireAdmin(
      WorkspaceService workspaceService, UUID workspaceId, UUID actorUserId) {
    WorkspaceView view = workspaceService.get(workspaceId, actorUserId);
    if (view.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
    return view;
  }

  /** Loads a workspace-scoped account; accounts from another workspace answer 404. */
  static SocialAccount requireAccount(
      SocialAccountRepository repository, UUID workspaceId, UUID accountId) {
    return repository
        .findById(accountId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() ->
            ApplicationException.notFound("SOCIAL_ACCOUNT_NOT_FOUND", "Social account not found."));
  }

  /** Loads a workspace-scoped publishing job; other workspaces answer 404. */
  static PublishingJob requireJob(
      PublishingJobRepository repository, UUID workspaceId, UUID jobId) {
    return repository
        .findById(jobId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() ->
            ApplicationException.notFound("PUBLISHING_JOB_NOT_FOUND", "Publishing job not found."));
  }
}
