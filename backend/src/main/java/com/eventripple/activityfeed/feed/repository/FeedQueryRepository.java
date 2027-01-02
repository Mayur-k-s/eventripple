package com.eventripple.activityfeed.feed.repository;

import com.eventripple.activityfeed.feed.dto.FacetActorResponse;
import com.eventripple.activityfeed.feed.dto.FeedAnalyticsBucket;
import com.eventripple.activityfeed.feed.dto.FeedFacetsResponse;
import com.eventripple.activityfeed.feed.dto.FeedItemResponse;
import com.eventripple.activityfeed.feed.dto.FeedCursor;
import com.eventripple.activityfeed.feed.dto.FeedFilter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Repository
public class FeedQueryRepository {

    private static final DateTimeFormatter HOUR_BUCKET_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String BASE_COLUMNS = """
            id, event_id, occurred_at, source, type, actor, actor_id,
            subject, rendered_text, icon, notable
            """;

    private static final RowMapper<FeedItemResponse> FEED_ITEM_MAPPER = (rs, rowNum) -> {
        LocalDateTime occurred = rs.getObject("occurred_at", LocalDateTime.class);
        return new FeedItemResponse(
                rs.getLong("id"),
                rs.getLong("event_id"),
                occurred.toInstant(ZoneOffset.UTC),
                rs.getString("source"),
                rs.getString("type"),
                rs.getString("actor"),
                rs.getString("actor_id"),
                rs.getString("subject"),
                rs.getString("rendered_text"),
                rs.getString("icon"),
                rs.getBoolean("notable")
        );
    };

    private final NamedParameterJdbcTemplate jdbc;

    public FeedQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<FeedItemResponse> findFeedPage(FeedFilter filter, FeedCursor cursor, int fetchLimit) {
        StringBuilder sql = new StringBuilder("SELECT ").append(BASE_COLUMNS).append("FROM feed_item WHERE 1 = 1");
        MapSqlParameterSource params = new MapSqlParameterSource();

        appendFilters(sql, params, filter);

        if (cursor != null) {
            LocalDateTime cursorAt = LocalDateTime.ofInstant(cursor.occurredAt(), ZoneOffset.UTC);
            sql.append(" AND occurred_at <= :cursorAt AND (occurred_at < :cursorAt OR id < :cursorId)");
            params.addValue("cursorAt", cursorAt);
            params.addValue("cursorId", cursor.id());
        }

        sql.append(" ORDER BY occurred_at DESC, id DESC LIMIT :limit");
        params.addValue("limit", fetchLimit);

        return jdbc.query(sql.toString(), params, FEED_ITEM_MAPPER);
    }

    public List<FeedItemResponse> findUpdates(FeedFilter filter, long since, int fetchLimit) {
        StringBuilder sql = new StringBuilder("SELECT ").append(BASE_COLUMNS)
                .append("FROM feed_item WHERE id > :since");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("since", since);

        appendFilters(sql, params, filter);

        sql.append(" ORDER BY id ASC LIMIT :limit");
        params.addValue("limit", fetchLimit);

        return jdbc.query(sql.toString(), params, FEED_ITEM_MAPPER);
    }

    public long currentWatermark(Instant safeCutoffUtc) {
        LocalDateTime cutoff = LocalDateTime.ofInstant(safeCutoffUtc, ZoneOffset.UTC);
        List<Long> values = jdbc.query(
                "SELECT id FROM feed_item WHERE created_at <= :cutoff ORDER BY id DESC LIMIT 1",
                new MapSqlParameterSource("cutoff", cutoff),
                (rs, rowNum) -> rs.getLong("id")
        );
        return values.isEmpty() ? 0L : values.get(0);
    }

    public FeedFacetsResponse findFacets() {
        List<String> types = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        List<FacetActorResponse> actors = new ArrayList<>();

        jdbc.query(
                "SELECT kind, value, label FROM feed_facet ORDER BY kind, value",
                rs -> {
                    String kind = rs.getString("kind");
                    String value = rs.getString("value");
                    String label = rs.getString("label");
                    switch (kind) {
                        case "type" -> types.add(value);
                        case "source" -> sources.add(value);
                        case "actor_id", "actor" -> actors.add(new FacetActorResponse(kind, value, label));
                        default -> {
                            // Ignore unknown facet kinds.
                        }
                    }
                }
        );

        return new FeedFacetsResponse(types, sources, actors);
    }

    public List<FeedAnalyticsBucket> findHourlyAnalytics(Instant fromUtc, Instant toUtc, int offsetMinutes) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("from", LocalDateTime.ofInstant(fromUtc, ZoneOffset.UTC))
                .addValue("to", LocalDateTime.ofInstant(toUtc, ZoneOffset.UTC))
                .addValue("offsetMinutes", offsetMinutes);
        return jdbc.query(
                """
                SELECT DATE_FORMAT(DATE_ADD(occurred_at, INTERVAL :offsetMinutes MINUTE), '%Y-%m-%d %H:00:00') AS bucket, source, COUNT(*) AS cnt
                FROM feed_item
                WHERE occurred_at >= :from AND occurred_at < :to
                GROUP BY bucket, source
                ORDER BY bucket ASC, source ASC
                """,
                params,
                (rs, rowNum) -> new FeedAnalyticsBucket(
                        LocalDateTime.parse(rs.getString("bucket"), HOUR_BUCKET_FORMAT)
                                .minusMinutes(offsetMinutes)
                                .toInstant(ZoneOffset.UTC),
                        rs.getString("source"),
                        rs.getLong("cnt")
                )
        );
    }

    private void appendFilters(StringBuilder sql, MapSqlParameterSource params, FeedFilter filter) {
        if (filter.type() != null) {
            sql.append(" AND type = :type");
            params.addValue("type", filter.type());
        }
        if (filter.source() != null) {
            sql.append(" AND source = :source");
            params.addValue("source", filter.source());
        }
        if (filter.actorId() != null) {
            sql.append(" AND actor_id = :actorId");
            params.addValue("actorId", filter.actorId());
        } else if (filter.actor() != null) {
            sql.append(" AND actor_id IS NULL AND actor = :actor");
            params.addValue("actor", filter.actor());
        }
        if (filter.from() != null) {
            sql.append(" AND occurred_at >= :from");
            params.addValue("from", LocalDateTime.ofInstant(filter.from(), ZoneOffset.UTC));
        }
        if (filter.to() != null) {
            sql.append(" AND occurred_at < :to");
            params.addValue("to", LocalDateTime.ofInstant(filter.to(), ZoneOffset.UTC));
        }
    }
}
