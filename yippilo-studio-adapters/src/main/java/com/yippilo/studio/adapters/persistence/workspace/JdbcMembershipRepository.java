package com.yippilo.studio.adapters.persistence.workspace;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.workspace.port.MembershipRepository;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceMember;
import com.yippilo.studio.domain.workspace.WorkspaceMemberView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMembershipRepository implements MembershipRepository {

  private final JdbcClient jdbc;

  public JdbcMembershipRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<WorkspaceMember> find(UUID workspaceId, UUID userId) {
    return jdbc.sql(
            "SELECT workspace_id, user_id, role, status, created_at FROM workspace_members"
                + " WHERE workspace_id = ? AND user_id = ?")
        .params(workspaceId, userId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<WorkspaceMemberView> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT u.id, u.email, u.display_name, m.role, m.status FROM workspace_members m"
                + " JOIN users u ON u.id = m.user_id WHERE m.workspace_id = ? ORDER BY u.email")
        .param(workspaceId)
        .query((rs, rowNum) ->
            new WorkspaceMemberView(
                rs.getObject("id", UUID.class),
                rs.getString("email"),
                rs.getString("display_name"),
                UserRole.valueOf(rs.getString("role")),
                rs.getString("status")))
        .list();
  }

  @Override
  public void upsert(WorkspaceMember member) {
    jdbc.sql(
            "INSERT INTO workspace_members (workspace_id, user_id, role, status, created_at)"
                + " VALUES (?, ?, ?, ?, ?::timestamptz)"
                + " ON CONFLICT (workspace_id, user_id) DO UPDATE SET role = EXCLUDED.role,"
                + " status = EXCLUDED.status")
        .params(
            member.workspaceId(),
            member.userId(),
            member.role().name(),
            member.status(),
            JsonCodec.toDb(member.createdAt()))
        .update();
  }

  @Override
  public void delete(UUID workspaceId, UUID userId) {
    jdbc.sql("DELETE FROM workspace_members WHERE workspace_id = ? AND user_id = ?")
        .params(workspaceId, userId)
        .update();
  }

  @Override
  public long countByRole(UUID workspaceId, UserRole role) {
    Long value =
        jdbc.sql(
                "SELECT count(*) FROM workspace_members WHERE workspace_id = ? AND role = ?"
                    + " AND status = 'ACTIVE'")
            .params(workspaceId, role.name())
            .query(Long.class)
            .single();
    return value == null ? 0 : value;
  }

  private WorkspaceMember map(ResultSet rs, int rowNum) throws SQLException {
    return new WorkspaceMember(
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("user_id", UUID.class),
        UserRole.valueOf(rs.getString("role")),
        rs.getString("status"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
