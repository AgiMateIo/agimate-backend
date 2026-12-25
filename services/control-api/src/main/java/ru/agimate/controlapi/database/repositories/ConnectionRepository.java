package ru.agimate.controlapi.database.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.Connection;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface ConnectionRepository extends JpaRepository<Connection, UUID> {

    @Query("SELECT c FROM Connection c WHERE c.id = :id AND c.deletedAt IS NULL")
    Optional<Connection> findByIdNotDeleted(@Param("id") UUID id);

    /**
     * The OAuth writers' entry point: a short read-modify-write of the secret must see the row as it
     * is now, and two of them must not interleave. {@code FOR UPDATE} waits behind the outer
     * {@code complete} transaction, which holds the same row through {@code burnOauthState}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Connection c WHERE c.id = :id AND c.deletedAt IS NULL")
    Optional<Connection> findByIdNotDeletedForUpdate(@Param("id") UUID id);

    @Query("SELECT c FROM Connection c WHERE c.id IN :ids AND c.deletedAt IS NULL")
    List<Connection> findByIdInNotDeleted(@Param("ids") Collection<UUID> ids);

    @Query("SELECT c FROM Connection c WHERE c.id = :id AND c.userId = :userId AND c.deletedAt IS NULL")
    Optional<Connection> findByIdAndUserIdNotDeleted(@Param("id") UUID id, @Param("userId") UUID userId);

    @Query("SELECT c FROM Connection c WHERE c.userId = :userId AND c.deletedAt IS NULL ORDER BY c.createdAt DESC")
    List<Connection> findByUserIdNotDeleted(@Param("userId") UUID userId);

    @Query("""
            SELECT c FROM Connection c
            WHERE c.userId = :userId
              AND c.connectorCode = :connectorCode
              AND c.deletedAt IS NULL
            ORDER BY c.createdAt DESC
            """)
    List<Connection> findByUserIdAndConnectorCodeNotDeleted(
            @Param("userId") UUID userId,
            @Param("connectorCode") String connectorCode);

    /** A user's connections with optional filters on real fields (null = do not filter). */
    @Query("""
            SELECT c FROM Connection c
            WHERE c.userId = :userId
              AND c.deletedAt IS NULL
              AND (:connectorCode IS NULL OR c.connectorCode = :connectorCode)
              AND (:enabled IS NULL OR c.enabled = :enabled)
            ORDER BY c.connectorCode, c.createdAt DESC
            """)
    List<Connection> findByUserIdFiltered(
            @Param("userId") UUID userId,
            @Param("connectorCode") String connectorCode,
            @Param("enabled") Boolean enabled);

    @Query("""
            SELECT c FROM Connection c
            WHERE c.connectorCode = :connectorCode
              AND c.enabled = true
              AND c.deletedAt IS NULL
            """)
    List<Connection> findActiveByConnectorCode(@Param("connectorCode") String connectorCode);

    Optional<Connection> findByAppIdAndDeletedAtIsNull(UUID appId);

    /**
     * Every active binding of an agent whose connection is not deleted and belongs to the agent's
     * user, in binding order. Enabled/authorised are left to {@link Connection#isUsable()}. The
     * ownership predicate lives in the query, so no caller can forget it.
     */
    @Query("""
            SELECT c FROM Connection c, AgentConnection ac, Agent a
            WHERE ac.connectionId = c.id
              AND ac.agentId = :agentId
              AND ac.deletedAt IS NULL
              AND c.deletedAt IS NULL
              AND a.id = ac.agentId
              AND c.userId = a.userId
            ORDER BY ac.createdAt, ac.id
            """)
    List<Connection> findBoundToAgent(@Param("agentId") UUID agentId);

    /**
     * One active binding of an agent: the connection belongs to the agent's user, is not deleted and
     * is bound to the agent. Enabled/authorised are left to the caller — 404 for an empty result,
     * 403 for a bound but unusable connection.
     */
    @Query("""
            SELECT c FROM Connection c, AgentConnection ac, Agent a
            WHERE c.id = :connectionId
              AND ac.connectionId = c.id
              AND ac.agentId = :agentId
              AND ac.deletedAt IS NULL
              AND c.deletedAt IS NULL
              AND a.id = ac.agentId
              AND c.userId = a.userId
            """)
    Optional<Connection> findActiveBoundConnection(@Param("agentId") UUID agentId,
                                                   @Param("connectionId") UUID connectionId);

    /** Active instances bound to an agent through {@code agent_connections} (the availability gate). */
    @Query("""
            SELECT c FROM Connection c, AgentConnection ac, Agent a
            WHERE ac.connectionId = c.id
              AND ac.agentId = :agentId
              AND ac.deletedAt IS NULL
              AND c.deletedAt IS NULL
              AND c.enabled = true
              AND a.id = ac.agentId
              AND c.userId = a.userId
            ORDER BY c.connectorCode, c.createdAt
            """)
    List<Connection> findActiveBoundToAgent(@Param("agentId") UUID agentId);

    /**
     * Codes of the connector instances bound to an agent — the single input of the per-tool connector
     * requirement ({@code @Tool(requiresConnector)}). Deliberately wider than
     * {@link #findActiveBoundToAgent} in no way: same predicates, so every surface that hides or
     * refuses a tool answers the same question.
     */
    @Query("""
            SELECT DISTINCT c.connectorCode FROM Connection c, AgentConnection ac, Agent a
            WHERE ac.connectionId = c.id
              AND ac.agentId = :agentId
              AND ac.deletedAt IS NULL
              AND c.deletedAt IS NULL
              AND c.enabled = true
              AND a.id = ac.agentId
              AND c.userId = a.userId
            """)
    Set<String> findActiveBoundConnectorCodes(@Param("agentId") UUID agentId);

    /**
     * Atomic materialisation of a mode row: an INSERT that silently loses the race on the partial
     * index {@code uq_connections_full_code_user_id_active}. Returns 1 when this call created the row (the
     * signal to emit a {@code ConnectorCreatedEvent}), 0 when a concurrent winner got there first
     * (its row becomes visible to the next SELECT after its commit). Native and via ON CONFLICT
     * deliberately: Hibernate defers the INSERT until flush, so a uniqueness violation would surface
     * outside the handler — and after it the PostgreSQL transaction is poisoned and a re-read inside
     * it is impossible.
     */
    @Modifying
    @Query(value = """
            INSERT INTO connections (id, connector_code, full_code, user_id, name, enabled)
            VALUES (:id, :connectorCode, :fullCode, :userId, :name, true)
            ON CONFLICT (full_code, user_id) WHERE deleted_at IS NULL DO NOTHING
            """, nativeQuery = true)
    int insertModeConnectionIfAbsent(@Param("id") UUID id,
                                     @Param("connectorCode") String connectorCode,
                                     @Param("fullCode") String fullCode,
                                     @Param("userId") UUID userId,
                                     @Param("name") String name);

    /** Rows written before {@code connections.params} existed: their open fields are still inside the secret. */
    @Query(value = """
            SELECT * FROM connections
            WHERE deleted_at IS NULL AND secret_id IS NOT NULL AND params = '{}'::jsonb
              AND connector_code IN (:connectorCodes)
            """, nativeQuery = true)
    List<Connection> findWithoutParams(@Param("connectorCodes") Collection<String> connectorCodes);

    boolean existsByConnectorCodeAndUserIdAndSubCodeAndDeletedAtIsNull(
            String connectorCode, UUID userId, String subCode);

    boolean existsByConnectorCodeAndUserIdAndExclusiveSubCodeAndDeletedAtIsNull(
            String connectorCode, UUID userId, String exclusiveSubCode);

    boolean existsByFullCodeAndUserIdAndDeletedAtIsNull(String fullCode, UUID userId);

    /**
     * The connection an OAuth callback belongs to. Scoped by owner on purpose: the call is
     * authenticated anyway, but this way «someone else's state» and «expired state» give the same
     * indistinguishable answer instead of hinting that a stranger's connection exists.
     */
    @Query("""
            SELECT c FROM Connection c
            WHERE c.oauthState = :state AND c.userId = :userId AND c.deletedAt IS NULL
            """)
    Optional<Connection> findByOauthStateAndUserId(@Param("state") String state, @Param("userId") UUID userId);

    /**
     * Burns the {@code state}, conditionally on it still being there. Returns 0 when a concurrent
     * completion got there first — without this a double callback would run two parallel attempts to
     * redeem one authorisation code.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Connection c SET c.oauthState = null, c.oauthStateExpiresAt = null "
            + "WHERE c.id = :id AND c.oauthState = :state")
    int burnOauthState(@Param("id") UUID id, @Param("state") String state);

    @Modifying
    @Query("UPDATE Connection c SET c.deletedAt = :now WHERE c.id = :id")
    void softDelete(@Param("id") UUID id, @Param("now") LocalDateTime now);

    // @Transactional here: the only caller comes from the tools' async pool, where there is no outer
    // transaction, and Hibernate rejects @Modifying with no active TX.
    @Transactional
    @Modifying
    @Query("UPDATE Connection c SET c.lastUsedAt = :now WHERE c.id = :id")
    void updateLastUsedAt(@Param("id") UUID id, @Param("now") LocalDateTime now);
}
