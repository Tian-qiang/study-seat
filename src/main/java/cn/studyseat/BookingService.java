package cn.studyseat;

import cn.studyseat.AuthController.User;
import cn.studyseat.StudySchedule.Selection;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.studyseat.ApiErrors.*;

@Service
class BookingService {
    record Seat(long id, String code, String room, boolean power, boolean window, String status) {}
    record Booking(long id, long seatId, String code, String room, LocalDate date, int slot,
                   String status, LocalDateTime createdAt) {}
    private record SeatInfo(String code, String room, boolean enabled) {}
    private record LockedBooking(LocalDate date, int slot, boolean cancelled) {}

    private final JdbcTemplate db;
    private final StudySchedule schedule;

    BookingService(JdbcTemplate db, StudySchedule schedule) {
        this.db = db;
        this.schedule = schedule;
    }

    String database() {
        return db.execute((ConnectionCallback<String>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SELECT 1");
            }
            return connection.getMetaData().getDatabaseProductName();
        });
    }

    /** 从所有座位出发，关联所选日期和时段的占用。未登录访客只能看到是否已占用。 */
    List<Seat> seats(Selection selection, User viewer) {
        return db.query("""
            SELECT s.id, s.code, s.room, s.has_power, s.by_window, s.enabled, o.user_id
              FROM seat s
              LEFT JOIN occupancy o ON o.seat_id = s.id AND o.booking_date = ? AND o.slot_id = ?
             ORDER BY s.id
            """, (rs, row) -> {
            Long owner = rs.getObject("user_id", Long.class);
            String status;
            if (!rs.getBoolean("enabled")) status = "DISABLED";
            else if (owner == null) status = "FREE";
            else if (viewer != null && owner == viewer.id()) status = "MINE";
            else status = "TAKEN";
            return new Seat(rs.getLong("id"), rs.getString("code"), rs.getString("room"),
                    rs.getBoolean("has_power"), rs.getBoolean("by_window"), status);
        }, selection.date(), selection.slot());
    }

    List<Booking> mine(long userId) {
        LocalDateTime now = schedule.now();
        return db.query("""
            SELECT b.id, b.seat_id, s.code, s.room, b.booking_date, b.slot_id, b.created_at, b.cancelled_at
              FROM booking b JOIN seat s ON s.id = b.seat_id
             WHERE b.user_id = ?
             ORDER BY b.booking_date DESC, b.slot_id DESC, b.id DESC
            """, (rs, row) -> {
            LocalDate date = rs.getObject("booking_date", LocalDate.class);
            int slot = rs.getInt("slot_id");
            String status = rs.getObject("cancelled_at") != null ? "CANCELLED"
                    : schedule.ended(date, slot, now) ? "FINISHED" : "ACTIVE";
            return new Booking(rs.getLong("id"), rs.getLong("seat_id"),
                    rs.getString("code"), rs.getString("room"), date, slot, status,
                    rs.getObject("created_at", LocalDateTime.class));
        }, userId);
    }

    @Transactional
    public Booking create(long userId, Long seatId, LocalDate date, Integer slot) {
        LocalDateTime now = schedule.now();
        schedule.validate(date, slot, now);
        if (schedule.ended(date, slot, now)) throw invalid("这个时段已经结束，请选择其他时段");
        if (seatId == null || seatId < 1) throw invalid("请先选择座位");
        SeatInfo seat = db.query("SELECT code, room, enabled FROM seat WHERE id = ?",
                (rs, row) -> new SeatInfo(rs.getString(1), rs.getString(2), rs.getBoolean(3)),
                seatId).stream().findFirst().orElseThrow(() -> missing("找不到该座位"));
        if (!seat.enabled()) throw conflict("该座位正在维护，请选择其他座位");

        // 不用一次“空闲”查询代替并发约束。即使两次请求同时走到这里，也只有一个能提交。
        long id = insert(userId, seatId, date, slot, now);
        return new Booking(id, seatId, seat.code(), seat.room(), date, slot, "ACTIVE", now);
    }

    /** 首次初始化示例数据也走相同写入路径，调用时必须已有事务。 */
    long insert(long userId, long seatId, LocalDate date, int slot, LocalDateTime now) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        db.update(connection -> {
            PreparedStatement sql = connection.prepareStatement("""
                INSERT INTO booking (user_id, seat_id, booking_date, slot_id, created_at)
                VALUES (?, ?, ?, ?, ?)
                """, new String[] {"id"});
            sql.setLong(1, userId);
            sql.setLong(2, seatId);
            sql.setObject(3, date);
            sql.setInt(4, slot);
            sql.setObject(5, now);
            return sql;
        }, keys);
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        db.update("""
            INSERT INTO occupancy (booking_id, user_id, seat_id, booking_date, slot_id)
            VALUES (?, ?, ?, ?, ?)
            """, id, userId, seatId, date, slot);
        return id;
    }

    @Transactional
    public void cancel(long userId, long id) {
        // 行锁使重复取消串行化。条件里包含用户 ID，避免泄露其他用户的预约信息。
        LockedBooking row = db.query("""
            SELECT booking_date, slot_id, cancelled_at
              FROM booking WHERE id = ? AND user_id = ? FOR UPDATE
            """, (rs, i) -> new LockedBooking(rs.getObject(1, LocalDate.class),
                rs.getInt(2), rs.getObject(3) != null), id, userId)
                .stream().findFirst().orElseThrow(() -> missing("没有找到这条预约"));
        LocalDateTime now = schedule.now();
        if (row.cancelled()) throw conflict("这条预约已取消");
        if (schedule.ended(row.date(), row.slot(), now)) throw conflict("已结束的预约无法取消");
        if (db.update("DELETE FROM occupancy WHERE booking_id = ?", id) != 1) {
            throw conflict("座位占用状态已变化，请刷新后重试");
        }
        db.update("UPDATE booking SET cancelled_at = ? WHERE id = ?", now, id);
    }
}
